package cl.duoc.expressnow.notificaciones;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Cliente HTTP (java.net.http) hacia ms-envios a través del API Gateway.
 * Envía la API key en el header x-api-key: el backend nunca se expone sin ella.
 */
public class HttpEnviosClient implements EnviosClient {

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final String baseUrl;
    private final String apiKey;

    public HttpEnviosClient(String baseUrl, String apiKey) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
    }

    @Override
    public Resultado actualizarEstado(long envioId, String estado, String comentario) {
        try {
            String body = mapper.writeValueAsString(Map.of("estado", estado, "comentario", comentario));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/api/v1/envios/" + envioId + "/estado"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("x-api-key", apiKey)
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(body))
                    .build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            return clasificar(status);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Resultado.ERROR_TEMPORAL;
        } catch (Exception e) {
            return Resultado.ERROR_TEMPORAL;
        }
    }

    static Resultado clasificar(int status) {
        if (status >= 200 && status < 300) {
            return Resultado.ACTUALIZADO;
        }
        // Errores permanentes: reintentar no cambia el resultado
        if (status == 400 || status == 404 || status == 409 || status == 422) {
            return Resultado.SIN_CAMBIO;
        }
        return Resultado.ERROR_TEMPORAL;
    }
}
