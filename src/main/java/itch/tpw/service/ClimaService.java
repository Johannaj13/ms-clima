package itch.tpw.service;

import itch.tpw.client.EventoClient;
import itch.tpw.dto.ClimaActualDTO;
import itch.tpw.dto.ConsultaClimaDTO;
import itch.tpw.dto.UmbralClimaDTO;
import itch.tpw.entity.Clima;
import itch.tpw.entity.UmbralClima;
import itch.tpw.repository.ClimaRepository;
import itch.tpw.repository.UmbralClimaRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ClimaService {

    private static final ZoneId ZONA_CDMX = ZoneId.of("America/Mexico_City");

    /** El pronóstico gratuito de OpenWeather (/forecast) cubre 5 días en franjas de 3 horas. */
    private static final Duration ALCANCE_PRONOSTICO = Duration.ofDays(5);

    /** Hora que se usa si el evento tiene fecha pero no hora de inicio. */
    private static final LocalTime HORA_POR_DEFECTO = LocalTime.NOON;

    /** El clima actual se guarda en memoria unos minutos para no gastar llamadas a OpenWeather en cada visita al panel. */
    private static final Duration VIGENCIA_CLIMA_ACTUAL = Duration.ofMinutes(10);
    private final Map<String, ClimaActualDTO> climaActualCache = new ConcurrentHashMap<>();

    private final ClimaRepository climaRepository;
    private final UmbralClimaRepository umbralClimaRepository;
    private final RestTemplate restTemplate;
    private final EventoClient eventoClient;

    @Value("${weather.api.key:}")
    private String apiKey;

    /** Umbral por defecto en porcentaje (0-100). */
    @Value("${clima.umbral.probabilidad-lluvia:50.0}")
    private double defaultProbabilidadLluvia;

    /** Umbral por defecto en m/s. */
    @Value("${clima.umbral.velocidad-viento:10.0}")
    private double defaultVelocidadViento;

    public ClimaService(
            ClimaRepository climaRepository,
            UmbralClimaRepository umbralClimaRepository,
            EventoClient eventoClient) {
        this.climaRepository = climaRepository;
        this.umbralClimaRepository = umbralClimaRepository;
        this.eventoClient = eventoClient;
        this.restTemplate = new RestTemplate();
    }

    public UmbralClima actualizarUmbrales(Long eventoId, UmbralClimaDTO dto) {
        if (dto == null || dto.getProbabilidadLluviaMax() == null || dto.getVelocidadVientoMax() == null) {
            throw new IllegalArgumentException("Debes enviar probabilidadLluviaMax y velocidadVientoMax.");
        }
        if (dto.getProbabilidadLluviaMax() < 0 || dto.getVelocidadVientoMax() < 0) {
            throw new IllegalArgumentException("Los umbrales no pueden ser negativos.");
        }
        if (dto.getProbabilidadLluviaMax() > 100) {
            throw new IllegalArgumentException("probabilidadLluviaMax es un porcentaje: debe estar entre 0 y 100.");
        }

        UmbralClima umbral = UmbralClima.builder()
                .eventoId(eventoId)
                .probabilidadLluviaMax(dto.getProbabilidadLluviaMax())
                .velocidadVientoMax(dto.getVelocidadVientoMax())
                .build();

        return umbralClimaRepository.save(umbral);
    }

    public UmbralClima obtenerUmbralesEvento(Long eventoId) {
        return umbralClimaRepository.findById(eventoId)
                .orElse(UmbralClima.builder()
                        .eventoId(eventoId)
                        .probabilidadLluviaMax(defaultProbabilidadLluvia)
                        .velocidadVientoMax(defaultVelocidadViento)
                        .build());
    }

    /**
     * Pronostico de TODOS los dias del evento que aun no terminan (eventos de varios dias incluidos).
     * Para cada dia se toman las franjas de 3 h que caen en su horario y se guarda el peor valor de
     * lluvia y de viento. Si cualquier dia supera un umbral, el evento se marca EN_RIESGO.
     * Los dias que pasan de los 5 dias del pronostico se guardan con el motivo, sin datos.
     */
    @SuppressWarnings("unchecked")
    public ConsultaClimaDTO consultarYGuardarClima(Long eventoId, String ciudad, String authorization) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Falta configurar weather.api.key (variable WEATHER_API_KEY).");
        }

        // 1. Consultar evento en ms-eventos (reenviando token)
        EventoClient.EventoResponse evento = eventoClient.obtenerEvento(eventoId, authorization);
        String lote = UUID.randomUUID().toString();
        LocalDateTime consulta = LocalDateTime.now(ZONA_CDMX);

        // El pronóstico aplica a TODOS los eventos (al aire libre o techados):
        // aunque el evento sea bajo techo, los asistentes tienen que trasladarse.
        if (evento.getFecha() == null || evento.getFecha().isBlank()) {
            Clima sinFecha = guardarSinPronostico(eventoId, ciudad, null, "Evento sin fecha asignada en agenda", lote, consulta);
            return resultado(eventoId, ciudad, List.of(sinFecha), "El evento no tiene fecha asignada en la agenda.");
        }

        // 2. Dias del evento que todavia no terminan (zona CDMX)
        LocalDate primero = parsearDia(evento.getFecha());
        LocalDate ultimo = evento.getFechaFin() == null || evento.getFechaFin().isBlank()
                ? primero : parsearDia(evento.getFechaFin());
        if (ultimo.isBefore(primero)) ultimo = primero;
        LocalTime horaInicio = parsearHora(evento.getHoraInicio(), HORA_POR_DEFECTO);
        LocalTime horaFin = parsearHora(evento.getHoraFin(), horaInicio.plusHours(2));
        if (!horaFin.isAfter(horaInicio)) horaFin = horaInicio.plusHours(2);

        ZonedDateTime ahora = ZonedDateTime.now(ZONA_CDMX);
        ZonedDateTime limitePronostico = ahora.plus(ALCANCE_PRONOSTICO);
        List<ZonedDateTime[]> pendientes = new ArrayList<>();
        for (LocalDate dia = primero; !dia.isAfter(ultimo); dia = dia.plusDays(1)) {
            ZonedDateTime inicio = ZonedDateTime.of(dia, horaInicio, ZONA_CDMX);
            ZonedDateTime fin = ZonedDateTime.of(dia, horaFin, ZONA_CDMX);
            if (fin.isAfter(ahora)) pendientes.add(new ZonedDateTime[] { inicio, fin });
        }
        if (pendientes.isEmpty()) {
            Clima termino = guardarSinPronostico(eventoId, ciudad,
                    ZonedDateTime.of(ultimo, horaInicio, ZONA_CDMX).toLocalDateTime(),
                    "El evento ya terminó; no aplica pronóstico", lote, consulta);
            return resultado(eventoId, ciudad, List.of(termino), "El evento ya terminó; no aplica pronóstico.");
        }

        // 3. Un solo llamado al pronóstico de 5 días / 3 horas de OpenWeatherMap (sirve para todos los días)
        boolean algunoEnAlcance = pendientes.stream().anyMatch(d -> d[0].isBefore(limitePronostico));
        List<Map<?, ?>> franjas = new ArrayList<>();
        Double latitud = null;
        Double longitud = null;
        if (algunoEnAlcance) {
            String url = UriComponentsBuilder
                    .fromUriString("https://api.openweathermap.org/data/2.5/forecast")
                    .queryParam("q", ciudad)
                    .queryParam("appid", apiKey)
                    .queryParam("units", "metric")
                    .queryParam("lang", "es")
                    .toUriString();
            Map<String, Object> response;
            try {
                response = restTemplate.getForObject(url, Map.class);
            } catch (Exception e) {
                throw new IllegalStateException("Error al consultar la API externa de clima: " + e.getMessage());
            }
            if (response == null || !(response.get("list") instanceof List<?> lista) || lista.isEmpty()) {
                throw new IllegalStateException("La API externa de clima no devolvió pronóstico.");
            }
            for (Object item : lista) {
                if (item instanceof Map<?, ?> entrada && entrada.get("dt") != null) franjas.add(entrada);
            }
            if (response.get("city") instanceof Map<?, ?> city && city.get("coord") instanceof Map<?, ?> coord) {
                latitud = aDouble(coord.get("lat"));
                longitud = aDouble(coord.get("lon"));
            }
        }

        // 4. Evaluar cada día contra los umbrales: porcentaje contra porcentaje y m/s contra m/s
        UmbralClima umbral = obtenerUmbralesEvento(eventoId);
        List<Clima> dias = new ArrayList<>();
        for (ZonedDateTime[] d : pendientes) {
            ZonedDateTime inicio = d[0];
            ZonedDateTime fin = d[1];
            if (!inicio.isBefore(limitePronostico)) {
                dias.add(guardarSinPronostico(eventoId, ciudad, inicio.toLocalDateTime(),
                        "Pronóstico aún no disponible: se publica 5 días antes", lote, consulta));
                continue;
            }
            // Si el día ya empezó, solo cuenta lo que falta de su horario
            ZonedDateTime desde = inicio.isBefore(ahora) ? ahora : inicio;
            List<Map<?, ?>> delDia = franjasEntre(franjas, desde, fin);
            if (delDia.isEmpty()) {
                dias.add(guardarSinPronostico(eventoId, ciudad, inicio.toLocalDateTime(),
                        "El pronóstico no trae franjas para este horario", lote, consulta));
                continue;
            }
            dias.add(climaRepository.save(evaluarDia(eventoId, ciudad, latitud, longitud, inicio, delDia, umbral, lote, consulta)));
        }

        // 5. Marcar EN_RIESGO en ms-eventos si cualquier día tiene alerta
        // Si ms-eventos rechaza el cambio de estado, el pronóstico se guarda de todos modos
        List<Clima> enRiesgo = dias.stream().filter(c -> Boolean.TRUE.equals(c.getAlertaRiesgo())).toList();
        if (!enRiesgo.isEmpty()) {
            try {
                eventoClient.marcarEventoEnRiesgo(eventoId, authorization);
            } catch (Exception e) {
                System.err.println(">>> No se pudo marcar EN_RIESGO el evento " + eventoId + ": " + e.getMessage());
            }
        }

        long conDatos = dias.stream().filter(c -> c.getTemperatura() != null).count();
        String mensaje = !enRiesgo.isEmpty()
                ? enRiesgo.size() + (enRiesgo.size() == 1 ? " día supera" : " días superan") + " un umbral: el evento quedó en riesgo."
                : conDatos == 0
                        ? "Aún no hay pronóstico para los días que faltan (se publica 5 días antes)."
                        : "Pronóstico de " + conDatos + (conDatos == 1 ? " día" : " días") + " dentro de los umbrales.";
        return resultado(eventoId, ciudad, dias, mensaje);
    }

    /**
     * Ultimo registro "representativo" del evento (para el panel): de la ultima consulta, el primer dia
     * con alerta; si ninguno tiene alerta, el primer dia con pronostico; si no, el primero.
     */
    public Clima obtenerUltimoClimaPorEvento(Long eventoId) {
        List<Clima> dias = obtenerDiasUltimaConsulta(eventoId);
        return dias.stream().filter(c -> Boolean.TRUE.equals(c.getAlertaRiesgo())).findFirst()
                .or(() -> dias.stream().filter(c -> c.getTemperatura() != null).findFirst())
                .orElse(dias.get(0));
    }

    /** Todos los dias de la ultima consulta del evento, ordenados por fecha. */
    public List<Clima> obtenerDiasUltimaConsulta(Long eventoId) {
        Clima ultimo = climaRepository.findTopByEventoIdOrderByFechaConsultaDescIdDesc(eventoId)
                .orElseThrow(() -> new IllegalArgumentException("No hay registros de clima para el evento ID: " + eventoId));
        if (ultimo.getLote() == null) return List.of(ultimo); // registros de antes de los pronósticos por día
        return climaRepository.findByEventoIdAndLoteOrderByFechaEventoAsc(eventoId, ultimo.getLote());
    }

    /**
     * Clima de este momento (OpenWeather /weather). Con latitud y longitud se pide el punto exacto (ej. el campus);
     * si no, se busca por nombre de ciudad. Se reutiliza por 10 minutos.
     */
    @SuppressWarnings("unchecked")
    public ClimaActualDTO obtenerClimaActual(String ciudad, Double latitud, Double longitud) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Falta configurar weather.api.key (variable WEATHER_API_KEY).");
        }
        boolean porCoordenadas = latitud != null && longitud != null;
        String clave = porCoordenadas ? latitud + "," + longitud : ciudad.trim().toLowerCase();
        ClimaActualDTO guardado = climaActualCache.get(clave);
        if (guardado != null && guardado.getFechaMedicion() != null
                && guardado.getFechaMedicion().isAfter(LocalDateTime.now(ZONA_CDMX).minus(VIGENCIA_CLIMA_ACTUAL))) {
            return guardado;
        }

        UriComponentsBuilder consulta = UriComponentsBuilder
                .fromUriString("https://api.openweathermap.org/data/2.5/weather");
        if (porCoordenadas) {
            consulta.queryParam("lat", latitud).queryParam("lon", longitud);
        } else {
            consulta.queryParam("q", ciudad.trim());
        }
        String url = consulta
                .queryParam("appid", apiKey)
                .queryParam("units", "metric")
                .queryParam("lang", "es")
                .toUriString();

        Map<String, Object> r;
        try {
            r = restTemplate.getForObject(url, Map.class);
        } catch (org.springframework.web.client.HttpClientErrorException.NotFound e) {
            throw new IllegalArgumentException("OpenWeather no encontró la ciudad: " + ciudad);
        } catch (Exception e) {
            throw new IllegalStateException("Error al consultar la API externa de clima: " + e.getMessage());
        }
        if (r == null) {
            throw new IllegalStateException("La API externa de clima no devolvió datos.");
        }

        ClimaActualDTO.ClimaActualDTOBuilder dto = ClimaActualDTO.builder()
                .ciudad(r.get("name") != null ? r.get("name").toString() : ciudad)
                .fuente("OpenWeather");

        if (r.get("coord") instanceof Map<?, ?> coord) {
            dto.latitud(aDouble(coord.get("lat"))).longitud(aDouble(coord.get("lon")));
        }
        Double temperatura = null;
        Integer humedad = null;
        if (r.get("main") instanceof Map<?, ?> main) {
            temperatura = aDouble(main.get("temp"));
            humedad = aEntero(main.get("humidity"));
            dto.temperatura(temperatura)
                    .sensacionTermica(aDouble(main.get("feels_like")))
                    .temperaturaMin(aDouble(main.get("temp_min")))
                    .temperaturaMax(aDouble(main.get("temp_max")))
                    .humedad(humedad)
                    .presion(aEntero(main.get("pressure")));
        }
        if (r.get("weather") instanceof List<?> lista && !lista.isEmpty() && lista.get(0) instanceof Map<?, ?> w) {
            dto.condicion(w.get("description") != null ? w.get("description").toString() : null)
                    .icono(w.get("icon") != null ? w.get("icon").toString() : null);
        }
        if (r.get("wind") instanceof Map<?, ?> wind) {
            dto.velocidadViento(aDouble(wind.get("speed"))).direccionViento(aEntero(wind.get("deg")));
        }
        double lluvia = 0.0;
        if (r.get("rain") instanceof Map<?, ?> rain && rain.get("1h") != null) {
            lluvia = aDouble(rain.get("1h"));
        }
        dto.lluviaUltimaHora(lluvia);
        if (r.get("clouds") instanceof Map<?, ?> clouds) {
            dto.nubosidad(aEntero(clouds.get("all")));
        }
        if (r.get("visibility") != null) {
            dto.visibilidadKm(Math.round(aDouble(r.get("visibility")) / 100.0) / 10.0);
        }
        if (r.get("sys") instanceof Map<?, ?> sys) {
            dto.amanecer(deEpoch(sys.get("sunrise"))).atardecer(deEpoch(sys.get("sunset")));
        }
        if (temperatura != null && humedad != null && humedad > 0) {
            double gamma = Math.log(humedad / 100.0) + (17.62 * temperatura) / (243.12 + temperatura);
            dto.puntoRocio(Math.round((243.12 * gamma) / (17.62 - gamma) * 10.0) / 10.0);
        }
        LocalDateTime medicion = deEpoch(r.get("dt"));
        dto.fechaMedicion(medicion != null ? medicion : LocalDateTime.now(ZONA_CDMX));

        ClimaActualDTO resultado = dto.build();
        climaActualCache.put(clave, resultado);
        return resultado;
    }

    // ---------------------------------------------------------------- auxiliares

    private ConsultaClimaDTO resultado(Long eventoId, String ciudad, List<Clima> dias, String mensaje) {
        return ConsultaClimaDTO.builder()
                .eventoId(eventoId)
                .ciudad(ciudad)
                .dias(dias)
                .alertaRiesgo(dias.stream().anyMatch(c -> Boolean.TRUE.equals(c.getAlertaRiesgo())))
                .mensaje(mensaje)
                .build();
    }

    /** Franjas de 3 h que se cruzan con [desde, hasta]. Si ninguna cae dentro, la mas cercana a "desde". */
    private static List<Map<?, ?>> franjasEntre(List<Map<?, ?>> franjas, ZonedDateTime desde, ZonedDateTime hasta) {
        long ini = desde.toEpochSecond();
        long fin = hasta.toEpochSecond();
        long tresHoras = 3 * 3600;
        List<Map<?, ?>> dentro = new ArrayList<>();
        Map<?, ?> cercana = null;
        long menor = Long.MAX_VALUE;
        for (Map<?, ?> f : franjas) {
            long dt = Long.parseLong(f.get("dt").toString());
            // la franja cubre [dt, dt + 3 h)
            if (dt < fin && dt + tresHoras > ini) dentro.add(f);
            long diferencia = Math.abs(dt - ini);
            if (diferencia < menor) {
                menor = diferencia;
                cercana = f;
            }
        }
        if (!dentro.isEmpty()) return dentro;
        // Solo se usa la mas cercana si de verdad esta cerca (menos de 3 h): si no, ese dia no tiene pronostico
        return cercana != null && menor <= tresHoras ? List.of(cercana) : List.of();
    }

    /** Peor lluvia y peor viento del horario; temperatura y condicion de la franja mas lluviosa. */
    private Clima evaluarDia(Long eventoId, String ciudad, Double latitud, Double longitud, ZonedDateTime inicio,
            List<Map<?, ?>> franjas, UmbralClima umbral, String lote, LocalDateTime consulta) {
        Map<?, ?> peor = franjas.get(0);
        double probabilidadLluvia = -1;
        double velocidadViento = 0.0;
        double lluviaMm = 0.0;
        for (Map<?, ?> f : franjas) {
            // pop = probabilidad de precipitación (0 a 1) -> la pasamos a porcentaje
            double pop = f.get("pop") != null ? Math.round(aDouble(f.get("pop")) * 1000.0) / 10.0 : 0.0;
            if (pop > probabilidadLluvia) {
                probabilidadLluvia = pop;
                peor = f;
            }
            if (f.get("wind") instanceof Map<?, ?> wind && wind.get("speed") != null) {
                velocidadViento = Math.max(velocidadViento, aDouble(wind.get("speed")));
            }
            // rain.3h = mm esperados en esas 3 horas (solo informativo): se suman las del horario
            if (f.get("rain") instanceof Map<?, ?> rain && rain.get("3h") != null) {
                lluviaMm += aDouble(rain.get("3h"));
            }
        }

        Double temperatura = null;
        if (peor.get("main") instanceof Map<?, ?> main) {
            temperatura = aDouble(main.get("temp"));
        }
        String condicion = null;
        if (peor.get("weather") instanceof List<?> weatherList && !weatherList.isEmpty()
                && weatherList.get(0) instanceof Map<?, ?> firstWeather && firstWeather.get("description") != null) {
            condicion = firstWeather.get("description").toString();
        }

        boolean alertaRiesgo = probabilidadLluvia >= umbral.getProbabilidadLluviaMax()
                || velocidadViento >= umbral.getVelocidadVientoMax();

        return Clima.builder()
                .eventoId(eventoId)
                .ciudad(ciudad)
                .latitud(latitud)
                .longitud(longitud)
                .temperatura(temperatura)
                .condicionClimatica(condicion)
                .velocidadViento(velocidadViento)
                .probabilidadLluvia(Math.max(0.0, probabilidadLluvia))
                .lluviaMm(Math.round(lluviaMm * 10.0) / 10.0)
                .fechaEvento(inicio.toLocalDateTime())
                .fechaPronostico(deEpoch(peor.get("dt")))
                .fechaConsulta(consulta)
                .lote(lote)
                .alertaRiesgo(alertaRiesgo)
                .build();
    }

    private Clima guardarSinPronostico(Long eventoId, String ciudad, LocalDateTime fechaEvento, String motivo,
            String lote, LocalDateTime consulta) {
        Clima registro = Clima.builder()
                .eventoId(eventoId)
                .ciudad(ciudad)
                .condicionClimatica(motivo)
                .velocidadViento(0.0)
                .probabilidadLluvia(0.0)
                .lluviaMm(0.0)
                .fechaEvento(fechaEvento)
                .fechaConsulta(consulta)
                .lote(lote)
                .alertaRiesgo(false)
                .build();
        return climaRepository.save(registro);
    }

    /** Acepta fecha "2026-12-05" o "2026-12-05T10:00:00". */
    private static LocalDate parsearDia(String fecha) {
        try {
            return LocalDate.parse(fecha.trim().substring(0, 10));
        } catch (Exception e) {
            throw new IllegalArgumentException("Fecha del evento con formato no válido: " + fecha);
        }
    }

    /** Acepta "10:00" o "10:00:00"; si viene vacia o en otro formato, usa la hora por defecto. */
    private static LocalTime parsearHora(String hora, LocalTime porDefecto) {
        if (hora == null || hora.isBlank()) return porDefecto;
        try {
            return LocalTime.parse(hora.trim());
        } catch (Exception e) {
            return porDefecto;
        }
    }

    private static Integer aEntero(Object valor) {
        return valor == null ? null : (int) Math.round(Double.parseDouble(valor.toString()));
    }

    private static LocalDateTime deEpoch(Object valor) {
        return valor == null ? null
                : LocalDateTime.ofInstant(Instant.ofEpochSecond(Long.parseLong(valor.toString())), ZONA_CDMX);
    }

    private static Double aDouble(Object valor) {
        return valor == null ? null : Double.valueOf(valor.toString());
    }
}
