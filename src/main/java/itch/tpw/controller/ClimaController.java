package itch.tpw.controller;

import itch.tpw.dto.UmbralClimaDTO;
import itch.tpw.service.ClimaService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/clima")
public class ClimaController {

    private final ClimaService climaService;

    public ClimaController(ClimaService climaService) {
        this.climaService = climaService;
    }

    @PostMapping("/consultar")
    public ResponseEntity<?> consultarClimaEvento(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam Long eventoId,
            @RequestParam String ciudad) {
        try {
            return ResponseEntity.ok(climaService.consultarYGuardarClima(eventoId, ciudad, authorization));
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
        }
    }

    /** Clima de este momento: en el punto lat/lon (si se manda) o en la ciudad. Para la tarjeta del panel. */
    @GetMapping("/actual")
    public ResponseEntity<?> obtenerClimaActual(
            @RequestParam(defaultValue = "Chilpancingo,MX") String ciudad,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lon) {
        try {
            return ResponseEntity.ok(climaService.obtenerClimaActual(ciudad, lat, lon));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(e.getMessage());
        }
    }

    @GetMapping("/evento/{eventoId}")
    public ResponseEntity<?> obtenerClimaPorEvento(@PathVariable Long eventoId) {
        try {
            return ResponseEntity.ok(climaService.obtenerUltimoClimaPorEvento(eventoId));
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
        }
    }

    /** Todos los dias de la ultima consulta del evento (eventos de varios dias). */
    @GetMapping("/evento/{eventoId}/dias")
    public ResponseEntity<?> obtenerDiasPorEvento(@PathVariable Long eventoId) {
        try {
            return ResponseEntity.ok(climaService.obtenerDiasUltimaConsulta(eventoId));
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
        }
    }

    @GetMapping("/evento/{eventoId}/umbrales")
    public ResponseEntity<?> obtenerUmbrales(@PathVariable Long eventoId) {
        return ResponseEntity.ok(climaService.obtenerUmbralesEvento(eventoId));
    }

    @PutMapping("/evento/{eventoId}/umbrales")
    public ResponseEntity<?> actualizarUmbrales(
            @PathVariable Long eventoId,
            @RequestBody UmbralClimaDTO request) {
        try {
            return ResponseEntity.ok(climaService.actualizarUmbrales(eventoId, request));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
        }
    }
}