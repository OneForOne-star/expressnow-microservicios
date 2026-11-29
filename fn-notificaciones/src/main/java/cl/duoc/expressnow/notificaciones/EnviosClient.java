package cl.duoc.expressnow.notificaciones;

/**
 * Llamada al microservicio ms-envios (a través de Amazon API Gateway).
 */
public interface EnviosClient {

    enum Resultado {
        /** ms-envios aceptó el cambio (2xx). */
        ACTUALIZADO,
        /** El cambio no aplica (404 o 409: ya está en ese estado o la transición no es válida). No se reintenta. */
        SIN_CAMBIO,
        /** Falla temporal (5xx, 429, timeout, red): el mensaje se reintenta y, tras 3 intentos, va a la DLQ. */
        ERROR_TEMPORAL
    }

    Resultado actualizarEstado(long envioId, String estado, String comentario);
}
