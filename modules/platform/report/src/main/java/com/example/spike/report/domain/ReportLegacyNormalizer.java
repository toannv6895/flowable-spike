package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Legacy duplicate normalisation at the load/save boundary
 * (Robert-1d, ledger mục 10: B1/B4-residual/B7/B8/B9).
 *
 * <p>Each duplicate pair collapses to one canonical spelling,
 * preserving the value every current consumer would have used,
 * so normalising never changes what prints and never drops
 * authored data:
 *
 * <ul>
 *   <li>CONTAINER {@code children} vs {@code elements}:
 *       {@code children} is canonical. Both bags present merge
 *       (children first, elements appended unless the same key
 *       or an equal child is already there); an empty
 *       {@code children} with authored {@code elements} takes
 *       the elements (the Jasper lowering's reading). The merged
 *       count is the validator's problem, not silently
 *       truncated here.</li>
 *   <li>TABLE {@code repeatHeader} vs {@code headerMode}:
 *       {@code headerMode} is canonical and wins when valid;
 *       legacy {@code repeatHeader=false} converts to
 *       {@code FIRST}, {@code true}/absent to {@code REPEAT}
 *       (the compiler's mapping), then {@code repeatHeader} is
 *       stripped. An invalid {@code headerMode} is left with
 *       its {@code repeatHeader} untouched for the validator to
 *       refuse as authored.</li>
 *   <li>Element {@code align} vs style {@code align}: the
 *       named style is canonical (the panel writes it). A legacy
 *       per-element {@code align} that differs from its style
 *       materialises a cloned style carrying that align and
 *       repoints {@code styleKey}, because the compiler lets
 *       element align win; an inline legacy {@code style} bag's
 *       align folds into the same path. The shared style other
 *       elements point at is never mutated.</li>
 *   <li>CHECKBOX legacy {@code text} vs {@code checkbox.label}:
 *       the label is canonical and wins when non-blank;
 *       otherwise the legacy text becomes the label. The
 *       {@code text} duplicate is stripped once a label
 *       stands.</li>
 *   <li>IMAGE legacy {@code fit} vs {@code sizing}:
 *       {@code sizing} is canonical and wins; {@code fit}
 *       converts CONTAIN/FILL/CLIP to
 *       FIT_PROPORTIONAL/STRETCH/CLIP (the compiler's mapping)
 *       when sizing is absent, then {@code fit} is stripped.</li>
 * </ul>
 *
 * <p>Malformed shapes (non-map bags, non-list children,
 * non-string align/fit/text) are left exactly as authored: the
 * validator/shape checker refuses them with a diagnostic
 * instead of normalisation silently discarding data.
 * Idempotent: normalising a normalised definition returns an
 * equal definition.
 *
 * <p>Wired at the boundaries that already migrate: {@link
 * ReportFlowLayout#migrate} (save/publish/render/export/import)
 * and the designer load path
 * ({@code ReportDefinitionService.versions}).
 */
public final class ReportLegacyNormalizer {

    private static final Set<String> HEADER_MODES =
            Set.of("REPEAT", "FIRST", "NONE");
    private static final Set<String> SIZINGS =
            Set.of("FIT", "FIT_PROPORTIONAL", "STRETCH", "CLIP");
    private static final Map<String, String> FIT_TO_SIZING = Map.of(
            "CONTAIN", "FIT_PROPORTIONAL",
            "FILL", "STRETCH",
            "CLIP", "CLIP");

    private ReportLegacyNormalizer() {
    }

    /** Deep-copied normalised definition; input never mutated. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> normalize(
            Map<String, Object> definition) {
        if (definition == null) {
            return null;
        }
        Map<String, Object> out =
                (Map<String, Object>) deepCopy(definition);
        normalizeInPlace(out);
        return out;
    }

    /** In-place variant for a definition the caller already
     * deep-copied into mutable maps/lists (migration). */
    public static void normalizeInPlace(
            Map<String, Object> definition) {
        if (definition == null) {
            return;
        }
        for (Map<String, Object> band
                : list(definition.get("bands"))) {
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                normalizeElement(definition, element);
            }
        }
    }

    private static void normalizeElement(
            Map<String, Object> definition,
            Map<String, Object> element) {
        normalizeAlign(definition, element);
        String type = str(element.get("type"));
        if ("TABLE".equals(type)) {
            normalizeTableHeader(element);
        } else if ("CONTAINER".equals(type)) {
            normalizeContainer(definition, element);
        } else if ("CHECKBOX".equals(type)) {
            normalizeCheckbox(element);
        } else if ("IMAGE".equals(type)) {
            normalizeImage(element);
        }
    }

    private static void normalizeContainer(
            Map<String, Object> definition,
            Map<String, Object> element) {
        Map<String, Object> container = map(element.get("container"));
        if (container == null) {
            return;
        }
        Object rawChildren = container.get("children");
        Object rawElements = container.get("elements");
        if (rawElements == null) {
            for (Map<String, Object> child : list(rawChildren)) {
                normalizeElement(definition, child);
            }
            return;
        }
        if (!(rawElements instanceof List<?>)
                || (rawChildren != null
                        && !(rawChildren instanceof List<?>))) {
            return;
        }
        List<Object> merged = new ArrayList<>();
        if (rawChildren instanceof List<?> children) {
            merged.addAll(children);
        }
        for (Object candidate : (List<?>) rawElements) {
            if (!alreadyPresent(merged, candidate)) {
                merged.add(candidate);
            }
        }
        container.put("children", merged);
        container.remove("elements");
        for (Map<String, Object> child : list(merged)) {
            normalizeElement(definition, child);
        }
    }

    private static boolean alreadyPresent(
            List<Object> merged, Object candidate) {
        String candidateKey = candidate instanceof Map<?, ?> map
                ? str(map.get("key")) : null;
        for (Object existing : merged) {
            if (existing.equals(candidate)) {
                return true;
            }
            if (candidateKey != null
                    && existing instanceof Map<?, ?> map
                    && candidateKey.equals(str(map.get("key")))) {
                return true;
            }
        }
        return false;
    }

    private static void normalizeTableHeader(
            Map<String, Object> element) {
        Map<String, Object> table = map(element.get("table"));
        if (table == null) {
            return;
        }
        String mode = str(table.get("headerMode"));
        if (mode != null && !HEADER_MODES.contains(mode)) {
            return;
        }
        if (mode == null) {
            mode = Boolean.FALSE.equals(table.get("repeatHeader"))
                    ? "FIRST" : "REPEAT";
            table.put("headerMode", mode);
        }
        table.remove("repeatHeader");
    }

    private static void normalizeCheckbox(
            Map<String, Object> element) {
        Object rawText = element.get("text");
        if (!(rawText instanceof String text)) {
            return;
        }
        Map<String, Object> checkbox = map(element.get("checkbox"));
        if (element.containsKey("checkbox") && checkbox == null) {
            return;
        }
        if (checkbox == null) {
            checkbox = new LinkedHashMap<>();
            element.put("checkbox", checkbox);
        }
        String label = str(checkbox.get("label"));
        if ((label == null || label.isBlank()) && !text.isBlank()) {
            checkbox.put("label", text);
            label = text;
        }
        if (label != null && !label.isBlank()) {
            element.remove("text");
        }
    }

    private static void normalizeImage(
            Map<String, Object> element) {
        Map<String, Object> image = map(element.get("image"));
        if (image == null || !image.containsKey("fit")) {
            return;
        }
        String sizing = str(image.get("sizing"));
        if (sizing != null) {
            if (SIZINGS.contains(sizing)) {
                image.remove("fit");
            }
            return;
        }
        String converted = FIT_TO_SIZING.get(str(image.get("fit")));
        if (converted != null) {
            image.put("sizing", converted);
            image.remove("fit");
        }
    }

    private static void normalizeAlign(
            Map<String, Object> definition,
            Map<String, Object> element) {
        Map<String, Object> inline = map(element.get("style"));
        if (inline != null && inline.containsKey("align")) {
            if (!element.containsKey("align")) {
                element.put("align", inline.get("align"));
            }
            inline.remove("align");
            if (inline.isEmpty()) {
                element.remove("style");
            }
        }
        String align = str(element.get("align"));
        if (align == null) {
            return;
        }
        String styleKey = str(element.get("styleKey"));
        Map<String, Object> style = findStyle(definition, styleKey);
        if (style != null && align.equals(str(style.get("align")))) {
            element.remove("align");
            return;
        }
        Map<String, Object> clone = style == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(style);
        clone.put("key", uniqueStyleKey(definition, styleKey,
                str(element.get("key"))));
        clone.put("align", align);
        styles(definition).add(clone);
        element.put("styleKey", clone.get("key"));
        element.remove("align");
    }

    private static Map<String, Object> findStyle(
            Map<String, Object> definition, String styleKey) {
        if (styleKey == null) {
            return null;
        }
        for (Map<String, Object> style
                : list(definition.get("styles"))) {
            if (styleKey.equals(str(style.get("key")))) {
                return style;
            }
        }
        return null;
    }

    private static List<Object> styles(
            Map<String, Object> definition) {
        Object raw = definition.get("styles");
        List<Object> out = raw instanceof List<?> items
                ? new ArrayList<>(items) : new ArrayList<>();
        definition.put("styles", out);
        return out;
    }

    private static String uniqueStyleKey(
            Map<String, Object> definition, String styleKey,
            String elementKey) {
        // Style keys obey the validator KEY pattern
        // (letter, then letters/digits/underscore, max 64).
        String base = ((styleKey == null ? "align" : styleKey)
                + "_" + (elementKey == null ? "element" : elementKey))
                .replaceAll("[^A-Za-z0-9_]", "_");
        if (!Character.isLetter(base.charAt(0))) {
            base = "align_" + base;
        }
        if (base.length() > 60) {
            base = base.substring(0, 60);
        }
        Set<String> taken = new java.util.HashSet<>();
        for (Map<String, Object> style
                : list(definition.get("styles"))) {
            String key = str(style.get("key"));
            if (key != null) {
                taken.add(key);
            }
        }
        String candidate = base;
        int suffix = 2;
        while (taken.contains(candidate)) {
            candidate = base + "_" + suffix++;
        }
        return candidate;
    }

    private static Object deepCopy(Object value) {
        if (value instanceof Map<?, ?> source) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                out.put(String.valueOf(entry.getKey()),
                        deepCopy(entry.getValue()));
            }
            return out;
        }
        if (value instanceof List<?> source) {
            List<Object> out = new ArrayList<>();
            for (Object item : source) {
                out.add(deepCopy(item));
            }
            return out;
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map<?, ?>) {
                out.add((Map<String, Object>) item);
            }
        }
        return out;
    }

    private static String str(Object value) {
        return value instanceof String text ? text : null;
    }
}
