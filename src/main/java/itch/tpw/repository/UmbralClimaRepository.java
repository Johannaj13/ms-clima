package itch.tpw.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import itch.tpw.entity.UmbralClima;

@Repository
public interface UmbralClimaRepository extends JpaRepository<UmbralClima, Long> {
}