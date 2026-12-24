# Observability — trạng thái (2026-12-24)

Nhánh `observability-otel-prometheus` trên main `2962998`.
Runbook vận hành: `infra/observability/README.md`.

## Trước

Chỉ `spring-boot-starter-actuator` với `health,info` expose; không
Micrometer registry, không tracing, không MDC nào được set (app-log
projection đọc `tenantId`/`correlationId` từ MDC nhưng luôn nhận
null), không Prometheus/Alertmanager.

## Đã làm

- **Tracing**: `spring-boot-starter-opentelemetry` (Micrometer
  Tracing + bridge OTel + OTLP exporter, bản do Boot 4.0.10 quản).
  Span/propagation W3C bật, sampling mặc định 0.1, **OTLP export
  tắt mặc định** (`OTLP_TRACING_EXPORT_ENABLED=false`); bật bằng
  env + `OTLP_TRACES_ENDPOINT`. Metrics OTLP và log OTLP cũng tắt
  mặc định (metrics đi Prometheus scrape).
- **Metrics**: `micrometer-registry-prometheus`, expose thêm đúng
  `prometheus` cạnh `health,info`; tag `application`, histogram
  `http_server_requests` cho rule p95. Scrape nội bộ:
  `PrometheusAccessFilter` — có `PROMETHEUS_SCRAPE_TOKEN` thì mọi
  scrape phải Bearer đúng token (so sánh constant-time); không có
  token chỉ loopback. Không tin dải private vì sau ALB peer của
  request ngoài là IP private của ALB. Health giữ trên cổng app
  cho ALB/ECS như cũ; `/actuator/prometheus` nằm trong OIDC
  public-paths để scrape bằng token không cần session, filter là
  cổng thật. Lưu ý: không bật `server.forward-headers-strategy`
  mà không xét lại rule loopback (khi đó token là bắt buộc).
- **MDC**: `RequestMdcFilter` (sau security + tenant filter) set
  `correlationId` (từ `X-Request-Id` đã sanitize, hoặc UUID, echo
  response header) và `tenantId`, restore map cũ ở `finally`.
  Log console in `[app,traceId,spanId,correlationId,tenantId,job]`.
  Async: decorator truyền snapshot vào `applicationTaskExecutor`
  (cả hai flavour executor/scheduler qua Boot customizer, không
  đổi pool sizing/concurrency), worker thread clear ở `finally`
  kể cả khi task ném exception hoặc tự bẩn MDC. Scheduled: mỗi
  run clear + correlation mới + `job=scheduled`, không thừa hưởng
  tenant/correlation của request hay job trước trên cùng thread
  scheduler. SLA: poller gắn `job=sla-timer-poll` + `slaTimerId`
  quanh từng timer, Flowable job handler gắn `job=sla-timer-job`,
  `onTimerFired` gắn `tenantId` của instance; tất cả restore sau
  khi xong. `@EnableAsync` bật cùng wiring này.
- **Alerting**: `infra/observability/` — `prometheus.yml`
  (scrape bằng credentials_file), `rules.yml` (AppDown, 5xx rate,
  p95 latency, heap, Hikari), `alertmanager.yml` (webhook,
  send_resolved), `docker-compose.yml` bind loopback cho
  Prometheus/Alertmanager. Webhook mặc định là sink loopback để
  kiểm chứng; prod phải thay receiver thật.
- **Kiến trúc**: code wiring ở app (composition root, root
  package như luật package-ownership), dependency assembly khai
  trong `tools/arch/generate-poms.py` APP_RUNTIME + exemption
  `declared-not-imported.tsv`, pom sinh lại bằng generator. SLA
  chỉ thêm `org.slf4j.MDC` (đã có slf4j) — không module/edge mới.

## Kiểm chứng

Xem báo cáo đợt thi công (test unit + integration, arch-gate,
chạy thật app cổng riêng + Prometheus/Alertmanager/OTLP sink,
alert bắn thật). Mục chưa làm/carry-over:

- Chưa có dashboard Grafana, chưa có collector OTLP thật trong
  infra Terraform (ECS sidecar/service discovery + SG cho scrape
  từ Prometheus task, secret token qua Secrets Manager) — cần
  quyết định hạ tầng riêng, không tự mở cloud spend.
- Receiver Alertmanager thật (chat/incident) chưa chốt.
- Flowable async executor (BPMN/CMMN job thường) chưa có MDC
  decorator riêng; chỉ SLA timer handler tự gắn/restore. Job
  thường chạy với MDC của thread executor (thường rỗng).
- Metrics nghiệp vụ riêng (SLA breach counter, queue depth theo
  tenant) chưa thêm; hiện có JVM/HTTP/Hikari/process mặc định.
