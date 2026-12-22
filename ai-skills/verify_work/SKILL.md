# Verify Work

## Scope and preflight

- Name the branch, the local copy, the remote head and whether the code is local only, pushed or merged before verifying anything. Verified local code is not on the remote until the head is confirmed after a push.

- Read the status document for this module and the latest evidence report before running checks, and treat their done, partial and not done lists as claims to re-verify, not as proof.

- Check the actual listening ports and free memory before starting any stack, because restarts can revive or kill services. Start only the services this verification needs and stop them afterwards, then confirm the ports are clean.

- State the layers you will verify up front, covering unit tests, HTTP API, generated XML or schema, real runtime execution and the browser UI, and name any sandbox limit that could block a layer before you start.

- Check the inbox candidate filtering, claim and complete flow, and that secondary actions sit in the overflow menu with the SLA state as a colored dot and tooltip.

- Open a task form, a start form and a scope form from Work and confirm the language combobox changes labels without changing stored data.

## Module checks

- Check the case view stage, task and milestone states, the user event and discretionary quick menus, and the process view history and audit depth that exists today.

- Check identity display as avatar with status dot and confirm tenant, user and groups editing stays behind the popover.

## Browser UI evidence

- Test the finished UI batch in a real Chromium browser against the real backend, never against a mock, and capture numbered screenshots under the project evidence folder as proof.

- Count page errors during the browser run and report the count. A run with page errors is not a pass even when the screen looks right.

- Check the low text UI standard on every screen you touch, covering icon buttons with tooltips, grouped palette tiles, detail in the right panel only after selection, status shown as a colored dot and warnings as toasts instead of permanent banners.

- Check that panels scroll independently, the canvas keeps its width when panels collapse, and no panel breaks, overlaps or pushes the canvas off screen at the tested viewport.

- Send the key screenshots in chat with the report, because component tests cannot show a cramped canvas, broken palette, low contrast or duplicated controls.

## API and runtime evidence

- Start a case and a process through the API, complete tasks with and without forms, correlate messages and trigger user events, confirming each state change in Work matches the API response.

- Confirm permission and security policy enforcement on start, trigger and plan actions, expecting 403 for a group outside the policy and a clear block when the policy is undefined.

- Name content, comment, mention and notification surfaces as not done unless they exist and are proven in the browser.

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
