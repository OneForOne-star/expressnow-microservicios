package cl.duoc.expressnow.notificaciones;

import java.util.Map;
import java.util.Optional;

/**
 * Traduce los estados de seguimiento (ms-seguimiento) a:
 * <ul>
 *   <li>el estado operativo equivalente en ms-envios (si existe), y</li>
 *   <li>un texto amigable para la notificación al cliente.</li>
 * </ul>
 * EN_BODEGA e INTENTO_FALLIDO solo se notifican: no cambian el estado del envío.
 * CANCELADO tampoco se sincroniza: la cancelación tiene su propio flujo en ms-envios.
 */
public final class MapeoEstados {

    private static final Map<String, String> A_ENVIOS = Map.of(
            "RETIRADO", "RETIRADO",
            "EN_RUTA", "EN_RUTA",
            "ENTREGADO", "ENTREGADO");

    private static final Map<String, String> TEXTO = Map.of(
            "REGISTRADO", "fue registrado",
            "RETIRADO", "fue retirado por el transportista",
            "EN_BODEGA", "está en nuestra bodega",
            "EN_RUTA", "va en camino a su destino",
            "INTENTO_FALLIDO", "tuvo un intento de entrega fallido",
            "ENTREGADO", "fue entregado",
            "CANCELADO", "fue cancelado");

    private MapeoEstados() {
    }

    public static Optional<String> estadoEnvio(String estadoSeguimiento) {
        return Optional.ofNullable(A_ENVIOS.get(estadoSeguimiento));
    }

    public static String texto(String estadoSeguimiento) {
        return TEXTO.getOrDefault(estadoSeguimiento, "cambió de estado a " + estadoSeguimiento);
    }
}
