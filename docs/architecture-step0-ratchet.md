# Architecture step 0 — dependency ratchet (2026-12-22)

First step of the modular-monolith roadmap (architect audit 2026-12-22):
freeze today's coupling so it can only decrease, before any extraction.
No production code was refactored in this step.

## What is enforced

`ArchitectureRatchetTest` (pure JUnit, no new dependency) scans
`src/main/java/com/example/spike` and compares the import graph against
`src/test/resources/architecture-baseline.txt`:

- No new module-to-module edge.
- No existing edge above its baseline import count.
- No new internal-layer import (`infrastructure` / `domain` / `engine` /
  `application` of another module), and no count above baseline.
- No new bidirectional module pair (cycle).
- Totals (`crossModuleImports`, `internalLayerImports`,
  `apiOwnInfrastructureImports`) at or below baseline.

Hard contract rules with no baseline allowance:

- Every module except `auditmirror` and `security` exposes an `api`
  package — the module's public contract door.
- No `api` class imports another module's `infrastructure` internals.

## Baseline at freeze (2026-12-22)

32 modules, 660 cross-module imports, 198 module edges, 31 bidirectional
pairs, 483 internal-layer imports, 6 `api` → own-`infrastructure` imports.
Heaviest edges: `identity->org` 20, `form->content` 14,
`identity->serviceregistry` 14, `modeling->decisionservice` 14,
`sla->platform` 14.

## Rules for changing the baseline

- Reducing coupling: never needs a baseline change; regenerate the baseline
  downward at the end of each extraction step so the gain is locked in.
- Raising any count or adding an edge: requires architect review and a
  written justification in the change. The test failure message names the
  exact edge that grew.
- New module: must ship an `api` package and add its edges to the baseline
  through the same review.

## Next steps (roadmap, not done here)

1. Extract shared kernel from `serviceregistry` (headers, errors, context).
2. Data Object / Dictionary / Master Data behind `api` contracts.
3. Service Registry connector contract; break `content<->form` and
   `form<->page/work` cycles; SLA event-driven; split `platform`;
   core BPMN/CMMN/DMN last; Maven multi-module enforcement at the end.
   Each step: contract tests + ratchet baseline regenerated downward +
   architect re-measure.
