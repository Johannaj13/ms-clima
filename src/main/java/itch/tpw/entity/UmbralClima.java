package itch.tpw.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "umbrales_clima")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UmbralClima {

    @Id
    @Column(name = "evento_id", nullable = false)
    private Long eventoId;

    @Column(name = "probabilidad_lluvia_max", nullable = false)
    private Double probabilidadLluviaMax;

    @Column(name = "velocidad_viento_max", nullable = false)
    private Double velocidadVientoMax;
}