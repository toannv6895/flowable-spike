# Backend Spring Boot / Java 21. Frontend build rieng, deploy S3 + CloudFront.
# Maven multi-module (step 8b): pom COPY lines mirror the root pom
# <modules> list; regenerate when a module is added (tools/arch).
FROM maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /build

COPY pom.xml .
COPY app/pom.xml app/pom.xml
COPY modules/kernel/kernel/pom.xml modules/kernel/kernel/pom.xml
COPY modules/core/bpmn/pom.xml modules/core/bpmn/pom.xml
COPY modules/core/cmmn/pom.xml modules/core/cmmn/pom.xml
COPY modules/core/dmn/pom.xml modules/core/dmn/pom.xml
COPY modules/core/engineshared/pom.xml modules/core/engineshared/pom.xml
COPY modules/platform/action/pom.xml modules/platform/action/pom.xml
COPY modules/platform/allocation/pom.xml modules/platform/allocation/pom.xml
COPY modules/platform/assignment/pom.xml modules/platform/assignment/pom.xml
COPY modules/platform/audit/pom.xml modules/platform/audit/pom.xml
COPY modules/platform/comments/pom.xml modules/platform/comments/pom.xml
COPY modules/platform/content/pom.xml modules/platform/content/pom.xml
COPY modules/platform/dashboard/pom.xml modules/platform/dashboard/pom.xml
COPY modules/platform/datadictionary/pom.xml modules/platform/datadictionary/pom.xml
COPY modules/platform/datagraph/pom.xml modules/platform/datagraph/pom.xml
COPY modules/platform/dataobject/pom.xml modules/platform/dataobject/pom.xml
COPY modules/platform/datasource/pom.xml modules/platform/datasource/pom.xml
COPY modules/platform/decisionservice/pom.xml modules/platform/decisionservice/pom.xml
COPY modules/platform/eventregistry/pom.xml modules/platform/eventregistry/pom.xml
COPY modules/platform/expression/pom.xml modules/platform/expression/pom.xml
COPY modules/platform/form/pom.xml modules/platform/form/pom.xml
COPY modules/platform/history/pom.xml modules/platform/history/pom.xml
COPY modules/platform/identity/pom.xml modules/platform/identity/pom.xml
COPY modules/platform/ledger/pom.xml modules/platform/ledger/pom.xml
COPY modules/platform/masterdata/pom.xml modules/platform/masterdata/pom.xml
COPY modules/platform/notification/pom.xml modules/platform/notification/pom.xml
COPY modules/platform/org/pom.xml modules/platform/org/pom.xml
COPY modules/platform/page/pom.xml modules/platform/page/pom.xml
COPY modules/platform/query/pom.xml modules/platform/query/pom.xml
COPY modules/platform/recordmodel/pom.xml modules/platform/recordmodel/pom.xml
COPY modules/platform/recordstore/pom.xml modules/platform/recordstore/pom.xml
COPY modules/platform/report/pom.xml modules/platform/report/pom.xml
COPY modules/platform/schedule/pom.xml modules/platform/schedule/pom.xml
COPY modules/platform/search/pom.xml modules/platform/search/pom.xml
COPY modules/platform/secrets/pom.xml modules/platform/secrets/pom.xml
COPY modules/platform/security/pom.xml modules/platform/security/pom.xml
COPY modules/platform/serviceregistry/pom.xml modules/platform/serviceregistry/pom.xml
COPY modules/platform/sla/pom.xml modules/platform/sla/pom.xml
COPY modules/platform/web/pom.xml modules/platform/web/pom.xml
COPY modules/surface/businessapimodel/pom.xml modules/surface/businessapimodel/pom.xml
COPY modules/surface/design/pom.xml modules/surface/design/pom.xml
COPY modules/surface/governance/pom.xml modules/surface/governance/pom.xml
COPY modules/surface/hub/pom.xml modules/surface/hub/pom.xml
COPY modules/surface/inspect/pom.xml modules/surface/inspect/pom.xml
COPY modules/surface/testmodel/pom.xml modules/surface/testmodel/pom.xml
COPY modules/surface/usermodel/pom.xml modules/surface/usermodel/pom.xml
COPY modules/surface/work/pom.xml modules/surface/work/pom.xml
COPY modules/surface/workspaceapp/pom.xml modules/surface/workspaceapp/pom.xml
RUN mvn -B -q dependency:go-offline

COPY modules ./modules
COPY app ./app
RUN mvn -B -q -pl app -am package -DskipTests

FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
WORKDIR /app

# git CLI: app-level governance repositories (local bare + remote seam)
RUN apk add --no-cache git \
    && addgroup -S app && adduser -S app -G app \
    && mkdir -p /tmp/form-files \
    && chown -R app:app /app /tmp/form-files

COPY --from=build /build/app/target/*.jar /app/app.jar

USER app
# Fail-closed deploy default (L60): forgetting SPRING_PROFILES_ACTIVE
# must boot prod guards, never the dev stack.
ENV SPRING_PROFILES_ACTIVE=prod
EXPOSE 8080

# Health check cua ECS/ALB goi /actuator/health (can them actuator o app).
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
