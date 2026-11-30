package itch.tpw.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import itch.tpw.entity.Clima;

@Repository
public interface ClimaRepository extends JpaRepository<Clima, Long> {
    Optional<Clima> findTopByEventoIdOrderByFechaConsultaDesc(Long eventoId);
}