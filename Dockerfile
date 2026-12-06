# syntax=docker/dockerfile:1

# ===== Etapa 1: build com o Maven Wrapper do projeto =====
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# Dependências primeiro: a camada fica em cache enquanto o pom.xml não muda
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -ntp -q dependency:go-offline

COPY src/ src/
# Os testes rodam no CI; a imagem só empacota
RUN ./mvnw -B -ntp -q package -DskipTests \
    && java -Djarmode=tools -jar target/auditpay-ai-*.jar extract --layers --launcher --destination /workspace/extracted

# ===== Etapa 2: runtime enxuto (só JRE), usuário sem privilégios =====
FROM eclipse-temurin:21-jre
WORKDIR /app

RUN groupadd --system auditpay && useradd --system --gid auditpay --no-create-home auditpay

# Camadas da mais estável para a mais volátil: um build que só muda o código reaproveita as de dependências
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./

USER auditpay
EXPOSE 8080

# Respeita o limite de memória do container
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
