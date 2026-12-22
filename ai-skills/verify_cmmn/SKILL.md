# Verify CMMN

## Scope and preflight

- Name the branch, the local copy, the remote head and whether the code is local only, pushed or merged before verifying anything. Verified local code is not on the remote until the head is confirmed after a push.

- Read the status document for this module and the latest evidence report before running checks, and treat their done, partial and not done lists as claims to re-verify, not as proof.

- Check the actual listening ports and free memory before starting any stack, because restarts can revive or kill services. Start only the services this verification needs and stop them afterwards, then confirm the ports are clean.

- State the layers you will verify up front, covering unit tests, HTTP API, generated XML or schema, real runtime execution and the browser UI, and name any sandbox limit that could block a layer before you start.

- Confirm the palette type count and grouping in the browser, covering stage, plan fragment, human, process, case, decision, service, script and HTTP tasks, user, timer, signal and variable event listeners, milestone and case file item.

- Check stage and plan fragment containers by dragging nodes in and out, and confirm parent changes survive save, export and import, including discretionary items inside a planning table.

## Module checks

- Check entry and exit sentries as dashed edges with the diamond marker, the standard event and condition in properties, and completion condition generating an exit sentry.

- Check decorators for repeatable, required, manual activation, discretionary and non blocking, plus applicability rule, completion neutral rule and case roles in properties and XML.

- Check diff, minimap, element search, auto layout and case simulation with trigger, step and log, matching the BPMN editor standard.

## Browser UI evidence

- Test the finished UI batch in a real Chromium browser against the real backend, never against a mock, and capture numbered screenshots under the project evidence folder as proof.

- Count page errors during the browser run and report the count. A run with page errors is not a pass even when the screen looks right.

- Check the low text UI standard on every screen you touch, covering icon buttons with tooltips, grouped palette tiles, detail in the right panel only after selection, status shown as a colored dot and warnings as toasts instead of permanent banners.

- Check that panels scroll independently, the canvas keeps its width when panels collapse, and no panel breaks, overlaps or pushes the canvas off screen at the tested viewport.

- Send the key screenshots in chat with the report, because component tests cannot show a cramped canvas, broken palette, low contrast or duplicated controls.

## API and runtime evidence

- Save through the API, export the CMMN XML, import it back and confirm node, sentry, parent and planning table nesting counts are unchanged, with nested planning groups kept instead of flattened.

- Deploy and start a real case, trigger the user event through the API, confirm the human task activates, plan a discretionary item, submit its form and confirm the decision task completes and the milestone is achieved.

- Confirm applicability rules filter discretionary items and block planning with a conflict when the rule fails, and that case roles block an unauthorized trigger with 403.

- Confirm process and decision tasks resolve their external references at deploy, including the default tenant fallback, and that a missing reference warns at validate time instead of failing silently at runtime.

- Open the Work case view and confirm stage, task and milestone states plus the user event and discretionary quick menus match the runtime state.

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

## Rule UI

- Không ghi giải thích implement vào design/UI (vd "Config đầy đủ (như Diagram)"); chỉ nhãn ngắn/icon/tooltip nghiệp vụ ngắn.
- Kiểm chứng parity dữ liệu giữa các mode: cùng tên trường, cùng giá trị, sửa ở mode này chuyển mode kia thấy ngay, XML round-trip không mất metadata.

## Test army rules

- Follow the multi agent QA verification skill for lanes, scope gate, adversarial charter, voting and finding closure, and the parity and editor verification skill for the five reported state invariants, visual probes, matrices and design system checks. Do not restate those rules in this module skill.
- File major only for in scope defects researched against Flowable Enterprise, the governing standard and project scope; out of scope crafted input passes when validation rejects it clearly and consistently.
- Detailed source: `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/files/flowable-parity/ui-style-guide-doi-quan-qa.md`. Mechanisms by path: `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/hidden_files/test-army/mechanisms`.
