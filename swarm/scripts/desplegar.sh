#!/usr/bin/env bash
# =====================================================================
# ExpressNow · Despliega (o actualiza) el stack en Docker Swarm (EP3 · IE3)
# Se ejecuta EN EL NODO MANAGER. Lo invoca el pipeline CI/CD por SSH.
#
#   1. Inicia sesión en Amazon ECR (credenciales del rol de la instancia)
#   2. Crea los Docker secrets con las contraseñas de BD (si no existen)
#   3. Inicializa esquemas y usuarios en RDS (script idempotente)
#   4. docker stack deploy (rolling update de las réplicas)
#   5. Espera a que todos los servicios tengan sus réplicas corriendo
#
# Uso:  ./desplegar.sh [archivo.env]
#       (por defecto ~/expressnow/deploy.env, que deja el pipeline)
# =====================================================================
set -euo pipefail

DIR_SWARM="$(cd "$(dirname "$0")/.." && pwd)"
DIR_REPO="$(cd "$DIR_SWARM/.." && pwd)"
ENV_FILE="${1:-$HOME/expressnow/deploy.env}"
STACK="${STACK:-expressnow}"

if [[ -f "$ENV_FILE" ]]; then
  set -a; # shellcheck disable=SC1090
  source "$ENV_FILE"; set +a
  rm -f "$ENV_FILE"   # contiene secretos: se borra apenas se carga
fi

: "${REGISTRY:?Falta REGISTRY}"; : "${TAG:?Falta TAG}"; : "${DB_HOST:?Falta DB_HOST}"
: "${SQS_QUEUE_URL:?Falta SQS_QUEUE_URL}"; : "${ORIGIN_SECRET:?Falta ORIGIN_SECRET}"
export AWS_REGION="${AWS_REGION:-us-east-1}"

echo "═══ Desplegando $STACK · imágenes $REGISTRY/expressnow/*:$TAG"

# 1) Login en ECR (el token dura 12 h; --with-registry-auth lo comparte con los workers)
aws ecr get-login-password --region "$AWS_REGION" \
  | docker login --username AWS --password-stdin "${REGISTRY%%/*}" >/dev/null
echo "✔ Sesión iniciada en Amazon ECR"

# 2) Secrets (inmutables: solo se crean si no existen)
crear_secreto() {
  local nombre=$1 valor=$2
  if docker secret inspect "$nombre" >/dev/null 2>&1; then
    echo "✔ secret $nombre ya existe"
  else
    printf '%s' "$valor" | docker secret create "$nombre" - >/dev/null
    echo "✔ secret $nombre creado"
  fi
}
crear_secreto expressnow_db_pass_usuarios       "${DB_PASS_USUARIOS:-ms_usuarios_local}"
crear_secreto expressnow_db_pass_transportistas "${DB_PASS_TRANSPORTISTAS:-ms_transportistas_local}"
crear_secreto expressnow_db_pass_envios         "${DB_PASS_ENVIOS:-ms_envios_local}"
crear_secreto expressnow_db_pass_seguimiento    "${DB_PASS_SEGUIMIENTO:-ms_seguimiento_local}"

# 3) Esquemas y usuarios de BD (CREATE ... IF NOT EXISTS: se puede repetir sin riesgo)
if [[ -n "${DB_ADMIN_PASSWORD:-}" ]]; then
  docker run --rm -i -e MYSQL_PWD="$DB_ADMIN_PASSWORD" mysql:8.4 \
    mysql -h "$DB_HOST" -u admin --ssl-mode=REQUIRED \
    < "$DIR_REPO/database/01_esquemas_y_usuarios.sql"
  echo "✔ Esquemas y usuarios verificados en RDS"
fi

# 4) Despliegue del stack
cd "$DIR_SWARM"
NGINX_CONF_VERSION="$(sha256sum nginx/default.conf.template | cut -c1-12)"
export NGINX_CONF_VERSION REGISTRY TAG DB_HOST SQS_QUEUE_URL ORIGIN_SECRET
docker stack deploy --with-registry-auth --prune -c docker-stack.yml "$STACK"

# 5) Esperar convergencia (todas las réplicas corriendo y sanas)
echo "⏳ Esperando que los servicios converjan ..."
limite=$((SECONDS + 600))
while true; do
  pendientes=$(docker service ls --filter "label=com.docker.stack.namespace=$STACK" \
                 --format '{{.Replicas}}' | awk -F'[/ ]' '$1 != $2' | wc -l)
  if [[ "$pendientes" -eq 0 ]]; then
    break
  fi
  if (( SECONDS > limite )); then
    echo "✖ Tiempo de espera agotado. Estado de los servicios:" >&2
    docker service ls --filter "label=com.docker.stack.namespace=$STACK" >&2
    for s in $(docker service ls -q --filter "label=com.docker.stack.namespace=$STACK"); do
      docker service ps --no-trunc --filter desired-state=running "$s" | tail -n +2 | grep -v Running >&2 || true
    done
    exit 1
  fi
  sleep 10
done

echo "✔ Despliegue completo"
docker service ls --filter "label=com.docker.stack.namespace=$STACK"
