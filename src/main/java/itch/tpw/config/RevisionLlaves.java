package itch.tpw.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;

@Component
public class RevisionLlaves {
    @Value("${jwt.secret:}")
    private String jwtSecret;

    @PostConstruct
    void revisar() {
        exigir("JWT_SECRET", jwtSecret, 32);
    }

    private static void exigir(String nombre, String llave, int minimo) {
        if (llave == null || llave.isBlank()) {
            throw new IllegalStateException("Falta la variable de entorno " + nombre);
        }
        if (llave.length() < minimo || llave.chars().distinct().count() < 12) {
            throw new IllegalStateException(nombre + " es muy debil: usa " + minimo + "+ caracteres al azar");
        }
    }
}