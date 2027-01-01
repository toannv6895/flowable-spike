# flowable-spike

Low-code application platform + process (Design / Work / Inspect-Hub
parity reimplementation on Flowable Community), modular monolith:
Spring Boot backend (`modules/{kernel,core,platform,surface}` + `app`
assembly), React frontend (`frontend/`).

## Start here
- Architecture rules: `docs/architect-rules.md`
- Config, env inventory, bootstrap secrets, rotation:
  `docs/config-and-secrets-runbook.md`
- Local/EC2 pipeline (no GitHub CI by owner decision):
  `ci/README.md`, `ci/pipeline.sh`
- Backup/restore: `docs/backup-restore-runbook.md`

## Gates (local, fail-closed)
- `ci/pipeline.sh` — full local/EC2 pipeline; `TEST_TIER=release`
  is the release gate and cannot be downgraded by env.
- `ci/quality-ratchet.py` — quality/architecture debt ratchet
  (zero-test modules, god files, raw fetch, unbounded executors,
  literal/axe/round-trip coverage); baseline in
  `ci/quality-ratchet-baseline.json`, seeded tests
  `ci/test_quality_ratchet.py`. Decision packet cache/pipeline:
  `docs/cache-pipeline-decisions-t6.md`.
- `ci/credential-scan.py`, `ci/supplychain-gate.py`,
  `ci/bundle-budget.py` — see `docs/config-and-secrets-runbook.md`.
- Opt-in pre-push trigger: `ci/install-hooks.sh`.

## Profiles
`dev` is the local/test default profile only. The Docker image
defaults to `prod`; production refuses to start with dev identity,
an insecure session cookie, no session encryption key reference, or
no audit diff HMAC key (see runbook).
