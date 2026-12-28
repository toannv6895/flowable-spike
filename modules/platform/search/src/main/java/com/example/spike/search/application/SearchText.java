package com.example.spike.search.application;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.domain.SearchIndexItem;

/**
 * Base search text of an indexed item: identity fields plus the
 * extracted variable names/values, lowercased and capped. Shared by
 * indexing (which appends task document names) and extractor scrub
 * (which must rebuild the text without a removed variable in the
 * same transaction — token surgery on the old text cannot tell a
 * variable value apart from a name field containing the same word).
 *
 * <p>Custom fields (PLAN-20261227 D6) contribute their name plus
 * analyzer-processed value: {@code keyword} keeps the value
 * verbatim lowercased (exact-match surface), {@code whitespace}
 * splits on whitespace lowercased, {@code standard} tokenizes and
 * folds diacritics (NFD strip, đ→d) so Vietnamese text matches
 * with or without dấu. Legacy variable text is unchanged.
 */
final class SearchText {

    private SearchText() {
    }

    static String of(SearchIndexItem item) {
        List<String> parts = new ArrayList<>();
        for (Object part : new Object[] {item.id(), item.type(),
                item.definitionKey(), item.definitionName(), item.name(),
                item.businessKey(), item.businessStatus(), item.state(),
                item.status(), item.assignee(), item.owner(),
                item.startedBy()}) {
            if (part != null) {
                parts.add(String.valueOf(part));
            }
        }
        parts.addAll(item.candidateUsers());
        parts.addAll(item.candidateGroups());
        parts.addAll(item.participants());
        item.variables().forEach((key, value) -> {
            parts.add(key);
            if (value != null) {
                parts.add(String.valueOf(value));
            }
        });
        item.customFields().forEach((field, value) -> {
            parts.add(field);
            if (value.value() != null) {
                parts.addAll(analyze(value.analyzer(),
                        String.valueOf(value.value())));
            }
        });
        String text = String.join(" ", parts).toLowerCase();
        return text.length() > SearchConstants.MAX_SEARCH_TEXT_LENGTH
                ? text.substring(0,
                        SearchConstants.MAX_SEARCH_TEXT_LENGTH)
                : text;
    }

    /** Analyzer tokens for one custom-field value (D6). */
    static List<String> analyze(String analyzer, String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return switch (analyzer == null ? "" : analyzer) {
            case ExtractorDefinition.ANALYZER_KEYWORD ->
                    List.of(value.trim().toLowerCase(Locale.ROOT));
            case ExtractorDefinition.ANALYZER_WHITESPACE ->
                    List.of(value.toLowerCase(Locale.ROOT)
                            .trim().split("\\s+"));
            default -> standardTokens(value);
        };
    }

    /**
     * Standard analyzer: lowercase, fold diacritics, split on
     * non-letter/digit. Query-side code (B8) must fold the query
     * the same way, so this stays the single implementation.
     */
    static List<String> standardTokens(String value) {
        String folded = foldDiacritics(value)
                .toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>();
        for (String token : folded.split("[^\\p{L}\\p{N}]+")) {
            if (!token.isBlank()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    /** NFD strip combining marks; đ/Đ do not decompose, map by hand. */
    static String foldDiacritics(String value) {
        String replaced = value.replace('đ', 'd').replace('Đ', 'D');
        return Normalizer.normalize(replaced, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
    }
}
