package com.example.spike;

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
 * <p>Scope and known limits: only {@code src/main/java} is scanned (test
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
            Set.of("infrastructure", "domain", "engine", "application", "execution");
    // kernel: no api door — the whole kernel is the public contract and the
    // fan-out-0 hard rule below guards it instead (step 1 design).
    private static final Set<String> MODULES_WITHOUT_API =
            Set.of("auditmirror", "security", "kernel");
    // Steps 2-3: modules whose api contract is closed (see class javadoc).
    private static final Set<String> API_ONLY_MODULES =
            Set.of("dataobject", "datadictionary", "masterdata", "serviceregistry");
    private static final Set<String> KERNEL_ALLOWED_PREFIXES =
            Set.of("java.util.", "java.time.", "java.math.", "java.lang.");
    private static final Set<String> KERNEL_FORBIDDEN_PREFIXES =
            Set.of("java.lang.reflect.", "java.lang.invoke.");
    private static final Set<String> KERNEL_ALLOWED_EXACT = Set.of(
            "org.springframework.stereotype.Component",
            "tools.jackson.databind.JsonNode");

    private record Graph(Set<String> modules,
                         Map<String, Integer> edges,
                         Map<String, Integer> internal,
                         Set<String> pairs,
                         int apiOwnInfrastructureImports,
                         List<String> apiOtherInfrastructureImports,
                         int kernelImports,
                         int kernelClasses,
                         int kernelPublicMembers,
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
        Path root = sourceRoot();
        Graph graph = scan();
        List<String> violations = new ArrayList<>();
        for (String module : graph.modules()) {
            if (!MODULES_WITHOUT_API.contains(module)
                    && !Files.isDirectory(root.resolve(module).resolve("api"))) {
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
        Path root = sourceRoot();
        Set<String> modules = new TreeSet<>();
        try (Stream<Path> stream = Files.list(root)) {
            stream.filter(Files::isDirectory)
                    .forEach(p -> modules.add(p.getFileName().toString()));
        }
        Map<String, Integer> edges = new TreeMap<>();
        Map<String, Integer> internal = new TreeMap<>();
        List<String> apiOtherInfra = new ArrayList<>();
        List<String> kernelViolations = new ArrayList<>();
        List<String> boundaryViolations = new ArrayList<>();
        int apiOwnInfra = 0;
        int kernelImports = 0;
        int kernelClasses = 0;
        int kernelPublicMembers = 0;

        for (String module : modules) {
            try (Stream<Path> stream = Files.walk(root.resolve(module))) {
                for (Path file : stream.filter(p -> p.toString().endsWith(".java")).toList()) {
                    Path rel = root.relativize(file);
                    String layer = rel.getNameCount() > 2 ? rel.getName(1).toString() : "";
                    if (API_ONLY_MODULES.contains(module) && "api".equals(layer)
                            && rel.getNameCount() != 3) {
                        boundaryViolations.add(rel + ": api package of API-only module '"
                                + module + "' must be flat (contract classes sit directly"
                                + " in " + module + "/api, no subpackage)");
                    }
                    String stripped = stripCommentsAndStrings(
                            Files.readString(file, StandardCharsets.UTF_8));
                    Extraction extraction = extractReferences(stripped, module, layer);
                    for (String violation : extraction.violations()) {
                        boundaryViolations.add(rel + ": " + violation);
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
        return new Graph(modules, edges, internal, pairs, apiOwnInfra, apiOtherInfra,
                kernelImports, kernelClasses, kernelPublicMembers,
                kernelViolations, boundaryViolations);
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
        if ("kernel".equals(sourceModule)) {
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
                "import com.example.spike.security.abac.AbacModels;\n"
                        + "import com.example.spike.security.abac.AbacModels.Decision;\n"
                        + "import com.example.spike.security.abac.AbacModels.ResourceContext;\n"
                        + "import com.example.spike.security.abac.AbacModels.Rule;\nclass X {}",
                "design", "application").spikeReferences().size(),
                "nested imports merge");
        // Static import + plain import + inline FQCN of one class merge to one.
        assertEquals(1, references(
                "import static com.example.spike.security.abac.AbacModels.Rule;\n"
                        + "import com.example.spike.security.abac.AbacModels;\n"
                        + "class X { com.example.spike.security.abac.AbacModels.Decision d; }",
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
                        "com.example.spike.security.abac.AbacModels"),
                references("class X { boolean b = com.example.spike.form.domain"
                                + ".AttachmentFields.DELETE_NONE.equals(\"x\");"
                                + " Object o = com.example.spike.security.abac.AbacModels"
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
                "com.example.spike.form.api.FormController").isEmpty(),
                "api-clean other module api");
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
                "com.example.spike.serviceregistry.api.HttpTransport").isEmpty(),
                "api-only inbound serviceregistry flat api");
        assertEquals(Set.of("com.example.spike.serviceregistry.api.HttpTransport"),
                references("import com.example.spike.serviceregistry.api.HttpTransport.Response;\n"
                        + "class X {}", "identity", "directory").spikeReferences(),
                "nested api type cuts to outermost api class");
        // A missing baseline metric fails closed instead of silently
        // disabling its tripwire.
        assertEquals(7, new Baseline(Map.of("x", 7), Set.of(), Map.of(), Map.of())
                .metric("x"), "baseline metric present");
        assertThrows(AssertionError.class,
                () -> new Baseline(Map.of(), Set.of(), Map.of(), Map.of())
                        .metric("crossModuleImports"),
                "missing baseline metric fails closed");
    }

    private static Extraction references(String source, String module, String layer) {
        return extractReferences(stripCommentsAndStrings(source), module, layer);
    }

    private static Path sourceRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path p = dir; p != null; p = p.getParent()) {
            Path candidate = p.resolve("src/main/java/com/example/spike");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        return fail("cannot locate src/main/java/com/example/spike from " + dir);
    }

    private record Baseline(Map<String, Integer> metrics, Set<String> pairs,
                            Map<String, Integer> edges, Map<String, Integer> internal) {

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
                    }
                }
            }
            return new Baseline(metrics, pairs, edges, internal);
        }
    }
}
