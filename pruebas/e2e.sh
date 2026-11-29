#!/usr/bin/env bash
# =====================================================================
# ExpressNow · Prueba de extremo a extremo (EP3 · IE15)
#
# Recorre el flujo completo a través del API Gateway:
#   cliente → API Gateway → nginx (Swarm) → microservicios → RDS
#   ms-seguimiento → SQS FIFO → Lambda fn-notificaciones → API Gateway → ms-envios
#                                                         └→ SNS (correo)
#
# Uso:  API_URL=https://xxx.execute-api.us-east-1.amazonaws.com/prod \
#       API_KEY=******** [BACKEND_HOST=<ip manager>] ./pruebas/e2e.sh
# Requiere: curl y jq
# =====================================================================
set -euo pipefail
: "${API_URL:?Indica API_URL}"; : "${API_KEY:?Indica API_KEY}"
API_URL="${API_URL%/}"
ESPERA_LAMBDA="${ESPERA_LAMBDA:-120}"

ok()    { echo "  ✅ $*"; }
falla() { echo "  ❌ $*"; exit 1; }
titulo(){ echo; echo "▶ $*"; }

# llamar METODO RUTA [JSON] → deja el cuerpo en $CUERPO y el código en $CODIGO
llamar() {
  local metodo=$1 ruta=$2 datos=${3:-} salida
  salida=$(mktemp)
  if [[ -n "$datos" ]]; then
    CODIGO=$(curl -sS -o "$salida" -w '%{http_code}' -X "$metodo" "$API_URL$ruta" \
      -H "x-api-key: $API_KEY" -H 'Content-Type: application/json' -d "$datos")
  else
    CODIGO=$(curl -sS -o "$salida" -w '%{http_code}' -X "$metodo" "$API_URL$ruta" -H "x-api-key: $API_KEY")
  fi
  CUERPO=$(cat "$salida"); rm -f "$salida"
}
esperar_codigo() { [[ "$CODIGO" == "$1" ]] || falla "$2 → HTTP $CODIGO (se esperaba $1): $CUERPO"; ok "$2 → HTTP $CODIGO"; }

aleatorio() { echo $(( (RANDOM * 32768 + RANDOM) % 90000000 + 10000000 )); }
INICIO=$SECONDS
echo "ExpressNow · prueba E2E contra $API_URL"

titulo "0. Seguridad del API Gateway"
CODIGO=$(curl -s -o /dev/null -w '%{http_code}' "$API_URL/api/v1/usuarios")
[[ "$CODIGO" == "403" ]] && ok "Sin x-api-key → 403 (la petición no llega al backend)" || falla "Sin API key respondió $CODIGO"
if [[ -n "${BACKEND_HOST:-}" ]]; then
  CODIGO=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "http://$BACKEND_HOST/api/v1/usuarios" || true)
  [[ "$CODIGO" == "403" ]] && ok "Acceso directo al clúster sin pasar por el gateway → 403" || falla "Acceso directo respondió $CODIGO"
fi

titulo "1. Salud de los microservicios (a través del gateway)"
for s in ms-usuarios ms-transportistas ms-envios ms-seguimiento; do
  llamar GET "/salud/$s"
  [[ "$CODIGO" == "200" && "$(jq -r .status <<<"$CUERPO")" == "UP" ]] || falla "$s no está UP: $CUERPO"
  ok "$s UP (BD: $(jq -r '.components.db.status // "?"' <<<"$CUERPO"))"
done

titulo "2. ms-usuarios: registrar cliente"
llamar POST /api/v1/usuarios "{\"rut\":\"$(aleatorio)-5\",\"nombre\":\"Camila\",\"apellido\":\"Fuentes\",\"email\":\"e2e.$(aleatorio)@expressnow.cl\",\"password\":\"Clave2026!\",\"telefono\":\"+56912345678\",\"tipo\":\"CLIENTE\"}"
esperar_codigo 201 "POST /usuarios"
CLIENTE_ID=$(jq -r .id <<<"$CUERPO")

titulo "3. ms-transportistas: registrar transportista disponible"
llamar POST /api/v1/transportistas "{\"rut\":\"$(aleatorio)-3\",\"nombre\":\"Pedro Soto\",\"telefono\":\"+56922223333\",\"comunaBase\":\"Providencia\"}"
esperar_codigo 201 "POST /transportistas"

titulo "4. ms-envios: solicitar retiro (ms-envios → ms-transportistas, Circuit Breaker)"
MANANA=$(TZ=America/Santiago date -d tomorrow +%F 2>/dev/null || TZ=America/Santiago date -v+1d +%F)
llamar POST /api/v1/envios "{\"clienteId\":$CLIENTE_ID,\"direccionOrigen\":\"Av. Providencia 1234\",\"comunaOrigen\":\"Providencia\",\"direccionDestino\":\"Los Carrera 456\",\"comunaDestino\":\"Concepción\",\"nombreDestinatario\":\"Juan Pérez\",\"telefonoDestinatario\":\"+56933334444\",\"fechaRetiro\":\"$MANANA\",\"paquetes\":[{\"descripcion\":\"Libros\",\"pesoKg\":2.4,\"largoCm\":30,\"anchoCm\":20,\"altoCm\":15,\"fragil\":false}]}"
esperar_codigo 201 "POST /envios"
ENVIO_ID=$(jq -r .id <<<"$CUERPO"); CODIGO_SEG=$(jq -r .codigoSeguimiento <<<"$CUERPO"); ESTADO=$(jq -r .estado <<<"$CUERPO")
if [[ "$ESTADO" == "PENDIENTE_ASIGNACION" ]]; then
  llamar POST "/api/v1/envios/$ENVIO_ID/asignacion"; ESTADO=$(jq -r .estado <<<"$CUERPO")
fi
[[ "$ESTADO" == "ASIGNADO" ]] || falla "El envío quedó $ESTADO (se esperaba ASIGNADO)"
ok "Envío $ENVIO_ID · $CODIGO_SEG · $ESTADO · costo \$$(jq -r .costo <<<"$CUERPO")"

titulo "5. ms-seguimiento: abrir seguimiento"
SEG_BODY="{\"envioId\":$ENVIO_ID,\"codigoSeguimiento\":\"$CODIGO_SEG\",\"ubicacion\":\"Providencia\"}"
llamar POST /api/v1/seguimientos "$SEG_BODY"
if [[ "$CODIGO" == "409" ]]; then
  # Database per Service: puede quedar un seguimiento huérfano de pruebas anteriores con el mismo envioId
  llamar GET "/api/v1/seguimientos/envio/$ENVIO_ID"
  HUERFANO=$(jq -r .id <<<"$CUERPO")
  llamar DELETE "/api/v1/seguimientos/$HUERFANO"
  echo "  ℹ️  Se eliminó un seguimiento huérfano ($HUERFANO) de pruebas anteriores para el envío $ENVIO_ID"
  llamar POST /api/v1/seguimientos "$SEG_BODY"
fi
esperar_codigo 201 "POST /seguimientos"
SEG_ID=$(jq -r .id <<<"$CUERPO")

titulo "6. Transportista informa estados → ms-seguimiento publica en SQS (productor)"
for evento in \
  '{"estado":"RETIRADO","descripcion":"Retirado en origen","ubicacion":"Providencia"}' \
  '{"estado":"EN_RUTA","descripcion":"En camino a Concepción","ubicacion":"Ruta 5 Sur, Talca","latitud":-35.4264,"longitud":-71.6554}' \
  '{"estado":"ENTREGADO","descripcion":"Recibido por Juan Pérez","ubicacion":"Los Carrera 456, Concepción"}'; do
  llamar POST "/api/v1/seguimientos/$SEG_ID/eventos" "$evento"
  esperar_codigo 201 "evento $(jq -r .estado <<<"$evento")"
done

titulo "7. Lambda (consumidor) sincroniza ms-envios de forma asíncrona"
t0=$SECONDS
while (( SECONDS - t0 < ESPERA_LAMBDA )); do
  llamar GET "/api/v1/envios/$ENVIO_ID"
  ESTADO=$(jq -r .estado <<<"$CUERPO")
  [[ "$ESTADO" == "ENTREGADO" ]] && break
  echo "  … estado en ms-envios: $ESTADO (esperando a la Lambda)"
  sleep 5
done
[[ "$ESTADO" == "ENTREGADO" ]] || falla "ms-envios no llegó a ENTREGADO en ${ESPERA_LAMBDA}s (revisar CloudWatch /aws/lambda/fn-notificaciones y la DLQ)"
ok "ms-envios: ENTREGADO en $((SECONDS - t0))s (SQS FIFO → Lambda → API Gateway → ms-envios)"

titulo "8. Historial del envío (trazabilidad)"
llamar GET "/api/v1/envios/$ENVIO_ID/historial"
jq -r '.[] | "  • \(.estadoAnterior // "-") → \(.estadoNuevo)  \(.comentario // "")"' <<<"$CUERPO"

echo
echo "🎉 Flujo E2E completo en $((SECONDS - INICIO))s · envío $CODIGO_SEG"
