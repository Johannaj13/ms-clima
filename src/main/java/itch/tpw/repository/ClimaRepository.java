package itch.tpw.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import itch.tpw.entity.Clima;

@Repository
public interface ClimaRepository extends JpaRepository<Clima, Long> {
    Optional<Clima> findTopByEventoIdOrderByFechaConsultaDescIdDesc(Long eventoId);

    List<Clima> findByEventoIdAndLoteOrderByFechaEventoAsc(Long eventoId, String lote);
}