# ExpressNow en Docker Swarm (EP3)

Clúster de **Docker Swarm** en **AWS EC2** (AWS Academy Learner Lab) con un nodo manager y un nodo worker. Despliega
los 4 microservicios y un proxy de borde (nginx). Las imágenes vienen de **Amazon ECR** y la base de datos es
**Amazon RDS**.

```
                    Internet
                       │  HTTPS + x-api-key
                       ▼
              Amazon API Gateway (prod)  ── throttling, cuota, API key
                       │  HTTP + X-Origin-Verify (secreto)
                       ▼  :80  (Elastic IP del manager, malla ingress)
 ┌──────────────── Docker Swarm · red overlay "backend" ─────────────────┐
 │  expressnow-manager-1 (manager)        expressnow-worker-1 (worker)  │
 │   edge (nginx)                          edge (nginx)                   │
 │   ms-usuarios       :8081               ms-usuarios                    │
 │   ms-envios         :8082  ──REST──►    ms-transportistas :8083        │
 │   ms-seguimiento    :8084               ms-seguimiento ──► SQS FIFO ──► Lambda
 └───────────────────────────┬────────────────────────────────────────────┘
                             │ TLS 3306 (solo desde el SG de los nodos)
                             ▼
                    Amazon RDS for MySQL 8.4
```

## Archivos

| Archivo | Para qué sirve |
| --- | --- |
| `docker-stack.yml` | Definición del stack: servicios, réplicas, rolling update, rollback, límites, secrets, red overlay y logs a CloudWatch |
| `nginx/default.conf.template` | Proxy de borde. Enruta `/api/v1/*` a cada microservicio y rechaza (403) lo que no viene de API Gateway |
| `scripts/init-cluster.sh` | Crea el clúster: `swarm init` en el manager y `swarm join` de los workers. Es idempotente |
| `scripts/agregar-nodo.sh` | Agrega un nodo **worker o manager** nuevo a un clúster existente |
| `scripts/desplegar.sh` | Login en ECR, Docker secrets, esquemas en RDS, `docker stack deploy` y espera a que converja |
| `scripts/escalar.sh` | Escala un servicio y muestra cómo quedan repartidas las réplicas por nodo |
| `scripts/escenarios.sh` | Réplicas por escenario de carga: `noche`, `normal`, `alta`, `peak` |
| `scripts/carga.sh` | Genera carga contra el API Gateway y cuenta respuestas por código HTTP |

## 1. Crear los nodos

El pipeline crea los nodos solo con el stack `infra/cloudformation/01-swarm-nodos.yml`.

Manualmente (AWS CLI con las credenciales del Learner Lab):

```bash
aws cloudformation deploy --stack-name expressnow-swarm-nodos \
  --template-file infra/cloudformation/01-swarm-nodos.yml \
  --parameter-overrides VpcId=$(aws ec2 describe-vpcs --filters Name=isDefault,Values=true --query 'Vpcs[0].VpcId' --output text)
aws cloudformation describe-stacks --stack-name expressnow-swarm-nodos --query 'Stacks[0].Outputs' --output table
```

Cada nodo es una EC2 Amazon Linux 2023 con estas características:

* Docker se instala con *user data*.
* Usa el perfil **LabInstanceProfile**, así los contenedores acceden a ECR, SQS y CloudWatch sin llaves en el código.
* **IMDSv2** es obligatorio.
* El disco va cifrado.

## 2. Inicializar el clúster (manager + worker)

```bash
# Desde Git Bash en Windows (la llave labsuser.pem se descarga en Learner Lab → AWS Details → Download PEM)
export SSH_KEY=~/Downloads/labsuser.pem
export MANAGER_HOST=<ManagerPublicIp> MANAGER_PRIVATE_IP=<ManagerPrivateIp> WORKER_HOSTS="<WorkerPublicIp>"
./swarm/scripts/init-cluster.sh
```

Esto es lo que hace el script en cada nodo:

```bash
# manager
docker swarm init --advertise-addr <ip-privada-manager>
docker swarm join-token worker        # muestra el comando para unir workers
# worker
docker swarm join --token <TOKEN-WORKER> <ip-privada-manager>:2377
```

Se usa la **IP privada** para que el tráfico de control (Raft, gossip, VXLAN) no salga de la VPC.

### Agregar más nodos

```bash
# Worker adicional (más capacidad)
./swarm/scripts/agregar-nodo.sh <ip-publica-nodo-nuevo> worker
# Manager adicional (tolerancia a fallos del plano de control)
./swarm/scripts/agregar-nodo.sh <ip-publica-nodo-nuevo> manager
```

O a mano, en el manager:

```bash
docker swarm join-token worker     # o: docker swarm join-token manager
# copiar el comando que entrega y ejecutarlo en el nodo nuevo
docker node ls                     # verificar
docker node promote <nodo>         # convertir un worker en manager
docker node demote <nodo>          # y viceversa
```

> Lo recomendado es tener **1, 3 o 5 managers** (número impar), porque Raft necesita mayoría. Con 3 managers el
> clúster sigue administrable aunque caiga 1. Con 1 manager (Learner Lab) los servicios siguen corriendo si el
> manager cae, pero no se pueden hacer cambios hasta que vuelva.

## 3. Desplegar el stack

El pipeline lo hace en cada push a `main`. A mano, conectado por SSH al manager:

```bash
ssh -i labsuser.pem ec2-user@<ManagerPublicIp>
cd ~/expressnow
export REGISTRY=<cuenta>.dkr.ecr.us-east-1.amazonaws.com TAG=<commit> DB_HOST=<endpoint-rds> \
       SQS_QUEUE_URL=<url-cola> ORIGIN_SECRET=<secreto> DB_ADMIN_PASSWORD=<clave-admin>
./swarm/scripts/desplegar.sh
```

Comandos útiles:

```bash
docker stack services expressnow                 # réplicas por servicio
docker stack ps expressnow                       # en qué nodo corre cada tarea
docker service logs -f expressnow_ms-envios      # logs de todas las réplicas
docker service inspect --pretty expressnow_ms-envios
```

## 4. Escalabilidad (IE8)

```bash
./swarm/scripts/escalar.sh ms-seguimiento 4      # hacia arriba
./swarm/scripts/escalar.sh ms-seguimiento 2      # hacia abajo
./swarm/scripts/escenarios.sh peak               # escenario de alta demanda
./swarm/scripts/escenarios.sh normal
```

Para demostrar que la API sigue respondiendo mientras escalas, abre otra terminal y deja corriendo
`API_URL=... API_KEY=... ./swarm/scripts/carga.sh 90 10`. Al final deberían aparecer solo respuestas `200`.

## 5. Mantenimiento sin caída

```bash
# Actualizar a una nueva versión (lo hace el pipeline): rolling update de 1 réplica a la vez
docker service update --image <registry>/expressnow/ms-envios:<nuevo-tag> expressnow_ms-envios
# Volver a la versión anterior
docker service rollback expressnow_ms-envios
# Mantención de un nodo: Swarm mueve sus réplicas a los demás nodos
docker node update --availability drain expressnow-worker-1
docker node update --availability active expressnow-worker-1
```

## Decisiones técnicas (IE9)

| Decisión | Por qué | Aporta a |
| --- | --- | --- |
| **Docker Swarm** en vez de Kubernetes | Viene integrado en Docker, usa la misma sintaxis de compose y es simple de operar con 2 nodos. Kubernetes (EKS) excede el presupuesto y los permisos del Learner Lab | Mantenibilidad |
| **2 réplicas por servicio** (1 por nodo) | Si un nodo o un contenedor cae, la otra réplica sigue atendiendo y Swarm recrea la que falta | Disponibilidad |
| **Malla ingress + VIP** | Cualquier nodo responde en el puerto 80. El DNS interno (`ms-transportistas`) balancea entre réplicas sin configurar nada | Escalabilidad, disponibilidad |
| **Healthcheck de liveness** en la imagen | Swarm reemplaza réplicas colgadas. Se usa *liveness* (no `/health` completo) para que una caída breve de RDS no reinicie todo | Disponibilidad |
| **Rolling update `start-first` + rollback automático** | La versión nueva se levanta antes de bajar la antigua. Si falla el healthcheck, Swarm vuelve sola a la anterior | Disponibilidad, mantenibilidad |
| **Límites de CPU/memoria** | Una réplica con problemas no acapara el nodo. Permite calcular cuántas réplicas caben (t3.medium = 4 GB) | Escalabilidad |
| **Escalado por servicio** (`escenarios.sh`) | Se escala solo lo que es cuello de botella (tracking en `ms-seguimiento`), no todo el sistema | Escalabilidad, costo |
| **Docker secrets** para claves de BD | Van cifradas en el Raft y montadas en memoria (`/run/secrets`). No aparecen en `docker inspect` ni en la imagen | Seguridad |
| **Imágenes por commit (`TAG`)** en ECR | Cada despliegue es trazable a un commit y se puede volver a una versión exacta | Mantenibilidad |
| **Proxy de borde + header secreto** | Los microservicios no publican puertos. Solo `edge:80` está expuesto, y rechaza lo que no viene de API Gateway | Seguridad |
| **Logs `awslogs` → CloudWatch** | Los logs de todas las réplicas y nodos quedan centralizados y sobreviven a la eliminación de contenedores | Mantenibilidad |
| **Manager con Elastic IP, IP privada para Swarm** | API Gateway apunta a una IP fija. El tráfico interno no sale de la VPC | Disponibilidad, seguridad |
| **Puertos de Swarm solo entre nodos (SG)** | 2377, 7946 y 4789 no quedan expuestos a Internet | Seguridad |

**Limitaciones conocidas del entorno de laboratorio:**

* Hay un solo manager, así que no hay tolerancia a fallos del plano de control. En producción serían 3.
* RDS es Single-AZ.
* Al detener el laboratorio las EC2 se apagan. Al volver, Swarm reinicia los servicios solo.
* La IP pública del worker cambia, pero no afecta porque el clúster usa IPs privadas.
