#!/usr/bin/env bash
# =====================================================================
# ExpressNow · Genera carga contra el API Gateway y cuenta respuestas
# por código HTTP (EP3 · IE8 / IE15). Sirve para demostrar que, mientras
# se escala o se actualiza un servicio, la API sigue respondiendo.
#
# Uso:  API_URL=https://xxx.execute-api.us-east-1.amazonaws.com/prod \
#       API_KEY=******** ./carga.sh [segundos=60] [concurrencia=10] [ruta]
# =====================================================================
set -euo pipefail
: "${API_URL:?Indica API_URL}"; : "${API_KEY:?Indica API_KEY}"
DURACION="${1:-60}"
CONCURRENCIA="${2:-10}"
RUTA="${3:-/api/v1/seguimientos}"
SALIDA="$(mktemp)"

echo "Carga: ${CONCURRENCIA} clientes durante ${DURACION}s → ${API_URL}${RUTA}"
fin=$((SECONDS + DURACION))
cliente() {
  while (( SECONDS < fin )); do
    curl -s -o /dev/null -w '%{http_code} %{time_total}\n' -H "x-api-key: $API_KEY" "${API_URL}${RUTA}" >> "$SALIDA"
  done
}
for _ in $(seq 1 "$CONCURRENCIA"); do cliente & done
wait

total=$(wc -l < "$SALIDA")
echo
echo "Peticiones: $total  (~$((total / DURACION)) req/s)"
echo "Por código HTTP:"
cut -d' ' -f1 "$SALIDA" | sort | uniq -c | sort -rn
echo -n "Tiempo promedio (s): "
awk '{s+=$2} END {if (NR) printf "%.3f\n", s/NR}' "$SALIDA"
rm -f "$SALIDA"
