#!/usr/bin/env bash
# =====================================================================
# ExpressNow · Agrega un nodo NUEVO (worker o manager) al clúster (EP3 · IE7)
#
# Requisitos del nodo nuevo: Docker instalado, mismo security group que
# el clúster (puertos 2377/tcp, 7946/tcp+udp, 4789/udp entre nodos).
#
# Uso:
#   MANAGER_HOST=<ip pública manager> MANAGER_PRIVATE_IP=<ip privada manager> \
#   SSH_KEY=~/.ssh/labsuser.pem ./agregar-nodo.sh <ip-pública-nodo-nuevo> worker|manager
#
# Recomendación: usar 1, 3 o 5 managers (número impar) para mantener el
# quórum Raft; con 3 managers el clúster tolera la caída de 1.
# =====================================================================
set -euo pipefail

NODO="${1:?Indica la IP pública del nodo nuevo}"
ROL="${2:-worker}"
[[ "$ROL" == "worker" || "$ROL" == "manager" ]] || { echo "El rol debe ser worker o manager" >&2; exit 1; }
: "${MANAGER_HOST:?Indica MANAGER_HOST}"
: "${MANAGER_PRIVATE_IP:?Indica MANAGER_PRIVATE_IP}"
SSH_KEY="${SSH_KEY:-$HOME/.ssh/labsuser.pem}"
SSH_USER="${SSH_USER:-ec2-user}"
SSH_OPTS=(-i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o ConnectTimeout=10)
remoto() { local host=$1; shift; ssh "${SSH_OPTS[@]}" "$SSH_USER@$host" "$@"; }

# Si el nodo es una EC2 recién creada a mano, instala Docker
remoto "$NODO" 'command -v docker >/dev/null || { sudo dnf install -y docker && sudo systemctl enable --now docker && sudo usermod -aG docker ec2-user; }'

TOKEN=$(remoto "$MANAGER_HOST" "docker swarm join-token -q $ROL")
echo "🔗 Uniendo $NODO como $ROL ..."
remoto "$NODO" "sudo docker swarm join --token $TOKEN $MANAGER_PRIVATE_IP:2377"

echo
remoto "$MANAGER_HOST" 'docker node ls'
echo
echo "ℹ Swarm no mueve réplicas existentes al nodo nuevo automáticamente."
echo "  Para redistribuir:  docker service update --force expressnow_ms-seguimiento"
