# fn-notificaciones · función serverless (AWS Lambda, Java 21)

Esta es la función **FaaS** de ExpressNow (EP3 · IE10 / IE13). Es el **consumidor** de la cola
`expressnow-estados.fifo`. El **productor** es `ms-seguimiento`, que publica un mensaje cada vez que el
transportista registra un cambio de estado.

```
Transportista ──► API Gateway ──► ms-seguimiento ──(EstadoEnvioActualizado)──► SQS FIFO
                                                                                  │ trigger
                                                                                  ▼
                       ms-envios ◄── PATCH /envios/{id}/estado ◄── fn-notificaciones ──► SNS ──► email del cliente
                     (vía API Gateway + x-api-key)                         │
                                                                     CloudWatch Logs
```

## Requerimiento funcional que resuelve

* **RF4 · Notificaciones:** avisar al cliente cuando su envío cambia de estado, sin que el transportista espere a
  que se envíe el correo. Por eso el flujo es asíncrono: la petición del transportista responde de inmediato.
* **Consistencia entre servicios:** ms-seguimiento y ms-envios tienen bases de datos separadas (Database per
  Service). La función **sincroniza** el estado operativo del envío (`RETIRADO`, `EN_RUTA`, `ENTREGADO`) en
  ms-envios. Esto corrige la inconsistencia que quedó pendiente en la EP2.

## Cómo funciona

| Paso | Detalle |
| --- | --- |
| Trigger | Event source mapping SQS → Lambda (lotes de hasta 5 mensajes, concurrencia máxima 2) |
| Orden | Cola **FIFO** con `MessageGroupId = envio-{id}`: los eventos de un envío llegan en orden |
| Sincronización | `PATCH {ENVIOS_API_URL}/api/v1/envios/{id}/estado` con header `x-api-key` |
| Notificación | `sns:Publish` en el tópico `expressnow-notificaciones` (suscripción por email) |
| Errores | **ReportBatchItemFailures**: solo se reintentan los mensajes que fallan. Después de 3 intentos pasan a la **DLQ** `expressnow-estados-dlq.fifo`, y una alarma de CloudWatch avisa |
| Idempotencia | Si se reintenta, ms-envios responde 409 (ya está en ese estado) y la función lo trata como `SIN_CAMBIO` |
| Logs | JSON estructurado en CloudWatch Logs (`/aws/lambda/fn-notificaciones`), sin datos sensibles |

Cómo se trata cada respuesta de ms-envios:

| Respuesta | Resultado | ¿Se reintenta? |
| --- | --- | --- |
| 2xx | `ACTUALIZADO` | No |
| 400 / 404 / 409 / 422 | `SIN_CAMBIO` (error permanente: datos inválidos, transición no aplica o ya aplicada) | No |
| 5xx, 429, 403, timeout | `ERROR_TEMPORAL` | Sí → DLQ al 3.er intento |

## Configuración (variables de entorno)

| Variable | Ejemplo | Origen |
| --- | --- | --- |
| `ENVIOS_API_URL` | `https://abc123.execute-api.us-east-1.amazonaws.com/prod` | Output de CloudFormation |
| `API_KEY` | (secreto) | Parámetro `ApiKeyValue` del stack |
| `SNS_TOPIC_ARN` | `arn:aws:sns:us-east-1:...:expressnow-notificaciones` | Recurso del stack |

La función usa el rol **LabRole** del AWS Academy Learner Lab, porque allí no se pueden crear roles IAM.
Memoria: 512 MB. Timeout: 30 s. El *visibility timeout* de la cola es 180 s (6 veces el timeout).

## Compilar y probar

```powershell
# Desde la raíz del repositorio (compila también los microservicios)
.\mvnw.cmd -pl fn-notificaciones -am clean package
# Resultado: fn-notificaciones\target\fn-notificaciones.jar
```

Las pruebas unitarias (`NotificacionHandlerTest`) usan dobles de ms-envios y SNS, así que no necesitan AWS.
Cubren: sincronización y notificación, estados que solo se notifican, 409 sin reintento, error temporal con
respeto del orden FIFO, JSON inválido y falla de SNS.

## Desplegar

El pipeline (`.github/workflows/ci-cd.yml`) lo hace automáticamente. Sube el jar a S3 y actualiza el stack
`infra/cloudformation/03-serverless.yml`.

Despliegue manual (AWS CLI con las credenciales del Learner Lab):

```bash
aws lambda update-function-code --function-name fn-notificaciones \
  --zip-file fileb://fn-notificaciones/target/fn-notificaciones.jar
```

## Probar en AWS

**1. Con un evento de ejemplo**: consola Lambda → `fn-notificaciones` → pestaña **Test** → pega el contenido de
`eventos/evento-sqs-en-ruta.json`. También se puede hacer por CLI:

```bash
aws lambda invoke --function-name fn-notificaciones \
  --payload fileb://fn-notificaciones/eventos/evento-sqs-en-ruta.json respuesta.json
cat respuesta.json   # {"batchItemFailures":[]}
```

**2. Flujo real**: registra un evento en ms-seguimiento a través del API Gateway (o ejecuta `pruebas/e2e.ps1`).
Después revisa:

* SQS → `expressnow-estados.fifo` → *Monitoring* (mensajes enviados y recibidos)
* CloudWatch → Log groups → `/aws/lambda/fn-notificaciones`
* Tu correo (primero hay que confirmar la suscripción a SNS)
* `GET /api/v1/envios/{id}`: el estado quedó sincronizado
