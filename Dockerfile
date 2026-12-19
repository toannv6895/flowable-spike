# Backend Spring Boot / Java 21. Frontend build rieng, deploy S3 + CloudFront.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# git CLI: app-level governance repositories (local bare + remote seam)
RUN apk add --no-cache git \
    && addgroup -S app && adduser -S app -G app \
    && mkdir -p /tmp/form-files \
    && chown -R app:app /app /tmp/form-files

COPY --from=build /build/target/*.jar /app/app.jar

USER app
EXPOSE 8080

# Health check cua ECS/ALB goi /actuator/health (can them actuator o app).
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
