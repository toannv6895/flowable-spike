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
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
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
 *       the root pom, no optional/provided/system dependencies;</li>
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

    private record Dependency(String artifact, String scope) {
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
                              List<String> scanViolations) {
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
                    Set.of(), Set.of(), List.of());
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
            Set<String> seen = new HashSet<>();
            for (Element deps : children(project, "dependencies")) {
                for (Element dep : children(deps, "dependency")) {
                    String artifact = text(dep, "groupId") + ":"
                            + text(dep, "artifactId");
                    String scope = text(dep, "scope");
                    scope = scope.isBlank() ? "compile" : scope;
                    if (!Set.of("compile", "runtime", "test")
                            .contains(scope)) {
                        layout.add("[layout] " + name + " dependency "
                                + artifact + " has forbidden scope "
                                + scope);
                    }
                    if (!text(dep, "version").isBlank()) {
                        layout.add("[layout] " + name + " dependency "
                                + artifact + " declares a version; "
                                + "versions live in the root pom");
                    }
                    if ("true".equals(text(dep, "optional"))) {
                        layout.add("[layout] " + name + " dependency "
                                + artifact + " is optional; optional "
                                + "dependencies hide coupling");
                    }
                    if (!seen.add(artifact + "|" + scope)) {
                        layout.add("[layout] " + name
                                + " declares duplicate dependency "
                                + artifact + " (" + scope + ")");
                    }
                    dependencies.add(new Dependency(artifact, scope));
                }
            }
        }
        Path packageDir = APP.equals(name)
                ? dir.resolve("src/main/java/com/example/spike")
                : dir.resolve("src/main/java/com/example/spike/" + name);
        if (!Files.isDirectory(packageDir)) {
            layout.add("[layout] missing package directory: "
                    + root.relativize(packageDir));
        }
        Scan scan = scanSources(root, name, packageDir, table);
        return new ModuleInfo(name, tier, dir, dependencies,
                scan.internal(), scan.external(), scan.violations());
    }

    private record Scan(Set<String> internal, Set<String> external,
                        List<String> violations) {
    }

    /**
     * Same scan the pom generator uses: strip comments and literals,
     * then every dotted FQCN reference counts, import or inline.
     */
    private static Scan scanSources(Path root, String module,
                                    Path packageDir, List<String[]> table)
            throws IOException {
        Set<String> internal = new TreeSet<>();
        Set<String> external = new TreeSet<>();
        List<String> violations = new ArrayList<>();
        if (!Files.isDirectory(packageDir)) {
            return new Scan(internal, external, violations);
        }
        for (Path file : javaFiles(packageDir, APP.equals(module))) {
            String stripped = strip(Files.readString(file,
                    StandardCharsets.UTF_8));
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
                            + fqcn + " (" + root.relativize(file)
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
                                + " (" + root.relativize(file)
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
                                + pkg + " (" + root.relativize(file) + ")");
                    }
                }
            }
        }
        internal.remove(module);
        return new Scan(internal, external, violations);
    }

    private static List<Path> mainSources(Model model, ModuleInfo module)
            throws IOException {
        Path packageDir = APP.equals(module.name())
                ? module.dir().resolve("src/main/java/com/example/spike")
                : module.dir().resolve(
                        "src/main/java/com/example/spike/" + module.name());
        return Files.isDirectory(packageDir)
                ? javaFiles(packageDir, APP.equals(module.name()))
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
