package itch.tpw.client;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class AuthClient {
    private final RestClient restClient;

    // Cache de 30 s con los tokens que ms-autenticacion ya dio por validos (token -> cuando vence, en nanoTime)
    private static final long VIGENCIA_NANOS = 30_000_000_000L;
    private final Map<String, Long> validos = new ConcurrentHashMap<>();

    public AuthClient(@Value("${auth.url}") String authUrl) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(http);
        fabrica.setReadTimeout(Duration.ofSeconds(10));
        this.restClient = RestClient.builder().baseUrl(authUrl).requestFactory(fabrica).build();
    }

    @SuppressWarnings("unchecked")
    public String revisarSesion(String authorization) {
        Long vence = validos.get(authorization);
        if (vence != null && vence - System.nanoTime() > 0) {
            return null; // ya se valido hace menos de 30 s
        }
        try {
            restClient.get().uri("/api/v1/auth/validar")
                    .header(HttpHeaders.AUTHORIZATION, authorization)
                    .retrieve().toBodilessEntity();
            if (validos.size() > 2000) validos.clear();
            validos.put(authorization, System.nanoTime() + VIGENCIA_NANOS);
            return null;
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 401) {
                validos.remove(authorization);
                try {
                    Map<String, Object> cuerpo = e.getResponseBodyAs(Map.class);
                    if (cuerpo != null && cuerpo.get("message") != null) {
                        return cuerpo.get("message").toString();
                    }
                } catch (RuntimeException ignorada) { }
                return "La sesión ya no es válida, inicia sesión de nuevo";
            }
            return "No se pudo validar la sesión: ms-autenticacion respondió " + e.getStatusCode().value();
        } catch (RestClientException e) {
            return "No se pudo validar la sesión: ms-autenticacion no responde";
        }
    }
}