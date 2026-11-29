package cl.duoc.expressnow.notificaciones;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.SQSBatchResponse;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Función Lambda fn-notificaciones (consumidor de la cola expressnow-estados.fifo).
 * <p>
 * Por cada mensaje EstadoEnvioActualizado:
 * <ol>
 *   <li>Sincroniza el estado del envío en ms-envios (PATCH /api/v1/envios/{id}/estado vía API Gateway).</li>
 *   <li>Notifica al cliente publicando en Amazon SNS.</li>
 * </ol>
 * Usa <b>ReportBatchItemFailures</b>: solo los mensajes que fallan vuelven a la cola. Como la cola
 * es FIFO, si un mensaje de un envío falla, los siguientes del MISMO envío también se devuelven
 * para no procesarlos fuera de orden. Tras 3 intentos, SQS mueve el mensaje a la DLQ.
 * <p>
 * Handler: {@code cl.duoc.expressnow.notificaciones.NotificacionHandler::handleRequest}
 */
public class NotificacionHandler implements RequestHandler<SQSEvent, SQSBatchResponse> {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final EnviosClient envios;
    private final Notificador notificador;

    /** Constructor que usa AWS Lambda: lee la configuración de las variables de entorno. */
    public NotificacionHandler() {
        this(new HttpEnviosClient(requerida("ENVIOS_API_URL"), requerida("API_KEY")),
             new SnsNotificador(requerida("SNS_TOPIC_ARN")));
    }

    /** Constructor para pruebas (inyección de dobles). */
    NotificacionHandler(EnviosClient envios, Notificador notificador) {
        this.envios = envios;
        this.notificador = notificador;
    }

    @Override
    public SQSBatchResponse handleRequest(SQSEvent event, Context context) {
        List<SQSBatchResponse.BatchItemFailure> fallidos = new ArrayList<>();
        Set<String> gruposConFalla = new HashSet<>();
        List<SQSEvent.SQSMessage> mensajes = event.getRecords() == null ? List.of() : event.getRecords();

        for (SQSEvent.SQSMessage msg : mensajes) {
            String grupo = grupo(msg);
            if (grupo != null && gruposConFalla.contains(grupo)) {
                // Orden FIFO: un mensaje anterior del mismo envío falló, este se reintenta después
                fallidos.add(new SQSBatchResponse.BatchItemFailure(msg.getMessageId()));
                continue;
            }
            boolean ok = procesar(msg);
            if (!ok) {
                fallidos.add(new SQSBatchResponse.BatchItemFailure(msg.getMessageId()));
                if (grupo != null) {
                    gruposConFalla.add(grupo);
                }
            }
        }
        log("INFO", "Lote procesado", Map.of(
                "mensajes", mensajes.size(), "fallidos", fallidos.size()));
        return new SQSBatchResponse(fallidos);
    }

    /** @return true si el mensaje quedó procesado (se borra de la cola). */
    boolean procesar(SQSEvent.SQSMessage msg) {
        EventoEstado evento;
        try {
            evento = MAPPER.readValue(msg.getBody(), EventoEstado.class);
        } catch (Exception e) {
            log("ERROR", "Mensaje con JSON inválido (irá a la DLQ tras los reintentos)",
                    Map.of("messageId", msg.getMessageId()));
            return false;
        }
        if (!evento.esValido()) {
            log("ERROR", "Mensaje sin envioId, estado o código (irá a la DLQ)",
                    Map.of("messageId", msg.getMessageId()));
            return false;
        }

        // 1) Sincronizar el estado en ms-envios
        Optional<String> estadoEnvio = MapeoEstados.estadoEnvio(evento.estado());
        if (estadoEnvio.isPresent()) {
            // ms-envios acepta comentarios de hasta 200 caracteres (@Size(max = 200))
            EnviosClient.Resultado r = envios.actualizarEstado(evento.envioId(), estadoEnvio.get(),
                    recortar("Sincronizado desde seguimiento: " + evento.descripcion(), 200));
            log(r == EnviosClient.Resultado.ERROR_TEMPORAL ? "WARN" : "INFO", "Sincronización con ms-envios",
                    Map.of("envioId", evento.envioId(), "estado", estadoEnvio.get(), "resultado", r.name()));
            if (r == EnviosClient.Resultado.ERROR_TEMPORAL) {
                return false; // se reintenta
            }
        }

        // 2) Notificar al cliente
        try {
            String asunto = "ExpressNow · Tu envío " + evento.codigoSeguimiento() + " "
                    + MapeoEstados.texto(evento.estado());
            String messageId = notificador.notificar(recortar(asunto, 100), mensaje(evento),
                    evento.codigoSeguimiento());
            log("INFO", "Notificación publicada en SNS", Map.of(
                    "envioId", evento.envioId(), "estado", evento.estado(), "snsMessageId", messageId));
            return true;
        } catch (Exception e) {
            log("ERROR", "No se pudo publicar en SNS: " + e.getMessage(),
                    Map.of("envioId", evento.envioId()));
            return false;
        }
    }

    static String mensaje(EventoEstado e) {
        StringBuilder sb = new StringBuilder()
                .append("Hola,\n\n")
                .append("Tu envío ").append(e.codigoSeguimiento()).append(' ')
                .append(MapeoEstados.texto(e.estado())).append(".\n\n")
                .append("Detalle: ").append(e.descripcion() == null ? "-" : e.descripcion()).append('\n');
        if (e.ubicacion() != null) {
            sb.append("Ubicación: ").append(e.ubicacion()).append('\n');
        }
        if (e.fechaEvento() != null) {
            sb.append("Fecha: ").append(e.fechaEvento().replace('T', ' ')).append('\n');
        }
        return sb.append("\nGracias por preferir ExpressNow.").toString();
    }

    private static String grupo(SQSEvent.SQSMessage msg) {
        return msg.getAttributes() == null ? null : msg.getAttributes().get("MessageGroupId");
    }

    private static String recortar(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String requerida(String nombre) {
        String valor = System.getenv(nombre);
        if (valor == null || valor.isBlank()) {
            throw new IllegalStateException("Falta la variable de entorno " + nombre);
        }
        return valor;
    }

    /** Log estructurado en JSON (una línea): fácil de filtrar en CloudWatch Logs Insights. */
    private static void log(String nivel, String mensaje, Map<String, Object> datos) {
        Map<String, Object> linea = new LinkedHashMap<>();
        linea.put("nivel", nivel);
        linea.put("funcion", "fn-notificaciones");
        linea.put("mensaje", mensaje);
        linea.putAll(datos);
        try {
            System.out.println(MAPPER.writeValueAsString(linea));
        } catch (Exception e) {
            System.out.println(nivel + " " + mensaje + " " + datos);
        }
    }
}
