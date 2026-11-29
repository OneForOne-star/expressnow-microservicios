package cl.duoc.expressnow.seguimiento.mensajeria;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageResponse;

import java.util.Map;

/**
 * Productor de mensajes: publica {@link EstadoEnvioActualizado} en Amazon SQS.
 * <p>
 * Con una cola FIFO (.fifo):
 * <ul>
 *   <li><b>MessageGroupId = envío</b>: los eventos de un mismo envío se procesan en orden
 *       (RETIRADO → EN_RUTA → ENTREGADO), pero envíos distintos se procesan en paralelo.</li>
 *   <li><b>MessageDeduplicationId = evento</b>: si se reintenta el envío del mismo evento,
 *       SQS lo descarta durante 5 minutos (no hay notificaciones duplicadas).</li>
 * </ul>
 * Si SQS no responde, el error se registra y la petición HTTP del transportista no falla
 * (el evento ya quedó guardado en la base de datos). Una mejora futura sería el patrón
 * Transactional Outbox para reintentar la publicación.
 */
public class SqsPublicadorEventos implements PublicadorEventos {

    private static final Logger log = LoggerFactory.getLogger(SqsPublicadorEventos.class);

    private final SqsClient sqs;
    private final ObjectMapper mapper;
    private final String queueUrl;
    private final boolean fifo;

    public SqsPublicadorEventos(SqsClient sqs, ObjectMapper mapper, String queueUrl) {
        if (queueUrl == null || queueUrl.isBlank()) {
            throw new IllegalStateException(
                    "mensajeria.sqs.enabled=true pero falta la URL de la cola (variable SQS_QUEUE_URL)");
        }
        this.sqs = sqs;
        this.mapper = mapper;
        this.queueUrl = queueUrl;
        this.fifo = queueUrl.endsWith(".fifo");
    }

    @Override
    public void publicar(EstadoEnvioActualizado evento) {
        try {
            SendMessageRequest.Builder request = SendMessageRequest.builder()
                    .queueUrl(queueUrl)
                    .messageBody(mapper.writeValueAsString(evento))
                    .messageAttributes(Map.of("tipo", MessageAttributeValue.builder()
                            .dataType("String").stringValue(evento.tipo()).build()));
            if (fifo) {
                request.messageGroupId("envio-" + evento.envioId())
                       .messageDeduplicationId("evento-" + evento.eventoId());
            }
            SendMessageResponse response = sqs.sendMessage(request.build());
            log.info("Evento publicado en SQS: tipo={} envio={} estado={} messageId={}",
                    evento.tipo(), evento.envioId(), evento.estado(), response.messageId());
        } catch (JsonProcessingException | SdkException e) {
            log.error("No se pudo publicar en SQS el evento {} del envío {}: {}",
                    evento.eventoId(), evento.envioId(), e.getMessage(), e);
        }
    }
}
