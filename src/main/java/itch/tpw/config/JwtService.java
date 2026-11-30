package itch.tpw.config;

import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.security.Keys;

@Component
public class JwtService {
    private final SecretKey llave;
    private final DosPasosObligatorio dosPasos;

    public JwtService(@Value("${jwt.secret}") String secreto, DosPasosObligatorio dosPasos) {
        if (secreto == null || secreto.length() < 32) {
            throw new IllegalStateException("JWT_SECRET debe tener al menos 32 caracteres");
        }
        this.llave = Keys.hmacShaKeyFor(secreto.getBytes(StandardCharsets.UTF_8));
        this.dosPasos = dosPasos;
    }

    public UsuarioAutenticado validar(String token) {
        Claims claims = Jwts.parser().verifyWith(llave).build().parseSignedClaims(token).getPayload();
        String username = claims.getSubject();
        Number usuarioId = claims.get("usuarioId", Number.class);
        String rol = claims.get("rol", String.class);

        if (username == null || usuarioId == null || rol == null) {
            throw new MalformedJwtException("Al token le faltan claims (sub, usuarioId o rol)");
        }
        boolean conDosPasos = Boolean.TRUE.equals(claims.get("dosPasos", Boolean.class));
        return new UsuarioAutenticado(usuarioId.longValue(), username, rol, dosPasos.pendiente(rol, conDosPasos));
    }
}