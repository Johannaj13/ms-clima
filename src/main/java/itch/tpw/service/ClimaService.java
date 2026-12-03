package itch.tpw.service;

import itch.tpw.client.EventoClient;
import itch.tpw.dto.ClimaActualDTO;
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
import java.util.List;
import java.util.Map;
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

    @SuppressWarnings("unchecked")
    public Clima consultarYGuardarClima(Long eventoId, String ciudad, String authorization) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Falta configurar weather.api.key (variable WEATHER_API_KEY).");
        }

        // 1. Consultar evento en ms-eventos (reenviando token)
        EventoClient.EventoResponse evento = eventoClient.obtenerEvento(eventoId, authorization);

        // El pronóstico aplica a TODOS los eventos (al aire libre o techados):
        // aunque el evento sea bajo techo, los asistentes tienen que trasladarse.
        boolean sinFecha = evento.getFecha() == null || evento.getFecha().isBlank();
        if (sinFecha) {
            return guardarSinPronostico(eventoId, ciudad, null, "Evento sin fecha asignada en agenda");
        }

        // 2. Fecha y hora del evento (zona CDMX)
        ZonedDateTime fechaEvento = calcularFechaEvento(evento.getFecha(), evento.getHoraInicio());
        ZonedDateTime ahora = ZonedDateTime.now(ZONA_CDMX);

        if (fechaEvento.isBefore(ahora.minusHours(3))) {
            return guardarSinPronostico(eventoId, ciudad, fechaEvento.toLocalDateTime(),
                    "El evento ya ocurrió; no aplica pronóstico");
        }
        if (fechaEvento.isAfter(ahora.plus(ALCANCE_PRONOSTICO))) {
            return guardarSinPronostico(eventoId, ciudad, fechaEvento.toLocalDateTime(),
                    "Pronóstico aún no disponible: se publica 5 días antes del evento");
        }

        // 3. Consultar el pronóstico de 5 días / 3 horas de OpenWeatherMap
        String url = UriComponentsBuilder
                .fromUriString("https://api.openweathermap.org/data/2.5/forecast")
                .queryParam("q", ciudad)
                .queryParam("appid", apiKey)
                .queryParam("units", "metric")
                .queryParam("lang", "es")
                .toUriString();

        try {
            Map<String, Object> response = restTemplate.getForObject(url, Map.class);
            if (response == null || !(response.get("list") instanceof List<?> lista) || lista.isEmpty()) {
                throw new IllegalStateException("La API externa de clima no devolvió pronóstico.");
            }

            // 3a. Coordenadas de la ciudad
            Double latitud = null;
            Double longitud = null;
            if (response.get("city") instanceof Map<?, ?> city && city.get("coord") instanceof Map<?, ?> coord) {
                latitud = aDouble(coord.get("lat"));
                longitud = aDouble(coord.get("lon"));
            }

            // 3b. Franja de 3 horas más cercana a la hora del evento
            long epochEvento = fechaEvento.toEpochSecond();
            Map<?, ?> franja = null;
            long menorDiferencia = Long.MAX_VALUE;
            for (Object item : lista) {
                if (item instanceof Map<?, ?> entrada && entrada.get("dt") != null) {
                    long dt = Long.parseLong(entrada.get("dt").toString());
                    long diferencia = Math.abs(dt - epochEvento);
                    if (diferencia < menorDiferencia) {
                        menorDiferencia = diferencia;
                        franja = entrada;
                    }
                }
            }
            if (franja == null) {
                throw new IllegalStateException("El pronóstico no trae franjas horarias válidas.");
            }

            LocalDateTime fechaPronostico = LocalDateTime.ofInstant(
                    Instant.ofEpochSecond(Long.parseLong(franja.get("dt").toString())), ZONA_CDMX);

            Double temperatura = null;
            if (franja.get("main") instanceof Map<?, ?> main) {
                temperatura = aDouble(main.get("temp"));
            }

            String condicion = null;
            if (franja.get("weather") instanceof List<?> weatherList && !weatherList.isEmpty()
                    && weatherList.get(0) instanceof Map<?, ?> firstWeather
                    && firstWeather.get("description") != null) {
                condicion = firstWeather.get("description").toString();
            }

            double velocidadViento = 0.0;
            if (franja.get("wind") instanceof Map<?, ?> wind && wind.get("speed") != null) {
                velocidadViento = aDouble(wind.get("speed"));
            }

            // pop = probabilidad de precipitación (0 a 1) -> la pasamos a porcentaje
            double probabilidadLluvia = 0.0;
            if (franja.get("pop") != null) {
                probabilidadLluvia = Math.round(aDouble(franja.get("pop")) * 1000.0) / 10.0;
            }

            // rain.3h = mm esperados en esas 3 horas (solo informativo)
            double lluviaMm = 0.0;
            if (franja.get("rain") instanceof Map<?, ?> rain && rain.get("3h") != null) {
                lluviaMm = aDouble(rain.get("3h"));
            }

            // 4. Evaluar umbrales: porcentaje contra porcentaje y m/s contra m/s
            UmbralClima umbral = obtenerUmbralesEvento(eventoId);
            boolean alertaRiesgo = probabilidadLluvia >= umbral.getProbabilidadLluviaMax()
                    || velocidadViento >= umbral.getVelocidadVientoMax();

            // 5. Marcar EN_RIESGO en ms-eventos si hay alerta
            // Si ms-eventos rechaza el cambio de estado, el pronóstico se guarda de todos modos
            if (alertaRiesgo) {
                try {
                    eventoClient.marcarEventoEnRiesgo(eventoId, authorization);
                } catch (Exception e) {
                    System.err.println(">>> No se pudo marcar EN_RIESGO el evento " + eventoId + ": " + e.getMessage());
                }
            }

            Clima clima = Clima.builder()
                    .eventoId(eventoId)
                    .ciudad(ciudad)
                    .latitud(latitud)
                    .longitud(longitud)
                    .temperatura(temperatura)
                    .condicionClimatica(condicion)
                    .velocidadViento(velocidadViento)
                    .probabilidadLluvia(probabilidadLluvia)
                    .lluviaMm(lluviaMm)
                    .fechaEvento(fechaEvento.toLocalDateTime())
                    .fechaPronostico(fechaPronostico)
                    .fechaConsulta(LocalDateTime.now(ZONA_CDMX))
                    .alertaRiesgo(alertaRiesgo)
                    .build();

            return climaRepository.save(clima);

        } catch (IllegalArgumentException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Error al consultar la API externa de clima: " + e.getMessage());
        }
    }

    public Clima obtenerUltimoClimaPorEvento(Long eventoId) {
        return climaRepository.findTopByEventoIdOrderByFechaConsultaDesc(eventoId)
                .orElseThrow(() -> new IllegalArgumentException("No hay registros de clima para el evento ID: " + eventoId));
    }

    /** Clima de este momento en la ciudad (OpenWeather /weather). Se reutiliza por 10 minutos. */
    @SuppressWarnings("unchecked")
    public ClimaActualDTO obtenerClimaActual(String ciudad) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Falta configurar weather.api.key (variable WEATHER_API_KEY).");
        }
        String clave = ciudad.trim().toLowerCase();
        ClimaActualDTO guardado = climaActualCache.get(clave);
        if (guardado != null && guardado.getFechaMedicion() != null
                && guardado.getFechaMedicion().isAfter(LocalDateTime.now(ZONA_CDMX).minus(VIGENCIA_CLIMA_ACTUAL))) {
            return guardado;
        }

        String url = UriComponentsBuilder
                .fromUriString("https://api.openweathermap.org/data/2.5/weather")
                .queryParam("q", ciudad.trim())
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
                .ciudad(r.get("name") != null ? r.get("name").toString() : ciudad);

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

    private Clima guardarSinPronostico(Long eventoId, String ciudad, LocalDateTime fechaEvento, String motivo) {
        Clima registro = Clima.builder()
                .eventoId(eventoId)
                .ciudad(ciudad)
                .condicionClimatica(motivo)
                .velocidadViento(0.0)
                .probabilidadLluvia(0.0)
                .lluviaMm(0.0)
                .fechaEvento(fechaEvento)
                .fechaConsulta(LocalDateTime.now(ZONA_CDMX))
                .alertaRiesgo(false)
                .build();
        return climaRepository.save(registro);
    }

    /** Acepta fecha "2026-12-05" (o "2026-12-05T10:00:00") y hora "10:00" o "10:00:00". */
    private ZonedDateTime calcularFechaEvento(String fecha, String horaInicio) {
        LocalDate dia;
        try {
            dia = LocalDate.parse(fecha.trim().substring(0, 10));
        } catch (Exception e) {
            throw new IllegalArgumentException("Fecha del evento con formato no válido: " + fecha);
        }

        LocalTime hora = HORA_POR_DEFECTO;
        if (horaInicio != null && !horaInicio.isBlank()) {
            try {
                hora = LocalTime.parse(horaInicio.trim());
            } catch (Exception e) {
                // Si la hora viene en otro formato, usamos la hora por defecto
            }
        }
        return ZonedDateTime.of(dia, hora, ZONA_CDMX);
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
