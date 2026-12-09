package co.tizaia.cripto;

import java.nio.charset.StandardCharsets;

/**
 * Fábrica tipada de datos autenticados adicionales (AAD). Ata cada cifrado a su dueño,
 * su registro y su tipo, de modo que un texto cifrado no sirve en otro lugar.
 */
public final class Aad {

    public static final String AUTOR_USUARIO = "user";
    public static final String AUTOR_MODELO = "model";

    private Aad() {
    }

    /** Título de un caso; el registro es el propio caso. */
    public static byte[] titulo(long usuarioId, long casoId) {
        return contenido(usuarioId, casoId, casoId, "titulo");
    }

    /** Mensaje de un caso; autor es {@code "user"} o {@code "model"}. */
    public static byte[] mensaje(long usuarioId, long casoId, long mensajeId, String autor) {
        if (!AUTOR_USUARIO.equals(autor) && !AUTOR_MODELO.equals(autor)) {
            throw new IllegalArgumentException("Autor inválido.");
        }
        return contenido(usuarioId, casoId, mensajeId, "mensaje." + autor);
    }

    /** Envoltura de la DEK con la contraseña. */
    public static byte[] dekPassword(long usuarioId) {
        return envoltura(usuarioId, "password");
    }

    /** Envoltura de la DEK con el código de recuperación. */
    public static byte[] dekCodigo(long usuarioId) {
        return envoltura(usuarioId, "codigo");
    }

    /** Envoltura de la DEK con la llave del servidor (respaldo para recuperar por correo). */
    public static byte[] dekRespaldo(long usuarioId) {
        return envoltura(usuarioId, "respaldo");
    }

    private static byte[] contenido(long usuarioId, long casoId, long registroId, String tipo) {
        exigirPositivo(usuarioId);
        exigirPositivo(casoId);
        exigirPositivo(registroId);
        return ("tiza|v1|usuario=" + usuarioId + "|caso=" + casoId + "|registro=" + registroId
                + "|tipo=" + tipo).getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] envoltura(long usuarioId, String clase) {
        exigirPositivo(usuarioId);
        return ("tiza|v1|dek|usuario=" + usuarioId + "|" + clase).getBytes(StandardCharsets.US_ASCII);
    }

    private static void exigirPositivo(long id) {
        if (id <= 0) {
            throw new IllegalArgumentException("Los identificadores deben ser mayores que cero.");
        }
    }
}
