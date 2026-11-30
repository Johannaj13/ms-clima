package itch.tpw.config;

public record UsuarioAutenticado(Long usuarioId, String username, String rol, boolean faltaDosPasos) {
    public boolean esAdministrador() {
        return "ADMINISTRADOR".equals(rol);
    }

    public boolean esDuenoAdmin(Long idDelDueno) {
        return esAdministrador() || (idDelDueno != null && idDelDueno.equals(usuarioId));
    }
}