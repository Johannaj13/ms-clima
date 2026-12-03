package itch.tpw.config;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import itch.tpw.client.AuthClient;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(
            HttpSecurity http,
            JwtService jwtService,
            AuthClient authClient,
            @Value("${auth.validar-sesion:true}") boolean validarSesion) throws Exception {

        http
            .cors(Customizer.withDefaults())
            .csrf(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, ex) -> {
                    Object motivo = req.getAttribute(JwtAuthFilter.ATRIBUTO_ERROR);
                    error(req, res, 401, "NO_AUTENTICADO",
                            motivo != null ? motivo.toString() : "Falta el token de autenticacion");
                })
                .accessDeniedHandler((req, res, ex) -> {
                    var quien = SecurityContextHolder.getContext().getAuthentication();
                    if (quien != null && quien.getPrincipal() instanceof UsuarioAutenticado u && u.faltaDosPasos()) {
                        error(req, res, 403, "DOS_PASOS_REQUERIDO", DosPasosObligatorio.MENSAJE);
                    } else {
                        error(req, res, 403, "SIN_PERMISO", "Tu rol no tiene acceso a esta accion");
                    }
                }))
            .authorizeHttpRequests(auth -> auth
                // Publico: salud y Swagger
                .requestMatchers("/actuator/health", "/actuator/health/**", "/error").permitAll()
                .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll()

                // TEMPORAL para pruebas locales sin token (descomentar reglas al volver a proteger):
                // .requestMatchers(HttpMethod.POST, "/api/v1/clima/consultar")
                //     .hasAnyRole("ORGANIZADOR", "ADMINISTRADOR")
                // .requestMatchers(HttpMethod.PUT, "/api/v1/clima/evento/*/umbrales")
                //     .hasAnyRole("ORGANIZADOR", "ADMINISTRADOR")
                // .requestMatchers(HttpMethod.GET, "/api/v1/clima/actual").authenticated()
                // .requestMatchers(HttpMethod.GET, "/api/v1/clima/evento/**", "/api/v1/clima/evento/*/umbrales")
                //     .authenticated()

                .anyRequest().permitAll())
                // .anyRequest().authenticated())
            .addFilterBefore(new JwtAuthFilter(jwtService, validarSesion ? authClient : null),
                    UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private static void error(HttpServletRequest req, HttpServletResponse res, int status, String error, String mensaje)
            throws IOException {
        res.setStatus(status);
        res.setContentType("application/json; charset=UTF-8");
        res.getWriter().write("{\"timestamp\":\"" + LocalDateTime.now(ZoneId.of("America/Mexico_City")).withNano(0)
                + "\",\"status\":" + status + ",\"error\":\"" + error + "\",\"message\":\"" + mensaje.replace("\"", "'")
                + "\",\"path\":\"" + req.getRequestURI() + "\",\"detalles\":[]}");
    }
}
