package itch.tpw.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** Clima de este momento en una ciudad (OpenWeather /weather). No se guarda en la base de datos. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ClimaActualDTO {
    private String ciudad;
    private Double latitud;
    private Double longitud;
    /** Grados centigrados. */
    private Double temperatura;
    private Double sensacionTermica;
    private Double temperaturaMin;
    private Double temperaturaMax;
    /** Descripcion en espanol, ej. "cielo claro". */
    private String condicion;
    /** Codigo de icono de OpenWeather, ej. "01d" (d = dia, n = noche). */
    private String icono;
    /** Porcentaje 0-100. */
    private Integer humedad;
    /** hPa (= mbar). */
    private Integer presion;
    /** Kilometros. */
    private Double visibilidadKm;
    /** m/s. */
    private Double velocidadViento;
    /** Grados de donde viene el viento (0 = norte). */
    private Integer direccionViento;
    /** Milimetros de lluvia en la ultima hora (0 si no llovio). */
    private Double lluviaUltimaHora;
    /** De donde salen los datos. */
    private String fuente;
    /** Porcentaje de nubes 0-100. */
    private Integer nubosidad;
    /** Calculado con la formula de Magnus a partir de temperatura y humedad. */
    private Double puntoRocio;
    private LocalDateTime amanecer;
    private LocalDateTime atardecer;
    /** Hora de la medicion de OpenWeather (zona CDMX). */
    private LocalDateTime fechaMedicion;
}
