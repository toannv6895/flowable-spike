# Test army rules — reference map

Single detailed source (do not fork rules into skills):
`~/workspace/goals/flowable-enterprise-full-parity-reimplementation/files/flowable-parity/ui-style-guide-doi-quan-qa.md`

| Guide section | Rule |
|---|---|
| §5.3 | Shell rules: separation, alignment, orphan actions, locale two groups |
| §7 | Five reported-state invariants, mandatory, violation defaults major in scope |
| §8 | Visual probes: one-item state, guessable icons, visible frames |
| §9–§10 | Pipeline speedup, frozen standards, severity gate, checkpoint/recovery |
| §11–§12 | Form/Page per-element and cross-element matrices |
| §13 | Design-system consistency, fix at shared layer |
| §14 | Ledger single source of truth, regression tests, vote only disputed, heavy-job token, automated scans |
| §15 | Coverage traceability with denominator, persona journeys, demo differential, seeded fault, independent review, non-functional gate, root-cause taxonomy |
| §16 | 35 items: risk budget, stop rule, exploratory charter, fuzz, contract/concurrency tests, fake clock, tenants, snapshots, scorecard, decision log |
| §17 | Error dictionary, lookup-first gate, hypothesis proven red/green |
| §18 | Two lanes fast/assurance, blind fresh scan, audit sampling, aged carry-over, rule table for high-variant-density classes |
| §19 | Scope gate: research before filing, major only in Flowable Enterprise parity + project scope, exotic crafted input passes on clear consistent rejection |
| §20 | Adversarial charter: research dossier, actor model, equivalence classes, oracle, scoring, budget/stop, real seed corpus |

Mechanisms (reference by path; never copy live finding/dictionary data into a skill):
`~/workspace/goals/flowable-enterprise-full-parity-reimplementation/hidden_files/test-army/mechanisms/`

- Ledger: `findings.jsonl`, `ledger-schema.json`, `validate_ledger.py`, `ledger_stats.py`
- Error dictionary: `error-dictionary/lookup.py`, `error-dictionary/test_lookup.py`
- Scans/probes: `scan_ui.py`, `contrast.py`, `invariant_probe.py`, `test_scanners.py`
- Heavy-job token: `token.py` (realistic RAM threshold, heap cap, wait over 15 min switches to light work)
- Coverage: `coverage-matrix.csv`, `coverage_stats.py`
- Rule table: `model-reference-rules.csv`, `model-reference-rules-README.md`, `gen_model_reference_tests.py`
- Prompts/templates/fixtures: `prompts/`, `templates/`, `fixtures/`
- Charter write-up: `~/workspace/proactivity/afternoon-2026-12-22/qa-doi-khang-co-charter.md`

Update rule: when a rule changes, edit the guidebook first, then the compact skill text and this map in the same pass, and verify with skill search.
