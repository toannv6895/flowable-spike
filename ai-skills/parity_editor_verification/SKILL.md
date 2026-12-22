# Parity and Editor Verification

## Check concepts against the reference before building

- Check for existing project specific verify skills with `muse.skill_search` before inventing checks, and follow the module skill that matches the change instead of a generic pass.

- Distinguish neighbouring concepts in the reference product before designing, such as separate model types or a registry versus a channel, and state which one the work covers and which one it does not.

- Check ordinary real world variants beside the default case, such as split working hours or a lunch break, before locking a preset, calendar or workflow rule.

- Label each parity claim as observed in the reference, read in its documentation, inferred or your own design decision, and never present an inference or your own choice as verified parity.

- Label the provenance of every item in a feature list separately from its evidence, as reference product, governing standard, competitor product, underlying engine limit or your own extension, and flag shallow researched items yourself, because a blended list reads as a parity claim the user then has to unpick.

- Inventory elements and properties against the governing standard and the reference before claiming completeness, and separate palette breadth from per element property and runtime semantics depth, since a type count alone is not standard conformance.

- Map a borrowed competitor concept onto the standard domain term and the existing model field before building it, and borrow the feature without importing the competitor vocabulary into labels.

- Check a new surface name for borrowed reference product naming before building on it, and rename it across the UI, API and documents together when a clean room name is chosen.

- Map where a new module plugs into the existing editors, runtime and related modules before calling it integrated, and name the surfaces that are still standalone or placeholder.

- Test linked modules together at runtime when the reference session permits writing, following one item through every connected editor and runtime surface, then clean up the test data and keep that permission scoped to the session that granted it.

- Treat a standing write permission for one named reference site as settled for later batches on that site instead of asking again each time, and still prefer self created test data, clean up after the probe and record any residue, without carrying the permission to another site.

- Revalidate a remaining items list before building from it, explain in plain terms what each item is and whether it is still worth doing now, and recommend doing, deferring or dropping it, because an old not done list is not an order and later work may have changed its value.

## Choose libraries by spike and exit cost

- Compare candidate libraries on license including attribution or watermark obligations that forking does not remove, maintenance, modernness, bundle size, localization and component fit, spiking the top two in parallel on the same sample when the choice is uncertain.

- Keep your own schema and API as the source of truth behind an adapter when a library renders or edits your data, so replacing the library later does not rewrite stored data or the backend.

## Verify editor and builder UI visually

- Review reference screenshots and documentation for a builder or editor before coding it, and check palette grouping, canvas space and grid, toolbar duplication and where detail appears on selection against those references.

- Test a finished UI batch in a real browser and send screenshots in chat as evidence as each list item finishes, not batched at the end, because passing component tests does not show cramped canvas, low contrast, unlocalized labels or duplicated controls and the user reviews alongside the work.

- Compare the finished screen against the reference layout before reporting it done, including whether a global control such as a language selector appears once in a sensible place rather than duplicated in a corner.

- Match the reference entry behaviour for list and detail screens, such as selecting the first item so the detail pane is not empty on entry, and screenshot that first state rather than only the state after a click.

- Label any surface, button or section that is your own addition rather than reference behaviour before the user has to ask, keep its action compact beside the related control, and never show raw internal identifiers in the UI.

- Review a proposed UI change for usability before applying it when the user asks for a review first, and say plainly when a requested pattern would hurt discoverability.

- Offer a few concrete prototypes before restructuring navigation, and keep each screen focused on its own features instead of an always on panel that carries every workspace, application and model at once.

- Remove duplicated surfaces before adding new ones, such as a preview area beside a toolbar preview, and give every tab, menu and entry point a distinct observable effect and a plain purpose or merge and remove it.

- Place primary creation actions where the object is listed and visible without scrolling to the bottom, and test creating each object type from both the empty state and a populated list.

- Keep implementation explanations and explanatory copy out of the product UI itself, never name the underlying search, database or other technology there, and show a neutral status such as a backup or degraded label when a subsystem is unavailable instead of its product name.

- Exercise every toolbar control and mode toggle in the browser pass, including compare, diff, minimap, warnings, highlights and connector routing, and check each one is legible and does not permanently consume canvas space.

- Compare canvas, preview and runtime rendering of the same item side by side, and check colour and variant, grid span, label overflow and selection affordances match in all three, with the selection tooltip kept off the field being edited.

- Cover a builder with a per element matrix instead of sampling the palette, giving every element type a row that checks create, configure and styling, binding and defaults applied on the server, validation including server rejection of values outside the allowed list and of tampered hidden fields, conditional visibility, a real submission, and overflow including narrow viewports. Probe dangerous combinations separately, such as nested subforms, editable tables, uploads inside subforms, rich text carrying hostile markup and forms with hundreds of fields, and checkpoint the matrix to a file by group so a restart resumes only uncovered rows.

- Cover interactions between elements with a cross element matrix, one row per interaction for multi level condition chains, dependent choices, calculated fields, cross field validation, actions and events, tables and subforms, and dangling or cyclic references. Mark an interaction the product does not have as absent rather than leaving it blank, and remember a matrix rule added after a squad already scanned does not apply retroactively, so run a supplementary pass and resolve its findings under the squad voting rule before that squad closes.

- Test the layout with many items, not only the sample, and verify columns stay aligned with their items under horizontal and vertical scroll, creation actions for board items collapse into one entry point, and low value grouping stays a field or label rather than board space. Also screenshot the one item and short list states, where a scroll cue fade or overlay must not wash out the only item or make it hard to click. Require the screenshot itself to show a visibly discoverable way to reach everything in a long list, column or panel while keeping the format, such as search or filter, a total count with its pager kept in the viewport and an obvious scroll cue, because passing height or overflow measurements is insufficient when the eye cannot see how to find the rest and the detail panel must not sit empty beside it.

- Run an overflow fix across every element type and panel, not only the reported screenshot, and check long lists scroll inside their panel, right panel labels stay in bounds and a narrow viewport does not break the layout.

- Verify alternate views of one model share a single data source by editing in one view, switching modes and confirming the same configuration is present and editable in the others, with real create, delete, rename and reorder for any entity the view shows or an explicit partial label.

- Explain an error in the UI by its cause and the next action in user terms, instead of surfacing a raw component or definition lookup failure the user cannot act on, and keep raw error codes and HTTP statuses out of banners and toasts.

- Treat a missing optional attachment, form or configuration as a neutral empty state rather than an error, and fix the API contract to return that empty state successfully instead of only hiding an error response in the UI.

- Check shell region separation in the screenshot and in computed border, padding and gap values, because a border too faint to see counts as absent even when the column height measures full viewport, and a list or detail column needs a visible background frame so the screen does not look hollow and a menubar or content region must not stick to the header. Measure adjacent columns and panels on a four side alignment grid so shared edges, control baselines and heights line up, and report any deviation on an aligned edge with its measured size.

- Judge every icon and overflow menu by whether its contents are guessable without hovering, since an accessible label or tooltip is not visible affordance. Remove orphan actions that sit alone in a corner and duplicate entry points that have no distinct reason, and drop a single item breadcrumb at a root screen or make its label state the scope it returns to. Give every search box a placeholder that states its scope, keep a total count with its pager or range or omit it, centre loading in the region that is loading with a skeleton preferred, and name an overflow menu for what it contains rather than a vague more actions label.

- Audit locale across the whole shell and screen together, and put every term in exactly one of two groups, kept in the source language as a module name or standard domain term, or translated, with no grey zone and no hardcoded strings. Check the header, navigation and body in the same locale pass, because mixing them is a finding even when each screen alone looks finished.

- Audit design system consistency from the real tokens, code and screenshots together, checking that every button, scrollbar, input, select, tab, chip, pager, menu and modal uses the shared component and token style for colour, icon, size and state, and counting raw unstyled controls and competing scrollbar or button styles by automated scan. Fix drift at the shared component layer rather than per screen, retest with before and after screenshots, and check only one primary colour is in use, secondary and status text meet contrast on their actual backgrounds, and region borders are visible enough to separate columns.

- Centre a diagram in its canvas with fit to view on entry and after layout changes, and check the space around it for a lopsided empty side before reporting the screen done.

## Reported state invariants and visual probes

- Probe the five reported state invariants on every surface and report pass, fail or blocked per invariant: validation accepts exactly what deploys and runs, a response matches its effect exactly once with audit, save then read back intact, authorisation fails closed on every verb for tenant and permission, and no silent overwrite without the expected version. A violation inside scope defaults to major in the assurance lane; out of scope crafted input passes when validation rejects it clearly and consistently.
- Run the visual probes beside metrics: one item and short list states, icon and overflow menu contents guessable without hover, and region frames visible to the eye, because a measured border too faint to see counts as absent and an accessible label is not visible affordance.
- Apply the shell rules on every screen: visible region separation, four side alignment measured with deviations reported in numbers, no orphan or duplicate actions, no single item root breadcrumb, locale in exactly two groups, search placeholders stating scope, totals only with their pager, centred loading, and an overflow menu named for its contents.
- Cover form and page builders with the per element matrix and the cross element interaction matrix, checkpointed by group, and audit design system consistency by automated scan for raw unstyled controls, competing scrollbar and button styles, a second primary colour and contrast failures, fixing drift at the shared component layer with before and after screenshots.
- Detail lives in the QA guidebook, the single detailed source: `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/files/flowable-parity/ui-style-guide-doi-quan-qa.md` sections 5.3, 7, 8, 11, 12 and 13. Mechanism scanners and probes live in `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/hidden_files/test-army/mechanisms` and are referenced by path. See `references/invariants-probes.md` in this skill folder.

## Available connectors

- Use `muse.connector_search` to find other connectors and `muse.skill_search` to find related skills.

- If nothing here fits, look on the web for a maintained API or MCP server and set it up with [Custom Connectors and MCPs](/opt/muse/skills/custom-connector-setup/SKILL.md), or build a custom connector.

## Alternatives for better results

- Prototype the navigation and the densest editor screen before building the full surface, so layout and discoverability faults surface while they are cheap to change.

- Freeze verified evidence into one master document so later work does not repeat an expensive or credential dependent check.
