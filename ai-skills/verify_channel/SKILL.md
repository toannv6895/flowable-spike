# Verify Channel

## Scope and preflight

- Name the branch, the local copy, the remote head and whether the code is local only, pushed or merged before verifying anything. Verified local code is not on the remote until the head is confirmed after a push.

- Read the status document for this module and the latest evidence report before running checks, and treat their done, partial and not done lists as claims to re-verify, not as proof.

- Check the actual listening ports and free memory before starting any stack, because restarts can revive or kill services. Start only the services this verification needs and stop them afterwards, then confirm the ports are clean.

- State the layers you will verify up front, covering unit tests, HTTP API, generated XML or schema, real runtime execution and the browser UI, and name any sandbox limit that could block a layer before you start.

- Check the channel editor for transport switching between internal, REST and broker types, and confirm advanced fields such as topic pattern, partition and offset, group, concurrency and retry appear only for the transport that needs them.

- Check that broker enable flags default to off and the UI shows the configuration only or blocked state plainly instead of implying a live connection.

## Module checks

- Check secret references use the secret scheme only and that no secret value appears in the UI, the API response, logs or screenshots.

- Check creating a channel model in the Design shell also creates its definition with the right transport seed.

## Browser UI evidence

- Test the finished UI batch in a real Chromium browser against the real backend, never against a mock, and capture numbered screenshots under the project evidence folder as proof.

- Count page errors during the browser run and report the count. A run with page errors is not a pass even when the screen looks right.

- Check the low text UI standard on every screen you touch, covering icon buttons with tooltips, grouped palette tiles, detail in the right panel only after selection, status shown as a colored dot and warnings as toasts instead of permanent banners.

- Check that panels scroll independently, the canvas keeps its width when panels collapse, and no panel breaks, overlaps or pushes the canvas off screen at the tested viewport.

- Send the key screenshots in chat with the report, because component tests cannot show a cramped canvas, broken palette, low contrast or duplicated controls.

## API and runtime evidence

- Send a REST webhook with a valid API key and signature, then with a wrong key and a wrong signature, and confirm only the valid call publishes the event.

- Verify each broker adapter at the level the sandbox allows, proving JMS end to end when embedded, and reporting Kafka or RabbitMQ as BLOCKED with the exact gate or command for the user machine or CI when the cluster cannot start here.

- Confirm outbound channel delivery, test connection results and listener lifecycle on deploy and undeploy, with audit entries for each.

- Name AWS, email and Camel channel types as not done unless they are implemented and proven, never implying Enterprise channel parity from the editor alone.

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
