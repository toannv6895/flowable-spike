/**
 * Generic business schedule/calendar: RRULE recurrence, working calendar, idempotent occurrence dispatch with claim/lease, retry/DLQ.
 *
 * <p>Not responsible for: SLA clocks (sla), BPMN/CMMN timers (bpmn/cmmn), notification delivery (notification).
 *
 * <p>Tier: platform (index group: Vận hành nghiệp vụ). Adjacent modules are
 * reached through their {@code api} package only; this module's own
 * contract for other modules lives in {@code schedule.api}.
 */
package com.example.spike.schedule;
