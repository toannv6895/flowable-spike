# Multi Agent QA Verification

## Form the squads and vote on findings

- Assign three independent QA agents and one dev agent to each feature, and have the QA agents test everything they can reach before they see each other's findings.

- Have the three QA agents cross review and try to refute each other's findings, then vote only disputed findings, because a reproducible finding with full evidence and undisputed severity auto accepts and voting it again only burns time.

- Retest a major or worse fix with at least two of three votes before closing it, let one QA close a minor when its regression test passes with clear evidence, bound the fix rounds in advance, and give any regression its own vote instead of reopening work silently.

- Add one general agent for cross feature invariants before and after the squads run, such as creating an item and checking its audit record exists or an element persisting its data, and route its findings through the owning squad's vote.

- Run waves sequentially on a resource constrained machine, and overlap them only after live checks show separate trees, ports and test tenants plus real memory headroom, because overlapping waves on one tree and stack produced port and memory contention and noise prone findings that had to be discarded. Report each wave with a vote table and screenshots, and merge parallel trees with conflict and credential checks and a build before final verification on the merged tree.

- Freeze the standards for a wave once it starts, applying new rules from the next wave except for security or data loss findings, because raising the bar mid wave reopens settled work and removes any natural stopping point.

- Gate wave closure by severity, carrying minor and enhancement findings left after retest into explicit carry over instead of opening another fix round, while critical, major, security and data loss findings still block closure.

- Checkpoint findings, votes, fixes and retest results to durable files after each milestone, keep test data idempotent under a fixed tenant and prefix with edge states seeded, keep no durable state in temporary folders, and leave each tree compilable or note exactly where it is unfinished, so a restart resumes only the unfinished part.

- Verify the orchestration mechanism itself implements a protocol rule before claiming the rule is in force or quoting its speedup, prepare the next wave mechanism separately instead of editing a running wave and risking its voted results, test its gate logic, and name which parts still have no mechanism with a conditional estimate. A rule written in a guide is not applied until its mechanism is built and sample run, its data is imported and reconciled, every role prompt uses it, and one real squad slice runs end to end under it, so gate a process change on that evidence with a frozen version and a fallback per mechanism, and report applied versus blocked items at each milestone rather than listing rules added.

- When a new process must enter a wave already running, apply a hybrid subset that does not reopen closed votes or change closure criteria for findings already in retest, such as lookup first, regression tests and shadow tracking, and keep the rest for the next wave.

- Report wave status from live evidence, meaning running processes, listening ports, available memory, report folders and the finding ledger, by current wave, squad and phase, who is running, what remains in order, what changed since the last report and whether any approval is waiting. Never infer status from the plan or from a fraction without naming its denominator, and verify a stop by checking that no agent or heavy process from the wave is still running before saying it stopped.

- Record findings that arrive after a squad's vote has closed as explicit carry over for the owning squad or a later wave, and never assume they were fixed in the round that already closed.

- After a restart, reuse voted results and rescan only the code area that changed instead of running a fresh full scan that keeps finding deeper layers with no stopping point, unless a security or data loss concern requires the wider scan.

- Surface a stopped wave with what is done, what is not done and the resume from the stop point, reusing completed results instead of restarting, and keep preflight from overwriting earlier waves' unpushed fixes.

## Keep state in mechanisms, not prose

- Keep one structured finding ledger as the single source of truth for status and counts, with a fixed state machine, a fingerprint that dedupes the same defect, and progress computed by script from the ledger, because counts read from scattered prose reports produced wrong near done claims. Treat narrative reports as evidence only, and reconcile the ledger against them before trusting either.

- Require every accepted major, critical, security or data loss fix to leave a permanent automated regression test in the repository and pass an independent code review of root cause, blast radius and test quality before the dev reports it done.

- Look up a structured error dictionary before investigating or fixing any finding, record the lookup result in the ledger, and treat a fix with no lookup record as not done. After fixing, add or update an entry with the normalised signature, symptoms, root cause, verified fix and regression test, and promote an entry that recurs into a lint, automated scan, checklist item or guide rule.

- Run automated scans for repeated defect classes and the reported state probes before QA rounds, so machine catchable faults such as raw unstyled controls, leaked internal identifiers or errors, contrast failures and untranslated strings never consume a QA round.

- Give heavy work one token at a time, covering builds, type checks, browsers and stacks, with a memory check before granting it and release on timeout or restart, while light work such as research, code reading, report writing and editing by file ownership runs in parallel. Keep one stack alive for the whole wave, built once at the start and rebuilt once after each dev fix round, with QA probing the running stack and no agent shutting it down at the end of its own session.

- Report coverage with a denominator by tracing backlog item to feature to element or endpoint to invariant to regression test to finding, add end to end persona journeys to the general pass, and run the same script against the reference product where permitted, classifying each difference as a parity defect, a reference limit or your own decision.

## Probe reported state against real state

- Require every QA agent and the general agent to probe five invariants and report pass, fail or blocked for each one, treating a missing probe as an incomplete report and a violation as major by default unless the squad votes it down with a reason.

- Check that what validation accepts can really deploy or run and what cannot deploy is caught by validation, including empty models and malformed expressions.

- Check that a response matches its effect exactly once, so an error response has no silent side effect, a success writes one audit record, and a double click or retry does not repeat the effect.

- Save then read back long, unicode and nested values intact, because silent truncation on save is data loss even when the first response looks successful.

- Check authorisation fails closed on every verb and endpoint, including read, validate, deploy, lock, delete and trigger, for another tenant and for a read only role.

- Check that saving without the expected version is refused or warned about instead of silently overwriting a newer version.

## Ground every QA agent before it tests

- Give every QA agent web research for reference documentation, reference UI and system and UI design best practice, plus the project UI style guide as mandatory reading before it files findings.

- Require a UI finding to cite a style principle, reference behaviour or researched best practice, and vote down a finding that rests only on taste.

- Settle a doubt about logic, flow or interaction between components by re-exploring the reference product first, with write tests under the permission the user granted for that site, before concluding or voting.

- Check whether a defect the user spots was unseen by QA, judged acceptable or arrived after that squad vote closed, record which it was per defect, and add the missing question to the checklist instead of treating the miss as taste.

- Judge an icon or overflow menu by whether a user can guess its contents without hovering, because an accessible label or tooltip passing a technical check does not make its purpose visible.

- Retest a fix in the neighbouring edge states it can break, including the one item and short list states beside the many items state, because a scroll cue or overlay that helps a long list can wash out the only item in a short one.

## Interrogate every UI element

- Ask of each element what it is for, what the user loses without it, whether it annoys or distracts, and which alternative designs meet the same goal, naming the one best practice and comparable products prefer.

- Check size, position and visibility, whether interacting parts agree between editor, preview and runtime, and whether panels are balanced rather than crowded on one side and empty on the other.

- Check colour, size and icon consistency against the design system, whether long text can become a short phrase or an icon, and whether margins and alignment hold on all four sides.

- Check scrollbar and pagination behaviour with many items, toast, error and popup behaviour without breaking layout, click behaviour without a second click, and long text that must not overflow.

- Invent further questions beyond this list for the feature under test, and follow the parity and editor verification skill for shell separation, large data discoverability, locale and canvas checks instead of copying them here.

## Two lanes and the scope gate

- Classify every finding into a lane when it enters the ledger and record the lane and reason. The fast lane is the default for clear minor and major findings: auto accept when undisputed, error dictionary lookup first, permanent regression test, one QA may close a minor with a passing test and clear evidence. The assurance lane covers security, data loss, tenant and permission, core business state, the reported state invariants and core parity: three independent QA, full vote with no auto accept, retest closure at least two of three, independent code review. When classification is doubtful, use the assurance lane.
- Gate scope before severity. A finding is major only when it is inside the reference product parity scope and the current project scope, or it creates a real risk for in scope users. Research the reference product, the governing standard, engine behaviour and project scope before filing, and record the sources and why the phenomenon is a defect in scope; without that basis it is an observation, not a major.
- Treat exotic hand crafted input outside the supported scope, such as malformed model XML no editor or documented import produces, as passed when validation rejects it clearly and consistently. Do not fix variant by variant to make out of scope input deploy or run, and do not open a new round for a similar variant. Keep the invariants and the assurance lane fully in force inside scope.
- Counter missed bugs in the fast lane with a blind fresh scan sample at wave end by a QA who has not read the ledger or prior conclusions, random second QA audit of auto accepted findings and one QA minor closures, severity and root cause re review of minor carry over older than one wave, and fingerprint merges only with recorded same root cause evidence. Treat an error dictionary hit as a hypothesis the dev must prove with a red then green regression test, lowering the entry confidence when the cause differs.
- For a high variant density defect class, build a complete rule table first, sourced from the standard, engine behaviour, editor generated shapes and reference documentation, generate table driven tests with a denominator, and fix once from the shared table instead of patching discovered variants one by one. Mark out of scope rows as out of scope and exclude them from the coverage denominator.
- Report each milestone by lane, with blind scan sample and new findings, audit sample rate and error rate, aged carry over, findings closed or rejected by the scope gate with their research basis, and mechanism status as built and sampled, built unsampled, not built or blocked.

## Adversarial QA charter

- Require a research dossier before a squad tests: what the reference product does, what the standard requires, which surfaces real users touch, known engine limits and project scope. Every adversarial case traces back to the dossier.
- Model who creates the data before inventing cases: editor user, importer of standard files, authorised API caller, user of another tenant, unauthenticated attacker. A case is valid only when that actor can create that data through a product surface.
- Group cases into equivalence classes by root cause and test a representative plus the class boundary. A new class opens only when the root cause differs; a variant of a closed class is merged, not a new finding or fix round.
- State the oracle before running a case: the expected correct result and its source, reference product, documentation, standard or own decision. Without an oracle the result is an observation, not a defect.
- Score every finding before filing on scope, real user reachability, consequence and probability. Below the coordinator threshold it becomes an observation or carry over, not a major fix round, and the score and basis are recorded.
- Give each squad a risk based adversarial budget and a stop rule: stop when new cases are only variants of closed classes or the real defect rate per case falls below the set threshold, record why, and move on. Fuzz and mutate a real seed corpus of editor generated models and real payloads instead of crafting from nothing.
- Detail lives in the QA guidebook, the single detailed source: `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/files/flowable-parity/ui-style-guide-doi-quan-qa.md` sections 14 to 20. This skill is the compact load; do not fork the rules here. Mechanism scripts and schemas live in `~/workspace/goals/flowable-enterprise-full-parity-reimplementation/hidden_files/test-army/mechanisms` and are referenced by path, never copied with live finding or dictionary data. See `references/test-army-rules.md` in this skill folder.

## Available connectors

- Use `muse.connector_search` to find other connectors and `muse.skill_search` to find related skills.

- If nothing here fits, look on the web for a maintained API or MCP server and set it up with [Custom Connectors and MCPs](/opt/muse/skills/custom-connector-setup/SKILL.md), or build a custom connector.

## Alternatives for better results

- Pilot one high risk wave first when the full squad count would run long, then continue through the remaining waves on the same protocol.
