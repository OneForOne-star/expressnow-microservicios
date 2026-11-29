# EP3 · Guía paso a paso para desplegar ExpressNow en AWS Academy Learner Lab

En esta guía tomas el repositorio y llegas al sistema funcionando en la nube, con el pipeline CI/CD
automatizado. Está pensada para **Windows + PowerShell** y para el **AWS Academy Learner Lab**.

Arquitectura desplegada:

```
Postman / e2e.ps1 ──HTTPS + x-api-key──► Amazon API Gateway (REST, stage prod)
                                              │  throttling 50 req/s · cuota diaria · header X-Origin-Verify
                                              ▼
                              EC2 manager (Elastic IP) :80  ◄─ malla ingress ─►  EC2 worker
                              ┌──────────── Docker Swarm (red overlay) ────────────┐
                              │ edge(nginx) ×2 · ms-usuarios ×2 · ms-envios ×2       │
                              │ ms-transportistas ×2 · ms-seguimiento ×2             │
                              └───────┬───────────────────────────────┬─────────────┘
                                      │ MySQL TLS                     │ SendMessage
                                      ▼                               ▼
                           Amazon RDS MySQL 8.4         SQS FIFO expressnow-estados.fifo ──► DLQ (3 intentos)
                                                                      │ trigger
                                                                      ▼
                                              Lambda fn-notificaciones (Java 21)
                                              ├─► API Gateway → ms-envios (sincroniza estado)
                                              └─► SNS expressnow-notificaciones → correo
                      CloudWatch: logs de Swarm y Lambda, alarmas de la DLQ y de errores de la Lambda
```

---

## 0. Requisitos

* Haber hecho push de este repositorio a GitHub (rama `main`).
* Tener el **Learner Lab iniciado**: *Start Lab* y esperar a que el punto quede verde.
* Git Bash (viene con Git for Windows), para las conexiones SSH.

## 1. Datos del Learner Lab

En la página del laboratorio entra a **AWS Details**:

1. **AWS CLI → Show**: copia `aws_access_key_id`, `aws_secret_access_key` y `aws_session_token`.
2. **SSH key → Download PEM**: descarga `labsuser.pem`.

> ⚠️ Las credenciales del Learner Lab **cambian cada vez que inicias el laboratorio**. Antes de cada ejecución del
> pipeline tienes que actualizar los 3 secretos `AWS_*` (paso 2). Si no lo haces, el job *infra* falla con el error
> `Credenciales inválidas o vencidas`.

## 2. Secrets y variables en GitHub

Repositorio → **Settings → Secrets and variables → Actions**.

**Secrets** (pestaña *Secrets → New repository secret*):

| Nombre | Valor |
| --- | --- |
| `AWS_ACCESS_KEY_ID` | El `aws_access_key_id` del paso 1 |
| `AWS_SECRET_ACCESS_KEY` | El `aws_secret_access_key` |
| `AWS_SESSION_TOKEN` | El `aws_session_token` (es muy largo; cópialo completo) |
| `EC2_SSH_KEY` | Todo el contenido de `labsuser.pem`, incluidas las líneas `-----BEGIN...` y `-----END...` |
| `DB_ADMIN_PASSWORD` | Contraseña del usuario `admin` de RDS (la que elegiste al crear `expressnow-db`) |
| `API_KEY_VALUE` | API key de 20+ caracteres (ver comando abajo) |
| `ORIGIN_SECRET` | Secreto de 16+ caracteres, **solo letras y números** |

Para generar valores aleatorios en PowerShell (ejecútalo dos veces, una para cada secreto):

```powershell
-join ((48..57) + (65..90) + (97..122) | Get-Random -Count 32 | ForEach-Object { [char]$_ })
```

**Variables** (pestaña *Variables → New repository variable*):

| Nombre | Valor |
| --- | --- |
| `DESPLIEGUE_AWS` | `true` (activa el despliegue en cada push a `main`) |
| `NOTIFICACION_EMAIL` | Tu correo, donde llegan las notificaciones SNS y las alarmas |

## 3. Ejecutar el pipeline

Hay dos formas:

* **Push a `main`**: cualquier commit dispara el pipeline completo.
* **Manual**: *Actions → CI/CD ExpressNow → Run workflow → main → Run*.

Duración aproximada de la **primera vez**: 15 a 25 minutos (crea EC2, API Gateway, Lambda y, si no existe, la RDS).
Las siguientes ejecuciones toman unos 8 a 10 minutos.

| Job | Qué muestra en el resumen |
| --- | --- |
| 1 · Build y pruebas | Tabla de pruebas JUnit por módulo |
| 2 · Calidad | Lint de Dockerfiles, CloudFormation y scripts |
| 3 · Infraestructura | URL del API Gateway, cola SQS, RDS, IPs del manager y del worker |
| 4 · Imagen (×4) | Tamaño de cada imagen y vulnerabilidades del escaneo de ECR |
| 5 · Despliegue | `docker node ls` + `docker stack services expressnow` |
| 6 · E2E | Flujo completo del sistema |

**Revisa tu correo**: AWS SNS envía dos mensajes *"AWS Notification - Subscription Confirmation"*. Haz clic en
**Confirm subscription** en ambos (notificaciones y alertas).

## 4. Probar desde tu PC

```powershell
# Prueba de extremo a extremo (usa la URL que muestra el job 3)
powershell -ExecutionPolicy Bypass -File .\pruebas\e2e.ps1 `
  -ApiUrl https://XXXX.execute-api.us-east-1.amazonaws.com/prod `
  -ApiKey <API_KEY_VALUE> -BackendHost <ManagerPublicIp>
```

**Postman**: importa `postman/ExpressNow-AWS.postman_environment.json`. Edita las 4 URLs con la URL del API Gateway,
pon tu API key en `apiKey` y selecciona ese environment. Después ejecuta la colección completa con *Run collection*.

## 5. Conectarte al clúster (para el video)

```bash
# Git Bash
chmod 400 ~/Downloads/labsuser.pem
ssh -i ~/Downloads/labsuser.pem ec2-user@<ManagerPublicIp>

docker node ls                                  # manager + worker
docker stack services expressnow                # réplicas de cada servicio
docker stack ps expressnow                      # en qué nodo corre cada réplica
cd ~/expressnow
./swarm/scripts/escalar.sh ms-seguimiento 4     # escalar
./swarm/scripts/escenarios.sh peak
API_URL=... API_KEY=... ./swarm/scripts/carga.sh 60 10
```

## 6. Ver los componentes en la consola de AWS

| Componente | Dónde |
| --- | --- |
| Cola y DLQ | SQS → `expressnow-estados.fifo` → *Send and receive messages* / *Monitoring* |
| Lambda | Lambda → `fn-notificaciones` → *Monitor* → *View CloudWatch logs* |
| API Gateway | API Gateway → `expressnow-api` → *Resources*, *Stages → prod*, *API keys*, *Usage plans* |
| Logs de los contenedores | CloudWatch → Log groups → `/expressnow/swarm` |
| Alarmas | CloudWatch → Alarms → `expressnow-*` |
| Imágenes | ECR → `expressnow/ms-*` (tag = commit, resultado del escaneo) |
| Infraestructura | CloudFormation → stacks `expressnow-*` |

## 7. Cada vez que vuelvas a abrir el laboratorio

1. *Start Lab*.
2. Actualiza los 3 secretos `AWS_*` en GitHub.
3. *Actions → CI/CD ExpressNow → Run workflow*. El pipeline enciende las EC2 si quedaron detenidas y vuelve a desplegar.

> La RDS **sigue gastando presupuesto** aunque termines la sesión. Las EC2 se detienen solas.

## 8. Limpieza (al terminar la evaluación)

*Actions → Limpieza AWS → Run workflow*, escribe `ELIMINAR` y marca *incluir_rds* si quieres borrar también la base
de datos. Esto elimina API Gateway, Lambda, SQS, SNS, las EC2, la Elastic IP, ECR y S3.

## Solución de problemas

| Síntoma | Causa probable | Solución |
| --- | --- | --- |
| Job *infra*: `Credenciales inválidas o vencidas` / `ExpiredToken` | La sesión del laboratorio cambió | Actualiza los 3 secretos `AWS_*` |
| CloudFormation `...not authorized to perform: iam:...` | El Learner Lab no permite crear roles | Las plantillas usan `LabRole` y `LabInstanceProfile`; no agregues roles IAM |
| Job *desplegar*: `Permission denied (publickey)` | `EC2_SSH_KEY` incompleto | Pega el `.pem` completo, con las líneas BEGIN y END |
| `Esperando que los servicios converjan` llega al timeout | Una réplica no arranca | En el manager: `docker service ps --no-trunc expressnow_ms-xxx` y `docker service logs expressnow_ms-xxx` |
| Microservicio: `Communications link failure` | El SG de RDS no permite a los nodos | El stack 01 agrega la regla. Revisa `RdsSecurityGroupId` en los parámetros del stack |
| Gateway responde `403 Acceso directo no permitido` | `ORIGIN_SECRET` cambió y nginx tiene el valor antiguo | Vuelve a ejecutar el pipeline: se actualizan API Gateway y el stack |
| E2E: ms-envios no llega a ENTREGADO | La Lambda falló | CloudWatch `/aws/lambda/fn-notificaciones` y la DLQ `expressnow-estados-dlq.fifo` |
| No llegan correos | Suscripción sin confirmar | Revisa spam y confirma la suscripción de SNS |
