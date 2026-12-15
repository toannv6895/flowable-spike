# Evidence browser Channel/Event (15/12/2026)

Chromium headless local, backend cổng 18082, frontend cổng 15173
(`VITE_API_TARGET=http://127.0.0.1:18082`). Kết quả 10 PASS / 0 FAIL,
chi tiết trong `MANIFEST.json`. PNG là evidence local — snapshot push qua
connector không đẩy được PNG nên chỉ `MANIFEST.json` + README này lên GitHub.

- `01-events-list.png` — tab Event & Channel, seed events + DEPLOYED
- `02-event-deployed.png` — tạo + deploy event qua UI
- `03-channel-kafka-blocked.png` — seed channels, Kafka test-connection BLOCKED
- `04-mapping-snippet.png` — mapping XML snippet
- `05-publish-audit.png` — publish internal RECEIVED + audit

BLOCKED (không giả PASS): outbound webhook mạng thật và broker thật
Kafka/RabbitMQ/JMS trong sandbox; xem `docs/channel-event-status.md`.
