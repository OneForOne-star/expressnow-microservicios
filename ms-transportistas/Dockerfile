# =====================================================================
# ms-transportistas · Dockerfile multi-stage (EP3 · IE1)
#
#   Etapa 1 (build):   compila con Maven + JDK 21 y separa el .jar en capas.
#   Etapa 2 (runtime): solo JRE 21 sobre Alpine (~200 MB vs ~500 MB con JDK),
#                      usuario sin privilegios y healthcheck.
#
# Construir (desde la raíz del repo):
#   docker build -t expressnow/ms-transportistas:local ./ms-transportistas
# =====================================================================

# ---------- Etapa 1: compilación ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# 1) Solo el pom.xml: las dependencias quedan en una capa cacheada y no se
#    vuelven a descargar mientras el pom no cambie.
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline

# 2) Código fuente y empaquetado. Las pruebas se ejecutan en la etapa
#    "build-test" del pipeline CI/CD, por eso aquí se omiten.
#    Luego se separa el .jar en capas; mkdir garantiza que existan las 4
#    aunque alguna quede vacía (ej. snapshot-dependencies).
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests \
 && java -Djarmode=tools -jar target/ms-transportistas.jar extract --layers --launcher --destination extracted \
 && mkdir -p extracted/dependencies extracted/spring-boot-loader extracted/snapshot-dependencies extracted/application

# ---------- Etapa 2: ejecución ----------
FROM eclipse-temurin:21-jre-alpine AS runtime

ARG VCS_REF=local
LABEL org.opencontainers.image.title="ms-transportistas" \
      org.opencontainers.image.description="ExpressNow - ms-transportistas" \
      org.opencontainers.image.source="https://github.com/OneForOne-star/expressnow-microservicios" \
      org.opencontainers.image.revision=$VCS_REF

# Usuario sin privilegios (nunca ejecutar como root)
RUN addgroup -S expressnow && adduser -S -G expressnow -H -s /sbin/nologin app

WORKDIR /app

# Capas de Spring Boot, de la que menos cambia a la que más cambia:
# al modificar solo el código se reconstruye y sube únicamente la última.
COPY --from=build --chown=app:expressnow /workspace/extracted/dependencies/ ./
COPY --from=build --chown=app:expressnow /workspace/extracted/spring-boot-loader/ ./
COPY --from=build --chown=app:expressnow /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=app:expressnow /workspace/extracted/application/ ./

# Configuración por variables de entorno (sin credenciales dentro de la imagen)
ENV SERVER_PORT=8083 \
    TZ=America/Santiago \
    MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

USER app
EXPOSE 8083

# Liveness: el contenedor está vivo aunque la BD tenga una caída momentánea
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=4 \
  CMD ["sh", "-c", "wget -qO- http://127.0.0.1:${SERVER_PORT}/actuator/health/liveness | grep -q UP"]

# exec: Java queda como PID 1 y recibe SIGTERM (apagado ordenado en Swarm)
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
