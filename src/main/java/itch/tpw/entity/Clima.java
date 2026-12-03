package itch.tpw.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "climas")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Clima {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "evento_id", nullable = false)
    private Long eventoId;

    @Column(nullable = false)
    private String ciudad;

    private Double latitud;
    private Double longitud;

    private Double temperatura;

    /** Probabilidad de lluvia en porcentaje (0-100), campo "pop" del pronóstico. */
    @Column(name = "probabilidad_lluvia")
    private Double probabilidadLluvia;

    /** Milímetros de lluvia esperados en la franja de 3 horas (informativo). */
    @Column(name = "lluvia_mm")
    private Double lluviaMm;

    /** Fecha y hora del evento usada para el pronóstico. */
    @Column(name = "fecha_evento")
    private LocalDateTime fechaEvento;

    /** Inicio de la franja de 3 horas del pronóstico elegida. */
    @Column(name = "fecha_pronostico")
    private LocalDateTime fechaPronostico;

    @Column(name = "condicion_climatica")
    private String condicionClimatica;

    @Column(name = "velocidad_viento")
    private Double velocidadViento;

    @Column(name = "fecha_consulta", nullable = false)
    private LocalDateTime fechaConsulta;

    /** Identifica la consulta: todos los dias pronosticados en el mismo clic comparten el lote. */
    @Column(name = "lote", length = 36)
    private String lote;

    @Column(name = "alerta_riesgo")
    private Boolean alertaRiesgo; 
}