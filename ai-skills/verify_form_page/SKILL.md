# Verify Form and Page

## Scope and preflight

- Name the branch, the local copy, the remote head and whether the code is local only, pushed or merged before verifying anything. Verified local code is not on the remote until the head is confirmed after a push.

- Read the status document for this module and the latest evidence report before running checks, and treat their done, partial and not done lists as claims to re-verify, not as proof.

- Check the actual listening ports and free memory before starting any stack, because restarts can revive or kill services. Start only the services this verification needs and stop them afterwards, then confirm the ports are clean.

- State the layers you will verify up front, covering unit tests, HTTP API, generated XML or schema, real runtime execution and the browser UI, and name any sandbox limit that could block a layer before you start.

- Confirm the palette component count and grouping, search with and without accents, and that Form versus Page is chosen at create time with no type switching while editing.

- Check the minimal canvas where a component shows label and control only, detail appears in the right panel after selection, and the dashed twelve column grid, resize handles and span badge behave while dragging.

## Module checks

- Check the icon toolbar, gear settings drawer, eye preview, device widths, zoom, undo and redo, structure tree and the drag drop and JSON toggle, confirming JSON edits apply back to the canvas.

- Check page blocks for heading, text, KPI, chart, datatable, list, detail and filter bar on the twelve column grid, with per block datasource and polling.

- Check one text input for label, placeholder, tooltip and description in the builder, and the language combobox only in Work, until a UI dictionary exists.

## Browser UI evidence

- Test the finished UI batch in a real Chromium browser against the real backend, never against a mock, and capture numbered screenshots under the project evidence folder as proof.

- Count page errors during the browser run and report the count. A run with page errors is not a pass even when the screen looks right.

- Check the low text UI standard on every screen you touch, covering icon buttons with tooltips, grouped palette tiles, detail in the right panel only after selection, status shown as a colored dot and warnings as toasts instead of permanent banners.

- Check that panels scroll independently, the canvas keeps its width when panels collapse, and no panel breaks, overlaps or pushes the canvas off screen at the tested viewport.

- Send the key screenshots in chat with the report, because component tests cannot show a cramped canvas, broken palette, low contrast or duplicated controls.

## API and runtime evidence

- Submit a real task form through the runtime API and confirm server validation, outcome semantics, ignore validation and ignore payload behavior, and that an unavailable outcome is rejected.

- Verify each datasource kind the change touches, covering static, master data, service registry, data object and query, with backend pagination, filter, multi sort and export on datatables.

- Verify file upload, download, list and delete with tenant checks, and rich text sanitization including inside nested subforms.

- Report a real Service Registry call from an action or service button as BLOCKED in the sandbox when direct TCP is denied, with the exact check for the user machine, instead of claiming it passed.

- Open the form from a real Work task, a start form and a scope form, and confirm variables land where the process or case expects them.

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
