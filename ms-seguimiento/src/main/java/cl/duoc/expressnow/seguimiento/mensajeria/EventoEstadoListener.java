package cl.duoc.expressnow.seguimiento.mensajeria;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Publica el evento en la cola solo DESPUÉS de que la transacción se confirma (commit).
 * Así nunca se anuncia un cambio de estado que finalmente se revirtió en la base de datos.
 */
@Component
public class EventoEstadoListener {

    private final PublicadorEventos publicador;

    public EventoEstadoListener(PublicadorEventos publicador) {
        this.publicador = publicador;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void alConfirmarTransaccion(EstadoEnvioActualizado evento) {
        publicador.publicar(evento);
    }
}
