package itch.tpw.config;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DosPasosObligatorio {
    public static final String MENSAJE = "Activa la verificacion en dos pasos en Mi perfil para usar esta seccion";
    private final Set<String> roles;

    public DosPasosObligatorio(@Value("${dos-pasos.obligatorio:ADMINISTRADOR,ORGANIZADOR}") String roles) {
        this.roles = Arrays.stream(roles.split(","))
                .map(String::trim)
                .filter(r -> !r.isEmpty())
                .map(String::toUpperCase)
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean pendiente(String rol, boolean dosPasos) {
        return rol != null && roles.contains(rol) && !dosPasos;
    }
}