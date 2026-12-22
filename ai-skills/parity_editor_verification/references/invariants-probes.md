# Invariants and probes — reference map

Single detailed source (do not fork rules into skills):
`~/workspace/goals/flowable-enterprise-full-parity-reimplementation/files/flowable-parity/ui-style-guide-doi-quan-qa.md`

## Five reported-state invariants (guide §7)

Report pass, fail or blocked per invariant on every surface:

1. Validate ⇔ deployable/runnable, both directions.
2. Response ⇔ effect exactly once, with audit; error responses have no silent side effect; retry/double-click does not repeat.
3. Save ⇔ read-back intact (long, unicode, nested values; silent truncation is data loss).
4. Fail-closed tenant/permission on every verb and endpoint.
5. No silent overwrite without expected version.

In-scope violation defaults to major, assurance lane. Out-of-scope crafted input passes when validation rejects it clearly and consistently (guide §19).

## Visual probes (guide §8) and shell rules (§5.3)

- One-item and short-list states beside many-items; scroll cue/overlay must not wash out the only item.
- Icon and overflow-menu contents guessable without hover; aria-label is not a pass.
- Region frames visible to the eye; measured-but-invisible border counts as absent.
- Four-side alignment measured, deviations reported with numbers; no orphan/duplicate actions; no single-item root breadcrumb; locale exactly two groups; search placeholder states scope; total only with pager; centred loading; overflow menu named for its contents.

## Matrices and design system (guide §11–§13)

- Per-element matrix: create, configure/style, binding/defaults server-side, validation incl. tampered values, conditional visibility, real submission, overflow/narrow viewport; dangerous combinations separately; checkpoint by group.
- Cross-element matrix: condition chains, dependent choices, calculated fields, cross-field validation, actions/events, tables/subforms, dangling/cyclic references; absent interactions marked absent.
- Design system: every interactive element on shared component/token style; automated scan counts raw controls and competing scrollbar/button styles; one primary colour; contrast on actual backgrounds; fix at shared layer; before/after screenshots.

Mechanism scanners/probes by path (never copy live data into a skill):
`~/workspace/goals/flowable-enterprise-full-parity-reimplementation/hidden_files/test-army/mechanisms/`
(`scan_ui.py`, `contrast.py`, `invariant_probe.py`, `test_scanners.py`)
