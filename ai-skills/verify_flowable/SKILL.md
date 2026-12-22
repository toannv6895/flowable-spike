# Verify Flowable

## Scope and preflight

- Name the branch, the local copy, the remote head and whether the code is local only, pushed or merged before verifying anything. Verified local code is not on the remote until the head is confirmed after a push.

- Read the status document for this module and the latest evidence report before running checks, and treat their done, partial and not done lists as claims to re-verify, not as proof.

- Check the actual listening ports and free memory before starting any stack, because restarts can revive or kill services. Start only the services this verification needs and stop them afterwards, then confirm the ports are clean.

- State the layers you will verify up front, covering unit tests, HTTP API, generated XML or schema, real runtime execution and the browser UI, and name any sandbox limit that could block a layer before you start.

- Map the request to module skills before running anything, using verify_bpmn, verify_cmmn and verify_dmn for modeling, verify_event and verify_channel for Event Registry, verify_form_page for form and page, verify_design_shell for the shell, verify_work for runtime work UI, verify_sla, verify_service_registry, verify_data_object and verify_app_package for their modules.

- Run every module skill the change touches, not only the module that was edited, because editors share the shell, the lock and save all registry, the identity stand in and the tenant scoping.

## Module checks

- For a full regression, run all twelve module skills and state plainly that no single earlier batch test substitutes for the combined run.

- Keep one shared stack lifecycle for the whole run, starting backend and frontend once, verifying every module against it, then stopping it and confirming ports 8080 and 5173 are clean.

- Combine module results without averaging them away, keeping each module PASS, FAIL and BLOCKED count visible beside the total.

- Flag cross module breaks explicitly, such as a form reference that no longer resolves from a BPMN user task or an event that no longer triggers a CMMN listener.

## Browser UI evidence

- Test the finished UI batch in a real Chromium browser against the real backend, never against a mock, and capture numbered screenshots under the project evidence folder as proof.

- Count page errors during the browser run and report the count. A run with page errors is not a pass even when the screen looks right.

- Check the low text UI standard on every screen you touch, covering icon buttons with tooltips, grouped palette tiles, detail in the right panel only after selection, status shown as a colored dot and warnings as toasts instead of permanent banners.

- Check that panels scroll independently, the canvas keeps its width when panels collapse, and no panel breaks, overlaps or pushes the canvas off screen at the tested viewport.

- Send the key screenshots in chat with the report, because component tests cannot show a cramped canvas, broken palette, low contrast or duplicated controls.

- Check the Design shell navigation, model tabs and quick search once for the combined run, then let each module skill cover its own editor surface.

- Capture one screenshot per module surface that changed, numbered in sequence, instead of reusing screenshots from an earlier run.

## API and runtime evidence

- Run the backend test suite and the frontend test suite once for the combined run and cite both counts, then add the targeted module tests each skill names.

- Verify tenant isolation and permission failures at the HTTP layer for at least one endpoint per touched module, expecting 404 across tenants and 403 without the required group.

## Regression and report

- Report PASS, FAIL and BLOCKED as separate counts with the exact test counts, commands and live checks behind each one, and never fold a blocked check into a passing count.

- Separate done, partial, blocked and not done in the report, and name every partial plainly instead of presenting a stored property or a compile step as native runtime support.

- Label each parity claim as observed in the reference product, read in its documentation, inferred or an own design decision, and never present an inference as verified parity.

- Name the branch and commit in the report, keep local only, approval pending, approval timed out, pushed and merged as separate states, and confirm the remote head after any push.

- Update the module status document with the new evidence, test counts and remaining partials, and note that evidence PNG files stay local because the snapshot push cannot carry binary files.

- Answer the user in Vietnamese with the status first and the detail after, and offer a short set of concrete next steps.

## Test army rules

- Route squad process, lanes, scope gate and adversarial charter to the multi agent QA verification skill, and invariants, visual probes, matrices and design system checks to the parity and editor verification skill, instead of restating those rules per module.
- Apply the scope gate on every module: major only for defects inside Flowable Enterprise parity scope and current project scope or real risk to in scope users, researched before filing. Out of scope crafted input passes when validation rejects it clearly and consistently; do not chase variants.
- The QA guidebook is the single detailed source: `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/files/flowable-parity/ui-style-guide-doi-quan-qa.md`. Mechanism scripts and schemas are referenced by path from `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/hidden_files/test-army/mechanisms`, never copied with live data.

## Available connectors

- Use `muse.connector_search` to find other connectors and `muse.skill_search` to find related skills.

- If nothing here fits, look on the web for a maintained API or MCP server and set it up with [Custom Connectors and MCPs](/opt/muse/skills/custom-connector-setup/SKILL.md), or build a custom connector.

## Rule UI

- Không ghi giải thích implement vào design/UI (vd "Config đầy đủ (như Diagram)"); chỉ nhãn ngắn/icon/tooltip nghiệp vụ ngắn.
- Kiểm chứng parity dữ liệu giữa các mode: cùng tên trường, cùng giá trị, sửa ở mode này chuyển mode kia thấy ngay, XML round-trip không mất metadata.
