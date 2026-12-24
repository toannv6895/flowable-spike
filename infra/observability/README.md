# Observability: Prometheus + Alertmanager + OTLP

Trạng thái và thiết kế đầy đủ: `docs/observability-status.md`.

## Metrics (Prometheus scrape nội bộ)

App expose `GET /actuator/prometheus` trên cổng ứng dụng, nhưng chỉ
scrape nội bộ được phép (`PrometheusAccessFilter`):

- Đặt `PROMETHEUS_SCRAPE_TOKEN=<secret>` cho app (bắt buộc ở prod):
  mọi scrape phải gửi `Authorization: Bearer <secret>`.
- Không đặt token: chỉ peer loopback scrape được (dev/sidecar cùng
  host). Địa chỉ private trong VPC **không** được tin, vì sau ALB
  peer của request ngoài là IP private của ALB.
- Scrape bị chặn trả 404 JSON trung tính. `/actuator/health` và
  `/actuator/info` giữ nguyên cho ALB/ECS; không endpoint actuator
  nào khác được expose.

Chạy local (app trên host cổng 8080, hoặc sửa target trong
`prometheus.yml`):

```sh
cd infra/observability
printf '%s' "$PROMETHEUS_SCRAPE_TOKEN" > scrape-token   # git-ignored
docker compose up -d
# Prometheus http://127.0.0.1:19090  Alertmanager http://127.0.0.1:19093
```

Cả hai UI chỉ bind loopback (không có auth riêng, không publish).
Rule trong `rules.yml`: AppDown, tỉ lệ 5xx, p95 latency, heap JVM,
Hikari pool. `alertmanager.yml` mặc định bắn webhook về sink
loopback để kiểm chứng local — thay URL bằng receiver thật trước
khi dùng prod.

## Tracing (Micrometer + OTel, OTLP tắt mặc định)

Span vẫn được tạo để log có `traceId`/`spanId` và propagation W3C,
nhưng **export tắt mặc định**: không collector nào bị gọi khi chưa
bật tường minh.

```sh
OTLP_TRACING_EXPORT_ENABLED=true
OTLP_TRACES_ENDPOINT=http://<collector-noi-bo>:4318/v1/traces
TRACING_SAMPLING_PROBABILITY=0.1   # mặc định 0.1
```

Metrics OTLP cũng tắt mặc định (`OTLP_METRICS_EXPORT_ENABLED`,
`OTLP_METRICS_ENDPOINT`) vì metrics đi đường Prometheus scrape;
log OTLP tắt cứng (`management.logging.export.otlp.enabled=false`).

## Log correlation (MDC)

Mỗi dòng log console có `[app,traceId,spanId,correlationId,tenantId,job]`.
`correlationId` lấy từ `X-Request-Id` hợp lệ hoặc sinh UUID và echo
lại ở response header; `tenantId` từ tenant đã resolve. Async
(`applicationTaskExecutor`) truyền snapshot MDC và trả thread sạch;
`@Scheduled` (gồm SLA poller) chạy với correlation mới,
`job=scheduled`, không thừa hưởng tenant của request nào; SLA timer
gắn thêm `job=sla-timer*`, `slaTimerId`, `tenantId` của instance.
