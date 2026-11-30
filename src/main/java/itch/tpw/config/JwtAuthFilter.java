package itch.tpw.config;

import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import itch.tpw.client.AuthClient;

public class JwtAuthFilter extends OncePerRequestFilter {
    public static final String ATRIBUTO_ERROR = "errorAutenticacion";
    private final JwtService jwtService;
    private final AuthClient authClient;

    public JwtAuthFilter(JwtService jwtService, AuthClient authClient) {
        this.jwtService = jwtService;
        this.authClient = authClient;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");

        if (header != null && header.startsWith("Bearer ")) {
            try {
                UsuarioAutenticado usuario = jwtService.validar(header.substring(7).trim());
                String motivo = authClient == null ? null : authClient.revisarSesion(header);

                if (motivo != null) {
                    request.setAttribute(ATRIBUTO_ERROR, motivo);
                } else {
                    String autoridad = usuario.faltaDosPasos()
                            ? "ROLE_" + usuario.rol() + "_SIN_DOS_PASOS" : "ROLE_" + usuario.rol();

                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(usuario, null, List.of(new SimpleGrantedAuthority(autoridad))));
                }
            } catch (ExpiredJwtException e) {
                request.setAttribute(ATRIBUTO_ERROR, "El token expiro, inicia sesion de nuevo");
            } catch (JwtException | IllegalArgumentException e) {
                request.setAttribute(ATRIBUTO_ERROR, "El token es invalido");
            }
        }
        chain.doFilter(request, response);
    }
}