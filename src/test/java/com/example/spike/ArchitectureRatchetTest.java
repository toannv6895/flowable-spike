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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Architecture step 0: dependency ratchet + module-boundary contract.
 *
 * <p>Freezes today's coupling so it can only decrease: no new module-to-module
 * edge, no edge/internal-layer import count above the baseline in
 * {@code architecture-baseline.txt}, and no new bidirectional module pair.
 * Reducing coupling never requires a baseline change; raising any count does,
 * and that change must go through architect review.
 *
 * <p>Hard contract rules (already true today, no baseline allowance):
 * every module except {@code auditmirror} and {@code security} exposes an
 * {@code api} package as its public door, and no {@code api} class imports
 * another module's {@code infrastructure} internals.
 */
class ArchitectureRatchetTest {

    private static final Pattern IMPORT = Pattern.compile(
            "^import\\s+(?:static\\s+)?com\\.example\\.spike\\.(\\w+)(?:\\.(\\w+))?",
            Pattern.MULTILINE);
    private static final Set<String> INTERNAL_LAYERS =
            Set.of("infrastructure", "domain", "engine", "application");
    private static final Set<String> MODULES_WITHOUT_API = Set.of("auditmirror", "security");

    private record Graph(Set<String> modules,
                         Map<String, Integer> edges,
                         Map<String, Integer> internal,
                         Set<String> pairs,
                         int apiOwnInfrastructureImports,
                         List<String> apiOtherInfrastructureImports) {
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
        int apiOwnInfra = 0;

        for (String module : modules) {
            try (Stream<Path> stream = Files.walk(root.resolve(module))) {
                for (Path file : stream.filter(p -> p.toString().endsWith(".java")).toList()) {
                    Path rel = root.relativize(file);
                    String layer = rel.getNameCount() > 2 ? rel.getName(1).toString() : "";
                    String text = Files.readString(file, StandardCharsets.UTF_8);
                    Matcher matcher = IMPORT.matcher(text);
                    while (matcher.find()) {
                        String other = matcher.group(1);
                        String sub = matcher.group(2) == null ? "" : matcher.group(2);
                        if ("api".equals(layer) && "infrastructure".equals(sub)) {
                            if (other.equals(module)) {
                                apiOwnInfra++;
                            } else if (modules.contains(other)) {
                                apiOtherInfra.add("api class " + rel + " imports "
                                        + other + ".infrastructure internals");
                            }
                        }
                        if (other.equals(module) || !modules.contains(other)) {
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
        return new Graph(modules, edges, internal, pairs, apiOwnInfra, apiOtherInfra);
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
            return metrics.getOrDefault(name, Integer.MAX_VALUE);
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
