# SLA pending signal — duplicate-effect suppression

Branch `sla-alo-duplicate-effect-20261224` on main `2962998`, merged onto main `6d48088`.
Own-decision design (no demo/docs parity claim): delivery stays
at-least-once, the duplicate database effect is suppressed.

## Windows closed

1. **Concurrent fast path + sweeper.** The afterCommit fast path
   (escalation action, BPMN/CMMN completion) now claims the same
   lease the sweeper claims with, before running its effect
   (`SlaPendingSignalService.claimFastPath`). A fast path slower
   than the stale threshold can no longer execute next to a
   sweeper replay: one conditional update wins, the loser stands
   down and audits `duplicateSuppressed claimStatus=...`
   (escalation) / logs and returns (completion). Mark-done is
   fenced by the lease; failure releases only the holder's lease
   so the sweeper replays at the stale threshold. The legacy
   unclaimed mark-done can no longer clear a live sweeper claim.
2. **Crash after effect, before mark-done.** Escalation consumers
   record an effect-ledger row (`sla_signal_effect`, V45) in the
   same transaction as the database effect — NOTIFY email-queue
   enqueue in `MlEscalationActionListener`, REASSIGN/RESOLVE
   Flowable task effect in `SlaAssignmentActionListener` — via
   `SlaSignalEffectLedger.executeOnce`. Replay finds the ledger
   row, suppresses the effect and audits `duplicateSuppressed`.
   An effect failure rolls the ledger row back, so the retry
   still executes. A lost concurrent race whose goal state
   already holds (assignee already the recipient, task already
   gone) converges to duplicate-suppressed success instead of
   FAILURE + retry. Audit details carry `dedupeKey=...`.
3. **Retention.** Effect-ledger rows live at least as long as a
   FAILED signal can be requeued (failed-retention window, swept
   by `SlaPendingSignalSweeper`); deleting one earlier would
   re-open the duplicate window on operator requeue.

## Honest limits

- Exactly-once covers the database effect (enqueue, reassign,
  complete). The SMTP wire send behind the queue row keeps the
  notification queue's own delivery semantics.
- Legacy/manual events without a dedupe key run untracked, as
  before.
- Completion stays idempotent per half; the claim removes the
  concurrent execution, replay remains safe.
- Migration is V45 (renumbered after core generic GD4
  landed V39-V42 on main c20845b and hub V43/V44 on main
  e6036af; originally V39 after GD3
  landed V38 on main 6d48088).
- Architecture baseline delta (measured exact): work->sla edge
  8 -> 9, crossModuleImports 949 -> 950, apiSurfaceSlaClasses
  13 -> 14, for the `SlaSignalEffectLedger` port.

## Evidence (EC2, PostgreSQL 17.12 container, fresh DB)

`SlaPendingSignalRacePgTest` (skipped without `PG_TEST_URL`),
full app on dev,postgres profiles, Flyway to V45, ddl validate:

- Claim race fast-path vs sweeper: 50 rounds x 8 threads,
  exactly one winner per round.
- Concurrent fast path + sweeper NOTIFY: 30 rounds x 8 threads,
  exactly one queued email per round, signal DONE.
- Crash-window NOTIFY (effect committed, no mark-done, lease
  expired, sweeper replay): still one email, DONE,
  duplicate-suppressed audit present.
- Concurrent REASSIGN / RESOLVE: 10 rounds x 8 threads each,
  one applied audit per round, goal state holds, replay
  suppressed.
- Failed effect (invalid recipient) leaves no ledger row; the
  same dedupe key then executes successfully.

Unit/module gates: SLA module 59/59, assignment consumer 5/5,
ArchitectureRatchetTest 3/3, app SLA targeted
(SlaHttp/SlaRuntime/SlaMultilevel/SlaTimerPoller) green.
