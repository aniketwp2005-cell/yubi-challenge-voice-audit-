# Multi-stage deterministic build for VigilantVoice Audit Engine
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /app

COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
COPY tests ./tests
RUN mvn -B test package

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S audit && adduser -S audit -G audit
COPY --from=builder /app/target/voice-audit-engine-1.0.0.jar /app/voice-audit-engine.jar
COPY --from=builder /app/target/lib /app/lib
RUN mkdir -p /app/reports && chown -R audit:audit /app

USER audit
EXPOSE 8080

ENTRYPOINT ["java", "-XX:+UseG1GC", "-Xms256m", "-Xmx1024m", "-jar", "/app/voice-audit-engine.jar"]
CMD ["--calls", "100000", "--out-dir", "/app/reports"]
