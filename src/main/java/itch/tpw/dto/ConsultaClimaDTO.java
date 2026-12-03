package itch.tpw.dto;

import itch.tpw.entity.Clima;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Resultado de una consulta de pronostico: un registro por cada dia del evento que aun no termina. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConsultaClimaDTO {
    private Long eventoId;
    private String ciudad;
    /** true si al menos un dia supera algun umbral (el evento se marca EN_RIESGO). */
    private boolean alertaRiesgo;
    /** Resumen para mostrar a la persona. */
    private String mensaje;
    /** Dias pronosticados (o con el motivo de por que no hay pronostico), ordenados por fecha. */
    private List<Clima> dias;
}
