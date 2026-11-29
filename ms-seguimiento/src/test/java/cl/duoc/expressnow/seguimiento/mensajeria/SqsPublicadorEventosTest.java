package cl.duoc.expressnow.seguimiento.mensajeria;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageResponse;
import software.amazon.awssdk.services.sqs.model.SqsException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Prueba unitaria del productor SQS (sin AWS: el cliente SQS es un mock).
 */
class SqsPublicadorEventosTest {

    private static final String COLA_FIFO =
            "https://sqs.us-east-1.amazonaws.com/123456789012/expressnow-estados.fifo";

    private final SqsClient sqs = mock(SqsClient.class);
    private final ObjectMapper mapper = new ObjectMapper();

    private EstadoEnvioActualizado evento() {
        return new EstadoEnvioActualizado(EstadoEnvioActualizado.TIPO, 5L, 3L, 10L, "EXN-ABCD2345",
                "EN_RUTA", "En camino", "Talca", -35.42, -71.65, "2026-11-28T10:00:00");
    }

    @Test
    void publicaEnColaFifoConGrupoPorEnvioYDeduplicacionPorEvento() {
        when(sqs.sendMessage(any(SendMessageRequest.class)))
                .thenReturn(SendMessageResponse.builder().messageId("msg-1").build());

        new SqsPublicadorEventos(sqs, mapper, COLA_FIFO).publicar(evento());

        ArgumentCaptor<SendMessageRequest> captor = ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(sqs).sendMessage(captor.capture());
        SendMessageRequest enviado = captor.getValue();
        assertThat(enviado.queueUrl()).isEqualTo(COLA_FIFO);
        assertThat(enviado.messageGroupId()).isEqualTo("envio-10");
        assertThat(enviado.messageDeduplicationId()).isEqualTo("evento-5");
        assertThat(enviado.messageBody())
                .contains("\"estado\":\"EN_RUTA\"")
                .contains("\"codigoSeguimiento\":\"EXN-ABCD2345\"")
                .contains("\"tipo\":\"EstadoEnvioActualizado\"");
        assertThat(enviado.messageAttributes().get("tipo").stringValue()).isEqualTo("EstadoEnvioActualizado");
    }

    @Test
    void colaEstandarNoUsaAtributosFifo() {
        when(sqs.sendMessage(any(SendMessageRequest.class)))
                .thenReturn(SendMessageResponse.builder().messageId("msg-2").build());

        new SqsPublicadorEventos(sqs, mapper, "https://sqs.us-east-1.amazonaws.com/1/cola").publicar(evento());

        ArgumentCaptor<SendMessageRequest> captor = ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(sqs).sendMessage(captor.capture());
        assertThat(captor.getValue().messageGroupId()).isNull();
    }

    @Test
    void siSqsFallaNoPropagaElError() {
        when(sqs.sendMessage(any(SendMessageRequest.class)))
                .thenThrow(SqsException.builder().message("servicio no disponible").build());

        assertThatCode(() -> new SqsPublicadorEventos(sqs, mapper, COLA_FIFO).publicar(evento()))
                .doesNotThrowAnyException();
    }

    @Test
    void exigeLaUrlDeLaCola() {
        assertThatThrownBy(() -> new SqsPublicadorEventos(sqs, mapper, " "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SQS_QUEUE_URL");
    }
}
