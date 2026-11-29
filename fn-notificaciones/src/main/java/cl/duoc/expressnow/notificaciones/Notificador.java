package cl.duoc.expressnow.notificaciones;

/**
 * Canal de notificación al cliente (en AWS: tópico Amazon SNS → email/SMS).
 */
public interface Notificador {

    /** @return id del mensaje publicado */
    String notificar(String asunto, String mensaje, String codigoSeguimiento);
}
