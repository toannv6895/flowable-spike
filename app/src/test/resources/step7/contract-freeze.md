# Step 7a contract freeze (2026-12-23)

Frozen before 7b per step7-design.md sections 3-4. Signatures are the
current public methods of the owning service, verbatim except the
Modeling* -> Engine* vocabulary rename. Changing a signature, adding a
consumer, or widening a contract after this freeze needs an architect
decision-log entry. Consumers listed are measured on the refactor tree
(file-destination.tsv) intersected with design section 3.3; 7b locks
PORT_CONSUMERS to exactly the measured set at its checkpoint.

Common rules (design section 4): synchronous only; exception, status,
errorCode and message verbatim (adapters do not catch, fail open or
fail closed as a substitute); tenant passed verbatim, never normalised
except where a port row says so; tenant from the caller's authenticated
context, never from a payload; missing or duplicate adapter bean =
fail startup via the engineshared registry validation bean; structural
(hand-built, port null) semantics preserved per port and only in test
constructors.

## engineshared.api inbound contracts

- `EngineDefinitionReader` — getRequired(tenantId,type,key),
  findLatest(tenantId,type,key), list(tenantId,type),
  listVersions(tenantId,type,key), getVersion(tenantId,type,key,version),
  exists(tenantId,type,key), existsInAnotherTenant(tenantId,type,key),
  reference-rows snapshot (read-only, exact shape frozen at 7b from the
  current design reference-row call). Returns `EngineDefinition`
  (type,key,name,version,tenantId,content:JsonNode,xml,updatedAt).
  Consumers: design, work, inspect, content, dashboard, query, search,
  security, decisionservice, bpmn/cmmn/dmn (internal, via api).
  NOTE measured today: ModelingDefinitionService direct users are
  content, decisionservice, design, inspect, modeling, work (1 file
  each); the wider reader set is design section 3.3 intent and must be
  re-measured at 7b before allowlisting.
- `EngineDefinitionWriter` — save(tenantId,type,key,name,...) and
  save(tenantId,user,type,key,name,...) overloads as today,
  requireSupportedType(type), notFound(type,key) returning
  EngineException. Consumers: design, decisionservice (seed DMN) only.
  ensureSeedDefinitions/seedDefinitionsTx stay internal to
  engineshared.application (seed runner), not on the writer contract.
- `EngineDefinitionLocks` — acquire(tenantId,user,type,key),
  release(tenantId,user,type,key), status(tenantId,type,key),
  assertSaveAllowed(tenantId,user,type,key); returns `EngineLock`
  (type,key,owner,acquiredAt,expiresAt,locked) + unlocked(type,key).
  Consumer: design.http controller only.
- `EngineDefinitionJson` — toJson(JsonNode), fromJson(String),
  parse(String), variables(JsonNode):Map. Consumer: design.http.
- `EngineAccess` — identity(user,tenant,groupsHeader):Identity
  (userId,tenantId,groups), requireRead(Identity),
  requireCaseRead(Identity), requireWrite(Identity). Measured users of
  ModelingAccessControl: action, content, dashboard, decisionservice,
  design(3 files), governance(4), history, notification, query, search,
  workspaceapp. Permission strings access-modeling /
  access-modeling-write unchanged (unchanged-strings.tsv).
- `ExpressionEvaluation` — evaluate(expression,variables),
  evaluateCondition(condition,...), runScript(script,variables), exact
  current SafeExpressionEvaluator signatures. Consumers: design,
  notification only (named admission exception DL7-2; measured today:
  notification 1 file + modeling-internal simulation).
- `ModelTaskCompiler` — compile(xml), compile(xml,tenantId). Single
  pipeline, no dispatch by standard (DL7-4); step order and fail-open
  catch frozen in design section 5.2 as corrected by the actual code
  order recorded in step7a-dev.md. Consumers: bpmn, cmmn, dmn
  (ensurer), design (simulation, if measured at 7b).
- `ModelElementCatalog` — namespace/declared-attrs/elements/DI spec,
  SUPPORTED_ELEMENTS, isModelElement, foreignModelElement,
  wrongModelDecision, documentKind, delegateKind, srReference,
  srReferenceConflicts, decisionReference. Validators depend on the
  catalog, never on the compiler (cuts validator<->compiler cycle).
- `HttpTaskExecution` — executeHttp(HttpConfig,variables):HttpResult
  with HttpConfig/HttpResult/HttpTaskException nested, exact current
  ModelingHttpTask signatures. Measured need: SimulationService
  (design.application after 7d) calls executeHttp directly, so this
  contract IS required (design section 3.3 conditional resolved: yes).
  Consumer: design only. The delegate execute(DelegateExecution) /
  execute(DelegatePlanItemInstance) stay internal; bean name
  modelingHttpTask unchanged.
- `ValidationResult` — (valid, problems) record, shared by the three
  validation contracts; may nest in ValidationProblem.java to stay
  inside the api-surface class ceiling (see step7a-dev.md).
- Vocabulary/utilities (public final classes in api, allowlisted
  consumers): EngineException, ErrorCodes (name kept per DL7-10), ProblemIds (183 ids),
  EngineModelTypes, EngineDefaults, EngineDefinition, EngineLock,
  ValidationProblem, EngineErrorMessages, EngineTenant, XmlDom,
  JsonNodes, XmlInspector, ExpressionSyntaxChecker, SrReferenceKeySyntax,
  SecurityPolicyKeys, HttpTaskCompiler, TenantDeployLock,
  SlaReferencePort (+SeedPolicy), SlaReferenceSyntax. Admission: only
  members used cross-module become public; the rest stay
  private/package-private.
  CORRECTION measured at 7a: there is no SrReferenceSyntax class; the
  actual notification.api classes are SrReference, SrReferenceKeys
  (44 public members) and SrReferenceKeyResolver, consumed by
  assignment, audit, decisionservice, modeling and notification.
  Moving them to engineshared.api as DL7-3 assumed would add 2 counted
  api files and ~47 public members and break the section 6 ceilings;
  core structural validation already recognises sr:reference syntax
  through its own SrReferenceKeySyntax + ModelElementCatalog
  extraction. Freeze recommendation: SrReference/SrReferenceKeys stay
  in notification.api; only SrReferenceResolverPort (below) is
  core-owned. Architect decision DL7-11 (2026-12-23, replacing DL7-3): confirmed - they stay in notification.api, core imports none of the three; the single core-touched constant DECISION_SERVICE_KEY moves to SrReferenceKeySyntax with an equality pin test at 7c.

## Standard api contracts

- `BpmnDeployment` (bpmn.api) — deploy(tenantId,key):DeployResult
  (deploymentId,key,version). Consumers: design, inspect.
- `BpmnExecution` (bpmn.api) — start(tenantId,key,variables[,callerGroups
  [,callerUserId]]):StartResult, correlateMessage(tenantId,
  processInstanceId,messageName,...):MessageResult,
  completeTask(tenantId,taskId,variables[,completer[,...]]):
  CompleteTaskResult, adhocView/executeAdhocActivity/completeAdhoc:
  AdhocView (+AdhocExecutionView). Consumers: work, design, inspect,
  testmodel, businessapimodel. Measured BpmnRuntimeService users:
  businessapimodel, design, inspect, testmodel, work (1 file each).
- `BpmnValidation` (bpmn.api) — validate(tenantId,key,content,xml):
  ValidationResult. Consumer: design (EngineValidationService);
  deploy guard internal to bpmn runtime.
- `CmmnDeployment` (cmmn.api) — deploy(tenantId,key):DeployResult
  (deploymentId,key,version,warnings). Consumer: design.
- `CmmnExecution` (cmmn.api) — start(tenantId,key,variables
  [,callerGroups[,callerUserId]]):StartResult,
  terminateCase(tenantId,caseInstanceId[,...]):Map,
  startPlanItem(tenantId,caseInstanceId,...):CaseView,
  triggerUserEvent(tenantId,caseInstanceId,...):CaseView,
  planDiscretionary(tenantId,caseInstanceId,...):CaseView.
  Consumers: work, action, inspect, design. Measured
  CmmnRuntimeService users: action(2), businessapimodel, design,
  inspect, testmodel, work.
- `CmmnCaseView` (cmmn.api) — caseView(tenantId,caseInstanceId
  [,callerGroups[,callerUserId]]):CaseView (+PlanItemView).
  Consumers: work, inspect.
- `CmmnValidation` (cmmn.api) — validate(tenantId,key,content,xml):
  ValidationResult. Consumer: design.
- `DmnDeployment` (dmn.api) — deploy(tenantId,key):DeployResult,
  deployIfAbsent/deployIfAbsentTracked:TrackedDeploy,
  deleteDeployments(deploymentIds), ensureDeployed(tenantId,...),
  decisionIds(tenantId,key). Consumers: design, decisionservice.
  Measured DmnRuntimeService users: decisionservice(2), design,
  testmodel.
- `DmnEvaluation` (dmn.api) — evaluate/evaluateDecision/
  evaluateDeployedDecision(tenantId,key,...):EvaluateResult.
  Consumers: decisionservice, design.
- `DmnValidation` (dmn.api) — validate(key,content,xml):
  ValidationResult. Consumer: design.
- `DecisionEnsurer` (dmn.api) — ensureForXmlTracked(tenantId,xml,...)
  overloads:List<String> deploymentIds, rollbackPromotions(ids),
  acquireTenantLock(tenantId):AutoCloseable. Consumers: bpmn, cmmn.
  Lock ordering: caller holds TenantDeployLock around ensure + engine
  command + rollback exactly as today; ensurer opens no nested lock
  for another tenant. Concurrent-start probe (IDREF58/61) is a 7c gate.
- `DefinitionContentCompilerPort` (engineshared.api) — bean per model
  type; dmn registers type dmn; consumer engineshared definition
  service. Duplicate/missing type bean = fail startup.

## Driven ports (core-owned, adapter in target module)

Semantics per kind/caller are design section 4.1-4.3 verbatim; the
freeze adds only the measured anchors below.

- `ReferenceCatalogPort` — resolvable(tenantId,key,SeedPolicy) per
  kind (form, page, notification, decisionService, service,
  engineDefinition-internal), decisionService kind carries explicit
  seedDmnPresent parameter. Seed asymmetry is behaviour: BPMN validate
  writes nothing (COUNT_AS_EXISTING); CMMN validate materialises form
  seed and SLA seed (MATERIALISE when Spring-wired, STORED_ONLY when
  hand-built). Form/page tenant verbatim; decisionService packaged
  lookup uses effective tenant. Structural null -> true.
  Deployed-in-engine checks (process/case/decision deployed, exact
  tenant, no default fallback) stay in cmmn with Flowable queries,
  NOT behind this port.
- `DecisionServiceCatalogPort` — lookup(tenant,key) ->
  exists + packaged DMN keys (seed unsaved -> exists + default
  packaged; broken content -> exists + empty packaged; soft-deleted
  -> not exists; structural null -> exists=true, packaged=null).
- `SrReferenceResolverPort` — resolve expression key against start
  variables; unresolvable -> null, caller skips, never guesses.
  Adapter: notification.
- `DecisionEnsurancePort` — ensurePackagedDeployedTracked(tenant,
  reference,variables):List<String> deployment ids merged into the
  caller's rollback list. Missing bean in Spring = fail startup;
  hand-built null = fail-closed 422 as today. Adapter:
  decisionservice. (Name DecisionExecutionPort rejected, DL7-5.)
- `AbacPort` — enforce(AbacResource):List<String> warnings,
  evaluate(...):Decision; AbacResource carries all 13 current
  ResourceContext fields (resourceType, resourceId, owner, assignee,
  candidates, participants, watchers, initiator, variables, policyKeys,
  parent, tenant, callerGroups, callerUserId). Deny throws
  EngineException with today's errorCode/status; audit side-effect
  inside evaluate stays atomic with enforce. Adapter: security.
  Permission/ABAC probe is a hard 7c gate.
- `AuditPort` — recordScoped(AuditRecord) with scope,
  scopeDefinitionId, action, actor, payload, tenant. Never throws:
  audit failure must not break the business action (REQUIRES_NEW +
  swallowed-with-log as today). Synchronous, no outbox. Adapter: audit.
- `AuthorityPort` — enforceComplete(taskRef, cmmn) with today's task
  fields (id, assignee, candidate groups/users, tenant, process/case
  key); ordering and deny exception verbatim. Adapter: assignment.
- `AssignmentValidationPort` — validate(tenant,content,xml):
  List<ValidationProblem>, target errors/warnings before scan
  warnings, severity->problemId mapping verbatim
  (ASSIGNMENT_TARGET_INVALID / ASSIGNMENT_TARGET_EMPTY /
  AUTHORITY_CONFIG_INCOMPLETE). Adapter: assignment.
- `DesignSecurityPolicyPort` — exists(tenant,key); structural null
  checker -> true; effective tenant as today. Adapter: design.
- `SequencePort` — requireDefined(tenant,key); throws EngineException
  translated 1-1 from today's DesignException errorCode/status/message;
  DesignException must not leak into core. Adapter: design.
- `HistoryLevelPort` — applyToXml(tenant,xml) with effective-tenant
  normalisation and XML transform verbatim. Adapter: history.
- `EventListenerPort` (cmmn.api) — registerForCase(tenant,caseKey,xml):
  List<String> warnings; redeploys event/channel (writes), warning
  text exact, listener dedupe in node order, never fails deploy.
  Adapter: eventregistry.
- `ServiceExecutionPort` — NOT created. Measured at 7a: after
  simulation moves to design, core needs only service existence
  (ReferenceCatalogPort kind service). Creating it later needs a
  decision-log entry with a measured core consumer.

## DB-state fixture specification for the 7c differential gate

Golden corpus in Step7GoldenCorpusTest is structural-mode. The
following stateful probes are frozen here and must run at 7c (and be
re-run at 7d/7f) against a real database, capturing problem list AND
seed-row state before/after validate, for both standards:
seed not materialised; seed materialised; seed soft-deleted;
form/decision/notification present only in another tenant; packaged
decision-service content broken; decision seed stored while tenant
lacks the loanDecision DMN; cross-tenant validate/deploy/start/lock/
get = 404 with no existence leak; ABAC deny fail-closed; audit failure
does not break the action; two concurrent starts in one tenant
(TenantDeployLock ordering, IDREF58/61); fresh tenant startup seed
order (ModelingSeedService ApplicationRunner vs form/decision/
notification seeds). Validate-error corpus cases must also deploy to
422 with the same message (validate <=> deployable).

## Step 7d checkpoint (2026-12-23, integrator)

Physical split done: every contract/port above lives at its
final home (`bpmn.api` / `cmmn.api` / `dmn.api` /
`engineshared.api`); no `modeling` package remains. Adapters
folded into impls (runtime/validator/service classes implement
their contracts directly; validator list method renamed
`validateProblems`, contract `validate` returns
`ValidationResult` with the former adapter conversion verbatim,
DMN blank-XML content compile included). Additions frozen here:
`DecisionEnsurer` (dmn.api, consumers bpmn/cmmn),
`ModelTaskCompiler` + `ModelElementCatalog` (engineshared.api,
core-internal consumers only), `DeployValidationSupport`
(engineshared.api abstract guard base, per-standard guards in
each standard's application package; stored-fill, cross-tenant
fail-closed, problem order and 422 shape verbatim), and
`DefinitionContentCompilerPort` nested in `EngineDefinitionWriter`
(dmn registers type `dmn`; missing compiler in hand-built wiring
fails a blank-XML DMN save with the same XML_MISSING error as
uncompilable content). `ModelRegistryPort` measured consumer is
design only after the 7c2 controller move. Engineshared surface
locked exact per DL7-13 (58 files / 40 classes / 26 framework /
295 members).

## Checkpoint 7e (2026-12-23, compiler split, DL7-14)

`ModelTypeTaskCompiler` (4,287 lines) split into an 80-line facade
(signatures, parse, byte-identical unchanged return, EngineException
propagation, fail-open catch unchanged) plus 8 package-private
`engineshared.application` helpers: `XmlNormalizationPipeline`
(locked step order, design section 5.2), `DiNormalization`,
`DefinitionsNormalization`, `ExtensionNormalization`,
`PlainAttributeNormalization`, `SrReferenceCompiler`,
`BpmnTaskCompiler`, `CmmnTaskCompiler` -- each at most 979 lines.
Bpmn/Cmmn task compilers stay in engineshared per DL7-4 (one
pipeline for mixed documents, no dispatch by standard,
engineshared never imports bpmn/cmmn). `ModelElementCatalog`
unchanged in surface (pure java.util + DOM; orphan javadocs from
the 7d extraction restored onto their catalog members). Same
module/package, so graph ceilings unchanged (cross 715/715);
engineshared main files 58 -> 66 exact, core files 106 -> 114.
Golden XML corpus byte-for-byte diff empty at this checkpoint.

## Checkpoint 7f (2026-12-23, validator registry split, DL7-15)

`BpmnValidator` (4,899 lines), `CmmnValidator` (2,463) and
`DmnValidator` (740) split mechanically into thin orchestrators
(174/178/57 lines, signatures, constructors and bean names
unchanged) plus package-private rule families and an explicit
mutable validation context in each standard's `application`
package (+11/+7/+6 files; core main files 114 -> 138). Rule
registry order is the former `validateProblems` order verbatim;
`phase` is metadata only and must never sort or group rules.
No contract, port or api surface changes. Cross-module imports
rebaselined 715 -> 793 exact per DL7-15: file->class pairs added
only on the existing `bpmn/cmmn/dmn->engineshared` edges
(54->98, 60->85, 28->37); no new module edge, bidirectional
pair, tier or nonApi/internal pair. Golden problem/XML corpus
byte-for-byte diff empty at this checkpoint. The shared
`engineshared.application.ReferenceRules` family (design
section 5.1) was not built in this slice: per-standard reference
rules stay in `BpmnXmlReferenceRules` /
`CmmnNodeReferenceRules` + `CmmnSrReferenceRules`; merging needs
a diff-proven follow-up slice, recorded as named carry-over.
