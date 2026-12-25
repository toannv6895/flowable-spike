package com.example.spike;

import com.example.spike.engineshared.api.ModelElementCatalog;


import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Architecture dependency ratchet + module-boundary contract.
 *
 * <p>Freezes today's coupling so it can only decrease: no new module-to-module
 * edge, no edge/internal-layer import count above the baseline in
 * {@code architecture-baseline.txt}, and no new bidirectional module pair.
 * Reducing coupling never requires a baseline change; raising any count does,
 * and that change must go through architect review.
 *
 * <p>Hard contract rules (already true today, no baseline allowance):
 * every module except {@code auditmirror} and {@code security} exposes an
 * {@code api} package as its public door, and no {@code api} class references
 * another module's {@code infrastructure} internals.
 *
 * <p>Step 1 (shared kernel): references into {@code kernel} are not module
 * coupling — every module depending on the fan-out-0 kernel is the intended
 * direction, like depending on the JDK — so they are counted separately as
 * {@code kernelImports}. {@code kernel} has no {@code api} door because the
 * whole kernel is the public contract; its subpackages are the named concepts
 * and the fan-out-0 rule guards it.
 *
 * <p>Step 1b (FQCN inline + kernel allowlist): the counting unit for every
 * spelling of a dependency — plain import, nested import, static import,
 * line-broken import, fully-qualified inline reference — is the distinct
 * pair (source file, outermost target class). Restyling a reference
 * (FQCN &harr; import, nested &harr; outer, static &harr; plain) therefore
 * never changes a metric: the ratchet measures coupling, not spelling.
 * Wildcard imports across a module boundary are a hard violation because
 * they hide the pair count; an import statement the scanner cannot parse is
 * also a hard violation (fail-closed, never silently skipped).
 *
 * <p>Kernel rules after 1b: fan-out 0 (no reference from {@code kernel} to
 * any other module), and external references (import or inline) must pass a
 * narrow JDK allowlist — {@code java.util}, {@code java.time},
 * {@code java.math} and {@code java.lang} except {@code java.lang.reflect}
 * and {@code java.lang.invoke} — plus exactly two named exceptions matched
 * on the outermost class boundary: the transitional
 * {@code org.springframework.stereotype.Component} stereotype and
 * {@code tools.jackson.databind.JsonNode}, the sole Jackson contract type
 * admitted in kernel (every other Jackson type, in either namespace, is
 * forbidden). {@code kernelImports}, {@code kernelClasses} and
 * {@code kernelPublicMembers} are admission tripwires: raising any of them
 * needs architect admission review with the justification in the same diff.
 * {@code kernelPublicMembers} only counts indented {@code public}
 * declarations (methods, fields, nested types) as an anti-god-class
 * tripwire; record components, enum constants and implicitly-public members
 * are not counted, so it is not a complete API-surface measure.
 *
 * <p>Step 2 (API-only modules): {@code dataobject},
 * {@code datadictionary} and {@code masterdata} have closed
 * {@code api} contracts, enforced hard with no baseline allowance in
 * both directions. Another module may reference only a class directly
 * in the flat {@code <module>.api} package (no {@code api} subpackage,
 * no internal layer, no module-root class); a file inside such an
 * {@code api} package may reference neither its own module's internals
 * outside that flat {@code api} nor any other module's internal layer
 * ({@code application}/{@code domain}/{@code engine}/
 * {@code execution}/{@code infrastructure}), so an interface cannot leak an internal
 * type in its signature; and the {@code api} package itself must stay
 * flat on disk. References to another module's {@code api} and to the
 * kernel from an {@code api} file stay legal, as does same-module
 * wiring outside {@code api}. The checks run on the same merged
 * (file, outermost class) pairs as the counts, so no spelling —
 * import, nested, static, line-broken, inline FQCN, wildcard — evades
 * them. Widening {@code API_ONLY_MODULES} is how later steps close
 * each module's contract.
 *
 * <p>Step 3: {@code serviceregistry} joined the API-only modules under
 * the same hard rule with no allowance, and {@code execution} joined
 * the internal layers (measured delta 0 at the time). Its
 * {@code HttpTransport}/{@code SecretResolver} contracts are transitional
 * shared infrastructure published through the api until the platform
 * split (decision DL-3-1), so the {@code identity->serviceregistry}
 * edge remains by design for now.
 *
 * <p>Step 4 (content/form/page/work cycle break, DAG
 * content &lt; form &lt; page &lt; work): two new ratcheted measures on the
 * same pair unit — {@code nonApiCrossPairs} (cross-module pairs whose
 * target is not a flat {@code <module>.api.<Class>}; the internal-layer
 * denylist hid 113 such pairs) and tier violations (target tier above
 * source tier in the TIER map, kernel &lt; core &lt; platform &lt; surface),
 * both total and per-edge ({@code nonapi.}/{@code tier.} baseline lines),
 * plus {@code domainFrameworkImports} (Spring/JPA/servlet/Hibernate/
 * Jackson references, import or inline FQCN, either Jackson namespace,
 * from files directly in a module's {@code domain} package) and the
 * cluster api-surface tripwire (flat contract classes + indented public
 * members per cluster module, controllers/handlers/ApiPaths excluded).
 * Hard rules with no baseline allowance: no cross-module reference to a
 * {@code *Controller}/{@code *ExceptionHandler}/{@code ApiPaths}; the
 * eight FORBIDDEN_EDGES cut in step 4 stay absent even if the baseline
 * is hand-edited; the five CLUSTER_API_EDGES are 100% flat-api; every
 * driven port and writable cluster contract has a consumer allowlist
 * (owner + adapter/consumer modules only, so a writable port cannot
 * gain a caller by offsetting another pair on the same edge); and a
 * cluster contract file (flat api, not a controller/handler/ApiPaths/
 * ContentCallerFactory) references only flat api classes and the
 * kernel, so a signature cannot leak an internal type behind
 * {@code var}. Controllers still call their own module's application
 * services — that debt closes with API_ONLY at steps 6-7, it is not
 * api-clean today. A module missing from (or extra in) the TIER map
 * fails hard: a new module declares its tier in the same diff.
 *
 * <p>Step 5 (SLA authoring validation behind a driven port): the
 * core-to-platform edge into {@code sla} is forbidden outright for
 * every core module; the only {@code sla->engineshared} pairs are
 * the port adapter and the runtime's delegate to the pure
 * recognition rule, both flat {@code engineshared.api} classes on
 * the PORT_CONSUMERS allowlist. The baseline ceiling
 * {@code edge.sla->engineshared=2} makes a third sla file touching
 * the core fail even though the direction is tier-correct.
 *
 * <p>Step 7d (physical split): {@code modeling} is gone; the flat
 * core modules {@code bpmn}/{@code cmmn}/{@code dmn}/
 * {@code engineshared} are tier 1 and API-only in both directions,
 * join the api-surface tripwire, and every core contract/port/
 * utility carries a measured PORT_CONSUMERS allowlist. Forbidden
 * outright: core to any platform/surface module, {@code bpmn}/
 * {@code cmmn} to each other, {@code dmn} to {@code bpmn}/
 * {@code cmmn}, and {@code engineshared} to any standard (the
 * standards reach each other only through {@code dmn.api}
 * DecisionEnsurer and {@code engineshared.api}). The identity
 * controller/handler/paths moved {@code identity.api} to
 * {@code identity.http} in the same slice, closing
 * apiOwnInfrastructureImports 1 to 0.
 *
 * <p>Step 6a (platform split into audit/secrets/web, security/
 * identity/org contracts, ApiException): audit, secrets, web and
 * security join the API-only modules; {@code MODULES_WITHOUT_API}
 * shrinks to kernel alone; {@code audit->hub},
 * {@code secrets->serviceregistry} and
 * {@code identity->serviceregistry} are forbidden outright and the
 * web module may reference no module besides the kernel (fan-out
 * rule). {@code http} joins the internal layers and cross-module
 * references into any {@code *.http.*} package are forbidden
 * (measured delta 0: only kernel.http exists as a target and the
 * kernel stays exempt). The api-surface tripwire widens from the
 * cluster to audit/secrets/web/security/identity/org with a
 * framework-import count per surface module; pure vocabulary files
 * (exception/defaults/constants/ErrorCodes) are not contract
 * surface. HeaderIdentity parse policies carry a consumer allowlist
 * (POLICY_CONSUMERS): a module may delegate only the identity-parse
 * policy family it was pinned to, so the two empty-identity gate
 * families cannot silently converge.
 *
 * <p>Step 6c (DL-6-9 bulk api closure): action, query, search,
 * comments, dashboard and sla join the API-only modules (controllers
 * in {@code <module>.http}, handlers api-clean behind exception
 * vocabulary in api). Decisionservice, notification, eventregistry,
 * assignment and history are inbound-closed: a non-api reference
 * into them from any other module is a hard violation (the
 * modeling exception closed at step 7c when the tier remainder
 * reached zero). Design fan-out into all eleven modules is flat
 * api only. The api-surface tripwire widens to the eleven modules.
 *
 * <p>Step 8b (Maven multi-module): the locator is dual-mode. It derives
 * module roots from the root pom {@code <modules>} entries in the new
 * {@code modules/<tier>/<module>} layout and falls back to the old
 * single-module {@code src/main/java} layout, so the same metrics run
 * before and after the pure move.
 *
 * <p>Package ownership: the scan covers every package under each
 * module's {@code src/main/java}, not only the module's own subtree.
 * A file outside {@code com.example.spike.<module>}, or inside it
 * while declaring a different package, is a hard boundary violation
 * (split/shadow package: a second copy of another module's class in
 * this jar, loaded by classpath order). {@link DependencyGraphTest}
 * carries the same law plus duplicate-FQCN detection across jars.
 *
 * <p>Scope and known limits: only main sources are scanned (test
 * code is white-box and its coupling is handled separately). Comments and
 * string/char/text-block literals are stripped before scanning, so an FQCN
 * inside a string (reflection {@code Class.forName}, {@code basePackages})
 * is real coupling this ratchet does not count — grep for it separately when
 * moving a class. String concatenation and unicode escapes inside comments
 * can also evade the scanner. This is a net against accidental coupling,
 * not against deliberate evasion; compile-level enforcement arrives with
 * the multi-module step.
 */
class ArchitectureRatchetTest {

    // No line anchor: several files carry two imports on one line, and an
    // import may break across lines around the dots. The keyword lookbehind
    // keeps member access out; anything left over after blanking the parsed
    // statements is a hard violation (see extractReferences).
    private static final Pattern IMPORT_STATEMENT = Pattern.compile(
            "(?<![\\w$.])import\\s+(?:static\\s+)?"
                    + "([\\w$]+(?:\\s*\\.\\s*[\\w$]+)*(?:\\s*\\.\\s*\\*)?)\\s*;");
    private static final Pattern PACKAGE_STATEMENT = Pattern.compile(
            "(?<![\\w$.])package\\s+[\\w$]+(?:\\s*\\.\\s*[\\w$]+)*\\s*;");
    private static final Pattern PACKAGE_DECLARATION = Pattern.compile(
            "(?<![\\w$.])package\\s+([\\w$]+(?:\\s*\\.\\s*[\\w$]+)*)\\s*;");
    private static final Pattern LEFTOVER_IMPORT = Pattern.compile(
            "(?<![\\w$.])import\\b");
    // At least module + one more segment after "spike": a reference to a
    // root-package class (com.example.spike.SpikeApplication) belongs to no
    // module, and com.example.spike2.* cannot match.
    private static final Pattern SPIKE_FQCN = Pattern.compile(
            "com\\s*\\.\\s*example\\s*\\.\\s*spike\\s*\\.\\s*"
                    + "([A-Za-z_$][\\w$]*(?:\\s*\\.\\s*[A-Za-z_$][\\w$]*)+)");
    private static final Pattern DOTTED_CHAIN = Pattern.compile(
            "[A-Za-z_$][\\w$]*(?:\\s*\\.\\s*[A-Za-z_$][\\w$]*)+");
    // Indented with space/tab only: \s would swallow blank lines and count
    // the top-level class declaration after a stripped javadoc.
    private static final Pattern KERNEL_PUBLIC_MEMBER = Pattern.compile(
            "^[ \\t]+public[ \\t]", Pattern.MULTILINE);
    private static final String SPIKE_PREFIX = "com.example.spike.";
    // "execution" added in step 3 (measured delta 0: no cross-module
    // reference to any *.execution.* existed) so internal-layer counting
    // stays correct if another module grows an execution package.
    private static final Set<String> INTERNAL_LAYERS =
            Set.of("infrastructure", "domain", "engine", "application", "execution",
                    "http");
    // kernel: no api door — the whole kernel is the public contract and the
    // fan-out-0 hard rule below guards it instead (step 1 design).
    private static final Set<String> MODULES_WITHOUT_API =
            Set.of("kernel");
    // Steps 2-3: modules whose api contract is closed (see class javadoc).
    private static final Set<String> API_ONLY_MODULES =
            Set.of("dataobject", "datadictionary", "masterdata", "serviceregistry",
                    "audit", "secrets", "web", "security",
                    // Step 6b B4: DL-4-1 closure for content/work.
                    "content", "work",
                    // Step 7c2: form/page close too — inbound
                    // non-api zero after the core outbound
                    // inversion, controllers and exception
                    // handlers in <module>.http, api clean.
                    "form", "page",
                    // Step 7d: the four flat core modules close.
                    "bpmn", "cmmn", "dmn", "engineshared",
                    // Step 6c DL-6-9: bulk closure, inbound non-api
                    // zero and api-clean (controllers in http).
                    "action", "query", "search", "comments",
                    "dashboard", "sla",
                    // Step 8a-5 (F3): the last five inbound-closed
                    // modules close too — controller/handler/
                    // ApiPaths moved api -> http, api clean.
                    // INBOUND_CLOSED_MODULES is gone: API_ONLY
                    // inbound rule subsumes it.
                    "decisionservice", "notification",
                    "eventregistry", "assignment", "history",
                    // Core generic GĐ1 (ADR-0002): born api-only.
                    "expression", "recordmodel", "recordstore",
                    // Report designer 2026-12-25: born api-only.
                    "report",
                    // Data Source registry 2026-12-25 (ADR-0013):
                    // born api-only, contract door for providers
                    // and Grid/Page/Report/Form consumers.
                    "datasource");
                    // P0 ledger 2026-12-25 (ADR-0013): born api-only.
                    "ledger");
                    // Schedule/Calendar P0 2026-12-25: born api-only.
                    "schedule");
    // Step 8a-4 (DL8-4): SHARED_AUTHORING_KIT — the only legal
    // non-api cross-module references left. The three versioned
    // model types inherit the shared authoring kit in design
    // (abstract definition service + mapped-superclass entity +
    // repository); inheritance cannot be port-ified and the kit
    // must not move to design.api (JPA/Spring Data leak). Exactly
    // these 9 (consumer module -> class) pairs: a tenth pair, or
    // any other module touching the kit, is a hard violation.
    // Trigger to revisit composition: a fourth model type, or a
    // kit change for a feature (step8-design section 2.3).
    private static final Set<String> SHARED_AUTHORING_KIT = Set.of(
            "usermodel->com.example.spike.design.application"
                    + ".VersionedModelDefinitionService",
            "usermodel->com.example.spike.design.infrastructure"
                    + ".persistence.VersionedModelEntity",
            "usermodel->com.example.spike.design.infrastructure"
                    + ".persistence.VersionedModelRepository",
            "businessapimodel->com.example.spike.design.application"
                    + ".VersionedModelDefinitionService",
            "businessapimodel->com.example.spike.design.infrastructure"
                    + ".persistence.VersionedModelEntity",
            "businessapimodel->com.example.spike.design.infrastructure"
                    + ".persistence.VersionedModelRepository",
            "testmodel->com.example.spike.design.application"
                    + ".VersionedModelDefinitionService",
            "testmodel->com.example.spike.design.infrastructure"
                    + ".persistence.VersionedModelEntity",
            "testmodel->com.example.spike.design.infrastructure"
                    + ".persistence.VersionedModelRepository");
    // Step 4 tier map (folder-structure discussion): kernel < core <
    // platform < surface. Every module on disk must appear exactly
    // once; scan() fails hard on a missing or stale entry.
    private static final Map<String, Integer> TIER = tierMap();
    private static final Set<String> CLUSTER_MODULES =
            Set.of("content", "form", "page", "work");
    // Step 6a: api-surface tripwire modules (cluster + the new
    // platform/security/identity/org contract doors).
    private static final Set<String> API_SURFACE_MODULES =
            Set.of("content", "form", "page", "work", "audit", "secrets",
                    "web", "security", "identity", "org",
                    // Step 6b: design + the three versioned
                    // model-type doors (ceilings in the design).
                    "design", "usermodel", "businessapimodel",
                    "testmodel",
                    // Step 6c: the eleven DL-6-9 modules.
                    "action", "query", "decisionservice", "search",
                    "notification", "eventregistry", "sla",
                    "assignment", "comments", "history",
                    "dashboard",
                    // Step 7d: the four core modules.
                    "bpmn", "cmmn", "dmn", "engineshared",
                    // Core generic GĐ1 (ADR-0002): contract frozen
                    // at S0, surface tripwire from birth.
                    "expression", "recordmodel", "recordstore",
                    // Report designer 2026-12-25.
                    "report",
                    // Data Source registry 2026-12-25 (ADR-0013).
                    "datasource",
                    // Allocation P0 2026-12-25 (ADR-0014).
                    "allocation");
                    // P0 ledger 2026-12-25 (ADR-0013).
                    "ledger");
                    // P0 graph 2026-12-25 (ADR-0013).
                    "datagraph");
                    // Schedule/Calendar P0 2026-12-25.
                    "schedule");
    // Edges cut in steps 4-5 stay absent absolutely, baseline cannot
    // reopen. Step 7d adds the core boundary: every core module to
    // every platform/surface module (tier rule made hard), bpmn and
    // cmmn to each other, dmn to bpmn/cmmn, engineshared to any
    // standard. bpmn/cmmn -> dmn (DecisionEnsurer) and standards ->
    // engineshared are the only core-internal directions.
    private static final Set<String> FORBIDDEN_EDGES = forbiddenEdges();

    private static Set<String> forbiddenEdges() {
        Set<String> edges = new HashSet<>(Set.of(
                "content->form", "content->design", "form->page",
                "form->work", "form->design", "page->work",
                "page->design", "page->workspaceapp",
                // Step 6a: audit never calls back into its hub
                // surface; secrets/identity never reach
                // serviceregistry again.
                "audit->hub", "secrets->serviceregistry",
                "identity->serviceregistry",
                // Step 6b: platform model types reach design only
                // through their driven ModelReferencePort adapters;
                // history never reaches back into the hub surface;
                // design never imports the versioned model-type
                // modules, governance or workspaceapp (SPI/ports).
                "action->design", "query->design",
                "decisionservice->design", "notification->design",
                "dashboard->design", "history->hub",
                "design->usermodel", "design->businessapimodel",
                "design->testmodel", "design->governance",
                "design->workspaceapp",
                // Step 7d core-internal forbidden directions.
                "bpmn->cmmn", "cmmn->bpmn", "dmn->bpmn", "dmn->cmmn",
                "engineshared->bpmn", "engineshared->cmmn",
                "engineshared->dmn"));
        for (String core : List.of("bpmn", "cmmn", "dmn",
                "engineshared")) {
            for (String platform : List.of("action", "assignment",
                    "audit", "comments", "content", "dashboard",
                    "datadictionary", "dataobject", "decisionservice",
                    "eventregistry", "form", "history", "identity",
                    "masterdata", "notification", "org", "page",
                    "query", "search", "secrets", "security",
                    "serviceregistry", "sla", "web",
                    "expression", "recordmodel", "recordstore", "report",
                    "datagraph")) {
                edges.add(core + "->" + platform);
            }
            for (String surface : List.of("design", "work", "hub",
                    "inspect", "workspaceapp", "governance",
                    "usermodel", "businessapimodel", "testmodel")) {
                edges.add(core + "->" + surface);
            }
        }
        return Set.copyOf(edges);
    }
    // Cluster edges that must be 100% flat-api (the step-4 contract
    // closure in place of API_ONLY for these modules, DL-4-1).
    private static final Set<String> CLUSTER_API_EDGES = Set.of(
            "form->content", "page->form", "work->form", "work->content",
            "work->page");
    // Driven ports and writable cluster contracts: only the listed
    // modules (owner + adapter/consumer) may reference each contract.
    // A new consumer is a rule change with architect review, never a
    // baseline edit. Read-only vocabulary types (constants, exceptions,
    // caller/identity types) are not listed: they carry no capability.
    private static final Map<String, Set<String>> PORT_CONSUMERS = Map.ofEntries(
            Map.entry("com.example.spike.content.api.MetadataFormPort",
                    Set.of("content", "form")),
            Map.entry("com.example.spike.content.api.LegacyFormFilePort",
                    Set.of("content", "form")),
            // W2-GEN-5 stale half (ADR-0006): driven port owned by
            // content, adapter in search; content -> search would
            // cycle with search -> content (ContentQuery).
            Map.entry("com.example.spike.content.api.ContentIndexRefreshPort",
                    Set.of("content", "search")),
            Map.entry("com.example.spike.content.api.TemplateUsagePort",
                    Set.of("content", "design")),
            Map.entry("com.example.spike.content.api.ContentFileService",
                    Set.of("content", "form", "work")),
            Map.entry("com.example.spike.content.api.ContentAttachmentService",
                    Set.of("content", "form")),
            Map.entry("com.example.spike.content.api.ContentDefinitions",
                    Set.of("content", "form", "design")),
            Map.entry("com.example.spike.content.api.ContentScopeService",
                    Set.of("content", "form")),
            Map.entry("com.example.spike.form.api.PageDefinitionPort",
                    Set.of("form", "page")),
            Map.entry("com.example.spike.form.api.TaskHistoryPort",
                    Set.of("form", "work")),
            Map.entry("com.example.spike.form.api.ModelRegistryPort",
                    Set.of("form", "design")),
            Map.entry("com.example.spike.form.api.SecurityPolicyPort",
                    Set.of("form", "design")),
            // Report designer 2026-12-25: report dung
            // HeaderAccessService de dung danh tinh render.
            Map.entry("com.example.spike.web.api.HeaderAccessService",
                    Set.of("form", "page", "work", "action", "assignment",
                            "dashboard", "decisionservice", "design",
                            "history", "hub", "identity", "inspect",
                            "query", "report", "search")),
            Map.entry("com.example.spike.form.api.FormDefinitions",
                    Set.of("form", "work", "design", "testmodel")),
            Map.entry("com.example.spike.form.api.FormTasks",
                    Set.of("form", "work")),
            Map.entry("com.example.spike.form.api.FormDatasources",
                    Set.of("form", "page")),
            Map.entry("com.example.spike.form.api.FormValidationService",
                    Set.of("form", "page")),
            Map.entry("com.example.spike.page.api.WorkDatasourcePort",
                    Set.of("page", "work")),
            Map.entry("com.example.spike.page.api.PageAccessPort",
                    Set.of("page", "workspaceapp")),
            Map.entry("com.example.spike.page.api.ModelRegistryPort",
                    Set.of("page", "design")),
            Map.entry("com.example.spike.page.api.PageDefinitions",
                    Set.of("page", "workspaceapp", "design")),
            // Step 5: SLA existence is a write-capable port
            // (MATERIALISE materialises the seed per tenant), and
            // the recognition rule is its syntax twin; both are
            // owner + adapter only, so no third module gains the
            // capability by offsetting a pair on the same edge.
            // F-5-11 (ADR-0001): cmmn joins the syntax consumers —
            // its XML validator must recognise sla:reference with
            // the same rule as bpmn and the runtime; the syntax is
            // pure recognition, the write capability stays behind
            // SlaReferencePort, which already listed cmmn.
            Map.entry("com.example.spike.engineshared.api.SlaReferencePort",
                    Set.of("engineshared", "bpmn", "cmmn", "sla")),
            Map.entry("com.example.spike.engineshared.api.SlaReferenceSyntax",
                    Set.of("engineshared", "bpmn", "cmmn", "sla")),
            // Step 7b inbound closure, homes finalised at 7d: every
            // core contract lists exactly its measured consumers
            // (owner plus referencing modules at the 7d checkpoint)
            // — read/write/deploy/evaluate split per design M4, so
            // a read-only consumer never holds a write capability
            // (decisionservice holds the reader only). Read-only
            // vocabulary (EngineDefaults, EngineModelTypes,
            // EngineDefinition, EngineLock, ErrorCodes,
            // EngineException) carries no capability and is not
            // listed, per the convention above.
            Map.entry("com.example.spike.engineshared.api.EngineAccess",
                    Set.of("engineshared", "action", "content", "dashboard",
                            "decisionservice", "design", "governance",
                            "history", "notification", "query", "search",
                            "workspaceapp")),
            Map.entry("com.example.spike.engineshared.api.EngineDefinitionReader",
                    Set.of("engineshared", "bpmn", "cmmn", "dmn",
                            "content", "decisionservice", "design",
                            "inspect", "search", "security", "work")),
            Map.entry("com.example.spike.engineshared.api.EngineDefinitionWriter",
                    Set.of("engineshared", "design", "dmn")),
            Map.entry("com.example.spike.bpmn.api.BpmnDeployment",
                    Set.of("bpmn", "design")),
            Map.entry("com.example.spike.bpmn.api.BpmnExecution",
                    Set.of("bpmn", "businessapimodel", "design",
                            "inspect", "testmodel", "work")),
            Map.entry("com.example.spike.cmmn.api.CmmnDeployment",
                    Set.of("cmmn", "design", "inspect")),
            Map.entry("com.example.spike.cmmn.api.CmmnExecution",
                    Set.of("cmmn", "action", "businessapimodel",
                            "design", "inspect", "testmodel", "work")),
            Map.entry("com.example.spike.dmn.api.DmnDeployment",
                    Set.of("dmn", "decisionservice", "design")),
            Map.entry("com.example.spike.dmn.api.DmnEvaluation",
                    Set.of("dmn", "decisionservice", "design",
                            "testmodel")),
            Map.entry("com.example.spike.engineshared.api.ExpressionEvaluation",
                    Set.of("engineshared", "design", "notification")),
            // Step 7c outbound inversion ports (owner engineshared
            // or the standard + adapter module) and 7c2 contracts
            // (design consumer), exactly the measured consumers at
            // the 7d checkpoint. AssignmentValidationPort also
            // lists design: the validation dispatch moved there at
            // 7c2; the per-standard deploy guards are the bpmn/cmmn
            // consumers through DeployValidationSupport.
            Map.entry("com.example.spike.engineshared.api.ReferenceCatalogPort",
                    Set.of("engineshared", "bpmn", "cmmn", "dmn",
                            "decisionservice", "form", "notification",
                            "page")),
            Map.entry("com.example.spike.cmmn.api.EventListenerPort",
                    Set.of("cmmn", "eventregistry")),
            Map.entry("com.example.spike.engineshared.api.DesignSecurityPolicyPort",
                    Set.of("engineshared", "cmmn", "design")),
            Map.entry("com.example.spike.engineshared.api.SequencePort",
                    Set.of("engineshared", "cmmn", "design")),
            Map.entry("com.example.spike.engineshared.api.ModelRegistryPort",
                    Set.of("engineshared", "design")),
            Map.entry("com.example.spike.engineshared.api.DecisionServiceCatalogPort",
                    Set.of("engineshared", "cmmn", "decisionservice",
                            "dmn")),
            Map.entry("com.example.spike.engineshared.api.DecisionEnsurancePort",
                    Set.of("engineshared", "cmmn", "decisionservice")),
            Map.entry("com.example.spike.engineshared.api.HistoryLevelPort",
                    Set.of("engineshared", "bpmn", "cmmn", "history")),
            Map.entry("com.example.spike.engineshared.api.AbacPort",
                    Set.of("engineshared", "bpmn", "cmmn", "security")),
            Map.entry("com.example.spike.engineshared.api.AuthorityPort",
                    Set.of("engineshared", "assignment", "bpmn")),
            Map.entry("com.example.spike.engineshared.api.AssignmentValidationPort",
                    Set.of("engineshared", "assignment", "bpmn",
                            "cmmn", "design")),
            Map.entry("com.example.spike.engineshared.api.AuditPort",
                    Set.of("engineshared", "audit", "cmmn")),
            Map.entry("com.example.spike.engineshared.api.SrReferenceResolverPort",
                    Set.of("engineshared", "dmn", "decisionservice",
                            "notification")),
            Map.entry("com.example.spike.engineshared.api.ServiceReferencePort",
                    Set.of("engineshared", "bpmn", "serviceregistry")),
            // Lát B2 field-first (ADR-0009): driven port bản ghi
            // generic, impl duy nhất platform/recordstore.
            Map.entry("com.example.spike.engineshared.api.RecordActionPort",
                    Set.of("engineshared", "recordstore")),
            // Core-define integrator 2026-12-24: cổng publish
            // Biểu mẫu/Trang mẫu của gói template, impl duy nhất
            // surface/design (kế hoạch define §4.1, tránh vòng
            // form/page <-> recordstore).
            Map.entry("com.example.spike.recordstore.api"
                            + ".TemplateScreenPublisher",
                    Set.of("recordstore", "design")),
            Map.entry("com.example.spike.engineshared.api.RecordFieldPort",
                    Set.of("engineshared", "dmn", "recordstore")),
            Map.entry("com.example.spike.engineshared.api.RecordActionExtension",
                    Set.of("engineshared", "bpmn", "cmmn")),
            Map.entry("com.example.spike.engineshared.api.RecordFieldBinding",
                    Set.of("engineshared", "dmn")),
            Map.entry("com.example.spike.engineshared.api.RecordPortException",
                    Set.of("engineshared", "dmn", "recordstore")),
            Map.entry("com.example.spike.engineshared.api.EngineDefinitionLocks",
                    Set.of("engineshared", "design")),
            Map.entry("com.example.spike.engineshared.api.EngineDefinitionJson",
                    Set.of("engineshared", "design")),
            Map.entry("com.example.spike.engineshared.api.HttpTaskExecution",
                    Set.of("engineshared", "design")),
            Map.entry("com.example.spike.bpmn.api.BpmnValidation",
                    Set.of("bpmn", "design")),
            Map.entry("com.example.spike.cmmn.api.CmmnValidation",
                    Set.of("cmmn", "design")),
            Map.entry("com.example.spike.dmn.api.DmnValidation",
                    Set.of("dmn", "design")),
            Map.entry("com.example.spike.cmmn.api.CmmnCaseView",
                    Set.of("cmmn", "design")),
            Map.entry("com.example.spike.engineshared.api.JsonNodes",
                    Set.of("engineshared", "bpmn", "cmmn", "design",
                            "dmn")),
            Map.entry("com.example.spike.engineshared.api.ExpressionSyntaxChecker",
                    Set.of("engineshared", "bpmn", "cmmn", "design",
                            "dmn")),
            // Step 7d core-internal contracts and utilities: the
            // catalog/compiler/support are engineshared-owned and
            // consumed only inside the core; DecisionEnsurer is
            // the one standard-to-standard door (bpmn/cmmn -> dmn).
            Map.entry("com.example.spike.dmn.api.DecisionEnsurer",
                    Set.of("dmn", "bpmn", "cmmn")),
            Map.entry("com.example.spike.engineshared.api.ModelTaskCompiler",
                    Set.of("engineshared", "bpmn", "cmmn")),
            Map.entry("com.example.spike.engineshared.api.ModelElementCatalog",
                    Set.of("engineshared", "bpmn", "cmmn", "dmn")),
            Map.entry("com.example.spike.engineshared.api.DeployValidationSupport",
                    Set.of("engineshared", "bpmn", "cmmn", "dmn")),
            Map.entry("com.example.spike.engineshared.api.XmlDom",
                    Set.of("engineshared", "bpmn", "cmmn", "dmn")),
            Map.entry("com.example.spike.engineshared.api.XmlInspector",
                    Set.of("engineshared", "bpmn", "cmmn", "dmn")),
            Map.entry("com.example.spike.engineshared.api.HttpTaskCompiler",
                    Set.of("engineshared", "bpmn", "cmmn")),
            Map.entry("com.example.spike.engineshared.api.TenantDeployLock",
                    Set.of("engineshared", "dmn")),
            Map.entry("com.example.spike.engineshared.api.SrReferenceKeySyntax",
                    Set.of("engineshared", "bpmn", "cmmn", "dmn")),
            Map.entry("com.example.spike.engineshared.api.SecurityPolicyKeys",
                    Set.of("engineshared", "bpmn", "cmmn")),
            Map.entry("com.example.spike.engineshared.api.EngineTenant",
                    Set.of("engineshared", "bpmn", "cmmn", "design",
                            "dmn")),
            Map.entry("com.example.spike.engineshared.api.EngineErrorMessages",
                    Set.of("engineshared", "bpmn", "cmmn")),
            Map.entry("com.example.spike.engineshared.api.ProblemIds",
                    Set.of("engineshared", "bpmn", "cmmn", "dmn")),
            Map.entry("com.example.spike.engineshared.api.ValidationProblem",
                    Set.of("engineshared", "bpmn", "cmmn", "design",
                            "dmn")),
            Map.entry("com.example.spike.decisionservice.api.DecisionServiceEvaluation",
                    Set.of("decisionservice", "design")),
            // Step 6a contracts. AuditTrailReader also lists inspect:
            // InspectInstanceService already read the audit trail
            // before 6a (observed), so the allowlist records the real
            // consumer instead of splitting a seventh audit contract.
            // ADR-0008: recordstore joins for record-export audit.
            // Hub RBAC lat2 (QA D-07): security joins for RBAC
            // admin audit (AUTHORITY), architect ratify at merge.
            // Report designer 2026-12-25: report ghi audit
            // preview/print/export thang AuditTrail (hash-chain),
            // khong qua port rieng.
            Map.entry("com.example.spike.audit.api.AuditTrail",
                    Set.of("audit", "assignment", "comments", "content",
                            "dataobject", "design", "eventregistry", "form",
                            "governance", "history", "hub", "identity",
                            "inspect", "page", "recordstore", "report", "allocation",
                            "security", "sla", "work")),
                            "inspect", "page", "recordstore", "report",
                            "security", "sla", "work",
                            // P0 ledger 2026-12-25 (ADR-0013).
                            "ledger")),
                            "security", "sla", "work", "datagraph")),
            Map.entry("com.example.spike.audit.api.AuditTrailReader",
                    Set.of("audit", "hub", "inspect")),
            Map.entry("com.example.spike.audit.api.AuditSearch",
                    Set.of("audit", "hub", "sla")),
            Map.entry("com.example.spike.audit.api.AuditIndexAdmin",
                    Set.of("audit", "hub")),
            // ADR-0008: hash-chain admin is hub-operator only;
            // request context is set by the app assembly (not a
            // module) and read inside audit.
            Map.entry("com.example.spike.audit.api.AuditChainAdmin",
                    Set.of("audit", "hub")),
            Map.entry("com.example.spike.audit.api.AuditRequestContext",
                    Set.of("audit")),
            Map.entry("com.example.spike.secrets.api.SecretResolver",
                    Set.of("secrets", "serviceregistry", "identity")),
            Map.entry("com.example.spike.secrets.api.SecretLookup",
                    Set.of("secrets", "serviceregistry", "identity",
                            "eventregistry", "notification")),
            Map.entry("com.example.spike.secrets.api.SecretContext",
                    Set.of("secrets", "serviceregistry", "identity",
                            "eventregistry", "notification",
                            "governance")),
            Map.entry("com.example.spike.secrets.api.SecretRefs",
                    Set.of("secrets", "serviceregistry", "identity",
                            "eventregistry", "notification",
                            "governance")),
            // Hub OAuth + git PR merge (design 2026-12-24
            // D3/D4, ADR-0004): one BoundSecretPort for
            // serviceregistry/eventregistry/governance, OAuth
            // client admin via hub, runtime via serviceregistry.
            Map.entry("com.example.spike.secrets.api.BoundSecretPort",
                    Set.of("secrets", "serviceregistry",
                            "eventregistry", "governance")),
            Map.entry("com.example.spike.secrets.api.OAuthClientAdmin",
                    Set.of("secrets", "hub")),
            Map.entry("com.example.spike.secrets.api.OAuthClientRuntime",
                    Set.of("secrets", "serviceregistry")),
            // Hub/OAuth revoke slice (2026-12-24): minted-token
            // ledger port, consumer serviceregistry only; the
            // admin trigger stays behind OAuthClientAdmin/hub.
            Map.entry("com.example.spike.secrets.api.OAuthTokenRevocationPort",
                    Set.of("secrets", "serviceregistry")),
            Map.entry("com.example.spike.web.api.HttpTransport",
                    Set.of("web", "serviceregistry", "identity",
                            "governance")),
            Map.entry("com.example.spike.security.api.AbacAccess",
                    Set.of("security", "form", "history", "search", "work",
                            "hub")),
            Map.entry("com.example.spike.security.api.SecurityPolicies",
                    Set.of("security", "design", "hub", "history", "search",
                            "work")),
            // HR fix slice A: template installer (recordstore) cap
            // RBAC be mat qua port cua security; impl o security.
            Map.entry("com.example.spike.security.api.TemplateSurfaceAccessPort",
                    Set.of("security", "recordstore")),
            Map.entry("com.example.spike.security.api.ModelContentGuard",
                    Set.of("security", "decisionservice", "notification",
                            "dashboard", "design")),
            Map.entry("com.example.spike.org.api.OrgProfileSync",
                    Set.of("org", "identity")),
            // Hub RBAC lat2: recordstore SubjectAttributes provider
            // reads org profile; security reads membership/step-up.
            // Architect ratify at merge.
            // Slice C 2026-12-24: work resolves approval scope
            // (org unit members) for generic record approvals.
            Map.entry("com.example.spike.org.api.OrgDirectory",
                    Set.of("org", "assignment", "sla", "security", "form",
                            "notification", "identity", "recordstore",
                            "work")),
            // Core-define integrator 2026-12-24: design so hash
            // canonical khi publish man hinh template (khong ghi
            // de trung ma khac noi dung).
            Map.entry("com.example.spike.form.api.SeedDefinitionSync",
                    Set.of("form", "page", "design")),
            // Step 8a cluster A: sr:reference vocabulary moved
            // notification.api -> engineshared.api (design s2.1
            // #2+3 exact consumer sets); the resolver class is
            // gone, its port entry above carries the consumers.
            Map.entry("com.example.spike.engineshared.api.SrReference",
                    Set.of("engineshared", "assignment", "audit",
                            "decisionservice", "notification")),
            // INT-REV-RUNTIME-6 (ADR-0006): bpmn joins for the one
            // sr recognition rule (SrReferenceKeys.isSrElement),
            // symmetric with SlaReferenceSyntax; syntax only.
            Map.entry("com.example.spike.engineshared.api.SrReferenceKeys",
                    Set.of("engineshared", "audit", "decisionservice",
                            "notification", "bpmn")),
            Map.entry("com.example.spike.identity.api.CanonicalMembership",
                    Set.of("identity", "assignment", "content", "history",
                            "hub", "search", "work", "security")),
            Map.entry("com.example.spike.identity.api.IdentityDirectory",
                    Set.of("identity", "comments", "form", "hub")),
            Map.entry("com.example.spike.identity.api.StepUpGuard",
                    Set.of("identity", "design", "security")),
            // Slice C 2026-12-24: work resolves approver group
            // members for generic record approvals.
            Map.entry("com.example.spike.identity.api.GroupMembers",
                    Set.of("identity", "notification", "work")),
            // Step 8a-3 #8: org routing reaches availability only
            // through its own driven port; the identity query is
            // identity-internal now, adapter in identity.
            Map.entry("com.example.spike.identity.api.UserAvailabilityQuery",
                    Set.of("identity")),
            Map.entry("com.example.spike.org.api.UserAvailabilityPort",
                    Set.of("org", "identity")),
            // Step 8a-4: authoring gate for the three model types;
            // instance access for businessApi + test runtimes.
            Map.entry("com.example.spike.design.api.AuthoringGate",
                    Set.of("design", "usermodel", "businessapimodel",
                            "testmodel")),
            Map.entry("com.example.spike.design.api.InstanceAccess",
                    Set.of("design", "businessapimodel", "testmodel")),
            Map.entry("com.example.spike.assignment.api.AssignmentTargets",
                    Set.of("assignment", "security", "design", "content",
                            "form", "search", "sla", "work")),
            // Step 6b contracts: driven ports are owner + adapter
            // only; writable/read contracts list their real
            // consumers measured at the B4/B5 checkpoints.
            Map.entry("com.example.spike.action.api.ModelReferencePort",
                    Set.of("action", "design")),
            Map.entry("com.example.spike.query.api.ModelReferencePort",
                    Set.of("query", "design")),
            Map.entry("com.example.spike.decisionservice.api.ModelReferencePort",
                    Set.of("decisionservice", "design")),
            Map.entry("com.example.spike.notification.api.ModelReferencePort",
                    Set.of("notification", "design")),
            Map.entry("com.example.spike.dashboard.api.ModelReferencePort",
                    Set.of("dashboard", "design")),
            Map.entry("com.example.spike.design.api.VersionedModelReadContribution",
                    Set.of("design", "usermodel", "businessapimodel",
                            "testmodel")),
            Map.entry("com.example.spike.design.api.VersionedModelDeployContribution",
                    Set.of("design", "usermodel", "businessapimodel",
                            "testmodel")),
            Map.entry("com.example.spike.design.api.ModelReferences",
                    Set.of("design", "usermodel", "businessapimodel",
                            "testmodel")),
            Map.entry("com.example.spike.action.api.ActionExecution",
                    Set.of("action", "businessapimodel")),
            Map.entry("com.example.spike.testmodel.api.TestModels",
                    Set.of("testmodel", "inspect")),
            Map.entry("com.example.spike.content.api.ContentDocuments",
                    Set.of("content", "hub", "history")),
            Map.entry("com.example.spike.content.api.ContentQuery",
                    Set.of("content", "hub", "history", "search")),
            Map.entry("com.example.spike.content.api.ContentTemplates",
                    Set.of("content", "design", "notification")),
            Map.entry("com.example.spike.form.api.ComponentPermissions",
                    Set.of("form", "action", "eventregistry")),
            Map.entry("com.example.spike.page.api.PageData",
                    Set.of("page", "dashboard")),
            Map.entry("com.example.spike.design.api.AppPackages",
                    Set.of("design", "governance")),
            Map.entry("com.example.spike.design.api.AppPermissionPort",
                    Set.of("design", "governance")),
            Map.entry("com.example.spike.design.api.DesignApps",
                    Set.of("design", "workspaceapp")),
            Map.entry("com.example.spike.design.api.WorkspaceAppConfigPort",
                    Set.of("design", "workspaceapp")),
            Map.entry("com.example.spike.governance.api.GovernanceAccess",
                    Set.of("governance", "workspaceapp")),
            // Step 6c contracts (DL-6-9): definition doors are
            // design-only except SlaDefinitions (page datasource,
            // work sample); runtime contracts list their real
            // consumers measured at the 6c design checkpoint.
            Map.entry("com.example.spike.action.api.ActionDefinitions",
                    Set.of("action", "design")),
            Map.entry("com.example.spike.query.api.QueryDefinitions",
                    Set.of("query", "design")),
            Map.entry("com.example.spike.notification.api.NotificationDefinitions",
                    Set.of("notification", "design")),
            Map.entry("com.example.spike.dashboard.api.DashboardComponentDefinitions",
                    Set.of("dashboard", "design")),
            Map.entry("com.example.spike.dashboard.api.DashboardReferenceRows",
                    Set.of("dashboard", "design")),
            Map.entry("com.example.spike.decisionservice.api.DecisionDefinitions",
                    Set.of("decisionservice", "design")),
            Map.entry("com.example.spike.eventregistry.api.EventDefinitions",
                    Set.of("eventregistry", "design")),
            Map.entry("com.example.spike.eventregistry.api.ChannelDefinitions",
                    Set.of("eventregistry", "design")),
            Map.entry("com.example.spike.sla.api.SlaDefinitions",
                    Set.of("sla", "design", "page", "work")),
            Map.entry("com.example.spike.assignment.api.AuthorityEnforcement",
                    Set.of("assignment", "form", "notification")),
            Map.entry("com.example.spike.notification.api.NotificationDelivery",
                    Set.of("notification", "comments", "sla")),
            // Step 8a cluster A: synchronous deprovision port,
            // owner identity + adapter notification only.
            Map.entry("com.example.spike.identity.api.DeprovisionNotificationPort",
                    Set.of("identity", "notification")),
            Map.entry("com.example.spike.notification.api.NotificationRuntime",
                    Set.of("notification", "sla", "design")),
            Map.entry("com.example.spike.search.api.SearchIndexing",
                    Set.of("search", "work")),
            Map.entry("com.example.spike.search.api.SearchIndexAdmin",
                    Set.of("search", "hub")),
            Map.entry("com.example.spike.search.api.SearchItems",
                    Set.of("search", "query")),
            Map.entry("com.example.spike.query.api.QueryExecution",
                    Set.of("query", "page")),
            Map.entry("com.example.spike.history.api.DecisionAudit",
                    Set.of("history", "decisionservice", "design")),
            Map.entry("com.example.spike.history.api.Housekeeping",
                    Set.of("history", "hub")),
            Map.entry("com.example.spike.history.api.DomainEventTrend",
                    Set.of("history", "hub")),
            Map.entry("com.example.spike.eventregistry.api.EventAuditTrail",
                    Set.of("eventregistry", "hub")),
            Map.entry("com.example.spike.sla.api.SlaAuditTrail",
                    Set.of("sla", "hub")),
            Map.entry("com.example.spike.sla.api.ServiceCallTracking",
                    Set.of("sla", "serviceregistry")));
    // HeaderIdentity parse policies: each delegate site keeps the
    // exact policy family it was pinned to in step 6a A3 (the two
    // empty-identity gate families must not converge silently).
    private static final Map<String, Set<String>> POLICY_CONSUMERS = Map.of(
            "LEGACY_SET_OF", Set.of("web", "security", "eventregistry",
                    "sla", "notification", "identity"),
            "LEGACY_DEDUPE", Set.of("web", "identity"),
            "DEDUPE_TRIM", Set.of("web", "form", "content", "datasource"),
            "COMMENT", Set.of("web", "comments"),
            "AUTHENTICATE_SET_OF", Set.of("web"));
    private static final Pattern POLICY_USE = Pattern.compile(
            "\\bPolicy\\.([A-Z_]+)\\b");
    // javax.imageio and other JDK javax.* packages are not framework
    // coupling; only the Java EE javax namespaces count here.
    private static final Set<String> FRAMEWORK_PREFIXES = Set.of(
            "org.springframework.", "jakarta.",
            "javax.annotation.", "javax.inject.", "javax.json.",
            "javax.persistence.", "javax.servlet.", "javax.transaction.",
            "javax.validation.", "javax.ws.rs.", "javax.xml.bind.",
            "org.hibernate.", "tools.jackson.", "com.fasterxml.jackson.");

    private static Map<String, Integer> tierMap() {
        Map<String, Integer> tier = new HashMap<>();
        tier.put("kernel", 0);
        for (String module : List.of("bpmn", "cmmn", "dmn",
                "engineshared")) {
            tier.put(module, 1);
        }
        for (String module : List.of("action", "assignment", "audit",
                "comments", "content", "dashboard",
                "datadictionary", "dataobject", "decisionservice",
                "eventregistry", "form", "history", "identity",
                "masterdata", "notification", "org", "page",
                "query", "search", "secrets", "security", "serviceregistry",
                "sla", "web",
                // Core generic GĐ1 (ADR-0002): three platform modules.
                "expression", "recordmodel", "recordstore",
                // Report designer 2026-12-25: platform module 42.
                "report",
                // Data Source registry 2026-12-25 (ADR-0013): depends kernel+web only.
                "datasource",
                // Allocation P0 2026-12-25 (ADR-0014).
                "allocation")) {
                // P0 ledger 2026-12-25 (ADR-0013): platform module 43.
                "ledger")) {
                // P0 graph 2026-12-25 (ADR-0013): platform module 43.
                "datagraph")) {
                // Schedule/Calendar P0 2026-12-25: platform module 43.
                "schedule")) {
            tier.put(module, 2);
        }
        for (String module : List.of("design", "work", "hub", "inspect",
                "workspaceapp", "governance", "usermodel",
                "businessapimodel", "testmodel")) {
            tier.put(module, 3);
        }
        return Map.copyOf(tier);
    }

    private static final Set<String> KERNEL_ALLOWED_PREFIXES =
            Set.of("java.util.", "java.time.", "java.math.", "java.lang.");
    private static final Set<String> KERNEL_FORBIDDEN_PREFIXES =
            Set.of("java.lang.reflect.", "java.lang.invoke.");
    private static final Set<String> KERNEL_ALLOWED_EXACT = Set.of(
            "org.springframework.stereotype.Component",
            "tools.jackson.databind.JsonNode",
            // P0 kernel admission (2026-12-23, integrator):
            // kernel.net.AddressScope is pure address vocabulary
            // (no policy, no I/O, no DNS) used by engineshared,
            // web, secrets and audit; InetAddress is its input
            // type only. Exact class, java.net stays forbidden
            // otherwise (URI probe below).
            "java.net.InetAddress");

    private record Graph(Set<String> modules,
                         Map<String, Integer> edges,
                         Map<String, Integer> internal,
                         Map<String, Integer> nonApi,
                         Map<String, Integer> tier,
                         Set<String> pairs,
                         int apiOwnInfrastructureImports,
                         List<String> apiOtherInfrastructureImports,
                         int kernelImports,
                         int kernelClasses,
                         int kernelPublicMembers,
                         int domainFrameworkImports,
                         Map<String, Integer> apiSurfaceClasses,
                         Map<String, Integer> apiSurfaceMembers,
                         Map<String, Integer> frameworkApi,
                         List<String> kernelViolations,
                         List<String> boundaryViolations) {
    }

    /** Distinct (file, outermost class) references extracted from one file. */
    private record Extraction(Set<String> spikeReferences,
                              Set<String> externalReferences,
                              List<String> violations) {
    }

    @Test
    void couplingOnlyDecreasesFromBaseline() throws IOException {
        Graph graph = scan();
        Baseline baseline = Baseline.load();
        List<String> violations = new ArrayList<>();

        checkRatchet("module edge", graph.edges(), baseline.edges(), violations);
        checkRatchet("internal-layer import", graph.internal(), baseline.internal(), violations);
        checkRatchet("non-api cross-module pair", graph.nonApi(), baseline.nonApi(), violations);
        checkRatchet("tier-violation pair", graph.tier(), baseline.tier(), violations);

        for (String pair : graph.pairs()) {
            if (!baseline.pairs().contains(pair)) {
                violations.add("new bidirectional module pair: " + pair);
            }
        }
        int cross = graph.edges().values().stream().mapToInt(Integer::intValue).sum();
        int internalTotal = graph.internal().values().stream().mapToInt(Integer::intValue).sum();
        if (cross > baseline.metric("crossModuleImports")) {
            violations.add("crossModuleImports " + cross + " > baseline "
                    + baseline.metric("crossModuleImports"));
        }
        if (internalTotal > baseline.metric("internalLayerImports")) {
            violations.add("internalLayerImports " + internalTotal + " > baseline "
                    + baseline.metric("internalLayerImports"));
        }
        if (graph.apiOwnInfrastructureImports() > baseline.metric("apiOwnInfrastructureImports")) {
            violations.add("apiOwnInfrastructureImports " + graph.apiOwnInfrastructureImports()
                    + " > baseline " + baseline.metric("apiOwnInfrastructureImports"));
        }
        if (graph.modules().size() > baseline.metric("modules")) {
            violations.add("modules " + graph.modules().size()
                    + " > baseline " + baseline.metric("modules"));
        }
        if (graph.edges().size() > baseline.metric("moduleEdges")) {
            violations.add("moduleEdges " + graph.edges().size()
                    + " > baseline " + baseline.metric("moduleEdges"));
        }
        if (graph.pairs().size() > baseline.metric("bidirectionalPairs")) {
            violations.add("bidirectionalPairs " + graph.pairs().size()
                    + " > baseline " + baseline.metric("bidirectionalPairs"));
        }
        int nonApiTotal = graph.nonApi().values().stream()
                .mapToInt(Integer::intValue).sum();
        if (nonApiTotal > baseline.metric("nonApiCrossPairs")) {
            violations.add("nonApiCrossPairs " + nonApiTotal + " > baseline "
                    + baseline.metric("nonApiCrossPairs"));
        }
        int tierTotal = graph.tier().values().stream()
                .mapToInt(Integer::intValue).sum();
        if (tierTotal > baseline.metric("tierViolationPairs")) {
            violations.add("tierViolationPairs " + tierTotal + " > baseline "
                    + baseline.metric("tierViolationPairs"));
        }
        if (graph.tier().size() > baseline.metric("tierViolationEdges")) {
            violations.add("tierViolationEdges " + graph.tier().size()
                    + " > baseline " + baseline.metric("tierViolationEdges"));
        }
        if (graph.domainFrameworkImports()
                > baseline.metric("domainFrameworkImports")) {
            violations.add("domainFrameworkImports "
                    + graph.domainFrameworkImports() + " > baseline "
                    + baseline.metric("domainFrameworkImports"));
        }
        // Api-surface tripwire: a new contract class, public member
        // or framework import in a contract file forces the same
        // admission discussion as the kernel.
        for (String module : API_SURFACE_MODULES) {
            String label = "apiSurface"
                    + Character.toUpperCase(module.charAt(0))
                    + module.substring(1);
            int classes = graph.apiSurfaceClasses().getOrDefault(module, 0);
            if (classes > baseline.metric(label + "Classes")) {
                violations.add(label + "Classes " + classes + " > baseline "
                        + baseline.metric(label + "Classes")
                        + " (api surface needs architect review)");
            }
            int members = graph.apiSurfaceMembers().getOrDefault(module, 0);
            if (members > baseline.metric(label + "PublicMembers")) {
                violations.add(label + "PublicMembers " + members
                        + " > baseline " + baseline.metric(label + "PublicMembers")
                        + " (api surface needs architect review)");
            }
            int framework = graph.frameworkApi().getOrDefault(module, 0);
            if (framework > baseline.metric("frameworkApi" + label.substring(10))) {
                violations.add("frameworkApi" + label.substring(10) + " "
                        + framework + " > baseline "
                        + baseline.metric("frameworkApi" + label.substring(10))
                        + " (framework import in contract file needs"
                        + " architect review)");
            }
        }
        // Kernel admission tripwires: depending on the fan-out-0 kernel is
        // the intended direction, but every new kernel consumer, class or
        // public member forces an admission discussion instead of drifting.
        if (graph.kernelImports() > baseline.metric("kernelImports")) {
            violations.add("kernelImports " + graph.kernelImports()
                    + " > baseline " + baseline.metric("kernelImports")
                    + " (kernel admission needs architect review)");
        }
        if (graph.kernelClasses() > baseline.metric("kernelClasses")) {
            violations.add("kernelClasses " + graph.kernelClasses()
                    + " > baseline " + baseline.metric("kernelClasses")
                    + " (kernel admission needs architect review)");
        }
        if (graph.kernelPublicMembers() > baseline.metric("kernelPublicMembers")) {
            violations.add("kernelPublicMembers " + graph.kernelPublicMembers()
                    + " > baseline " + baseline.metric("kernelPublicMembers")
                    + " (kernel admission needs architect review)");
        }
        assertTrue(violations.isEmpty(),
                () -> "Architecture ratchet violated (coupling may only decrease; "
                        + "baseline changes need architect review):\n - "
                        + String.join("\n - ", violations));
    }

    @Test
    void moduleBoundaryContract() throws IOException {
        Map<String, Path> roots = moduleRoots();
        Graph graph = scan();
        List<String> violations = new ArrayList<>();
        for (String module : graph.modules()) {
            if (!MODULES_WITHOUT_API.contains(module)
                    && !Files.isDirectory(roots.get(module).resolve("api"))) {
                violations.add("module '" + module + "' has no api package (public contract door)");
            }
        }
        violations.addAll(graph.apiOtherInfrastructureImports());
        violations.addAll(graph.kernelViolations());
        violations.addAll(graph.boundaryViolations());
        assertTrue(violations.isEmpty(),
                () -> "Module boundary contract violated:\n - " + String.join("\n - ", violations));
    }

    private static void checkRatchet(String kind, Map<String, Integer> actual,
                                     Map<String, Integer> baseline, List<String> violations) {
        for (Map.Entry<String, Integer> entry : actual.entrySet()) {
            Integer allowed = baseline.get(entry.getKey());
            if (allowed == null) {
                violations.add("new " + kind + ": " + entry.getKey() + "=" + entry.getValue());
            } else if (entry.getValue() > allowed) {
                violations.add(kind + " grew: " + entry.getKey() + " " + allowed
                        + " -> " + entry.getValue());
            }
        }
    }

    private static Graph scan() throws IOException {
        Map<String, Path> roots = moduleRoots();
        Set<String> modules = new TreeSet<>(roots.keySet());
        List<String> tierViolations = new ArrayList<>();
        for (String module : modules) {
            if (!TIER.containsKey(module)) {
                tierViolations.add("module '" + module
                        + "' has no tier in the TIER map (declare its tier"
                        + " in the same diff that adds the module)");
            }
        }
        for (String module : TIER.keySet()) {
            if (!modules.contains(module)) {
                tierViolations.add("TIER map lists module '" + module
                        + "' which does not exist on disk (stale tier entry)");
            }
        }
        Map<String, Integer> edges = new TreeMap<>();
        Map<String, Integer> internal = new TreeMap<>();
        Map<String, Integer> nonApi = new TreeMap<>();
        Map<String, Integer> tier = new TreeMap<>();
        Map<String, Integer> apiSurfaceClasses = new TreeMap<>();
        Map<String, Integer> apiSurfaceMembers = new TreeMap<>();
        Map<String, Integer> frameworkApi = new TreeMap<>();
        int domainFrameworkImports = 0;
        List<String> apiOtherInfra = new ArrayList<>();
        List<String> kernelViolations = new ArrayList<>();
        List<String> boundaryViolations = new ArrayList<>(tierViolations);
        int apiOwnInfra = 0;
        int kernelImports = 0;
        int kernelClasses = 0;
        int kernelPublicMembers = 0;

        // Package ownership over the whole jar: in the multi-module
        // layout each module has its own src/main/java, so every
        // .java file there outside the module's package subtree is
        // a split/shadow class. In the old single-module layout all
        // modules share one java root; the outside walk would flag
        // the other modules, so it only runs when the java root is
        // unique to this module (the package-declaration check
        // below still runs in both layouts).
        Map<Path, Integer> javaRootOwners = new HashMap<>();
        for (Path root : roots.values()) {
            javaRootOwners.merge(javaRootOf(root), 1, Integer::sum);
        }
        for (String module : modules) {
            Path moduleRoot = roots.get(module);
            Path javaRoot = javaRootOf(moduleRoot);
            if (javaRootOwners.getOrDefault(javaRoot, 0) == 1
                    && Files.isDirectory(javaRoot)) {
                try (Stream<Path> stream = Files.walk(javaRoot)) {
                    for (Path file : stream
                            .filter(p -> p.toString().endsWith(".java"))
                            .filter(p -> !p.startsWith(moduleRoot))
                            .filter(p -> !"module-info.java".equals(
                                    p.getFileName().toString()))
                            .toList()) {
                        boundaryViolations.add("[shadow] "
                                + javaRoot.relativize(file)
                                + " in module '" + module
                                + "' sources is outside its package "
                                + "com.example.spike." + module
                                + " (split/shadow package: another"
                                + " module's package must not be"
                                + " declared from this jar)");
                    }
                }
            }
            try (Stream<Path> stream = Files.walk(moduleRoot)) {
                for (Path file : stream.filter(p -> p.toString().endsWith(".java")).toList()) {
                    Path rel = Path.of(module).resolve(
                            moduleRoot.relativize(file));
                    String layer = rel.getNameCount() > 2 ? rel.getName(1).toString() : "";
                    if (API_ONLY_MODULES.contains(module) && "api".equals(layer)
                            && rel.getNameCount() != 3) {
                        boundaryViolations.add(rel + ": api package of API-only module '"
                                + module + "' must be flat (contract classes sit directly"
                                + " in " + module + "/api, no subpackage)");
                    }
                    String stripped = stripCommentsAndStrings(
                            Files.readString(file, StandardCharsets.UTF_8));
                    // The declared package must be the path package:
                    // a file physically inside this module while
                    // declaring another module's package still lands
                    // in that package in the jar (shadow class).
                    String expectedPackage = SPIKE_PREFIX + module
                            + (rel.getNameCount() > 2
                                    ? "." + rel.subpath(1,
                                            rel.getNameCount() - 1)
                                            .toString()
                                            .replace('/', '.')
                                            .replace('\\', '.')
                                    : "");
                    Matcher packageDeclaration =
                            PACKAGE_DECLARATION.matcher(stripped);
                    String declaredPackage = packageDeclaration.find()
                            ? packageDeclaration.group(1)
                                    .replaceAll("\\s+", "")
                            : "";
                    if (!expectedPackage.equals(declaredPackage)) {
                        boundaryViolations.add("[shadow] " + rel
                                + " declares package "
                                + (declaredPackage.isEmpty()
                                        ? "<none>" : declaredPackage)
                                + ", expected " + expectedPackage
                                + " (class file lands in the declared"
                                + " package, outside this module)");
                    }
                    Extraction extraction = extractReferences(stripped, module, layer);
                    for (String violation : extraction.violations()) {
                        boundaryViolations.add(rel + ": " + violation);
                    }
                    if ("domain".equals(layer) && rel.getNameCount() == 3) {
                        for (String external : extraction.externalReferences()) {
                            if (isDomainFrameworkExternal(external)) {
                                domainFrameworkImports++;
                            }
                        }
                    }
                    String fileName = rel.getFileName().toString();
                    if (API_SURFACE_MODULES.contains(module)
                            && "api".equals(layer) && rel.getNameCount() == 3
                            && isSurfaceFile(fileName)) {
                        apiSurfaceClasses.merge(module, 1, Integer::sum);
                        apiSurfaceMembers.merge(module,
                                countKernelPublicMembers(stripped),
                                Integer::sum);
                        for (String external : extraction.externalReferences()) {
                            if (isDomainFrameworkExternal(external)) {
                                frameworkApi.merge(module, 1, Integer::sum);
                            }
                        }
                    }
                    Matcher policyUse = POLICY_USE.matcher(stripped);
                    while (policyUse.find()) {
                        Set<String> allowed = POLICY_CONSUMERS.get(
                                policyUse.group(1));
                        if (allowed != null && !allowed.contains(module)) {
                            boundaryViolations.add(rel + ": module '" + module
                                    + "' may not delegate HeaderIdentity"
                                    + " Policy." + policyUse.group(1)
                                    + " (policy allowlist " + allowed + ")");
                        }
                    }
                    if ("kernel".equals(module)) {
                        kernelClasses++;
                        kernelPublicMembers += countKernelPublicMembers(stripped);
                        for (String external : extraction.externalReferences()) {
                            if (!isKernelExternalAllowed(external)) {
                                kernelViolations.add("kernel class " + rel
                                        + " references forbidden external " + external
                                        + " (kernel allowlist: java.util/time/math/lang"
                                        + " minus reflect/invoke, plus exact Component/JsonNode)");
                            }
                        }
                    }
                    // One merged pair set per file, one shared edge path:
                    // import and FQCN spellings of the same outermost class
                    // are the same dependency and count exactly once.
                    for (String reference : extraction.spikeReferences()) {
                        for (String violation : apiOnlyViolations(module, layer, reference)) {
                            boundaryViolations.add(rel + ": " + violation);
                        }
                        for (String violation : step4ReferenceViolations(
                                module, layer, fileName, reference)) {
                            boundaryViolations.add(rel + ": " + violation);
                        }
                        String[] segments = reference.split("\\.");
                        String other = segments[3];
                        String sub = segments.length > 4 ? segments[4] : "";
                        if ("api".equals(layer) && "infrastructure".equals(sub)) {
                            if (other.equals(module)) {
                                apiOwnInfra++;
                            } else if (modules.contains(other)) {
                                apiOtherInfra.add("api class " + rel + " references "
                                        + other + ".infrastructure internals (" + reference + ")");
                            }
                        }
                        if (other.equals(module) || !modules.contains(other)) {
                            continue;
                        }
                        if ("kernel".equals(module)) {
                            kernelViolations.add("kernel fan-out: " + rel + " references "
                                    + reference + " (kernel must depend on no module)");
                            continue;
                        }
                        if ("kernel".equals(other)) {
                            kernelImports++;
                            continue;
                        }
                        edges.merge(module + "->" + other, 1, Integer::sum);
                        if (INTERNAL_LAYERS.contains(sub)) {
                            internal.merge(module + "->" + other + "." + sub, 1, Integer::sum);
                        }
                        if (!isFlatApiClass(reference)) {
                            nonApi.merge(module + "->" + other, 1, Integer::sum);
                            if (!SHARED_AUTHORING_KIT.contains(
                                    module + "->" + reference)) {
                                boundaryViolations.add(rel
                                        + ": non-api cross-module reference "
                                        + reference + " is outside the "
                                        + "SHARED_AUTHORING_KIT allowlist "
                                        + "(step 8a-4, DL8-4: exactly the 9 "
                                        + "model-type -> design kit pairs)");
                            }
                        }
                        if (isTierViolation(module, other)) {
                            tier.merge(module + "->" + other, 1, Integer::sum);
                        }
                    }
                }
            }
        }
        Set<String> pairs = new TreeSet<>();
        for (String edge : edges.keySet()) {
            String[] parts = edge.split("->");
            if (parts[0].compareTo(parts[1]) < 0 && edges.containsKey(parts[1] + "->" + parts[0])) {
                pairs.add(parts[0] + "<->" + parts[1]);
            }
        }
        return new Graph(modules, edges, internal, nonApi, tier, pairs,
                apiOwnInfra, apiOtherInfra,
                kernelImports, kernelClasses, kernelPublicMembers,
                domainFrameworkImports, apiSurfaceClasses, apiSurfaceMembers,
                frameworkApi, kernelViolations, boundaryViolations);
    }

    /** Flat api class: exactly {@code com.example.spike.<module>.api.<Class>}. */
    private static boolean isFlatApiClass(String reference) {
        String[] segments = reference.split("\\.");
        return segments.length == 6
                && "api".equals(segments[4])
                && Character.isUpperCase(segments[5].charAt(0));
    }

    private static boolean isTierViolation(String source, String target) {
        Integer sourceTier = TIER.get(source);
        Integer targetTier = TIER.get(target);
        return sourceTier != null && targetTier != null
                && targetTier > sourceTier;
    }

    private static boolean isDomainFrameworkExternal(String outermost) {
        for (String prefix : FRAMEWORK_PREFIXES) {
            if (outermost.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Cluster contract file for the api-clean rule and the api-surface
     * tripwire: flat api file that is not a controller, exception
     * handler, ApiPaths or the content caller factory. Controllers
     * still call their own module's application services (debt until
     * API_ONLY at steps 6-7); contract files may not.
     */
    /**
     * Api-surface file: contract file minus pure vocabulary
     * (exception/defaults/constants/ErrorCodes carry no capability,
     * step 6a design 7.5/7.6). The api-clean rule still applies to
     * vocabulary files through isContractFile.
     */
    private static boolean isSurfaceFile(String fileName) {
        return isContractFile(fileName)
                && !fileName.endsWith("Exception.java")
                && !fileName.endsWith("Defaults.java")
                && !fileName.endsWith("Constants.java")
                && !"ErrorCodes.java".equals(fileName);
    }

    private static boolean isContractFile(String fileName) {
        return fileName.endsWith(".java")
                && !fileName.endsWith("Controller.java")
                && !fileName.endsWith("ExceptionHandler.java")
                && !"ApiPaths.java".equals(fileName)
                && !"ContentCallerFactory.java".equals(fileName)
                && !"package-info.java".equals(fileName);
    }

    /**
     * Step 4 hard rules on one normalized outermost-class reference:
     * forbidden edges, cluster edges 100% flat-api, no cross-module
     * controller/handler/ApiPaths, port consumer allowlist, and
     * api-clean cluster contract files. Same-module references are
     * only checked by the api-clean rule (a contract file must not
     * reach its own module's internals either).
     */
    private static List<String> step4ReferenceViolations(String sourceModule,
                                                         String sourceLayer,
                                                         String sourceFile,
                                                         String reference) {
        String[] segments = reference.split("\\.");
        if (segments.length < 4) {
            return List.of();
        }
        String target = segments[3];
        List<String> violations = new ArrayList<>();
        if (!target.equals(sourceModule)) {
            String edge = sourceModule + "->" + target;
            if ("web".equals(sourceModule) && !"kernel".equals(target)) {
                violations.add("web fan-out: web may reference no module"
                        + " besides the kernel, not " + reference);
            }
            if (segments.length > 4 && "http".equals(segments[4])
                    && !"kernel".equals(target)) {
                violations.add("cross-module reference into http package"
                        + " of '" + target + "': " + reference);
            }
            if (FORBIDDEN_EDGES.contains(edge)) {
                violations.add("forbidden edge " + edge
                        + " must stay absent (" + reference + ")");
            }
            if (CLUSTER_API_EDGES.contains(edge) && !isFlatApiClass(reference)) {
                violations.add("cluster edge " + edge
                        + " must be a flat api class, not " + reference);
            }
            String className = segments[segments.length - 1];
            if (className.endsWith("Controller")
                    || className.endsWith("ExceptionHandler")
                    || "ApiPaths".equals(className)) {
                violations.add("cross-module reference to controller/handler/"
                        + "ApiPaths of '" + target + "': " + reference);
            }
        }
        Set<String> allowedConsumers = PORT_CONSUMERS.get(reference);
        if (allowedConsumers != null
                && !allowedConsumers.contains(sourceModule)) {
            violations.add("module '" + sourceModule
                    + "' may not reference port/contract " + reference
                    + " (consumer allowlist " + allowedConsumers
                    + "; a new consumer needs architect review)");
        }
        if (CLUSTER_MODULES.contains(sourceModule)
                && "api".equals(sourceLayer) && isContractFile(sourceFile)
                && !"kernel".equals(target) && !isFlatApiClass(reference)) {
            violations.add("cluster contract file references non-api class "
                    + reference + " (contract signatures must not leak"
                    + " internal types)");
        }
        return violations;
    }

    /**
     * Steps 2-3 hard contract for API-only modules, on one normalized
     * outermost-class reference (see class javadoc). A flat api class is
     * exactly {@code com.example.spike.<module>.api.<Class>}: nested
     * types behind it were already cut by normalization, while an
     * {@code api} subpackage, an internal layer or a module-root class
     * never matches that shape.
     */
    private static List<String> apiOnlyViolations(String sourceModule,
                                                  String sourceLayer,
                                                  String reference) {
        String[] segments = reference.split("\\.");
        if (segments.length < 4) {
            return List.of();
        }
        String target = segments[3];
        boolean flatApiClass = segments.length == 6
                && "api".equals(segments[4])
                && Character.isUpperCase(segments[5].charAt(0));
        List<String> violations = new ArrayList<>();
        if (!target.equals(sourceModule) && API_ONLY_MODULES.contains(target)
                && !flatApiClass) {
            violations.add("reference to API-only module '" + target
                    + "' must be a flat api class (" + target
                    + ".api.<Class>), not " + reference);
            return violations;
        }
        if (API_ONLY_MODULES.contains(sourceModule) && "api".equals(sourceLayer)) {
            if (target.equals(sourceModule) && !flatApiClass) {
                violations.add("api class of API-only module '" + sourceModule
                        + "' references its own internals outside the flat api: "
                        + reference);
            } else if (!target.equals(sourceModule) && !"kernel".equals(target)
                    && segments.length > 4 && INTERNAL_LAYERS.contains(segments[4])) {
                violations.add("api class of API-only module '" + sourceModule
                        + "' references internal layer of '" + target + "': "
                        + reference + " (api must not leak internal types)");
            }
        }
        return violations;
    }

    /**
     * Extracts the distinct outermost-class references of one stripped file.
     * Order matters: parse every import first, blank exactly the parsed
     * import/package spans, then scan the remainder for inline FQCNs. An
     * import keyword surviving the blanking is a hard violation — the
     * scanner fails closed instead of silently dropping a dependency.
     */
    private static Extraction extractReferences(String stripped, String sourceModule,
                                                String sourceLayer) {
        Set<String> spikeReferences = new TreeSet<>();
        Set<String> externalReferences = new TreeSet<>();
        List<String> violations = new ArrayList<>();
        List<int[]> spans = new ArrayList<>();

        Matcher imports = IMPORT_STATEMENT.matcher(stripped);
        while (imports.find()) {
            spans.add(new int[]{imports.start(), imports.end()});
            String dotted = imports.group(1).replaceAll("\\s+", "");
            if (dotted.endsWith(".*")) {
                handleWildcard(dotted, sourceModule, sourceLayer,
                        externalReferences, violations);
            } else if (dotted.startsWith(SPIKE_PREFIX)) {
                spikeReferences.add(outermostClass(dotted));
            } else if (dotted.equals("com.example.spike")) {
                violations.add("import of the spike root package hides its target module");
            } else {
                externalReferences.add(outermostClass(dotted));
            }
        }
        Matcher packageStatement = PACKAGE_STATEMENT.matcher(stripped);
        while (packageStatement.find()) {
            spans.add(new int[]{packageStatement.start(), packageStatement.end()});
        }
        String rest = blankSpans(stripped, spans);

        Matcher leftover = LEFTOVER_IMPORT.matcher(rest);
        while (leftover.find()) {
            violations.add("unparsed import statement at line "
                    + lineNumber(rest, leftover.start())
                    + " (scanner fail-closed: fix the import or the scanner)");
        }
        Matcher fqcn = SPIKE_FQCN.matcher(rest);
        while (fqcn.find()) {
            String dotted = SPIKE_PREFIX + fqcn.group(1).replaceAll("\\s+", "");
            spikeReferences.add(outermostClass(dotted));
        }
        if ("kernel".equals(sourceModule) || "domain".equals(sourceLayer)) {
            collectExternalInline(rest, externalReferences);
        }
        return new Extraction(spikeReferences, externalReferences, violations);
    }

    private static void handleWildcard(String dotted, String sourceModule, String sourceLayer,
                                       Set<String> externalReferences,
                                       List<String> violations) {
        String base = dotted.substring(0, dotted.length() - 2);
        if (!base.startsWith(SPIKE_PREFIX) && !base.equals("com.example.spike")) {
            externalReferences.add(outermostClass(base));
            return;
        }
        String[] segments = base.split("\\.");
        if (segments.length == 3) {
            violations.add("wildcard import " + dotted
                    + " hides its target module (pair count must stay visible)");
            return;
        }
        String target = segments[3];
        if (!target.equals(sourceModule)) {
            violations.add("wildcard import " + dotted + " crosses the module boundary"
                    + " (hides the pair count; import classes explicitly)");
        } else if ("api".equals(sourceLayer) && segments.length > 4
                && "infrastructure".equals(segments[4])) {
            violations.add("api wildcard import " + dotted
                    + " hides the apiOwnInfrastructureImports count");
        } else if (API_ONLY_MODULES.contains(sourceModule)
                && "api".equals(sourceLayer)
                && !(segments.length == 5 && "api".equals(segments[4]))) {
            violations.add("api wildcard import " + dotted
                    + " references own internals outside the flat api of"
                    + " API-only module '" + sourceModule + "'");
        }
        // Same-module wildcard elsewhere is not cross-module coupling.
    }

    /**
     * Kernel-only inline external scan: a maximal dotted chain starting with
     * a lowercase segment and reaching an uppercase segment is treated as an
     * FQCN (java.util.List, okhttp3.OkHttpClient, ...). Chains starting
     * uppercase are type/member access, chains without an uppercase segment
     * are field/method access.
     */
    private static void collectExternalInline(String rest, Set<String> externalReferences) {
        Matcher chains = DOTTED_CHAIN.matcher(rest);
        while (chains.find()) {
            String chain = chains.group().replaceAll("\\s+", "");
            if (chain.startsWith(SPIKE_PREFIX)) {
                continue;
            }
            String[] segments = chain.split("\\.");
            if (!Character.isLowerCase(segments[0].charAt(0))
                    || segments[0].equals("this") || segments[0].equals("super")) {
                continue;
            }
            boolean reachesClass = false;
            for (int i = 1; i < segments.length; i++) {
                if (Character.isUpperCase(segments[i].charAt(0))) {
                    reachesClass = true;
                    break;
                }
            }
            if (reachesClass) {
                externalReferences.add(outermostClass(chain));
            }
        }
    }

    /**
     * Normalizes a dotted reference to its outermost class: cut at the first
     * uppercase segment (after the module segment for spike references),
     * dropping nested types, members and constants behind it.
     */
    private static String outermostClass(String dotted) {
        String[] segments = dotted.split("\\.");
        int firstClassSegment = dotted.startsWith(SPIKE_PREFIX) ? 4 : 0;
        for (int i = firstClassSegment; i < segments.length; i++) {
            if (Character.isUpperCase(segments[i].charAt(0))) {
                return String.join(".", List.of(segments).subList(0, i + 1));
            }
        }
        return dotted;
    }

    /** Exact-boundary allowlist on the normalized outermost class. */
    private static boolean isKernelExternalAllowed(String outermost) {
        if (KERNEL_ALLOWED_EXACT.contains(outermost)) {
            return true;
        }
        for (String forbidden : KERNEL_FORBIDDEN_PREFIXES) {
            if (outermost.startsWith(forbidden)
                    || outermost.equals(forbidden.substring(0, forbidden.length() - 1))) {
                return false;
            }
        }
        for (String allowed : KERNEL_ALLOWED_PREFIXES) {
            if (outermost.startsWith(allowed)
                    || outermost.equals(allowed.substring(0, allowed.length() - 1))) {
                return true;
            }
        }
        return false;
    }

    private static int countKernelPublicMembers(String stripped) {
        int count = 0;
        Matcher members = KERNEL_PUBLIC_MEMBER.matcher(stripped);
        while (members.find()) {
            count++;
        }
        return count;
    }

    /**
     * Blanks comments and string/char/text-block literals with spaces,
     * preserving newlines so line numbers in violations stay correct.
     */
    private static String stripCommentsAndStrings(String text) {
        char[] out = text.toCharArray();
        int n = text.length();
        int i = 0;
        while (i < n) {
            if (text.startsWith("//", i)) {
                int end = text.indexOf('\n', i);
                end = end < 0 ? n : end;
                blank(out, i, end);
                i = end;
            } else if (text.startsWith("/*", i)) {
                int end = text.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                blank(out, i, end);
                i = end;
            } else if (text.startsWith("\"\"\"", i)) {
                int j = i + 3;
                while (j < n) {
                    if (text.charAt(j) == '\\') {
                        j += 2;
                    } else if (text.startsWith("\"\"\"", j)) {
                        j += 3;
                        break;
                    } else {
                        j++;
                    }
                }
                blank(out, i, Math.min(j, n));
                i = j;
            } else if (text.charAt(i) == '"' || text.charAt(i) == '\'') {
                char quote = text.charAt(i);
                int j = i + 1;
                while (j < n) {
                    char c = text.charAt(j);
                    if (c == '\\') {
                        j += 2;
                    } else if (c == quote) {
                        j++;
                        break;
                    } else if (c == '\n') {
                        break;
                    } else {
                        j++;
                    }
                }
                blank(out, i, Math.min(j, n));
                i = j;
            } else {
                i++;
            }
        }
        return new String(out);
    }

    private static String blankSpans(String text, List<int[]> spans) {
        char[] out = text.toCharArray();
        for (int[] span : spans) {
            blank(out, span[0], span[1]);
        }
        return new String(out);
    }

    private static void blank(char[] out, int from, int to) {
        for (int k = from; k < to && k < out.length; k++) {
            if (out[k] != '\n') {
                out[k] = ' ';
            }
        }
    }

    private static int lineNumber(String text, int index) {
        int line = 1;
        for (int k = 0; k < index && k < text.length(); k++) {
            if (text.charAt(k) == '\n') {
                line++;
            }
        }
        return line;
    }

    /**
     * Scanner self-check: synthetic sources pinning the extraction rules of
     * step 1b, so a future regex edit cannot silently reopen the FQCN blind
     * spot or the style-neutrality guarantee.
     */
    @Test
    void scannerSelfCheck() {
        // Line-broken FQCN inline counts once.
        assertEquals(Set.of("com.example.spike.form.domain.AttachmentFields"),
                references("class X { com.example.spike\n.form.domain.AttachmentFields f; }",
                        "design", "api").spikeReferences(),
                "line-broken FQCN");
        // Line-broken / spaced import counts once and is not rescanned as FQCN.
        Extraction spacedImport = references(
                "import com.example.spike\n . form . domain . AttachmentFields ;\nclass X {}",
                "design", "api");
        assertEquals(Set.of("com.example.spike.form.domain.AttachmentFields"),
                spacedImport.spikeReferences(), "line-broken import");
        assertTrue(spacedImport.violations().isEmpty(), "line-broken import violations");
        // Two imports on one line both parse (present in the real tree).
        Extraction twoOnLine = references(
                "import java.util.List; import com.example.spike.form.domain.AttachmentFields;\n"
                        + "class X {}",
                "design", "api");
        assertEquals(Set.of("com.example.spike.form.domain.AttachmentFields"),
                twoOnLine.spikeReferences(), "two imports on one line");
        assertTrue(twoOnLine.violations().isEmpty(), "two imports on one line violations");
        // Pair unit: nested imports of one outermost class merge to one.
        assertEquals(1, references(
                "import com.example.spike.security.api.AbacModels;\n"
                        + "import com.example.spike.security.api.AbacModels.Decision;\n"
                        + "import com.example.spike.security.api.AbacModels.ResourceContext;\n"
                        + "import com.example.spike.security.api.AbacModels.Rule;\nclass X {}",
                "design", "application").spikeReferences().size(),
                "nested imports merge");
        // Static import + plain import + inline FQCN of one class merge to one.
        assertEquals(1, references(
                "import static com.example.spike.security.api.AbacModels.Rule;\n"
                        + "import com.example.spike.security.api.AbacModels;\n"
                        + "class X { com.example.spike.security.api.AbacModels.Decision d; }",
                "design", "application").spikeReferences().size(),
                "static/plain/inline merge");
        // Inline duplicate of an import adds nothing.
        assertEquals(1, references(
                "import com.example.spike.form.domain.AttachmentFields;\n"
                        + "class X { com.example.spike.form.domain.AttachmentFields f; }",
                "design", "api").spikeReferences().size(),
                "inline duplicate of import");
        // Members, nested types and constants cut to the outermost class.
        assertEquals(Set.of("com.example.spike.form.domain.AttachmentFields",
                        "com.example.spike.security.api.AbacModels"),
                references("class X { boolean b = com.example.spike.form.domain"
                                + ".AttachmentFields.DELETE_NONE.equals(\"x\");"
                                + " Object o = com.example.spike.security.api.AbacModels"
                                + ".ResourceContext.empty(); }",
                        "design", "api").spikeReferences(),
                "member/nested/constant cut");
        // Wildcard across a module boundary (kernel included) is a violation;
        // same-module wildcard is not, except api -> own infrastructure.
        assertFalse(references("import com.example.spike.form.domain.*;\nclass X {}",
                "design", "api").violations().isEmpty(), "wildcard cross-module");
        assertFalse(references("import com.example.spike.kernel.context.*;\nclass X {}",
                "design", "api").violations().isEmpty(), "wildcard into kernel");
        assertTrue(references(
                "import com.example.spike.dashboard.infrastructure.persistence.*;\nclass X {}",
                "dashboard", "application").violations().isEmpty(),
                "wildcard same module");
        assertFalse(references("import com.example.spike.form.infrastructure.*;\nclass X {}",
                "form", "api").violations().isEmpty(), "api wildcard own infrastructure");
        // Unparseable import fails closed, also as second import on a line.
        assertFalse(references("import com.example.spike..form.Foo;\nclass X {}",
                "design", "api").violations().isEmpty(), "unparsed import");
        assertFalse(references(
                "import java.util.List; import com.example.spike.form.;\nclass X {}",
                "design", "api").violations().isEmpty(), "unparsed second import");
        // FQCNs in comments, strings and text blocks do not count.
        assertTrue(references(
                "// com.example.spike.form.domain.A\n"
                        + "/* com.example.spike.form.domain.B */\n"
                        + "class X { String s = \"com.example.spike.form.domain.C\";"
                        + " String t = \"\"\" com.example.spike.form.domain.D \"\"\"; }",
                "design", "api").spikeReferences().isEmpty(),
                "FQCN in comment/string/text block");
        assertTrue(references(
                "@RestControllerAdvice(basePackages = \"com.example.spike.form\") class X {}",
                "design", "api").spikeReferences().isEmpty(),
                "basePackages string");
        // Escaped triple quote does not end a text block early.
        assertEquals(Set.of("com.example.spike.form.domain.Visible"),
                references("class X { String t = \"\"\" a \\\"\\\"\\\""
                                + " com.example.spike.form.domain.Hidden \"\"\";"
                                + " com.example.spike.form.domain.Visible f; }",
                        "design", "api").spikeReferences(),
                "escaped triple quote in text block");
        // Quote/comment char literals and comment markers in strings do not
        // desynchronize the stripper.
        assertEquals(Set.of("com.example.spike.form.domain.Visible"),
                references("class X { char a = '\\''; char b = '\"'; char c = '/';"
                                + " char d = '*'; char e = '\\u0085';"
                                + " String s = \"// not /* a comment\";"
                                + " com.example.spike.form.domain.Visible f; }",
                        "design", "api").spikeReferences(),
                "char literals and comment markers in string");
        // Root-package class and spike2 belong to no module.
        assertTrue(references("class X { com.example.spike.SpikeApplication app; }",
                "design", "api").spikeReferences().isEmpty(), "root-package class");
        assertTrue(references("class X { com.example.spike2.form.Foo f; }",
                "design", "api").spikeReferences().isEmpty(), "spike2 prefix");
        // Same-module reference stays visible for the api/infrastructure rule.
        assertEquals(Set.of("com.example.spike.form.infrastructure.Foo"),
                references("class X { com.example.spike.form.infrastructure.Foo f; }",
                        "form", "api").spikeReferences(),
                "same-module api infrastructure reference");
        // kernelPublicMembers: javadoc/blank lines above the top-level class
        // are not members; indented public declarations are.
        assertEquals(3, countKernelPublicMembers(stripCommentsAndStrings(
                "/** doc\n * public not a member\n */\n\npublic class X {\n"
                        + "    public int a;\n\tpublic void m() {}\n"
                        + "    private int b;\n    public record R(int x) {}\n}\n")),
                "kernelPublicMembers counting");
        // Kernel allowlist matches the outermost-class boundary exactly:
        // prefix lookalikes of the two admitted types stay forbidden.
        assertTrue(isKernelExternalAllowed("org.springframework.stereotype.Component"));
        assertFalse(isKernelExternalAllowed("org.springframework.stereotype.ComponentScan"));
        assertTrue(isKernelExternalAllowed("tools.jackson.databind.JsonNode"));
        assertFalse(isKernelExternalAllowed("tools.jackson.databind.JsonNodeFactory"));
        assertFalse(isKernelExternalAllowed("tools.jackson.databind.ObjectMapper"));
        assertFalse(isKernelExternalAllowed("com.fasterxml.jackson.databind.ObjectMapper"));
        assertTrue(isKernelExternalAllowed("java.util.List"));
        assertTrue(isKernelExternalAllowed("java.lang.String"));
        assertFalse(isKernelExternalAllowed("java.lang.reflect.Method"));
        assertFalse(isKernelExternalAllowed("java.lang.invoke.MethodHandles"));
        assertTrue(isKernelExternalAllowed("java.net.InetAddress"));
        assertFalse(isKernelExternalAllowed("java.net.InetSocketAddress"));
        assertFalse(isKernelExternalAllowed("java.net.URI"));
        assertFalse(isKernelExternalAllowed("org.flowable.engine.RuntimeService"));
        assertFalse(isKernelExternalAllowed("jakarta.persistence.Entity"));
        // Kernel inline external references go through the same allowlist.
        Extraction kernelInline = references(
                "class X { org.springframework.stereotype.ComponentScan a;"
                        + " tools.jackson.databind.JsonNodeFactory b;"
                        + " java.util.List c;"
                        + " org.springframework.stereotype.Component d;"
                        + " tools.jackson.databind.JsonNode e; }",
                "kernel", "context");
        assertTrue(kernelInline.externalReferences().contains(
                "org.springframework.stereotype.ComponentScan"), "kernel inline ComponentScan seen");
        assertTrue(kernelInline.externalReferences().contains(
                "tools.jackson.databind.JsonNodeFactory"), "kernel inline JsonNodeFactory seen");
        assertTrue(kernelInline.externalReferences().contains("java.util.List"),
                "kernel inline java.util.List seen");
        // Line-broken forbidden kernel import is seen and rejected.
        Extraction kernelImport = references(
                "import org.springframework\n.stereotype.ComponentScan;\nclass X {}",
                "kernel", "context");
        assertTrue(kernelImport.externalReferences().contains(
                "org.springframework.stereotype.ComponentScan"), "kernel line-broken import seen");
        assertFalse(isKernelExternalAllowed(
                "org.springframework.stereotype.ComponentScan"), "kernel line-broken import rejected");
        // Step 2 API-only contract, inbound: only a flat api class is legal
        // from another module; internal layers, api subpackages and
        // module-root classes are hard violations in every spelling (the
        // merged pair unit above feeds this check).
        assertTrue(apiOnlyViolations("form", "application",
                "com.example.spike.masterdata.api.MasterDataService").isEmpty(),
                "api-only inbound flat api class");
        assertFalse(apiOnlyViolations("form", "application",
                "com.example.spike.masterdata.domain.MasterDataCollection").isEmpty(),
                "api-only inbound domain");
        assertFalse(apiOnlyViolations("form", "application",
                "com.example.spike.dataobject.api.internal.Foo").isEmpty(),
                "api-only inbound api subpackage");
        assertFalse(apiOnlyViolations("form", "application",
                "com.example.spike.dataobject.Foo").isEmpty(),
                "api-only inbound module-root class");
        assertFalse(apiOnlyViolations("dataobject", "application",
                "com.example.spike.datadictionary.application.DataDictionaryService")
                .isEmpty(), "api-only inbound between contract modules");
        assertTrue(apiOnlyViolations("dataobject", "application",
                "com.example.spike.datadictionary.api.DataDictionaryService").isEmpty(),
                "api-only inbound between contract modules via api");
        // Api-clean, outbound: an api file of an API-only module references
        // neither its own internals nor another module's internal layer;
        // another module's api and the kernel stay legal, and same-module
        // wiring outside api is untouched.
        assertFalse(apiOnlyViolations("masterdata", "api",
                "com.example.spike.masterdata.domain.MasterDataCollection").isEmpty(),
                "api-clean own domain");
        assertFalse(apiOnlyViolations("masterdata", "api",
                "com.example.spike.masterdata.api.internal.Foo").isEmpty(),
                "api-clean own api subpackage");
        assertFalse(apiOnlyViolations("masterdata", "api",
                "com.example.spike.form.application.FormDatasourceService").isEmpty(),
                "api-clean other module internal layer");
        assertTrue(apiOnlyViolations("masterdata", "api",
                "com.example.spike.masterdata.api.MasterDataCollection").isEmpty(),
                "api-clean own flat api");
        assertTrue(apiOnlyViolations("masterdata", "api",
                "com.example.spike.web.api.HeaderAccessService").isEmpty(),
                "api-clean other module api");
        // Step 6b: cluster controllers live in <module>.http, an
        // internal layer, so another module's api file may not
        // reference them either.
        assertFalse(apiOnlyViolations("masterdata", "api",
                "com.example.spike.form.http.FormController").isEmpty(),
                "api-clean other module http");
        assertTrue(apiOnlyViolations("masterdata", "api",
                "com.example.spike.kernel.context.CurrentUserContext").isEmpty(),
                "api-clean kernel");
        assertTrue(apiOnlyViolations("masterdata", "application",
                "com.example.spike.masterdata.domain.MasterDataCollection").isEmpty(),
                "same-module wiring outside api");
        // Wildcard spellings cannot evade the api-clean rule either.
        assertFalse(references("import com.example.spike.masterdata.domain.*;\nclass X {}",
                "masterdata", "api").violations().isEmpty(), "api wildcard own domain");
        assertFalse(references("import com.example.spike.masterdata.api.internal.*;\nclass X {}",
                "masterdata", "api").violations().isEmpty(), "api wildcard own api subpackage");
        assertTrue(references("import com.example.spike.masterdata.api.*;\nclass X {}",
                "masterdata", "api").violations().isEmpty(), "api wildcard own flat api");
        // Step 3: serviceregistry is API-only, including its execution
        // layer; a nested type behind a flat api class stays legal.
        assertFalse(apiOnlyViolations("identity", "directory",
                "com.example.spike.serviceregistry.execution.SsrfGuard").isEmpty(),
                "api-only inbound serviceregistry execution");
        assertFalse(apiOnlyViolations("serviceregistry", "api",
                "com.example.spike.serviceregistry.execution.SsrfGuard").isEmpty(),
                "api-clean own execution");
        assertFalse(apiOnlyViolations("serviceregistry", "api",
                "com.example.spike.form.execution.Foo").isEmpty(),
                "api-clean other module execution layer");
        assertTrue(apiOnlyViolations("identity", "directory",
                "com.example.spike.web.api.HttpTransport").isEmpty(),
                "api-only inbound serviceregistry flat api");
        assertEquals(Set.of("com.example.spike.web.api.HttpTransport"),
                references("import com.example.spike.web.api.HttpTransport.Response;\n"
                        + "class X {}", "identity", "directory").spikeReferences(),
                "nested api type cuts to outermost api class");
        // Step 6c: the six new API-only modules and the five
        // inbound-closed modules; step 7d core modules API-only.
        assertFalse(apiOnlyViolations("design", "application",
                "com.example.spike.action.application.ActionDefinitionService")
                .isEmpty(), "api-only inbound action application");
        assertFalse(apiOnlyViolations("hub", "application",
                "com.example.spike.sla.infrastructure.persistence.SlaAuditRepository")
                .isEmpty(), "api-only inbound sla infrastructure");
        assertTrue(apiOnlyViolations("design", "application",
                "com.example.spike.sla.api.SlaDefinitions").isEmpty(),
                "api-only inbound sla flat api");
        assertFalse(apiOnlyViolations("sla", "api",
                "com.example.spike.sla.domain.SlaDefinition").isEmpty(),
                "api-clean sla own domain");
        // Step 8a-5 (F3): the five former inbound-closed modules
        // are API_ONLY now; the inbound rule is apiOnlyViolations.
        assertFalse(apiOnlyViolations("design", "application",
                "com.example.spike.decisionservice.application.DecisionServiceDefinitionService")
                .isEmpty(), "api-only inbound decisionservice from design");
        assertFalse(apiOnlyViolations("hub", "application",
                "com.example.spike.eventregistry.infrastructure.persistence.EventAuditRepository")
                .isEmpty(), "api-only inbound eventregistry from hub");
        assertFalse(apiOnlyViolations("bpmn", "application",
                "com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository")
                .isEmpty(), "api-only inbound decisionservice from core");
        assertFalse(apiOnlyViolations("design", "application",
                "com.example.spike.bpmn.application.BpmnRuntimeService")
                .isEmpty(), "api-only inbound bpmn application");
        assertFalse(apiOnlyViolations("bpmn", "api",
                "com.example.spike.engineshared.application.ModelTypeTaskCompiler")
                .isEmpty(), "api-only inbound engineshared application");
        assertTrue(apiOnlyViolations("bpmn", "application",
                "com.example.spike.engineshared.api.ModelTaskCompiler")
                .isEmpty(), "api-only inbound engineshared flat api");
        assertFalse(step4ReferenceViolations("bpmn", "application",
                "X.java", "com.example.spike.cmmn.api.CmmnExecution")
                .isEmpty(), "forbidden bpmn->cmmn via api");
        assertFalse(step4ReferenceViolations("engineshared",
                "application", "X.java",
                "com.example.spike.dmn.api.DmnEvaluation").isEmpty(),
                "forbidden engineshared->dmn via api");
        assertTrue(step4ReferenceViolations("bpmn", "application",
                "X.java", "com.example.spike.dmn.api.DecisionEnsurer")
                .isEmpty(), "bpmn may reference DecisionEnsurer");
        assertTrue(apiOnlyViolations("design", "application",
                "com.example.spike.decisionservice.api.DecisionDefinitions")
                .isEmpty(), "api-only inbound flat api legal");
        assertTrue(step4ReferenceViolations("hub", "application",
                "X.java",
                "com.example.spike.search.api.SearchIndexAdmin")
                .isEmpty(), "search admin hub consumer legal");
        assertFalse(step4ReferenceViolations("work", "application",
                "X.java",
                "com.example.spike.search.api.SearchIndexAdmin")
                .isEmpty(), "search admin wrong consumer");
        // A missing baseline metric fails closed instead of silently
        // disabling its tripwire.
        assertEquals(7, new Baseline(Map.of("x", 7), Set.of(), Map.of(),
                Map.of(), Map.of(), Map.of()).metric("x"),
                "baseline metric present");
        assertThrows(AssertionError.class,
                () -> new Baseline(Map.of(), Set.of(), Map.of(), Map.of(),
                        Map.of(), Map.of()).metric("crossModuleImports"),
                "missing baseline metric fails closed");
        // Step 4 measures and hard rules. Non-api is an allowlist
        // (flat api only), so every other spelling of a reference into
        // a module counts, including FQCN inline.
        assertTrue(isFlatApiClass("com.example.spike.content.api.ContentCaller"));
        assertFalse(isFlatApiClass(
                "com.example.spike.content.domain.ContentCaller"));
        assertFalse(isFlatApiClass(
                "com.example.spike.content.api.internal.Foo"));
        assertFalse(isFlatApiClass("com.example.spike.content.Foo"));
        Extraction nonApiFqcn = references(
                "class X { com.example.spike.content.domain.ContentCaller c; }",
                "form", "application");
        assertEquals(Set.of("com.example.spike.content.domain.ContentCaller"),
                nonApiFqcn.spikeReferences(), "non-api FQCN inline seen");
        assertFalse(isFlatApiClass(
                nonApiFqcn.spikeReferences().iterator().next()),
                "non-api FQCN inline counted");
        // Tier is blind to the api allowlist: a legal flat-api reference
        // from core to platform is still a tier violation, in every
        // spelling.
        assertTrue(isTierViolation("bpmn", "serviceregistry"),
                "core -> platform api is a tier violation");
        assertTrue(isTierViolation("form", "work"), "platform -> surface");
        assertFalse(isTierViolation("work", "form"), "surface -> platform");
        assertFalse(isTierViolation("form", "content"), "same tier");
        Extraction tierFqcn = references(
                "class X { com.example.spike.work.api.ApiPaths p; }",
                "form", "application");
        assertTrue(isTierViolation("form", "work"), "tier FQCN inline");
        assertEquals(44, TIER.size(), "tier map covers every module");
        assertEquals(43, TIER.size(), "tier map covers every module");
        assertEquals(2, TIER.get("content"));
        assertEquals(3, TIER.get("work"));
        // Forbidden edges stay absent in every spelling, including a
        // flat-api target and a static/nested import (merged pair unit).
        assertFalse(step4ReferenceViolations("form", "application", "X.java",
                "com.example.spike.page.api.PageDefinitions").isEmpty(),
                "forbidden form->page via api");
        assertFalse(step4ReferenceViolations("content", "application", "X.java",
                "com.example.spike.form.api.FormDefinitions").isEmpty(),
                "forbidden content->form via api");
        Extraction forbiddenStatic = references(
                "import static com.example.spike.page.api.PageDefinitions"
                        + ".TYPE_PAGE;\nclass X {}",
                "form", "application");
        assertFalse(step4ReferenceViolations("form", "application", "X.java",
                forbiddenStatic.spikeReferences().iterator().next()).isEmpty(),
                "forbidden edge via static import");
        // Cluster edges are 100% flat-api.
        assertFalse(step4ReferenceViolations("form", "application", "X.java",
                "com.example.spike.content.domain.ContentCaller").isEmpty(),
                "cluster edge non-api");
        assertTrue(step4ReferenceViolations("form", "application", "X.java",
                "com.example.spike.content.api.ContentCaller").isEmpty(),
                "cluster edge flat api");
        assertTrue(step4ReferenceViolations("work", "application", "X.java",
                "com.example.spike.page.api.WorkDatasourcePort").isEmpty(),
                "work->page adapter edge flat api");
        // No cross-module controller/handler/ApiPaths, import or FQCN;
        // same-module controller references stay legal.
        assertFalse(step4ReferenceViolations("design", "application", "X.java",
                "com.example.spike.form.http.FormController").isEmpty(),
                "controller cross-module");
        assertFalse(step4ReferenceViolations("design", "application", "X.java",
                "com.example.spike.form.http.FormExceptionHandler").isEmpty(),
                "exception handler cross-module");
        assertFalse(step4ReferenceViolations("design", "application", "X.java",
                "com.example.spike.form.api.ApiPaths").isEmpty(),
                "ApiPaths cross-module");
        Extraction controllerFqcn = references(
                "class X { com.example.spike.form.http.FormController c; }",
                "design", "application");
        assertFalse(step4ReferenceViolations("design", "application", "X.java",
                controllerFqcn.spikeReferences().iterator().next()).isEmpty(),
                "controller cross-module via FQCN");
        assertTrue(step4ReferenceViolations("form", "api", "FormController.java",
                "com.example.spike.form.http.FormController").isEmpty(),
                "same-module controller");
        // Port consumer allowlist: owner and adapter/consumer only.
        assertFalse(step4ReferenceViolations("hub", "application", "X.java",
                "com.example.spike.content.api.LegacyFormFilePort").isEmpty(),
                "driven port wrong consumer");
        assertTrue(step4ReferenceViolations("form", "application",
                "LegacyFormFileAdapter.java",
                "com.example.spike.content.api.LegacyFormFilePort").isEmpty(),
                "driven port adapter consumer");
        assertTrue(step4ReferenceViolations("content", "application", "X.java",
                "com.example.spike.content.api.LegacyFormFilePort").isEmpty(),
                "driven port owner consumer");
        assertFalse(step4ReferenceViolations("hub", "application", "X.java",
                "com.example.spike.form.api.FormDefinitions").isEmpty(),
                "writable contract wrong consumer");
        assertTrue(step4ReferenceViolations("work", "application", "X.java",
                "com.example.spike.form.api.FormDefinitions").isEmpty(),
                "writable contract allowed consumer");
        assertFalse(step4ReferenceViolations("dashboard", "application",
                "X.java", "com.example.spike.page.api.WorkDatasourcePort")
                .isEmpty(), "work datasource port wrong consumer");
        // Api-clean cluster contract files: flat api and kernel only;
        // controllers are exempt (own-module application debt).
        assertFalse(step4ReferenceViolations("content", "api",
                "ContentFileService.java",
                "com.example.spike.content.infrastructure.persistence"
                        + ".ContentItemEntity").isEmpty(),
                "contract file leaks own internal");
        assertFalse(step4ReferenceViolations("form", "api",
                "SecurityPolicyPort.java",
                "com.example.spike.security.abac.AbacModels").isEmpty(),
                "contract file leaks other internal");
        assertTrue(step4ReferenceViolations("form", "api",
                "SecurityPolicyPort.java",
                "com.example.spike.content.api.ContentCaller").isEmpty(),
                "contract file flat api");
        assertTrue(step4ReferenceViolations("form", "api",
                "SecurityPolicyPort.java",
                "com.example.spike.kernel.context.CurrentUserContext")
                .isEmpty(), "contract file kernel");
        assertTrue(step4ReferenceViolations("content", "api",
                "ContentController.java",
                "com.example.spike.content.application.ContentService")
                .isEmpty(), "controller exempt from api-clean");
        assertFalse(isContractFile("ContentCallerFactory.java"));
        assertTrue(isContractFile("ContentFileService.java"));
        // Step 5/7d: core->sla stays absent in every spelling,
        // including a flat-api-shaped target and FQCN inline; the
        // port accepts only engineshared (owner), bpmn/cmmn
        // (validators) and sla (adapter), the recognition rule
        // only engineshared, bpmn, cmmn (F-5-11, ADR-0001) and
        // sla — never a fifth module.
        assertFalse(step4ReferenceViolations("bpmn", "application",
                "X.java", "com.example.spike.sla.api.SlaWorkQuery")
                .isEmpty(), "forbidden bpmn->sla via api");
        assertFalse(step4ReferenceViolations("engineshared",
                "application", "X.java",
                "com.example.spike.sla.infrastructure.persistence"
                        + ".SlaDefinitionRepository").isEmpty(),
                "forbidden engineshared->sla internal");
        Extraction forbiddenSlaFqcn = references(
                "class X { com.example.spike.sla.api.SlaDefaults d; }",
                "cmmn", "application");
        assertFalse(step4ReferenceViolations("cmmn", "application",
                "X.java",
                forbiddenSlaFqcn.spikeReferences().iterator().next())
                .isEmpty(), "forbidden cmmn->sla via FQCN");
        assertTrue(step4ReferenceViolations("sla", "application",
                "SlaReferencePortAdapter.java",
                "com.example.spike.engineshared.api.SlaReferencePort")
                .isEmpty(), "sla adapter may reference the port");
        assertTrue(step4ReferenceViolations("sla", "engine",
                "SlaReference.java",
                "com.example.spike.engineshared.api.SlaReferenceSyntax")
                .isEmpty(), "sla runtime may delegate to the syntax rule");
        assertTrue(step4ReferenceViolations("bpmn", "application",
                "BpmnValidator.java",
                "com.example.spike.engineshared.api.SlaReferencePort")
                .isEmpty(), "bpmn validator may reference the port");
        assertTrue(step4ReferenceViolations("engineshared",
                "application", "X.java",
                "com.example.spike.engineshared.api.SlaReferencePort")
                .isEmpty(), "engineshared owner may reference the port");
        assertFalse(step4ReferenceViolations("work", "application",
                "X.java",
                "com.example.spike.engineshared.api.SlaReferencePort")
                .isEmpty(), "sla port wrong consumer");
        assertTrue(step4ReferenceViolations("cmmn", "application",
                "CmmnXmlRules.java",
                "com.example.spike.engineshared.api.SlaReferenceSyntax")
                .isEmpty(), "cmmn validator may reference the syntax"
                        + " rule (F-5-11, ADR-0001)");
        assertFalse(step4ReferenceViolations("design", "application",
                "X.java",
                "com.example.spike.engineshared.api.SlaReferenceSyntax")
                .isEmpty(), "sla syntax wrong consumer");
        // Domain framework imports: both Jackson namespaces, import
        // and inline FQCN.
        assertTrue(isDomainFrameworkExternal(
                "tools.jackson.databind.JsonNode"));
        assertTrue(isDomainFrameworkExternal(
                "com.fasterxml.jackson.annotation.JsonInclude"));
        assertTrue(isDomainFrameworkExternal(
                "org.springframework.stereotype.Component"));
        assertTrue(isDomainFrameworkExternal("jakarta.persistence.Entity"));
        assertTrue(isDomainFrameworkExternal("javax.persistence.Entity"));
        assertFalse(isDomainFrameworkExternal("java.util.List"));
        assertFalse(isDomainFrameworkExternal("javax.imageio.ImageIO"));
        Extraction domainFqcn = references(
                "class X { org.springframework.stereotype.Component c; }",
                "form", "domain");
        assertTrue(domainFqcn.externalReferences().contains(
                "org.springframework.stereotype.Component"),
                "domain framework FQCN inline seen");
        // Step 6a: forbidden edges, web fan-out, http inbound, new
        // port allowlists and api-only audit/secrets/web/security.
        assertFalse(step4ReferenceViolations("audit", "application",
                "X.java", "com.example.spike.hub.api.HubException")
                .isEmpty(), "forbidden audit->hub via api");
        assertFalse(step4ReferenceViolations("secrets", "application",
                "X.java",
                "com.example.spike.serviceregistry.api.ServiceRegistryException")
                .isEmpty(), "forbidden secrets->serviceregistry via api");
        assertFalse(step4ReferenceViolations("identity", "directory",
                "X.java",
                "com.example.spike.serviceregistry.execution.SsrfGuard")
                .isEmpty(), "forbidden identity->serviceregistry internal");
        assertFalse(step4ReferenceViolations("web", "infrastructure",
                "X.java", "com.example.spike.form.api.FormDefinitions")
                .isEmpty(), "web fan-out beyond kernel");
        assertTrue(step4ReferenceViolations("web", "infrastructure",
                "X.java", "com.example.spike.kernel.http.ApiHeaders")
                .isEmpty(), "web may reference the kernel");
        assertFalse(step4ReferenceViolations("design", "application",
                "X.java", "com.example.spike.form.http.FormHttpClient")
                .isEmpty(), "cross-module http package reference");
        assertTrue(step4ReferenceViolations("design", "application",
                "X.java", "com.example.spike.kernel.http.ApiHeaders")
                .isEmpty(), "kernel http stays legal");
        assertFalse(step4ReferenceViolations("work", "application",
                "X.java", "com.example.spike.org.api.OrgProfileSync")
                .isEmpty(), "org profile sync wrong consumer");
        assertTrue(step4ReferenceViolations("identity", "sync",
                "IdentitySyncEngine.java",
                "com.example.spike.org.api.OrgProfileSync").isEmpty(),
                "org profile sync identity consumer");
        assertFalse(step4ReferenceViolations("hub", "application",
                "X.java", "com.example.spike.identity.api.StepUpGuard")
                .isEmpty(), "step-up guard wrong consumer");
        assertFalse(apiOnlyViolations("hub", "application",
                "com.example.spike.audit.application.UnifiedAuditService")
                .isEmpty(), "api-only inbound audit application");
        assertTrue(apiOnlyViolations("hub", "application",
                "com.example.spike.audit.api.AuditTrail").isEmpty(),
                "api-only inbound audit flat api");
        assertFalse(apiOnlyViolations("security", "api",
                "com.example.spike.security.abac.AbacResourceService")
                .isEmpty(), "api-clean security own abac");
        assertFalse(apiOnlyViolations("web", "api",
                "com.example.spike.web.infrastructure.TenantHeaderFilter")
                .isEmpty(), "api-clean web own infrastructure");
        assertFalse(isSurfaceFile("FormException.java"),
                "vocabulary exception is not contract surface");
        assertFalse(isSurfaceFile("AuditDefaults.java"),
                "vocabulary defaults is not contract surface");
        assertTrue(isSurfaceFile("AuditTrail.java"),
                "contract interface is surface");
        assertTrue(POLICY_CONSUMERS.get("COMMENT").contains("comments"));
        assertFalse(POLICY_CONSUMERS.get("COMMENT").contains("work"));
        assertEquals(Set.of("web"),
                POLICY_CONSUMERS.get("AUTHENTICATE_SET_OF"));
    }

    private static Extraction references(String source, String module, String layer) {
        return extractReferences(stripCommentsAndStrings(source), module, layer);
    }

    /**
     * Module name to its {@code .../com/example/spike/<module>} source
     * root, in either layout. New layout (step 8b): derived from the
     * root pom {@code <module>modules/<tier>/<module></module>} entries,
     * never hard-coded tier paths. Old layout: subdirectories of
     * {@code src/main/java/com/example/spike}.
     */
    /**
     * {@code src/main/java} above a module package root
     * ({@code .../com/example/spike/<module>} in both layouts).
     */
    private static Path javaRootOf(Path moduleRoot) {
        Path root = moduleRoot;
        for (int i = 0; i < 4 && root.getParent() != null; i++) {
            root = root.getParent();
        }
        return root;
    }

    private static Map<String, Path> moduleRoots() throws IOException {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        Pattern moduleEntry = Pattern.compile(
                "<module>(modules/[\\w-]+/([\\w-]+))</module>");
        for (Path p = dir; p != null; p = p.getParent()) {
            Path rootPom = p.resolve("pom.xml");
            if (Files.isDirectory(p.resolve("modules"))
                    && Files.isRegularFile(rootPom)) {
                Map<String, Path> roots = new TreeMap<>();
                Matcher matcher = moduleEntry.matcher(
                        Files.readString(rootPom, StandardCharsets.UTF_8));
                while (matcher.find()) {
                    Path root = p.resolve(matcher.group(1))
                            .resolve("src/main/java/com/example/spike")
                            .resolve(matcher.group(2));
                    if (Files.isDirectory(root)) {
                        roots.put(matcher.group(2), root);
                    }
                }
                if (!roots.isEmpty()) {
                    return roots;
                }
            }
            Path candidate = p.resolve("src/main/java/com/example/spike");
            // The app module also has this package path (root-package
            // classes only); the old layout is the one whose spike
            // directory contains the kernel module directory.
            if (Files.isDirectory(candidate.resolve("kernel"))) {
                Map<String, Path> roots = new TreeMap<>();
                try (Stream<Path> stream = Files.list(candidate)) {
                    stream.filter(Files::isDirectory).forEach(module ->
                            roots.put(module.getFileName().toString(),
                                    module));
                }
                return roots;
            }
        }
        return fail("cannot locate module sources from " + dir);
    }

    private record Baseline(Map<String, Integer> metrics, Set<String> pairs,
                            Map<String, Integer> edges, Map<String, Integer> internal,
                            Map<String, Integer> nonApi, Map<String, Integer> tier) {

        int metric(String name) {
            Integer value = metrics.get(name);
            if (value == null) {
                return fail("architecture-baseline.txt is missing metric." + name
                        + " (fail-closed: a missing metric must not silently"
                        + " disable its tripwire)");
            }
            return value;
        }

        static Baseline load() throws IOException {
            Map<String, Integer> metrics = new HashMap<>();
            Set<String> pairs = new HashSet<>();
            Map<String, Integer> edges = new HashMap<>();
            Map<String, Integer> internal = new HashMap<>();
            Map<String, Integer> nonApi = new HashMap<>();
            Map<String, Integer> tier = new HashMap<>();
            try (InputStream in = ArchitectureRatchetTest.class
                    .getResourceAsStream("/architecture-baseline.txt")) {
                if (in == null) {
                    return fail("architecture-baseline.txt missing from test classpath");
                }
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.UTF_8));
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) {
                        continue;
                    }
                    if (line.startsWith("metric.")) {
                        String[] kv = line.substring(7).split("=", 2);
                        metrics.put(kv[0], Integer.parseInt(kv[1]));
                    } else if (line.startsWith("pair.")) {
                        pairs.add(line.substring(5));
                    } else if (line.startsWith("edge.")) {
                        String[] kv = line.substring(5).split("=", 2);
                        edges.put(kv[0], Integer.parseInt(kv[1]));
                    } else if (line.startsWith("internal.")) {
                        String[] kv = line.substring(9).split("=", 2);
                        internal.put(kv[0], Integer.parseInt(kv[1]));
                    } else if (line.startsWith("nonapi.")) {
                        String[] kv = line.substring(7).split("=", 2);
                        nonApi.put(kv[0], Integer.parseInt(kv[1]));
                    } else if (line.startsWith("tier.")) {
                        String[] kv = line.substring(5).split("=", 2);
                        tier.put(kv[0], Integer.parseInt(kv[1]));
                    }
                }
            }
            return new Baseline(metrics, pairs, edges, internal, nonApi, tier);
        }
    }
}
