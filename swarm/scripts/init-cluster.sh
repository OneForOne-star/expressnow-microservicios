#!/usr/bin/env bash
# =====================================================================
# ExpressNow · Inicializa el clúster Docker Swarm (EP3 · IE7)
#
# Se ejecuta desde un equipo con acceso SSH a los nodos: el runner de
# GitHub Actions o tu PC (Git Bash). Es idempotente: si el clúster ya
# existe, no hace nada y solo muestra el estado.
#
# Uso:
#   MANAGER_HOST=<ip pública manager> MANAGER_PRIVATE_IP=<ip privada manager> \
#   WORKER_HOSTS="<ip pública worker1> [<ip pública worker2> ...]" \
#   SSH_KEY=~/.ssh/labsuser.pem ./init-cluster.sh
# =====================================================================
set -euo pipefail

: "${MANAGER_HOST:?Indica MANAGER_HOST (IP pública del manager)}"
: "${MANAGER_PRIVATE_IP:?Indica MANAGER_PRIVATE_IP (IP privada del manager)}"
WORKER_HOSTS="${WORKER_HOSTS:-}"
SSH_KEY="${SSH_KEY:-$HOME/.ssh/labsuser.pem}"
SSH_USER="${SSH_USER:-ec2-user}"

SSH_OPTS=(-i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o ConnectTimeout=10 -o ServerAliveInterval=15)
remoto() { local host=$1; shift; ssh "${SSH_OPTS[@]}" "$SSH_USER@$host" "$@"; }

esperar_docker() {
  local host=$1
  echo "⏳ Esperando que Docker esté listo en $host ..."
  for _ in $(seq 1 60); do
    if remoto "$host" 'test -f /var/lib/expressnow-docker-listo && docker info >/dev/null 2>&1'; then
      echo "   ✔ Docker listo en $host"
      return 0
    fi
    sleep 5
  done
  echo "✖ Docker no respondió en $host después de 5 minutos" >&2
  return 1
}

estado_swarm() { remoto "$1" "docker info --format '{{.Swarm.LocalNodeState}}'"; }

# 1) Manager
esperar_docker "$MANAGER_HOST"
if [[ "$(estado_swarm "$MANAGER_HOST")" == "active" ]]; then
  echo "✔ El manager ya pertenece a un clúster Swarm"
else
  echo "🚀 Inicializando Swarm en el manager ($MANAGER_PRIVATE_IP)"
  remoto "$MANAGER_HOST" "docker swarm init --advertise-addr $MANAGER_PRIVATE_IP"
fi

TOKEN_WORKER=$(remoto "$MANAGER_HOST" 'docker swarm join-token -q worker')

# 2) Workers
for worker in $WORKER_HOSTS; do
  esperar_docker "$worker"
  if [[ "$(estado_swarm "$worker")" == "active" ]]; then
    echo "✔ $worker ya es parte del clúster"
  else
    echo "🔗 Uniendo $worker como worker"
    remoto "$worker" "docker swarm join --token $TOKEN_WORKER $MANAGER_PRIVATE_IP:2377"
  fi
done

# 3) Etiquetas útiles para restricciones de ubicación (placement)
remoto "$MANAGER_HOST" 'for n in $(docker node ls -q); do
  rol=$(docker node inspect "$n" --format "{{.Spec.Role}}")
  docker node update --label-add rol="$rol" "$n" >/dev/null
done'

echo
echo "📋 Nodos del clúster:"
remoto "$MANAGER_HOST" 'docker node ls'
