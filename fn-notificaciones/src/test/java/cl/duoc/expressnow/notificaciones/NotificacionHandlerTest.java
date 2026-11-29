package cl.duoc.expressnow.notificaciones;

import com.amazonaws.services.lambda.runtime.events.SQSBatchResponse;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pruebas unitarias de la función, sin AWS: ms-envios y SNS se reemplazan por dobles.
 */
class NotificacionHandlerTest {

    /** Doble de ms-envios que registra las llamadas y responde lo configurado. */
    static class EnviosFalso implements EnviosClient {
        final List<String> llamadas = new ArrayList<>();
        Resultado respuesta = Resultado.ACTUALIZADO;

        @Override
        public Resultado actualizarEstado(long envioId, String estado, String comentario) {
            llamadas.add(envioId + ":" + estado);
            return respuesta;
        }
    }

    /** Doble de SNS. */
    static class NotificadorFalso implements Notificador {
        final List<String> asuntos = new ArrayList<>();
        boolean falla = false;

        @Override
        public String notificar(String asunto, String mensaje, String codigoSeguimiento) {
            if (falla) {
                throw new IllegalStateException("SNS no disponible");
            }
            asuntos.add(asunto);
            return "sns-" + asuntos.size();
        }
    }

    private final EnviosFalso envios = new EnviosFalso();
    private final NotificadorFalso notificador = new NotificadorFalso();
    private final NotificacionHandler handler = new NotificacionHandler(envios, notificador);

    private static SQSEvent.SQSMessage mensaje(String id, long envioId, String estado) {
        String body = """
                {"tipo":"EstadoEnvioActualizado","eventoId":%d,"seguimientoId":1,"envioId":%d,
                 "codigoSeguimiento":"EXN-ABCD2345","estado":"%s","descripcion":"Prueba",
                 "ubicacion":"Santiago","fechaEvento":"2026-11-28T10:00:00","campoNuevo":"se ignora"}
                """.formatted(Math.abs(id.hashCode()), envioId, estado);
        return crudo(id, envioId, body);
    }

    private static SQSEvent.SQSMessage crudo(String id, long envioId, String body) {
        SQSEvent.SQSMessage m = new SQSEvent.SQSMessage();
        m.setMessageId(id);
        m.setBody(body);
        m.setAttributes(Map.of("MessageGroupId", "envio-" + envioId));
        return m;
    }

    private static SQSEvent evento(SQSEvent.SQSMessage... mensajes) {
        SQSEvent e = new SQSEvent();
        e.setRecords(List.of(mensajes));
        return e;
    }

    private static List<String> ids(SQSBatchResponse r) {
        return r.getBatchItemFailures().stream().map(SQSBatchResponse.BatchItemFailure::getItemIdentifier).toList();
    }

    @Test
    void enRutaSincronizaEnviosYNotifica() {
        SQSBatchResponse r = handler.handleRequest(evento(mensaje("m1", 10, "EN_RUTA")), null);

        assertTrue(r.getBatchItemFailures().isEmpty());
        assertEquals(List.of("10:EN_RUTA"), envios.llamadas);
        assertEquals(1, notificador.asuntos.size());
        assertTrue(notificador.asuntos.get(0).contains("EXN-ABCD2345"));
        assertTrue(notificador.asuntos.get(0).contains("va en camino"));
    }

    @Test
    void enBodegaSoloNotificaSinTocarEnvios() {
        SQSBatchResponse r = handler.handleRequest(evento(mensaje("m1", 10, "EN_BODEGA")), null);

        assertTrue(r.getBatchItemFailures().isEmpty());
        assertTrue(envios.llamadas.isEmpty());
        assertEquals(1, notificador.asuntos.size());
    }

    @Test
    void conflictoEnEnviosNoSeReintentaPeroSiNotifica() {
        envios.respuesta = EnviosClient.Resultado.SIN_CAMBIO;

        SQSBatchResponse r = handler.handleRequest(evento(mensaje("m1", 10, "ENTREGADO")), null);

        assertTrue(r.getBatchItemFailures().isEmpty());
        assertEquals(1, notificador.asuntos.size());
    }

    @Test
    void errorTemporalDevuelveElMensajeYLosSiguientesDelMismoEnvio() {
        envios.respuesta = EnviosClient.Resultado.ERROR_TEMPORAL;

        SQSBatchResponse r = handler.handleRequest(evento(
                mensaje("a1", 10, "RETIRADO"),
                mensaje("a2", 10, "EN_BODEGA"),   // mismo envío: no se procesa para respetar el orden
                mensaje("b1", 20, "EN_BODEGA")),  // otro envío: se procesa normalmente
                null);

        assertEquals(List.of("a1", "a2"), ids(r));
        assertEquals(List.of("10:RETIRADO"), envios.llamadas);
        assertEquals(1, notificador.asuntos.size()); // solo el del envío 20
    }

    @Test
    void comentarioLargoSeRecortaA200Caracteres() {
        StringBuilder larga = new StringBuilder();
        for (int i = 0; i < 25; i++) {
            larga.append("0123456789");
        }
        String body = "{\"envioId\":10,\"codigoSeguimiento\":\"EXN-ABCD2345\",\"estado\":\"EN_RUTA\","
                + "\"descripcion\":\"" + larga + "\"}";
        EnviosClient registrador = new EnviosClient() {
            @Override
            public Resultado actualizarEstado(long envioId, String estado, String comentario) {
                envios.llamadas.add(String.valueOf(comentario.length()));
                return Resultado.ACTUALIZADO;
            }
        };
        SQSBatchResponse r = new NotificacionHandler(registrador, notificador)
                .handleRequest(evento(crudo("m1", 10, body)), null);

        assertTrue(r.getBatchItemFailures().isEmpty());
        assertEquals(List.of("200"), envios.llamadas);
    }

    @Test
    void jsonInvalidoSeMarcaComoFallido() {
        SQSBatchResponse r = handler.handleRequest(evento(crudo("x1", 10, "{esto no es json")), null);

        assertEquals(List.of("x1"), ids(r));
        assertTrue(notificador.asuntos.isEmpty());
    }

    @Test
    void mensajeSinDatosObligatoriosSeMarcaComoFallido() {
        SQSBatchResponse r = handler.handleRequest(evento(crudo("x2", 10, "{\"estado\":\"EN_RUTA\"}")), null);

        assertEquals(List.of("x2"), ids(r));
    }

    @Test
    void fallaDeSnsDevuelveElMensaje() {
        notificador.falla = true;

        SQSBatchResponse r = handler.handleRequest(evento(mensaje("m1", 10, "EN_RUTA")), null);

        assertEquals(List.of("m1"), ids(r));
    }

    @Test
    void clasificacionDeRespuestasHttp() {
        assertEquals(EnviosClient.Resultado.ACTUALIZADO, HttpEnviosClient.clasificar(200));
        assertEquals(EnviosClient.Resultado.SIN_CAMBIO, HttpEnviosClient.clasificar(409));
        assertEquals(EnviosClient.Resultado.SIN_CAMBIO, HttpEnviosClient.clasificar(404));
        assertEquals(EnviosClient.Resultado.SIN_CAMBIO, HttpEnviosClient.clasificar(400));
        assertEquals(EnviosClient.Resultado.ERROR_TEMPORAL, HttpEnviosClient.clasificar(503));
        assertEquals(EnviosClient.Resultado.ERROR_TEMPORAL, HttpEnviosClient.clasificar(429));
        assertEquals(EnviosClient.Resultado.ERROR_TEMPORAL, HttpEnviosClient.clasificar(403));
    }

    @Test
    void textoDelCorreo() {
        String texto = NotificacionHandler.mensaje(new EventoEstado("EstadoEnvioActualizado", 1L, 1L, 10L,
                "EXN-ABCD2345", "ENTREGADO", "Recibido por Juan", "Concepción", null, null,
                "2026-11-28T10:00:00"));
        assertTrue(texto.contains("EXN-ABCD2345 fue entregado"));
        assertTrue(texto.contains("Concepción"));
        assertTrue(texto.contains("2026-11-28 10:00:00"));
    }
}
