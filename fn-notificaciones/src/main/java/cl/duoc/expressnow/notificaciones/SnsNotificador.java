package cl.duoc.expressnow.notificaciones;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.MessageAttributeValue;
import software.amazon.awssdk.services.sns.model.PublishRequest;

import java.util.Map;

/**
 * Publica la notificación en el tópico Amazon SNS. Los suscriptores (email del cliente,
 * SMS, otros sistemas) la reciben sin que la función los conozca: Publish/Subscribe.
 */
public class SnsNotificador implements Notificador {

    private final SnsClient sns;
    private final String topicArn;

    public SnsNotificador(String topicArn) {
        // Región y credenciales las entrega el entorno de Lambda (rol LabRole)
        this.sns = SnsClient.builder().httpClient(UrlConnectionHttpClient.create()).build();
        this.topicArn = topicArn;
    }

    @Override
    public String notificar(String asunto, String mensaje, String codigoSeguimiento) {
        return sns.publish(PublishRequest.builder()
                .topicArn(topicArn)
                .subject(asunto)
                .message(mensaje)
                .messageAttributes(Map.of("codigoSeguimiento", MessageAttributeValue.builder()
                        .dataType("String").stringValue(codigoSeguimiento).build()))
                .build()).messageId();
    }
}
