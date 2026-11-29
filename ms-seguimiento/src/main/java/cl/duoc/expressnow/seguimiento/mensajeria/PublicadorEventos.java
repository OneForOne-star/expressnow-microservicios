package cl.duoc.expressnow.seguimiento.mensajeria;

/**
 * Puerto de salida para publicar eventos de seguimiento.
 * <p>
 * El servicio de negocio no conoce SQS: depende solo de esta interfaz.
 * Hay dos implementaciones, elegidas por configuración (mensajeria.sqs.enabled):
 * <ul>
 *   <li>{@link SqsPublicadorEventos}: publica en Amazon SQS (AWS).</li>
 *   <li>{@link LogPublicadorEventos}: solo registra en el log (local y pruebas).</li>
 * </ul>
 */
public interface PublicadorEventos {

    void publicar(EstadoEnvioActualizado evento);
}
