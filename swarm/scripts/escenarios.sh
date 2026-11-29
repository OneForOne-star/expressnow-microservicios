#!/usr/bin/env bash
# =====================================================================
# ExpressNow · Ajusta las réplicas según el escenario de carga (EP3 · IE8)
#
#   noche   → 1 réplica por servicio            (ahorro de recursos)
#   normal  → 2 réplicas (1 por nodo)           (alta disponibilidad)
#   alta    → seguimiento y envíos a 4          (horario punta: tracking)
#   peak    → seguimiento 6, envíos 4, edge 3   (Cyber Day / Black Friday)
#
# Se escalan con más fuerza ms-seguimiento y ms-envios porque son los
# cuellos de botella identificados en el diseño (lecturas de tracking).
#
# Uso:  ./escenarios.sh normal|noche|alta|peak
# =====================================================================
set -euo pipefail
STACK="${STACK:-expressnow}"
ESCENARIO="${1:?Indica el escenario: noche | normal | alta | peak}"

case "$ESCENARIO" in
  noche)  edge=1; usu=1; tra=1; env=1; seg=1 ;;
  normal) edge=2; usu=2; tra=2; env=2; seg=2 ;;
  alta)   edge=2; usu=2; tra=2; env=4; seg=4 ;;
  peak)   edge=3; usu=2; tra=2; env=4; seg=6 ;;
  *) echo "Escenario desconocido: $ESCENARIO" >&2; exit 1 ;;
esac

echo "Escenario: $ESCENARIO"
docker service scale \
  "${STACK}_edge=$edge" \
  "${STACK}_ms-usuarios=$usu" \
  "${STACK}_ms-transportistas=$tra" \
  "${STACK}_ms-envios=$env" \
  "${STACK}_ms-seguimiento=$seg"
echo
docker service ls --filter "label=com.docker.stack.namespace=$STACK"
