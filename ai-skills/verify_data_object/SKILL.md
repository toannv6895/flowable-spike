# Verify Data Object

## Scope and preflight

- Name the branch, the local copy, the remote head and whether the code is local only, pushed or merged before verifying anything. Verified local code is not on the remote until the head is confirmed after a push.

- Read the status document for this module and the latest evidence report before running checks, and treat their done, partial and not done lists as claims to re-verify, not as proof.

- Check the actual listening ports and free memory before starting any stack, because restarts can revive or kill services. Start only the services this verification needs and stop them afterwards, then confirm the ports are clean.

- State the layers you will verify up front, covering unit tests, HTTP API, generated XML or schema, real runtime execution and the browser UI, and name any sandbox limit that could block a layer before you start.

- Check the dictionary, object and master data panels in the Design shell, naming JSON editors as partial until structured editors exist.

- Check autocomplete and picker surfaces fed by master data and data objects inside a real form.

## Module checks



## Browser UI evidence

- Test the finished UI batch in a real Chromium browser against the real backend, never against a mock, and capture numbered screenshots under the project evidence folder as proof.

- Count page errors during the browser run and report the count. A run with page errors is not a pass even when the screen looks right.

- Check the low text UI standard on every screen you touch, covering icon buttons with tooltips, grouped palette tiles, detail in the right panel only after selection, status shown as a colored dot and warnings as toasts instead of permanent banners.

- Check that panels scroll independently, the canvas keeps its width when panels collapse, and no panel breaks, overlaps or pushes the canvas off screen at the tested viewport.

- Send the key screenshots in chat with the report, because component tests cannot show a cramped canvas, broken palette, low contrast or duplicated controls.

## API and runtime evidence

- Run definition versioning and validation through the HTTP API, covering nested object, array, enum and content item shapes with recursive errors.

- Run instance create, search, pagination, external id lookup and reference links to process and case instances, with tenant and group authorization expecting 404 across tenants.

- Verify a service backed object resolves through Service Registry and a shared BPMN and CMMN data object task reads and writes the same instance.

- Verify master data import replace and merge, sort, favorite and autocomplete, and name scheduled auto import and indexed search as not done unless proven.

## Regression and report

- Report PASS, FAIL and BLOCKED as separate counts with the exact test counts, commands and live checks behind each one, and never fold a blocked check into a passing count.

- Separate done, partial, blocked and not done in the report, and name every partial plainly instead of presenting a stored property or a compile step as native runtime support.

- Label each parity claim as observed in the reference product, read in its documentation, inferred or an own design decision, and never present an inference as verified parity.

- Name the branch and commit in the report, keep local only, approval pending, approval timed out, pushed and merged as separate states, and confirm the remote head after any push.

- Update the module status document with the new evidence, test counts and remaining partials, and note that evidence PNG files stay local because the snapshot push cannot carry binary files.

- Answer the user in Vietnamese with the status first and the detail after, and offer a short set of concrete next steps.

## Available connectors

- Use `muse.connector_search` to find other connectors and `muse.skill_search` to find related skills.

- If nothing here fits, look on the web for a maintained API or MCP server and set it up with [Custom Connectors and MCPs](/opt/muse/skills/custom-connector-setup/SKILL.md), or build a custom connector.

## Test army rules

- Follow the multi agent QA verification skill for lanes, scope gate, adversarial charter, voting and finding closure, and the parity and editor verification skill for the five reported state invariants, visual probes, matrices and design system checks. Do not restate those rules in this module skill.
- File major only for in scope defects researched against Flowable Enterprise, the governing standard and project scope; out of scope crafted input passes when validation rejects it clearly and consistently.
- Detailed source: `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/files/flowable-parity/ui-style-guide-doi-quan-qa.md`. Mechanisms by path: `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/hidden_files/test-army/mechanisms`.
