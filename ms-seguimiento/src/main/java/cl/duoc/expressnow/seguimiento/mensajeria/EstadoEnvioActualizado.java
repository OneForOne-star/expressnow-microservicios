package cl.duoc.expressnow.seguimiento.mensajeria;

import cl.duoc.expressnow.seguimiento.model.EventoSeguimiento;
import cl.duoc.expressnow.seguimiento.model.Seguimiento;

/**
 * Evento de dominio que se publica en la cola cuando cambia el estado de un envío.
 * <p>
 * Es el "contrato" entre el productor (ms-seguimiento) y los consumidores
 * (función Lambda fn-notificaciones). Solo lleva datos del envío; nunca datos
 * sensibles del cliente.
 */
public record EstadoEnvioActualizado(
        String tipo,
        Long eventoId,
        Long seguimientoId,
        Long envioId,
        String codigoSeguimiento,
        String estado,
        String descripcion,
        String ubicacion,
        Double latitud,
        Double longitud,
        String fechaEvento) {

    public static final String TIPO = "EstadoEnvioActualizado";

    public static EstadoEnvioActualizado desde(Seguimiento s, EventoSeguimiento e) {
        return new EstadoEnvioActualizado(
                TIPO,
                e.getId(),
                s.getId(),
                s.getEnvioId(),
                s.getCodigoSeguimiento(),
                e.getEstado().name(),
                e.getDescripcion(),
                e.getUbicacion(),
                e.getLatitud(),
                e.getLongitud(),
                e.getFechaEvento() != null ? e.getFechaEvento().toString() : null);
    }
}
