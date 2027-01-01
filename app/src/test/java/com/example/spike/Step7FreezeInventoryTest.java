package com.example.spike;

import com.example.spike.engineshared.api.ModelElementCatalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Step 7a freeze inventories (step7-design.md sections 6/8/9): the HTTP
 * mappings inventory, the unchanged-strings list, the locked metric
 * ceilings and the file-destination table (83 freeze files, 106
 * after the 7b checkpoint, 121 after the 7c/7c2 checkpoint, 106
 * core files after the 7d physical split: 99 moved, 15 adapters
 * folded, 6 domain shells deleted, guard split per standard,
 * 7 files added). These are ratchets, not behaviour: a diff here
 * means a later slice changed a URL, a bean name, a config key, a
 * permission string or a table name, or moved a core file without
 * updating the freeze table at its checkpoint.
 *
 * <p>Re-capture of the mappings fixture (only with architect review):
 * {@code -Dstep7.captureMappings=<path>}.
 *
 * <p>Step 8b: source location is dual-mode (old {@code src/main} layout
 * and new {@code modules/<tier>/<module>} + {@code app} layout derived
 * from the root pom), so the freeze inventories survive the pure move
 * unchanged.
 */
class Step7FreezeInventoryTest {

    private static final Pattern MAPPING = Pattern.compile(
            "@(Get|Post|Put|Delete|Patch|Request)Mapping\\b"
                    + "(\\s*\\((?:[^()]|\\([^()]*\\))*\\))?");
    private static final Pattern CONSTANT = Pattern.compile(
            "static\\s+final\\s+String\\s+(\\w+)\\s*=\\s*([^;]+);");
    private static final Pattern CLASS_DECL = Pattern.compile(
            "\\b(?:class|record|interface|enum)\\s+\\w+");

    @Test
    void mappingsInventoryMatchesFreeze() throws IOException {
        String actual = mappingsInventory();
        String capture = System.getProperty("step7.captureMappings");
        if (capture != null && !capture.isBlank()) {
            Files.writeString(Path.of(capture), actual,
                    StandardCharsets.UTF_8);
            return;
        }
        assertEquals(resource("/step7/mappings-inventory.txt"), actual,
                "HTTP mappings inventory drifted from step7a freeze");
    }

    @Test
    void unchangedStringsPresentWithFrozenCounts() throws IOException {
        Map<String, Integer> counts = new TreeMap<>();
        for (String line : resource("/step7/unchanged-strings.tsv")
                .split("\n")) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\t");
            counts.put(parts[0], Integer.parseInt(parts[1].trim()));
        }
        StringBuilder main = new StringBuilder();
        for (Path mainRoot : mainRoots()) {
            try (Stream<Path> walk = Files.walk(mainRoot)) {
                for (Path file : walk.filter(Files::isRegularFile).toList()) {
                    // Bundled binary assets (e.g. the DejaVu font for
                    // PDF rendering) are not string sources; every
                    // other file must still decode as UTF-8.
                    String name = file.getFileName().toString()
                            .toLowerCase(java.util.Locale.ROOT);
                    if (name.endsWith(".ttf") || name.endsWith(".otf")
                            || name.endsWith(".woff")
                            || name.endsWith(".woff2")
                            || name.endsWith(".png")
                            || name.endsWith(".jpg")
                            || name.endsWith(".ico")
                            || name.endsWith(".pdf")) {
                        continue;
                    }
                    main.append(Files.readString(file,
                            StandardCharsets.UTF_8)).append('\n');
                }
            }
        }
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            int found = occurrences(main.toString(), entry.getKey());
            assertEquals(entry.getValue(), found,
                    "unchanged string '" + entry.getKey()
                            + "' occurrence count in main sources drifted");
        }
    }

    @Test
    void ceilingsLockedToDesignSection6() throws IOException {
        Properties ceilings = new Properties();
        try (InputStream in = getClass().getResourceAsStream(
                "/step7/ceilings.properties")) {
            if (in == null) {
                fail("missing /step7/ceilings.properties");
            }
            ceilings.load(in);
        }
        Map<String, String> design = Map.ofEntries(
                Map.entry("modules", "38"),
                Map.entry("crossModuleImports.max", "793"),
                Map.entry("moduleEdges.max", "190"),
                Map.entry("bidirectionalPairs.max", "5"),
                Map.entry("internalLayerImports.max", "14"),
                Map.entry("nonApiCrossPairs.max", "14"),
                Map.entry("tierViolationPairs.max", "0"),
                Map.entry("tierViolationEdges.max", "0"),
                Map.entry("domainFrameworkImports.max", "8"),
                Map.entry("apiOwnInfrastructureImports.max", "0"),
                Map.entry("kernelImports.max", "97"),
                Map.entry("apiSurface.engineshared.classes.max", "40"),
                Map.entry("apiSurface.engineshared.members.max", "295"),
                Map.entry("apiSurface.engineshared.framework.max", "26"),
                Map.entry("apiSurface.bpmn.classes.max", "4"),
                Map.entry("apiSurface.bpmn.members.max", "40"),
                Map.entry("apiSurface.bpmn.framework.max", "2"),
                Map.entry("apiSurface.cmmn.classes.max", "5"),
                Map.entry("apiSurface.cmmn.members.max", "48"),
                Map.entry("apiSurface.cmmn.framework.max", "2"),
                Map.entry("apiSurface.dmn.classes.max", "5"),
                Map.entry("apiSurface.dmn.members.max", "36"),
                Map.entry("apiSurface.dmn.framework.max", "2"),
                Map.entry("engineshared.mainFiles.max", "66"));
        for (Map.Entry<String, String> entry : design.entrySet()) {
            assertEquals(entry.getValue(),
                    ceilings.getProperty(entry.getKey()),
                    "ceiling " + entry.getKey()
                            + " changed without architect decision log");
        }
    }

    @Test
    void fileDestinationTableCoversCoreFiles() throws IOException {
        List<String> rows = new ArrayList<>();
        for (String line : resource("/step7/file-destination.tsv")
                .split("\n")) {
            if (!line.isBlank() && !line.startsWith("#")) {
                rows.add(line);
            }
        }
        // 156 at the fulltest checkpoint 2027-01-01: 146 + 10
        // record-action/field core files from merged features
        // (RecordFieldRuleEngine/Binder/Executor, RecordAction/
        // RecordField ports + compiler/task). Mappings fixture
        // re-captured same checkpoint (726 -> 887, additions only,
        // no route removed); unchanged ${serviceRegistryTask}
        // count 5 -> 7 from merged callers.
        // 146 at the suite-fix merge checkpoint: 145 at 8c + 1
        // PinnedHttpSender (P0 residual DNS pinning, main). 
        // 145 at the 8c checkpoint (integrator): 138 at 7f, +3 at
        // 8a (engineshared SrReference/SrReferenceKeys moved from
        // notification.api + EngineSrReferenceKeyResolver impl) =
        // 141, +4 core package-info.java at 8c (step8-design.md
        // section 8) = 145. bpmn 29 + cmmn 27 + dmn 19 +
        // engineshared 70.
        // 138 at the 7f checkpoint (DL7-15): 114 at 7e + 24
        // package-private validator rule-family helpers split out
        // of BpmnValidator (+11), CmmnValidator (+7) and
        // DmnValidator (+6) into their own application packages;
        // cross ceiling rebaselined 715 -> 793 exact (file->class
        // pairs on the existing standard->engineshared edges only,
        // no new edge/pair/tier/nonApi). bpmn 28 + cmmn 26 +
        // dmn 18 + engineshared 66.
        // 114 at the 7e checkpoint (DL7-14): 106 at 7d + 8
        // package-private compiler helpers split out of
        // ModelTypeTaskCompiler, same engineshared.application
        // package, graph ceilings unchanged.
        // 106 at the 7d checkpoint: 121 modeling files at 7c,
        // 99 moved, 15 adapters folded into impls, 6 domain
        // vocabulary shells deleted, DeployValidationGuard split
        // per standard, 7 files added (catalog, task-compiler
        // contract, deploy-validation support, DecisionEnsurer,
        // 3 guards). bpmn 17 + cmmn 19 + dmn 12 + engineshared 58 at 7d,
        // engineshared 66 at 7e.
        assertEquals(156, rows.size(), "file-destination rows");
        java.util.Set<String> files = new java.util.TreeSet<>();
        for (String module : List.of("bpmn", "cmmn", "dmn",
                "engineshared")) {
            Path moduleRoot = moduleRoot(module);
            try (Stream<Path> walk = Files.walk(moduleRoot)) {
                walk.filter(p -> p.toString().endsWith(".java"))
                        .forEach(p -> files.add(module + "/"
                                + moduleRoot.relativize(p)));
            }
        }
        assertEquals(156, files.size(),
                "core main files; update the freeze table only at a "
                        + "slice checkpoint");
        assertTrue(moduleRootOrNull("modeling") == null,
                "modeling module must stay gone after 7d");
        java.util.Set<String> rowFiles = new java.util.TreeSet<>();
        for (String row : rows) {
            rowFiles.add(row.split("\t")[0]);
        }
        assertEquals(files, rowFiles,
                "file-destination rows must cover exactly the core "
                        + "main files, no missing or stale row");
    }

    @Test
    void contractFreezeNamesEveryContractAndPort() throws IOException {
        String freeze = resource("/step7/contract-freeze.md");
        for (String name : List.of(
                "EngineDefinitionReader", "EngineDefinitionWriter",
                "EngineDefinitionLocks", "EngineDefinitionJson",
                "EngineAccess", "ExpressionEvaluation", "ModelTaskCompiler",
                "ModelElementCatalog", "HttpTaskExecution",
                "BpmnDeployment", "BpmnExecution", "BpmnValidation",
                "CmmnDeployment", "CmmnExecution", "CmmnCaseView",
                "CmmnValidation", "DmnDeployment", "DmnEvaluation",
                "DmnValidation", "DecisionEnsurer",
                "DefinitionContentCompilerPort", "ReferenceCatalogPort",
                "DecisionServiceCatalogPort", "SrReferenceResolverPort",
                "DecisionEnsurancePort", "AbacPort", "AuditPort",
                "AuthorityPort", "AssignmentValidationPort",
                "DesignSecurityPolicyPort", "SequencePort",
                "HistoryLevelPort", "EventListenerPort")) {
            assertTrue(freeze.contains(name),
                    "contract-freeze.md missing " + name);
        }
    }

    private String mappingsInventory() throws IOException {
        Map<String, Map<String, String>> constantsByClass = new HashMap<>();
        List<Path> files = new ArrayList<>();
        for (Path mainRoot : mainRoots()) {
            Path mainJava = mainRoot.resolve("java");
            try (Stream<Path> walk = Files.walk(mainJava)) {
                walk.filter(p -> p.toString().endsWith(".java"))
                        .forEach(files::add);
            }
        }
        files.sort(null);
        Map<Path, String> sources = new HashMap<>();
        for (Path file : files) {
            String source = Files.readString(file, StandardCharsets.UTF_8);
            sources.put(file, source);
            String className = fqcn(file, source);
            Map<String, String> constants = new HashMap<>();
            Matcher matcher = CONSTANT.matcher(source);
            while (matcher.find()) {
                constants.put(matcher.group(1), matcher.group(2));
            }
            if (!constants.isEmpty()) {
                constantsByClass.put(className, constants);
            }
        }
        List<String> lines = new ArrayList<>();
        for (Path file : files) {
            String source = sources.get(file);
            if (!source.contains("Mapping")) {
                continue;
            }
            String className = fqcn(file, source);
            Map<String, String> imports = imports(source);
            int classAt = -1;
            Matcher classMatcher = CLASS_DECL.matcher(source);
            if (classMatcher.find()) {
                classAt = classMatcher.start();
            }
            String prefix = "";
            Matcher matcher = MAPPING.matcher(source);
            while (matcher.find()) {
                String verb = matcher.group(1);
                String args = matcher.group(2) == null ? ""
                        : matcher.group(2).trim();
                if (args.startsWith("(") && args.endsWith(")")) {
                    args = args.substring(1, args.length() - 1).trim();
                }
                boolean classLevel = classAt >= 0 && matcher.start() < classAt;
                String path = resolvePath(args, className, imports, constantsByClass);
                if (classLevel && "Request".equals(verb)) {
                    prefix = path;
                    continue;
                }
                String method = "Request".equals(verb)
                        ? requestMethod(args) : verb.toUpperCase();
                lines.add(method + " " + prefix + path);
            }
        }
        Collections.sort(lines);
        return "# step7a freeze mappings inventory: METHOD full-path, "
                + "one line per handler mapping, sorted\n"
                + "# total=" + lines.size() + "\n"
                + String.join("\n", lines) + "\n";
    }

    private static String fqcn(Path file, String source) {
        Matcher pkg = Pattern.compile("(?m)^package\\s+([\\w.]+);")
                .matcher(source);
        String name = file.getFileName().toString().replace(".java", "");
        return pkg.find() ? pkg.group(1) + "." + name : name;
    }

    private static Map<String, String> imports(String source) {
        Map<String, String> imports = new HashMap<>();
        Matcher matcher = Pattern.compile(
                "(?m)^import\\s+(?:static\\s+)?([\\w.]+);").matcher(source);
        while (matcher.find()) {
            String fqcn = matcher.group(1);
            imports.put(fqcn.substring(fqcn.lastIndexOf('.') + 1), fqcn);
        }
        return imports;
    }

    private static String resolvePath(String args, String className,
            Map<String, String> imports,
            Map<String, Map<String, String>> constantsByClass) {
        String value = args;
        int comma = topLevelComma(args);
        if (comma >= 0) {
            // Named arguments: pick value=/path= when present.
            Matcher named = Pattern.compile(
                    "(?:value|path)\\s*=\\s*(\"[^\"]*\"|[\\w.]+)")
                    .matcher(args);
            value = named.find() ? named.group(1) : args.substring(0, comma);
        }
        value = value.trim();
        boolean alternates = false;
        if (value.startsWith("{")) {
            value = value.substring(1, value.length() - 1).trim();
            int innerComma = topLevelComma(value);
            if (innerComma >= 0) {
                value = value.substring(0, innerComma).trim();
                alternates = true;
            }
        }
        StringBuilder resolved = new StringBuilder();
        for (String part : splitTopLevelPlus(value)) {
            part = part.trim();
            if (part.startsWith("\"") && part.endsWith("\"")
                    && part.length() >= 2) {
                resolved.append(part, 1, part.length() - 1);
            } else if (part.contains(".")) {
                String owner = part.substring(0, part.lastIndexOf('.'));
                String constant = part.substring(part.lastIndexOf('.') + 1);
                String ownerFqcn = imports.get(owner);
                if (ownerFqcn == null) {
                    // Same-package class needs no import.
                    String pkg = className.substring(0,
                            className.lastIndexOf('.'));
                    ownerFqcn = constantsByClass.containsKey(
                            pkg + "." + owner) ? pkg + "." + owner : owner;
                }
                String found = resolveConstant(ownerFqcn, constant,
                        imports, constantsByClass, 0);
                resolved.append(found != null ? found : "<" + part + ">");
            } else if (!part.isEmpty()) {
                String found = resolveConstant(className, part, imports,
                        constantsByClass, 0);
                resolved.append(found != null ? found : "<" + part + ">");
            }
        }
        return resolved.toString() + (alternates ? " (+alternates)" : "");
    }

    private static List<String> splitTopLevelPlus(String value) {
        List<String> parts = new ArrayList<>();
        boolean inString = false;
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"') {
                inString = !inString;
            } else if (!inString && c == '+') {
                parts.add(value.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(value.substring(start));
        return parts;
    }

    /** Evaluate a String constant RHS: literals and constant refs joined by +. */
    private static String resolveConstant(String ownerFqcn, String name,
            Map<String, String> imports,
            Map<String, Map<String, String>> constantsByClass, int depth) {
        if (depth > 8) {
            return null;
        }
        String rhs = constantsByClass.getOrDefault(ownerFqcn, Map.of())
                .get(name);
        if (rhs == null) {
            return null;
        }
        StringBuilder resolved = new StringBuilder();
        for (String part : splitTopLevelPlus(rhs)) {
            part = part.trim();
            if (part.startsWith("\"") && part.endsWith("\"")
                    && part.length() >= 2) {
                resolved.append(part, 1, part.length() - 1);
            } else if (part.contains(".")) {
                String owner = part.substring(0, part.lastIndexOf('.'));
                String constant = part.substring(part.lastIndexOf('.') + 1);
                String nestedOwner = imports.get(owner);
                if (nestedOwner == null) {
                    String pkg = ownerFqcn.substring(0,
                            ownerFqcn.lastIndexOf('.'));
                    nestedOwner = constantsByClass.containsKey(
                            pkg + "." + owner) ? pkg + "." + owner : owner;
                }
                String found = resolveConstant(nestedOwner, constant,
                        imports, constantsByClass, depth + 1);
                if (found == null) {
                    return null;
                }
                resolved.append(found);
            } else if (!part.isEmpty()) {
                String found = resolveConstant(ownerFqcn, part, imports,
                        constantsByClass, depth + 1);
                if (found == null) {
                    return null;
                }
                resolved.append(found);
            }
        }
        return resolved.toString();
    }

    private static int topLevelComma(String args) {
        int depth = 0;
        boolean inString = false;
        for (int i = 0; i < args.length(); i++) {
            char c = args.charAt(i);
            if (c == '"') {
                inString = !inString;
            } else if (!inString && (c == '(' || c == '{')) {
                depth++;
            } else if (!inString && (c == ')' || c == '}')) {
                depth--;
            } else if (!inString && depth == 0 && c == ',') {
                return i;
            }
        }
        return -1;
    }

    private static String requestMethod(String args) {
        Matcher matcher = Pattern.compile("RequestMethod\\.(\\w+)")
                .matcher(args);
        return matcher.find() ? matcher.group(1) : "REQUEST";
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            count++;
            at += needle.length();
        }
        return count;
    }

    private String resource(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            if (in == null) {
                fail("missing fixture " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Path projectRoot() {
        Path dir = Path.of(System.getProperty("user.dir"))
                .toAbsolutePath();
        for (Path p = dir; p != null; p = p.getParent()) {
            if (Files.isDirectory(p.resolve("modules"))
                    && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            // Old layout only: the app module has the same package
            // path but no kernel module directory under it.
            if (Files.isDirectory(p.resolve(
                    "src/main/java/com/example/spike/kernel"))) {
                return p;
            }
        }
        return fail("cannot locate project root from " + dir);
    }

    /** Every {@code src/main} root: one in the old layout, app + each
     * module (from the root pom) in the step-8b layout. */
    private static List<Path> mainRoots() throws IOException {
        Path root = projectRoot();
        Path modules = root.resolve("modules");
        if (!Files.isDirectory(modules)) {
            return List.of(root.resolve("src/main"));
        }
        List<Path> roots = new ArrayList<>();
        roots.add(root.resolve("app/src/main"));
        Matcher matcher = Pattern.compile(
                "<module>(modules/[\\w-]+/[\\w-]+)</module>").matcher(
                Files.readString(root.resolve("pom.xml"),
                        StandardCharsets.UTF_8));
        while (matcher.find()) {
            roots.add(root.resolve(matcher.group(1)).resolve("src/main"));
        }
        return roots;
    }

    private static Path moduleRootOrNull(String module) throws IOException {
        Path root = projectRoot();
        if (!Files.isDirectory(root.resolve("modules"))) {
            Path candidate = root.resolve(
                    "src/main/java/com/example/spike").resolve(module);
            return Files.isDirectory(candidate) ? candidate : null;
        }
        Matcher matcher = Pattern.compile(
                "<module>(modules/[\\w-]+/" + module + ")</module>")
                .matcher(Files.readString(root.resolve("pom.xml"),
                        StandardCharsets.UTF_8));
        if (!matcher.find()) {
            return null;
        }
        Path candidate = root.resolve(matcher.group(1))
                .resolve("src/main/java/com/example/spike").resolve(module);
        return Files.isDirectory(candidate) ? candidate : null;
    }

    private static Path moduleRoot(String module) throws IOException {
        Path root = moduleRootOrNull(module);
        return root != null ? root
                : fail("cannot locate module " + module);
    }
}
