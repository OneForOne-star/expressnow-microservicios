#!/usr/bin/env bash
# =====================================================================
# ExpressNow · Escala un servicio y muestra cómo se reparten las réplicas
# entre los nodos (EP3 · IE8). Ejecutar en el nodo MANAGER.
#
# Uso:  ./escalar.sh <servicio> <réplicas>
#   ./escalar.sh ms-seguimiento 4     # escalar hacia arriba
#   ./escalar.sh ms-seguimiento 2     # escalar hacia abajo
# =====================================================================
set -euo pipefail
STACK="${STACK:-expressnow}"
SERVICIO="${1:?Indica el servicio (ej. ms-seguimiento)}"
REPLICAS="${2:?Indica el número de réplicas}"
NOMBRE="${STACK}_${SERVICIO}"

echo "Antes:   $(docker service ls --filter "name=$NOMBRE" --format '{{.Name}} {{.Replicas}}')"
docker service scale "$NOMBRE=$REPLICAS"
echo "Después: $(docker service ls --filter "name=$NOMBRE" --format '{{.Name}} {{.Replicas}}')"
echo
echo "Réplicas por nodo:"
docker service ps "$NOMBRE" --filter desired-state=running --format '{{.Node}}' | sort | uniq -c
