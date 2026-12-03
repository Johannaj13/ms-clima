package itch.tpw.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.util.Map;

@Component
public class EventoClient {

    private final WebClient webClient;

    public EventoClient(WebClient.Builder builder) {
        this.webClient = builder.baseUrl("http://ms-eventos").build();
    }

    /** GET /api/v1/eventos/{id} — reenvía el JWT del request original */
    public EventoResponse obtenerEvento(Long id, String authorization) {
        try {
            EventoResponse evento = webClient.get()
                    .uri("/api/v1/eventos/{id}", id)
                    .headers(h -> {
                        if (authorization != null && !authorization.isBlank()) {
                            h.set(HttpHeaders.AUTHORIZATION, authorization);
                        }
                    })
                    .retrieve()
                    .bodyToMono(EventoResponse.class)
                    .block();

            if (evento == null) {
                throw new IllegalStateException("ms-eventos devolvió respuesta vacía para el evento " + id);
            }
            return evento;
        } catch (WebClientResponseException.NotFound e) {
            throw new IllegalArgumentException("No existe un evento con ID " + id);
        } catch (WebClientResponseException e) {
            HttpStatusCode status = e.getStatusCode();
            throw new IllegalStateException("ms-eventos respondió " + status.value() + " al consultar el evento " + id);
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo contactar a ms-eventos para el evento " + id + ": " + e.getMessage());
        }
    }

    /**
     * PATCH /api/v1/eventos/{id}/estado  body: {"estado":"EN_RIESGO"}
     * Solo Clima marca EN_RIESGO para eventos al aire libre.
     */
    public void marcarEventoEnRiesgo(Long id, String authorization) {
        try {
            webClient.patch()
                    .uri("/api/v1/eventos/{id}/estado", id)
                    .headers(h -> {
                        if (authorization != null && !authorization.isBlank()) {
                            h.set(HttpHeaders.AUTHORIZATION, authorization);
                        }
                    })
                    .bodyValue(Map.of("estado", "EN_RIESGO"))
                    .retrieve()
                    .toBodilessEntity()
                    .block();
        } catch (WebClientResponseException.Conflict e) {
            System.err.println(">>> Evento " + id + " no se pudo marcar EN_RIESGO (409): "
                    + e.getResponseBodyAsString());
        } catch (Exception e) {
            System.err.println(">>> Error notificando riesgo al evento " + id + ": " + e.getMessage());
            throw new IllegalStateException("No se pudo notificar riesgo a ms-eventos: " + e.getMessage());
        }
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class EventoResponse {
        private Long id;
        private String titulo;
        private Boolean esAlAireLibre;
        private String estado;
        private String fecha;
        /** Ultimo dia del evento (null o igual a fecha si dura un solo dia). */
        private String fechaFin;
        private String horaInicio;
        private String horaFin;
    }
}