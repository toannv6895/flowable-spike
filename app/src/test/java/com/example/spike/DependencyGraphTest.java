package com.example.spike;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Maven dependency-graph law (step 8c, step8-design.md section 6).
 *
 * <p>Companion to {@link ArchitectureRatchetTest}: the ratchet freezes
 * source-level coupling counts, this test enforces the build-level graph
 * that Maven actually compiles against. It derives the module list from
 * the root pom {@code <modules>} entries (never a hard-coded path list)
 * and checks, with no baseline allowance:
 *
 * <ul>
 *   <li>layout: {@code app} + {@code modules/<tier>/<module>} entries,
 *       no intermediate pom in {@code modules/} or a tier folder,
 *       artifact ids {@code spike-<module>}, versions managed only in
 *       the root pom, no optional/provided/system dependencies.
 *       Dependencies declared inside a Maven {@code <profile>} (active
 *       by default or not) are declared edges like any other and face
 *       the tier/allowlist/import law below; the places that would hide
 *       an edge instead — {@code dependencyManagement}, plugin
 *       dependencies, {@code build}/{@code properties} sections in a
 *       module pom, profiles or inherited dependencies in the root
 *       pom — are forbidden outright, so every dependency element in
 *       every pom is either a declared edge this test reads or a
 *       layout violation;</li>
 *   <li>package ownership over the whole jar: every main source under
 *       {@code src/main/java} of a module (not only its own package
 *       subtree) must declare a package inside
 *       {@code com.example.spike.<module>} matching its path, {@code app}
 *       sources stay in the root package, and no fully qualified class
 *       name may be declared by two modules — a split-package or
 *       shadow class placed in another module's package (classpath
 *       order would decide which copy loads) is a violation, as is a
 *       precompiled {@code .class} in main sources/resources or an
 *       extra main source root beside {@code java}/{@code resources};</li>
 *   <li>tier law kernel &lt; core &lt; platform &lt; surface: no edge to
 *       a higher tier, kernel internal fan-out 0 with a two-artifact
 *       framework allowlist, core-internal and surface-to-surface edges
 *       only from the frozen allowlists below, nobody depends on
 *       {@code app}, {@code app} declares every module. Platform to
 *       platform is deliberately unrestricted by tier (design section 1
 *       limit): Maven enforces the DAG and the kernel/core/surface
 *       borders, the ratchet guards the platform interior;</li>
 *   <li>the declared internal graph is acyclic (SCC size 1);</li>
 *   <li>imports match declared dependencies exactly, both directions:
 *       every internal module and external artifact that main sources
 *       reference (import or inline FQCN, mapped through
 *       {@code tools/arch/import-artifact.tsv}, longest prefix wins,
 *       unmapped prefix fails closed) is declared directly, so relying
 *       on a transitive classpath entry fails even though Maven
 *       compiles it; every declared dependency is imported, except
 *       named rows in {@code tools/arch/declared-not-imported.tsv}
 *       (runtime/assembly/test), and a stale exemption row fails;</li>
 *   <li>exceptions in {@code tools/arch/architecture-exceptions.tsv}
 *       waive only the tier/allowlist rule for one declared edge, need
 *       an existing ADR under {@code docs/adr/}, an owner and an expiry
 *       date, and fail when expired or stale. Step-8 target is 0 rows;</li>
 *   <li>FQCN string literals do not bypass the boundary: a literal
 *       naming another module's internal-layer class is a violation
 *       (the nine SHARED_AUTHORING_KIT pairs excepted), a literal
 *       naming another module's {@code api} class requires the declared
 *       dependency, and a cross-module package literal is allowed only
 *       for the three named exception-handler scopes. Concatenated
 *       literals can still evade this scan; it is a net against
 *       accidental coupling, not deliberate evasion.</li>
 * </ul>
 *
 * <p>Only main sources are scanned; test code is white-box (design
 * section 5/6). Changing an allowlist below is a rule change: architect
 * review plus ADR (docs/architect-rules.md), never a quiet edit to make
 * a build green. Breaking-rule probes live in
 * {@code tools/arch/probe-dependency-rules.sh}; the closing gate is
 * {@code tools/arch/arch-gate}.
 */
class DependencyGraphTest {

    private static final String GROUP_ID = "com.example";
    private static final String APP = "app";
    private static final String KERNEL = "kernel";
    private static final Map<String, Integer> TIER_ORDER = Map.of(
            "kernel", 0, "core", 1, "platform", 2, "surface", 3);
    // Design section 3: the only legal surface-to-surface edges.
    private static final Set<String> SURFACE_ALLOWLIST = Set.of(
            "businessapimodel->design", "governance->design",
            "inspect->design", "inspect->testmodel", "testmodel->design",
            "usermodel->design", "workspaceapp->design",
            "workspaceapp->governance");
    // Design section 3: the only legal core-internal edges (plus kernel).
    private static final Set<String> CORE_ALLOWLIST = Set.of(
            "bpmn->dmn", "bpmn->engineshared", "cmmn->dmn",
            "cmmn->engineshared", "dmn->engineshared");
    // Design section 4 (DL8-5): kernel framework allowlist, exactly two.
    private static final Set<String> KERNEL_FRAMEWORK = Set.of(
            "org.springframework:spring-context",
            "tools.jackson.core:jackson-databind");
    // Design section 4: bpmn/cmmn/dmn declare no web/JPA/boot;
    // engineshared carries the named persistence debt and is exempt.
    private static final Set<String> CORE_NO_WEB_JPA_BOOT = Set.of(
            "bpmn", "cmmn", "dmn");
    private static final String FLOWABLE_STARTER =
            "org.flowable:flowable-spring-boot-starter";
    // Design section 2.3 (DL8-4): the only legal non-api cross-module
    // references, import or literal. A tenth pair is a violation.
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
    // VersionedModelExceptionHandler (design) scopes its advice over the
    // three versioned model types by package literal; no compile edge.
    // Any other cross-module package literal needs architect review.
    private static final Set<String> PACKAGE_LITERAL_ALLOWLIST = Set.of(
            "design->com.example.spike.usermodel",
            "design->com.example.spike.businessapimodel",
            "design->com.example.spike.testmodel");
    private static final Set<String> JDK_PREFIXES = Set.of(
            "java.", "javax.", "org.w3c.", "org.xml.");
    private static final Pattern FQCN_REFERENCE = Pattern.compile(
            "\\b((?:[a-z][\\w$]*\\.){2,}[A-Z][\\w$]*)");
    private static final Pattern WILDCARD_IMPORT = Pattern.compile(
            "(?<![\\w$.])import\\s+(?:static\\s+)?([\\w$.]+)\\.\\*\\s*;");
    private static final Pattern SPIKE_LITERAL = Pattern.compile(
            "\"(com\\.example\\.spike\\.[\\w$.]+)\"");
    private static final Pattern MODULE_ENTRY = Pattern.compile(
            "modules/(kernel|core|platform|surface)/([a-z][a-z0-9-]*)");
    private static final Pattern PACKAGE_DECLARATION = Pattern.compile(
            "(?m)^\\s*package\\s+([\\w$]+(?:\\.[\\w$]+)*)\\s*;");
    private static final Pattern TOKEN = Pattern.compile(
            "[A-Za-z_$][\\w$]*|[{}().@]");
    private static final Set<String> TYPE_KEYWORDS = Set.of(
            "class", "interface", "enum", "record");

    private record Dependency(String artifact, String scope,
                              String origin) {
        boolean internal() {
            return artifact.startsWith(GROUP_ID + ":spike-");
        }

        String internalModule() {
            return artifact.substring((GROUP_ID + ":spike-").length());
        }
    }

    private record ModuleInfo(String name, String tier, Path dir,
                              List<Dependency> dependencies,
                              Set<String> importedInternal,
                              Set<String> importedExternal,
                              List<String> scanViolations,
                              Map<String, String> declaredTypes) {
        Set<String> declaredInternal() {
            Set<String> declared = new TreeSet<>();
            for (Dependency dep : dependencies) {
                if (dep.internal()) {
                    declared.add(dep.internalModule());
                }
            }
            return declared;
        }
    }

    private record ExceptionRow(String from, String to, String reason,
                                String adr, String expires, String owner) {
        String edge() {
            return from + "->" + to;
        }
    }

    private record Model(Path root, Map<String, ModuleInfo> modules,
                         ModuleInfo app, List<ExceptionRow> exceptions,
                         List<String[]> exemptions,
                         List<String> layoutViolations) {
    }

    private static Model cached;

    private static synchronized Model model() throws IOException {
        if (cached == null) {
            cached = load();
        }
        return cached;
    }

    @Test
    void reactorLayoutIsLawful() throws IOException {
        assertNoViolations(model().layoutViolations());
    }

    @Test
    void tierAndAllowlistLaw() throws IOException {
        Model model = model();
        List<String> violations = new ArrayList<>();
        Set<String> waived = liveExceptionEdges(model, violations);
        for (ModuleInfo source : model.modules().values()) {
            for (String target : source.declaredInternal()) {
                checkEdgeLaw(model, source, target, waived, violations);
            }
            Set<String> external = new TreeSet<>(source.importedExternal());
            for (Dependency dep : source.dependencies()) {
                if (!dep.internal()) {
                    external.add(dep.artifact());
                }
            }
            if (KERNEL.equals(source.name())
                    && !KERNEL_FRAMEWORK.containsAll(external)) {
                violations.add("[tier] kernel framework outside allowlist "
                        + KERNEL_FRAMEWORK + ": "
                        + difference(external, KERNEL_FRAMEWORK));
            }
            if (CORE_NO_WEB_JPA_BOOT.contains(source.name())) {
                for (String artifact : external) {
                    if (artifact.contains("spring-web")
                            || artifact.contains("starter-data-jpa")
                            || artifact.startsWith(
                                    "org.springframework.boot:")
                            || artifact.contains("tomcat-embed")) {
                        violations.add("[tier] core module " + source.name()
                                + " must not declare web/JPA/boot: "
                                + artifact);
                    }
                }
            }
            if (external.contains(FLOWABLE_STARTER)) {
                violations.add("[tier] " + source.name() + " declares "
                        + FLOWABLE_STARTER + "; the starter is app-only");
            }
        }
        Set<String> appDeclared = model.app().declaredInternal();
        if (!appDeclared.equals(model.modules().keySet())) {
            violations.add("[tier] app must declare exactly all modules; "
                    + "missing=" + difference(model.modules().keySet(),
                    appDeclared) + " extra="
                    + difference(appDeclared, model.modules().keySet()));
        }
        assertNoViolations(violations);
    }

    /** Tier/allowlist verdict for one declared edge; true if unlawful. */
    private static boolean edgeUnlawful(Model model, ModuleInfo source,
                                        String target) {
        if (APP.equals(target) || !model.modules().containsKey(target)) {
            return true;
        }
        if (KERNEL.equals(source.name())) {
            return true;
        }
        String sourceTier = source.tier();
        String targetTier = model.modules().get(target).tier();
        if (TIER_ORDER.get(targetTier) > TIER_ORDER.get(sourceTier)) {
            return true;
        }
        if (sourceTier.equals(targetTier)) {
            String edge = source.name() + "->" + target;
            if ("core".equals(sourceTier)) {
                return !CORE_ALLOWLIST.contains(edge);
            }
            if ("surface".equals(sourceTier)) {
                return !SURFACE_ALLOWLIST.contains(edge);
            }
        }
        return false;
    }

    private static void checkEdgeLaw(Model model, ModuleInfo source,
                                     String target, Set<String> waived,
                                     List<String> violations) {
        String edge = source.name() + "->" + target;
        if (APP.equals(target)) {
            violations.add("[tier] " + edge
                    + ": nobody may depend on app");
            return;
        }
        if (!model.modules().containsKey(target)) {
            violations.add("[tier] " + edge
                    + ": declared internal dependency is not a module "
                    + "in the root pom");
            return;
        }
        if (!edgeUnlawful(model, source, target)
                || waived.contains(edge)) {
            return;
        }
        String sourceTier = source.tier();
        String targetTier = model.modules().get(target).tier();
        if (KERNEL.equals(source.name())) {
            violations.add("[tier] " + edge
                    + ": kernel internal fan-out must be 0");
        } else if (TIER_ORDER.get(targetTier)
                > TIER_ORDER.get(sourceTier)) {
            violations.add("[tier] " + edge + ": " + sourceTier
                    + " must not depend on higher tier " + targetTier);
        } else {
            violations.add("[allowlist] " + edge + ": " + sourceTier
                    + "-internal edge outside the frozen allowlist");
        }
    }

    @Test
    void dependencyGraphIsAcyclic() throws IOException {
        Model model = model();
        Map<String, Set<String>> graph = new TreeMap<>();
        for (ModuleInfo module : model.modules().values()) {
            Set<String> targets = new TreeSet<>(module.declaredInternal());
            targets.retainAll(model.modules().keySet());
            graph.put(module.name(), targets);
        }
        List<String> violations = new ArrayList<>();
        Map<String, Integer> state = new HashMap<>();
        Deque<String> stack = new ArrayDeque<>();
        for (String node : graph.keySet()) {
            visit(node, graph, state, stack, violations);
        }
        assertNoViolations(violations);
    }

    private static void visit(String node, Map<String, Set<String>> graph,
                              Map<String, Integer> state,
                              Deque<String> stack,
                              List<String> violations) {
        if (state.getOrDefault(node, 0) != 0) {
            return;
        }
        state.put(node, 1);
        stack.addLast(node);
        for (String target : graph.getOrDefault(node, Set.of())) {
            if (state.getOrDefault(target, 0) == 1) {
                List<String> cycle = new ArrayList<>();
                boolean inCycle = false;
                for (String step : stack) {
                    inCycle |= step.equals(target);
                    if (inCycle) {
                        cycle.add(step);
                    }
                }
                cycle.add(target);
                violations.add("[cycle] dependency cycle: "
                        + String.join(" -> ", cycle));
            } else {
                visit(target, graph, state, stack, violations);
            }
        }
        stack.removeLast();
        state.put(node, 2);
    }

    @Test
    void importsMatchDeclaredDependencies() throws IOException {
        Model model = model();
        List<String> violations = new ArrayList<>();
        Map<String, Set<String>> exemptionKeys = new HashMap<>();
        for (String[] row : model.exemptions()) {
            exemptionKeys.computeIfAbsent(row[0], k -> new HashSet<>())
                    .add(row[1] + "|" + row[2]);
        }
        List<ModuleInfo> all = new ArrayList<>(model.modules().values());
        all.add(model.app());
        for (ModuleInfo module : all) {
            violations.addAll(module.scanViolations());
            checkImportsMatch(model, module,
                    exemptionKeys.getOrDefault(module.name(), Set.of()),
                    violations);
        }
        // Exemption rows must name a real module and stay non-stale;
        // staleness against imports is checked per module above.
        Set<String> known = new TreeSet<>(model.modules().keySet());
        known.add(APP);
        Set<String> seen = new HashSet<>();
        for (String[] row : model.exemptions()) {
            String key = String.join("|", row[0], row[1], row[2]);
            if (!known.contains(row[0])) {
                violations.add("[import-pom] declared-not-imported row "
                        + "for unknown module: " + key);
            }
            if (!seen.add(key)) {
                violations.add("[import-pom] duplicate "
                        + "declared-not-imported row: " + key);
            }
            if (row[3].isBlank()) {
                violations.add("[import-pom] declared-not-imported row "
                        + "without reason: " + key);
            }
        }
        assertNoViolations(violations);
    }

    private static void checkImportsMatch(Model model, ModuleInfo module,
                                          Set<String> exemptions,
                                          List<String> violations) {
        String name = module.name();
        Set<String> declaredInternal = module.declaredInternal();
        for (String target : module.importedInternal()) {
            if (!declaredInternal.contains(target)) {
                violations.add("[import-pom] " + name + " imports module "
                        + target + " but does not declare spike-" + target
                        + " directly (transitive classpath reliance)");
            }
        }
        Map<String, String> declaredExternal = new LinkedHashMap<>();
        for (Dependency dep : module.dependencies()) {
            if (dep.internal()) {
                if (!"compile".equals(dep.scope())) {
                    violations.add("[import-pom] " + name
                            + " declares internal " + dep.artifact()
                            + " with scope " + dep.scope()
                            + "; internal edges are compile scope");
                }
                boolean imported = module.importedInternal()
                        .contains(dep.internalModule());
                boolean exempt = exemptions.contains(
                        dep.artifact() + "|" + dep.scope())
                        || exemptions.contains(GROUP_ID + ":spike-*|"
                        + dep.scope());
                if (!imported && !exempt) {
                    violations.add("[import-pom] " + name + " declares "
                            + dep.artifact() + " but main sources do not "
                            + "import it and no exemption row covers it");
                }
                if (imported && exemptions.contains(
                        dep.artifact() + "|" + dep.scope())) {
                    violations.add("[import-pom] stale exemption row: "
                            + name + " " + dep.artifact() + " is imported");
                }
            } else {
                declaredExternal.put(dep.artifact(), dep.scope());
            }
        }
        for (String artifact : module.importedExternal()) {
            if (!declaredExternal.containsKey(artifact)) {
                violations.add("[import-pom] " + name + " imports "
                        + artifact + " but does not declare it directly "
                        + "(transitive classpath reliance)");
            } else if (!"compile".equals(declaredExternal.get(artifact))) {
                violations.add("[import-pom] " + name + " imports "
                        + artifact + " in main sources but declares it "
                        + "with scope " + declaredExternal.get(artifact));
            }
            if (exemptions.contains(artifact + "|compile")) {
                violations.add("[import-pom] stale exemption row: "
                        + name + " " + artifact + " is imported");
            }
        }
        for (Map.Entry<String, String> declared
                : declaredExternal.entrySet()) {
            boolean imported = module.importedExternal()
                    .contains(declared.getKey());
            boolean exempt = exemptions.contains(
                    declared.getKey() + "|" + declared.getValue());
            if (!imported && !exempt) {
                violations.add("[import-pom] " + name + " declares "
                        + declared.getKey() + " (" + declared.getValue()
                        + ") but main sources do not import it and no "
                        + "exemption row covers it");
            }
        }
        for (String key : exemptions) {
            String artifact = key.substring(0, key.lastIndexOf('|'));
            String scope = key.substring(key.lastIndexOf('|') + 1);
            boolean declared = artifact.endsWith(":spike-*")
                    ? !declaredInternal.isEmpty()
                    : scope.equals(declaredExternal.get(artifact))
                    || module.dependencies().stream().anyMatch(dep ->
                    dep.artifact().equals(artifact)
                            && dep.scope().equals(scope));
            if (!declared) {
                violations.add("[import-pom] stale exemption row: "
                        + name + " " + artifact + " (" + scope
                        + ") is not declared");
            }
        }
    }

    @Test
    void exceptionsAreLiveAndUnexpired() throws IOException {
        Model model = model();
        List<String> violations = new ArrayList<>();
        liveExceptionEdges(model, violations);
        assertNoViolations(violations);
    }

    /**
     * Validates every exception row and returns the edges a live row
     * waives. Expired, ADR-less or stale rows waive nothing.
     */
    private static Set<String> liveExceptionEdges(Model model,
                                                  List<String> violations) {
        Set<String> waived = new HashSet<>();
        Set<String> seen = new HashSet<>();
        for (ExceptionRow row : model.exceptions()) {
            String edge = row.edge();
            boolean live = true;
            if (!seen.add(edge)) {
                violations.add("[exception] duplicate exception row: "
                        + edge);
                live = false;
            }
            ModuleInfo source = model.modules().get(row.from());
            if (source == null
                    || !model.modules().containsKey(row.to())) {
                violations.add("[exception] " + edge
                        + ": from/to must be modules in the root pom");
                continue;
            }
            if (row.reason().isBlank() || row.owner().isBlank()) {
                violations.add("[exception] " + edge
                        + ": reason and owner are required");
                live = false;
            }
            if (!row.adr().startsWith("docs/adr/")
                    || !Files.isRegularFile(model.root().resolve(row.adr()))) {
                violations.add("[exception] " + edge + ": ADR file "
                        + row.adr() + " does not exist under docs/adr/");
                live = false;
            }
            try {
                LocalDate expires = LocalDate.parse(row.expires());
                if (expires.isBefore(LocalDate.now())) {
                    violations.add("[exception] " + edge + " expired on "
                            + row.expires() + "; renew through ADR review "
                            + "or remove the edge");
                    live = false;
                }
            } catch (DateTimeParseException e) {
                violations.add("[exception] " + edge
                        + ": expires is not yyyy-MM-dd: " + row.expires());
                live = false;
            }
            if (!source.declaredInternal().contains(row.to())) {
                violations.add("[exception] stale exception " + edge
                        + ": edge is not declared");
                live = false;
            } else if (!edgeUnlawful(model, source, row.to())) {
                violations.add("[exception] stale exception " + edge
                        + ": edge is lawful without an exception");
                live = false;
            }
            if (live) {
                waived.add(edge);
            }
        }
        return waived;
    }

    @Test
    void fqcnLiteralsDoNotBypassBoundaries() throws IOException {
        Model model = model();
        List<String> violations = new ArrayList<>();
        List<ModuleInfo> all = new ArrayList<>(model.modules().values());
        all.add(model.app());
        for (ModuleInfo module : all) {
            for (Path file : mainSources(model, module)) {
                String source = Files.readString(file,
                        StandardCharsets.UTF_8);
                Matcher matcher = SPIKE_LITERAL.matcher(source);
                while (matcher.find()) {
                    checkLiteral(model, module, file, matcher.group(1),
                            violations);
                }
            }
        }
        assertNoViolations(violations);
    }

    private static void checkLiteral(Model model, ModuleInfo module,
                                     Path file, String literal,
                                     List<String> violations) {
        String where = model.root().relativize(file) + " literal \""
                + literal + "\"";
        String[] parts = literal.split("\\.");
        // com.example.spike.<Class>: a root-package (app) class.
        if (parts.length == 4 && Character.isUpperCase(parts[3].charAt(0))) {
            if (!APP.equals(module.name())) {
                violations.add("[literal] " + where + ": module "
                        + module.name() + " names an app root-package "
                        + "class; nobody depends on app, even by literal");
            }
            return;
        }
        if (parts.length < 4) {
            return;
        }
        String target = parts[3];
        if (target.equals(module.name())) {
            return;
        }
        if (!model.modules().containsKey(target)) {
            violations.add("[literal] " + where + ": target " + target
                    + " is not a module in the root pom");
            return;
        }
        boolean classLiteral = Character.isUpperCase(
                parts[parts.length - 1].charAt(0));
        if (!classLiteral) {
            if (!APP.equals(module.name()) && !PACKAGE_LITERAL_ALLOWLIST
                    .contains(module.name() + "->" + literal)) {
                violations.add("[literal] " + where
                        + ": cross-module package literal outside the "
                        + "named allowlist");
            }
            return;
        }
        if (SHARED_AUTHORING_KIT.contains(
                module.name() + "->" + literal)) {
            return;
        }
        String layer = parts.length > 4 ? parts[4] : "";
        if (!"api".equals(layer)) {
            violations.add("[literal] " + where + ": names a non-api "
                    + "class of module " + target
                    + "; reflection literals do not bypass the api door");
        } else if (!APP.equals(module.name())
                && !module.declaredInternal().contains(target)) {
            violations.add("[literal] " + where + ": names " + target
                    + ".api but " + module.name()
                    + " does not declare spike-" + target);
        }
    }

    // ---- loading: root pom is the module list, tsv files are law ----

    private static Model load() throws IOException {
        Path root = locateRoot();
        List<String> layout = new ArrayList<>();
        Element rootPom = parsePom(root.resolve("pom.xml"), layout);
        checkRootPom(rootPom, layout);
        List<String> entries = new ArrayList<>();
        for (Element modules : children(rootPom, "modules")) {
            for (Element entry : children(modules, "module")) {
                entries.add(entry.getTextContent().trim());
            }
        }
        if (entries.size() != new HashSet<>(entries).size()) {
            layout.add("[layout] duplicate <module> entries in root pom: "
                    + entries);
        }
        if (Files.isRegularFile(root.resolve("modules/pom.xml"))) {
            layout.add("[layout] intermediate pom modules/pom.xml is "
                    + "forbidden; root pom lists modules directly");
        }
        for (String tier : TIER_ORDER.keySet()) {
            if (Files.isRegularFile(
                    root.resolve("modules/" + tier + "/pom.xml"))) {
                layout.add("[layout] intermediate pom modules/" + tier
                        + "/pom.xml is forbidden");
            }
        }
        List<String[]> table = loadImportTable(root);
        Map<String, ModuleInfo> modules = new TreeMap<>();
        ModuleInfo app = null;
        for (String entry : entries) {
            if (APP.equals(entry)) {
                app = loadModule(root, APP, APP, root.resolve(APP),
                        table, layout);
                continue;
            }
            Matcher matcher = MODULE_ENTRY.matcher(entry);
            if (!matcher.matches()) {
                layout.add("[layout] root pom module entry is not app or "
                        + "modules/<tier>/<module>: " + entry);
                continue;
            }
            String tier = matcher.group(1);
            String name = matcher.group(2);
            if ("kernel".equals(tier) && !KERNEL.equals(name)) {
                layout.add("[layout] kernel tier holds only the kernel "
                        + "module, found: " + entry);
            }
            if (modules.containsKey(name)) {
                layout.add("[layout] duplicate module name: " + name);
                continue;
            }
            modules.put(name, loadModule(root, name, tier,
                    root.resolve(entry), table, layout));
        }
        if (app == null) {
            layout.add("[layout] root pom does not list app");
            app = new ModuleInfo(APP, APP, root.resolve(APP), List.of(),
                    Set.of(), Set.of(), List.of(), Map.of());
        }
        // No FQCN may be declared by two jars: classpath order would
        // decide which copy loads (shadow class). Package ownership
        // per module already forbids the placement; this names the
        // collision itself when both copies exist.
        Map<String, String> typeOwners = new TreeMap<>();
        List<ModuleInfo> allModules = new ArrayList<>(modules.values());
        allModules.add(app);
        for (ModuleInfo module : allModules) {
            for (Map.Entry<String, String> type
                    : module.declaredTypes().entrySet()) {
                String previous = typeOwners.putIfAbsent(
                        type.getKey(), type.getValue());
                if (previous != null) {
                    layout.add("[shadow] duplicate FQCN " + type.getKey()
                            + " declared in " + previous + " and "
                            + type.getValue()
                            + " (shadow class: classpath order decides"
                            + " which copy loads)");
                }
            }
        }
        // Disk <-> root pom drift, both directions.
        for (String tier : TIER_ORDER.keySet()) {
            Path tierDir = root.resolve("modules/" + tier);
            if (!Files.isDirectory(tierDir)) {
                layout.add("[layout] missing tier folder modules/" + tier);
                continue;
            }
            try (Stream<Path> stream = Files.list(tierDir)) {
                for (Path dir : stream.filter(Files::isDirectory).toList()) {
                    String name = dir.getFileName().toString();
                    ModuleInfo listed = modules.get(name);
                    if (listed == null || !tier.equals(listed.tier())) {
                        layout.add("[layout] modules/" + tier + "/" + name
                                + " is on disk but not listed in the root "
                                + "pom under that tier");
                    }
                }
            }
        }
        // Root dependencyManagement manages every internal artifact.
        Set<String> managed = new TreeSet<>();
        for (Element management : children(rootPom,
                "dependencyManagement")) {
            for (Element deps : children(management, "dependencies")) {
                for (Element dep : children(deps, "dependency")) {
                    managed.add(text(dep, "groupId") + ":"
                            + text(dep, "artifactId"));
                }
            }
        }
        for (String name : modules.keySet()) {
            if (!managed.contains(GROUP_ID + ":spike-" + name)) {
                layout.add("[layout] root dependencyManagement does not "
                        + "manage " + GROUP_ID + ":spike-" + name);
            }
        }
        // App main sources stay in the root package (component scan).
        Path appPackage = root.resolve(
                "app/src/main/java/com/example/spike");
        if (Files.isDirectory(appPackage)) {
            try (Stream<Path> stream = Files.list(appPackage)) {
                for (Path child : stream.filter(Files::isDirectory)
                        .toList()) {
                    layout.add("[layout] app main sources must stay in "
                            + "the root package, found subpackage: "
                            + child.getFileName());
                }
            }
        }
        return new Model(root, modules, app, loadExceptions(root),
                loadExemptions(root), layout);
    }

    private static ModuleInfo loadModule(Path root, String name,
                                         String tier, Path dir,
                                         List<String[]> table,
                                         List<String> layout)
            throws IOException {
        Path pom = dir.resolve("pom.xml");
        List<Dependency> dependencies = new ArrayList<>();
        if (!Files.isRegularFile(pom)) {
            layout.add("[layout] missing pom: "
                    + root.relativize(pom));
        } else {
            Element project = parsePom(pom, layout);
            String artifactId = text(project, "artifactId");
            String expected = "spike-" + name;
            if (!expected.equals(artifactId)) {
                layout.add("[layout] " + root.relativize(pom)
                        + " artifactId " + artifactId + " != " + expected);
            }
            checkModulePomSections(name, project, layout);
            // Declared edges: top-level <dependencies> plus every
            // profile's <dependencies>. A profile edge (active by
            // default or activated later) is a real Maven edge, so it
            // faces the same tier/allowlist/import law; hiding it in
            // a profile must not make it invisible to the gate.
            // LinkedHashMap: DOM elements keep identity equality,
            // insertion order keeps violation lists stable.
            Map<Element, String> declared = new LinkedHashMap<>();
            for (Element deps : children(project, "dependencies")) {
                for (Element dep : children(deps, "dependency")) {
                    declared.put(dep, "dependencies");
                }
            }
            for (Element profiles : children(project, "profiles")) {
                for (Element profile : children(profiles, "profile")) {
                    String id = text(profile, "id");
                    for (Element section : childElements(profile)) {
                        if (!Set.of("id", "activation", "dependencies")
                                .contains(section.getTagName())) {
                            layout.add("[layout] " + name
                                    + " pom.xml profile '" + id
                                    + "' section <"
                                    + section.getTagName()
                                    + "> is forbidden (only id/activation/"
                                    + "dependencies; build/"
                                    + "dependencyManagement/properties"
                                    + " in a profile would hide edges"
                                    + " from the dependency law)");
                        }
                    }
                    for (Element deps
                            : children(profile, "dependencies")) {
                        for (Element dep
                                : children(deps, "dependency")) {
                            declared.put(dep, "profile '" + id + "'");
                        }
                    }
                }
            }
            // Every other <dependency> element (plugin dependencies,
            // dependencyManagement entries) is not a declared edge
            // this law reads, so it is forbidden rather than ignored.
            for (Element dep : descendants(project, "dependency")) {
                if (!declared.containsKey(dep)) {
                    layout.add("[layout] " + name + " pom.xml"
                            + " <dependency> "
                            + text(dep, "groupId") + ":"
                            + text(dep, "artifactId")
                            + " sits outside <dependencies>/profile"
                            + " <dependencies> (plugin or"
                            + " dependencyManagement dependencies hide"
                            + " coupling and are forbidden here)");
                }
            }
            Map<String, String> seen = new HashMap<>();
            for (Map.Entry<Element, String> entry
                    : declared.entrySet()) {
                Element dep = entry.getKey();
                String origin = entry.getValue();
                String artifact = text(dep, "groupId") + ":"
                        + text(dep, "artifactId");
                String scope = text(dep, "scope");
                scope = scope.isBlank() ? "compile" : scope;
                String via = "dependencies".equals(origin)
                        ? "" : " via " + origin;
                if (artifact.contains("${") || scope.contains("${")) {
                    layout.add("[layout] " + name + " dependency "
                            + artifact + " (" + scope + ")" + via
                            + " uses property interpolation in its"
                            + " coordinates/scope; they must be literal"
                            + " so the law can read the edge");
                }
                if (!Set.of("compile", "runtime", "test")
                        .contains(scope)) {
                    layout.add("[layout] " + name + " dependency "
                            + artifact + " has forbidden scope "
                            + scope + via);
                }
                if (!text(dep, "version").isBlank()) {
                    layout.add("[layout] " + name + " dependency "
                            + artifact + " declares a version; "
                            + "versions live in the root pom" + via);
                }
                if ("true".equals(text(dep, "optional"))) {
                    layout.add("[layout] " + name + " dependency "
                            + artifact + " is optional; optional "
                            + "dependencies hide coupling" + via);
                }
                String type = text(dep, "type");
                if (!type.isBlank() && !"jar".equals(type)) {
                    layout.add("[layout] " + name + " dependency "
                            + artifact + " has forbidden type " + type
                            + via + " (only plain jar edges)");
                }
                if (!text(dep, "classifier").isBlank()) {
                    layout.add("[layout] " + name + " dependency "
                            + artifact + " declares classifier "
                            + text(dep, "classifier") + via
                            + " (only plain jar edges)");
                }
                String previous = seen.putIfAbsent(artifact,
                        scope + " via " + origin);
                if (previous != null) {
                    layout.add("[layout] " + name
                            + " declares duplicate dependency "
                            + artifact + " (" + previous + " and "
                            + scope + " via " + origin
                            + "); declare each artifact once, profile"
                            + " or not, so the effective edge is"
                            + " unambiguous");
                    continue;
                }
                dependencies.add(
                        new Dependency(artifact, scope, origin));
            }
        }
        Path javaRoot = dir.resolve("src/main/java");
        Path packageDir = APP.equals(name)
                ? dir.resolve("src/main/java/com/example/spike")
                : dir.resolve("src/main/java/com/example/spike/" + name);
        if (!Files.isDirectory(packageDir)) {
            layout.add("[layout] missing package directory: "
                    + root.relativize(packageDir));
        }
        checkMainSourceRoots(root, name, dir, layout);
        Scan scan = scanSources(root, name, javaRoot, table, layout);
        return new ModuleInfo(name, tier, dir, dependencies,
                scan.internal(), scan.external(), scan.violations(),
                scan.declaredTypes());
    }

    /**
     * Pom sections that could hide or reshape an edge are forbidden
     * in module poms; the app pom additionally carries the one bare
     * assembly plugin. Anything not listed needs architect review
     * before it enters a generated pom.
     */
    private static void checkModulePomSections(String name,
                                               Element project,
                                               List<String> layout) {
        Set<String> allowed = APP.equals(name)
                ? Set.of("modelVersion", "parent", "artifactId",
                        "name", "dependencies", "profiles", "build")
                : Set.of("modelVersion", "parent", "artifactId",
                        "name", "dependencies", "profiles");
        for (Element section : childElements(project)) {
            if (!allowed.contains(section.getTagName())) {
                layout.add("[layout] " + name + " pom.xml section <"
                        + section.getTagName() + "> is forbidden"
                        + " (build/dependencyManagement/properties in"
                        + " a module pom would hide or reshape edges;"
                        + " versions and plugins live in the root pom,"
                        + " the app build is the one exception)");
            }
        }
        // The parent is the root pom and nothing else: another
        // parent could inherit dependencies into this module
        // outside the declared-edge law.
        List<Element> parents = children(project, "parent");
        String expectedRelativePath = APP.equals(name)
                ? "../pom.xml" : "../../../pom.xml";
        if (parents.size() != 1
                || !GROUP_ID.equals(text(parents.get(0), "groupId"))
                || !"flowable-spike".equals(
                        text(parents.get(0), "artifactId"))
                || !expectedRelativePath.equals(
                        text(parents.get(0), "relativePath"))) {
            layout.add("[layout] " + name + " pom.xml parent must be"
                    + " " + GROUP_ID + ":flowable-spike via "
                    + expectedRelativePath
                    + " (another parent would inherit dependencies"
                    + " outside the dependency law)");
        }
        for (Element plugin : descendants(project, "plugin")) {
            String artifact = text(plugin, "artifactId");
            if (!APP.equals(name)
                    || !"spring-boot-maven-plugin".equals(artifact)) {
                layout.add("[layout] " + name + " pom.xml declares"
                        + " plugin " + artifact
                        + "; only the bare spring-boot assembly"
                        + " plugin in the app pom is allowed"
                        + " (plugin dependencies/executions hide"
                        + " coupling from the dependency law)");
                continue;
            }
            for (Element child : childElements(plugin)) {
                if (!Set.of("groupId", "artifactId")
                        .contains(child.getTagName())) {
                    layout.add("[layout] app pom.xml plugin "
                            + artifact + " carries <"
                            + child.getTagName()
                            + ">; the assembly plugin stays bare");
                }
            }
        }
    }

    /**
     * The root pom is the parent of every module: a profile or a
     * plain {@code <dependencies>} block there would be inherited by
     * all modules outside the declared-edge law, and a
     * dependencyManagement entry carrying scope/type would override
     * the edge a module declares. Managed entries are version-only.
     */
    private static void checkRootPom(Element rootPom,
                                     List<String> layout) {
        Set<String> allowed = Set.of("modelVersion", "parent",
                "groupId", "artifactId", "version", "packaging",
                "name", "description", "properties", "modules",
                "dependencyManagement", "build");
        for (Element section : childElements(rootPom)) {
            if (!allowed.contains(section.getTagName())) {
                layout.add("[layout] root pom.xml section <"
                        + section.getTagName() + "> is forbidden"
                        + " (profiles/dependencies in the parent"
                        + " would be inherited by every module"
                        + " outside the dependency law)");
            }
        }
        List<Element> parents = children(rootPom, "parent");
        if (parents.size() != 1
                || !"org.springframework.boot".equals(
                        text(parents.get(0), "groupId"))
                || !"spring-boot-starter-parent".equals(
                        text(parents.get(0), "artifactId"))) {
            layout.add("[layout] root pom.xml parent must be"
                    + " org.springframework.boot:"
                    + "spring-boot-starter-parent (another parent"
                    + " would inherit dependencies into every module"
                    + " outside the dependency law)");
        }
        Set<Element> managed = Collections.newSetFromMap(
                new IdentityHashMap<>());
        for (Element management
                : children(rootPom, "dependencyManagement")) {
            for (Element deps : children(management, "dependencies")) {
                for (Element dep : children(deps, "dependency")) {
                    managed.add(dep);
                    for (Element child : childElements(dep)) {
                        if (!Set.of("groupId", "artifactId", "version")
                                .contains(child.getTagName())) {
                            layout.add("[layout] root"
                                    + " dependencyManagement entry "
                                    + text(dep, "groupId") + ":"
                                    + text(dep, "artifactId")
                                    + " carries <"
                                    + child.getTagName()
                                    + ">; managed entries are"
                                    + " version-only (scope/type there"
                                    + " would override the declared"
                                    + " edge)");
                        }
                    }
                }
            }
        }
        for (Element dep : descendants(rootPom, "dependency")) {
            if (!managed.contains(dep)) {
                layout.add("[layout] root pom.xml <dependency> "
                        + text(dep, "groupId") + ":"
                        + text(dep, "artifactId")
                        + " sits outside dependencyManagement"
                        + " (inherited/plugin dependencies hide"
                        + " coupling and are forbidden here)");
            }
        }
        for (Element plugin : descendants(rootPom, "plugin")) {
            String artifact = text(plugin, "artifactId");
            if (!Set.of("maven-surefire-plugin",
                    "maven-enforcer-plugin").contains(artifact)) {
                layout.add("[layout] root pom.xml declares plugin "
                        + artifact + "; only surefire/enforcer are"
                        + " allowed in the parent build");
            }
        }
    }

    /**
     * Only {@code java} and {@code resources} may sit under
     * {@code src/main}: another source root would compile classes
     * outside the package scan, and a precompiled {@code .class}
     * anywhere in main sources/resources would enter the jar as a
     * shadow class no source scan can see.
     */
    private static void checkMainSourceRoots(Path root, String name,
                                             Path dir,
                                             List<String> layout)
            throws IOException {
        Path main = dir.resolve("src/main");
        if (!Files.isDirectory(main)) {
            layout.add("[layout] missing src/main in module " + name);
            return;
        }
        try (Stream<Path> stream = Files.list(main)) {
            for (Path child : stream.filter(Files::isDirectory)
                    .toList()) {
                String childName = child.getFileName().toString();
                if (!Set.of("java", "resources").contains(childName)) {
                    layout.add("[layout] " + name
                            + " has extra main source root src/main/"
                            + childName + " (only java/resources;"
                            + " another root would compile classes"
                            + " outside the package scan)");
                }
            }
        }
        try (Stream<Path> stream = Files.walk(main)) {
            for (Path file : stream.filter(path -> path.getFileName()
                    .toString().endsWith(".class")).toList()) {
                layout.add("[shadow] " + root.relativize(file)
                        + " is a precompiled class in main"
                        + " sources/resources of module '" + name
                        + "' (shadow class bypassing the source"
                        + " scan)");
            }
        }
    }

    private record Scan(Set<String> internal, Set<String> external,
                        List<String> violations,
                        Map<String, String> declaredTypes) {
    }

    /**
     * Scans <em>every</em> package under the module's
     * {@code src/main/java}, not only its own package subtree: a
     * class declaring another module's package from this jar
     * (split package, or a shadow copy of that module's class) must
     * be seen here, because the jar is what the classpath loads.
     * Package ownership and duplicate-FQCN findings go to the layout
     * violations; references in any scanned file count as this
     * module's imports, same as the pom generator's scan: strip
     * comments and literals, then every dotted FQCN reference
     * counts, import or inline.
     */
    private static Scan scanSources(Path root, String module,
                                    Path javaRoot,
                                    List<String[]> table,
                                    List<String> layout)
            throws IOException {
        Set<String> internal = new TreeSet<>();
        Set<String> external = new TreeSet<>();
        List<String> violations = new ArrayList<>();
        Map<String, String> declaredTypes = new TreeMap<>();
        if (!Files.isDirectory(javaRoot)) {
            return new Scan(internal, external, violations,
                    declaredTypes);
        }
        String ownPackage = APP.equals(module)
                ? "com.example.spike"
                : "com.example.spike." + module;
        for (Path file : javaFiles(javaRoot, false)) {
            String relative = root.relativize(file).toString();
            Path inJavaRoot = javaRoot.relativize(file);
            String stripped = strip(Files.readString(file,
                    StandardCharsets.UTF_8));
            if ("module-info.java".equals(
                    file.getFileName().toString())) {
                if (inJavaRoot.getNameCount() != 1) {
                    layout.add("[shadow] " + relative
                            + " module-info.java must sit at the"
                            + " src/main/java root of module '"
                            + module + "'");
                }
                continue;
            }
            String pathPackage = inJavaRoot.getParent() == null ? ""
                    : inJavaRoot.getParent().toString()
                            .replace('/', '.').replace('\\', '.');
            Matcher packageMatcher =
                    PACKAGE_DECLARATION.matcher(stripped);
            String declaredPackage = packageMatcher.find()
                    ? packageMatcher.group(1) : "";
            if (declaredPackage.isEmpty()) {
                layout.add("[shadow] " + relative
                        + " has no package declaration"
                        + " (default-package class in module '"
                        + module + "' jar)");
            } else {
                if (!declaredPackage.equals(pathPackage)) {
                    layout.add("[shadow] " + relative
                            + " declares package " + declaredPackage
                            + " but sits in path package "
                            + (pathPackage.isEmpty() ? "<default>"
                                    : pathPackage)
                            + " (the class file lands in the"
                            + " declared package, outside the"
                            + " module package the scan owns)");
                }
                boolean owned = APP.equals(module)
                        ? declaredPackage.equals(ownPackage)
                        : declaredPackage.equals(ownPackage)
                                || declaredPackage.startsWith(
                                        ownPackage + ".");
                if (!owned) {
                    layout.add("[shadow] " + relative
                            + " declares package " + declaredPackage
                            + " outside module '" + module
                            + "' package " + ownPackage
                            + " (split/shadow package: another"
                            + " module's package must not be"
                            + " declared from this jar)");
                }
            }
            String typePackage = declaredPackage.isEmpty()
                    ? pathPackage : declaredPackage;
            for (String type : declaredTopLevelTypes(stripped)) {
                String fqcn = typePackage.isEmpty()
                        ? type : typePackage + "." + type;
                String previous = declaredTypes.putIfAbsent(
                        fqcn, relative);
                if (previous != null) {
                    layout.add("[shadow] duplicate FQCN " + fqcn
                            + " declared in " + previous + " and "
                            + relative
                            + " (shadow class: classpath order"
                            + " decides which copy loads)");
                }
            }
            Matcher references = FQCN_REFERENCE.matcher(stripped);
            while (references.find()) {
                String fqcn = references.group(1);
                if (fqcn.startsWith("com.example.spike.")) {
                    String target = fqcn.split("\\.")[3];
                    if (!target.equals(module)
                            && Character.isLowerCase(target.charAt(0))) {
                        internal.add(target);
                    }
                    continue;
                }
                if (JDK_PREFIXES.stream().anyMatch(fqcn::startsWith)) {
                    continue;
                }
                String artifact = artifactFor(table, fqcn);
                if (artifact != null) {
                    external.add(artifact);
                } else {
                    violations.add("[import-pom] " + module + " references "
                            + fqcn + " (" + relative
                            + ") with no row in "
                            + "tools/arch/import-artifact.tsv; add the "
                            + "prefix row through architect review");
                }
            }
            Matcher wildcards = WILDCARD_IMPORT.matcher(stripped);
            while (wildcards.find()) {
                String pkg = wildcards.group(1);
                if (pkg.startsWith("com.example.spike.")) {
                    String target = pkg.split("\\.")[3];
                    if (!target.equals(module)) {
                        violations.add("[import-pom] " + module
                                + " wildcard-imports module " + target
                                + " (" + relative
                                + "); wildcard imports hide coupling");
                    }
                } else if (JDK_PREFIXES.stream()
                        .noneMatch(pkg::startsWith)) {
                    String artifact = artifactFor(table, pkg + ".Wildcard");
                    if (artifact != null) {
                        external.add(artifact);
                    } else {
                        violations.add("[import-pom] " + module
                                + " wildcard-imports unmapped package "
                                + pkg + " (" + relative + ")");
                    }
                }
            }
        }
        internal.remove(module);
        return new Scan(internal, external, violations, declaredTypes);
    }

    /**
     * Top-level type names in stripped source: a type keyword at
     * brace depth 0 whose previous token is not {@code .} (a
     * {@code Foo.class} literal in an annotation). Nested types sit
     * at depth 1+, so they never register as their own FQCN.
     */
    private static List<String> declaredTopLevelTypes(String stripped) {
        List<String> types = new ArrayList<>();
        Matcher tokens = TOKEN.matcher(stripped);
        int depth = 0;
        String previous = "";
        String pendingKeyword = null;
        while (tokens.find()) {
            String token = tokens.group();
            if (pendingKeyword != null) {
                if (Character.isJavaIdentifierStart(token.charAt(0))) {
                    types.add(token);
                }
                pendingKeyword = null;
                previous = token;
                continue;
            }
            switch (token) {
                case "{" -> depth++;
                case "}" -> depth = Math.max(0, depth - 1);
                default -> {
                    if (depth == 0 && TYPE_KEYWORDS.contains(token)
                            && !".".equals(previous)) {
                        pendingKeyword = token;
                    }
                }
            }
            previous = token;
        }
        return types;
    }

    private static List<Path> mainSources(Model model, ModuleInfo module)
            throws IOException {
        // Every package in the jar, not only the module's own
        // subtree: a literal in a shadow/split-package file counts.
        Path javaRoot = module.dir().resolve("src/main/java");
        return Files.isDirectory(javaRoot)
                ? javaFiles(javaRoot, false)
                : List.of();
    }

    private static List<Path> javaFiles(Path dir, boolean rootPackageOnly)
            throws IOException {
        try (Stream<Path> stream = rootPackageOnly
                ? Files.list(dir) : Files.walk(dir)) {
            return stream.filter(path -> path.getFileName().toString()
                    .endsWith(".java")).sorted().toList();
        }
    }

    /**
     * Blanks comments and string/char/text-block literals in one
     * iterative pass. Regex stripping backtracks into StackOverflow on
     * large files; this scanner cannot.
     */
    private static String strip(String text) {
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

    private static void blank(char[] out, int from, int to) {
        for (int i = from; i < to; i++) {
            if (out[i] != '\n') {
                out[i] = ' ';
            }
        }
    }

    private static List<String[]> loadImportTable(Path root)
            throws IOException {
        List<String[]> rows = new ArrayList<>();
        for (String line : Files.readAllLines(
                root.resolve("tools/arch/import-artifact.tsv"),
                StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] fields = line.split("\t");
            rows.add(new String[]{fields[0].trim(), fields[1].trim()});
        }
        rows.sort(Comparator.comparingInt(
                (String[] row) -> row[0].length()).reversed());
        return rows;
    }

    private static String artifactFor(List<String[]> table, String fqcn) {
        for (String[] row : table) {
            if (fqcn.equals(row[0]) || fqcn.startsWith(row[0] + ".")) {
                return row[1];
            }
        }
        return null;
    }

    private static List<ExceptionRow> loadExceptions(Path root)
            throws IOException {
        List<ExceptionRow> rows = new ArrayList<>();
        Path file = root.resolve(
                "tools/arch/architecture-exceptions.tsv");
        for (String line : Files.readAllLines(file,
                StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] fields = line.split("\t", -1);
            if (fields.length != 6) {
                rows.add(new ExceptionRow("?", "?", "", "", "", ""));
                continue;
            }
            rows.add(new ExceptionRow(fields[0].trim(), fields[1].trim(),
                    fields[2].trim(), fields[3].trim(), fields[4].trim(),
                    fields[5].trim()));
        }
        return rows;
    }

    private static List<String[]> loadExemptions(Path root)
            throws IOException {
        List<String[]> rows = new ArrayList<>();
        Path file = root.resolve("tools/arch/declared-not-imported.tsv");
        for (String line : Files.readAllLines(file,
                StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] fields = line.split("\t", -1);
            if (fields.length != 4) {
                rows.add(new String[]{"?", "?", "?", ""});
                continue;
            }
            rows.add(new String[]{fields[0].trim(), fields[1].trim(),
                    fields[2].trim(), fields[3].trim()});
        }
        return rows;
    }

    private static Path locateRoot() {
        Path dir = Path.of(System.getProperty("user.dir"))
                .toAbsolutePath();
        for (Path p = dir; p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("pom.xml"))
                    && Files.isDirectory(p.resolve("modules"))
                    && Files.isRegularFile(p.resolve(
                            "tools/arch/import-artifact.tsv"))) {
                return p;
            }
        }
        return fail("cannot locate repository root from " + dir);
    }

    private static Element parsePom(Path pom, List<String> violations) {
        try {
            DocumentBuilderFactory factory =
                    DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            factory.setFeature(
                    "http://apache.org/xml/features/disallow-doctype-decl",
                    true);
            Document document = factory.newDocumentBuilder()
                    .parse(pom.toFile());
            return document.getDocumentElement();
        } catch (Exception e) {
            violations.add("[layout] cannot parse " + pom + ": "
                    + e.getMessage());
            return fail("cannot parse " + pom, e);
        }
    }

    private static List<Element> childElements(Element parent) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i) instanceof Element element) {
                result.add(element);
            }
        }
        return result;
    }

    private static List<Element> descendants(Element parent,
                                             String tag) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i) instanceof Element element) {
                result.add(element);
            }
        }
        return result;
    }

    private static List<Element> children(Element parent, String tag) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element element
                    && tag.equals(element.getTagName())) {
                result.add(element);
            }
        }
        return result;
    }

    private static String text(Element parent, String tag) {
        List<Element> found = children(parent, tag);
        return found.isEmpty() ? ""
                : found.get(0).getTextContent().trim();
    }

    private static Set<String> difference(Set<String> left,
                                          Set<String> right) {
        Set<String> result = new TreeSet<>(left);
        result.removeAll(right);
        return result;
    }

    private static void assertNoViolations(List<String> violations) {
        assertTrue(violations.isEmpty(),
                () -> violations.size() + " dependency-law violation(s):\n"
                        + String.join("\n", violations));
    }
}
