package cl.duoc.expressnow.notificaciones;

/**
 * Llamada al microservicio ms-envios (a través de Amazon API Gateway).
 */
public interface EnviosClient {

    enum Resultado {
        /** ms-envios aceptó el cambio (2xx). */
        ACTUALIZADO,
        /** El cambio no aplica (400, 404, 409, 422: datos inválidos, ya está en ese estado o transición no válida). No se reintenta. */
        SIN_CAMBIO,
        /** Falla temporal (5xx, 429, timeout, red): el mensaje se reintenta y, tras 3 intentos, va a la DLQ. */
        ERROR_TEMPORAL
    }

    Resultado actualizarEstado(long envioId, String estado, String comentario);
}
