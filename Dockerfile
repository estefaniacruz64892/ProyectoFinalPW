# syntax=docker/dockerfile:1
# Imagen para Railway (o cualquier host con Docker). Las pruebas usan PostgreSQL embebido y se
# ejecutan en local/CI (./mvnw verify); aqui solo se empaqueta el JAR.

# ---------- Etapa de construccion ----------
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /build

# Capa cacheable: solo se invalida si cambian el wrapper o el pom
COPY mvnw pom.xml ./
COPY .mvn .mvn
# Por si el wrapper llegara con finales de linea CRLF
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
RUN ./mvnw -B -q dependency:go-offline

COPY src src
RUN ./mvnw -B -q package -DskipTests

# ---------- Etapa de ejecucion ----------
FROM eclipse-temurin:21-jre-noble
RUN groupadd --system tizaia && useradd --system --gid tizaia --home-dir /app --shell /usr/sbin/nologin tizaia
WORKDIR /app
COPY --from=build --chown=tizaia:tizaia /build/target/tizaia.jar /app/tizaia.jar
USER tizaia

# Dentro del contenedor debe escuchar en todas las interfaces; Railway define PORT.
ENV TIZA_SERVER_ADDRESS=0.0.0.0 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/tizaia.jar"]
