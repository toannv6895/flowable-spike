# Verify BPMN

## Scope and preflight

- Name the branch, the local copy, the remote head and whether the code is local only, pushed or merged before verifying anything. Verified local code is not on the remote until the head is confirmed after a push.

- Read the status document for this module and the latest evidence report before running checks, and treat their done, partial and not done lists as claims to re-verify, not as proof.

- Check the actual listening ports and free memory before starting any stack, because restarts can revive or kill services. Start only the services this verification needs and stop them afterwards, then confirm the ports are clean.

- State the layers you will verify up front, covering unit tests, HTTP API, generated XML or schema, real runtime execution and the browser UI, and name any sandbox limit that could block a layer before you start.

- Confirm the palette type count and grouping in the browser and compare it with the modeling status document, naming any element that is modeling only because the OSS engine cannot execute it.

- Exercise the toolbar end to end in the browser, covering add node, connect, context pad append, duplicate, delete, undo, redo, zoom fit, lasso, align, distribute, auto layout, element search, minimap pan and the Canvas and XML toggle.

## Module checks

- Check subprocess and ad hoc subprocess containers, pool and lane assignment, message flow across pools, boundary events and bendpoint dragging, and confirm parent and lane survive a save and reload.

- Check diff between two server versions for the halo, badge, ghost deleted node and dimmed unchanged nodes, and confirm clicking a change focuses the node without relying on color alone.

- Check token simulation step, play, pause, reset, gateway path choice and the execution log, and state which parts run real script, DMN or service calls and which parts only walk the graph.

## Browser UI evidence

- Test the finished UI batch in a real Chromium browser against the real backend, never against a mock, and capture numbered screenshots under the project evidence folder as proof.

- Count page errors during the browser run and report the count. A run with page errors is not a pass even when the screen looks right.

- Check the low text UI standard on every screen you touch, covering icon buttons with tooltips, grouped palette tiles, detail in the right panel only after selection, status shown as a colored dot and warnings as toasts instead of permanent banners.

- Check that panels scroll independently, the canvas keeps its width when panels collapse, and no panel breaks, overlaps or pushes the canvas off screen at the tested viewport.

- Send the key screenshots in chat with the report, because component tests cannot show a cramped canvas, broken palette, low contrast or duplicated controls.

## API and runtime evidence

- Save a model through the API, export the XML, import it back and confirm node, edge, parent, lane, waypoint and extension reference counts are unchanged.

- Validate a deliberately broken model and confirm each problem is clickable and jumps to its node, and that warnings appear as toasts with a problem count badge instead of a permanent banner.

- Deploy and start a real process that covers script, DMN task, service task with mapping, user task with form and SLA reference, gateway branches, message catch and boundary timer, then complete tasks through the API and confirm each branch ends where expected.

- Correlate a message only when an execution waits for it and confirm the API returns a conflict when nothing waits.

- For compile on deploy elements such as link event, standard loop, multiple event, complex gateway, choreography and conversation overlay, confirm the stored XML keeps the standard form, the deployed form executes, and shapes outside the safe subset fail deploy with a clear 422 reason.

- Confirm a modeling only element blocks deploy with a clear reason instead of silently dropping the element.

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
