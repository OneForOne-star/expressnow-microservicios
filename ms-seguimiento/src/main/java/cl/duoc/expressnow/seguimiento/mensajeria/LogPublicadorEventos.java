package cl.duoc.expressnow.seguimiento.mensajeria;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Implementación para desarrollo local y pruebas: no hay cola, el evento solo se registra.
 */
public class LogPublicadorEventos implements PublicadorEventos {

    private static final Logger log = LoggerFactory.getLogger(LogPublicadorEventos.class);

    @Override
    public void publicar(EstadoEnvioActualizado evento) {
        log.info("[mensajeria-local] {} envio={} codigo={} estado={} (SQS desactivado)",
                evento.tipo(), evento.envioId(), evento.codigoSeguimiento(), evento.estado());
    }
}
