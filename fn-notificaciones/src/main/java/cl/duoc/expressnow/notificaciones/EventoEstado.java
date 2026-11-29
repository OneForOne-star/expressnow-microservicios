package cl.duoc.expressnow.notificaciones;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Mensaje que publica ms-seguimiento en la cola (contrato EstadoEnvioActualizado).
 * Se ignoran campos desconocidos para que el productor pueda agregar datos sin romper al consumidor.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EventoEstado(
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

    /** Valida lo mínimo para poder procesar el mensaje. */
    public boolean esValido() {
        return envioId != null && estado != null && !estado.isBlank()
                && codigoSeguimiento != null && !codigoSeguimiento.isBlank();
    }
}
