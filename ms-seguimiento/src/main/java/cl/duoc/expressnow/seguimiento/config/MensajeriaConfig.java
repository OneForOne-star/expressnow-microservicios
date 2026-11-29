package cl.duoc.expressnow.seguimiento.config;

import cl.duoc.expressnow.seguimiento.mensajeria.LogPublicadorEventos;
import cl.duoc.expressnow.seguimiento.mensajeria.PublicadorEventos;
import cl.duoc.expressnow.seguimiento.mensajeria.SqsPublicadorEventos;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Elige el publicador de eventos según mensajeria.sqs.enabled (variable SQS_ENABLED).
 */
@Configuration
public class MensajeriaConfig {

    private static final String PROPIEDAD = "mensajeria.sqs.enabled";

    /**
     * Cliente SQS. Las credenciales se obtienen con la cadena por defecto del SDK:
     * en EC2 provienen del rol de la instancia (LabInstanceProfile / LabRole).
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = PROPIEDAD, havingValue = "true")
    public SqsClient sqsClient(@Value("${mensajeria.sqs.region:us-east-1}") String region) {
        return SqsClient.builder()
                .region(Region.of(region))
                .httpClient(UrlConnectionHttpClient.create())
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = PROPIEDAD, havingValue = "true")
    public PublicadorEventos sqsPublicadorEventos(SqsClient sqsClient, ObjectMapper objectMapper,
                                                  @Value("${mensajeria.sqs.queue-url:}") String queueUrl) {
        return new SqsPublicadorEventos(sqsClient, objectMapper, queueUrl);
    }

    @Bean
    @ConditionalOnProperty(name = PROPIEDAD, havingValue = "false", matchIfMissing = true)
    public PublicadorEventos logPublicadorEventos() {
        return new LogPublicadorEventos();
    }
}
