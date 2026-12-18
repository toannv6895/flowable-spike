package com.example.spike.content.domain;

import java.util.Set;

/**
 * DOC-09 template vocabulary. Observed Enterprise template model content
 * is {@code {templateType:document, variationContentType:word,
 * templateVariations:[{templateFileResourceId, templateResourceType:word}]}}
 * with variations selected by country/language parameters and a default
 * variation [docs]. The render syntax here is own-decision: Enterprise
 * uses Aspose LINQ ({@code <<[expr]>>}); this reimplementation renders
 * {@code ${path}} placeholders (same syntax as the notification/email
 * templates) with Apache POI + PDFBox, both Apache-2.0.
 */
public final class TemplateConstants {

    public static final String TYPE_DOCUMENT = "document";
    public static final String TYPE_TEXT = "text";
    public static final Set<String> TEMPLATE_TYPES =
            Set.of(TYPE_DOCUMENT, TYPE_TEXT);

    public static final String RESOURCE_WORD = "word";
    public static final String RESOURCE_TEXT = "text";

    public static final String FORMAT_WORD = "word";
    public static final String FORMAT_PDF = "pdf";
    public static final String FORMAT_TEXT = "text";
    public static final Set<String> OUTPUT_FORMATS =
            Set.of(FORMAT_WORD, FORMAT_PDF, FORMAT_TEXT);

    public static final String MIME_DOCX =
            "application/vnd.openxmlformats-officedocument"
                    + ".wordprocessingml.document";
    public static final String MIME_TEXT = "text/plain";

    public static final String EXT_DOCX = "docx";
    public static final String EXT_PDF = "pdf";
    public static final String EXT_TEXT = "txt";

    /** Content item origin for files a Generate Document task produced. */
    public static final String ORIGIN_GENERATED = "generated";

    /** Seeded clean-room sample, equivalent role to the demo template. */
    public static final String SEED_KEY = "acceptanceLetter";
    public static final String SEED_NAME = "Acceptance letter";
    public static final String SEED_FILE_NAME = "acceptance-letter.docx";

    public static final String PROBLEM_TEMPLATE_NOT_FOUND = "templateNotFound";
    public static final String PROBLEM_TEMPLATE_IN_USE = "templateInUse";
    public static final String PROBLEM_TEMPLATE_INVALID = "templateInvalid";
    public static final String PROBLEM_RENDER_FAILED = "templateRenderFailed";

    /** Template upload cap (own-decision, same order as document upload). */
    public static final long MAX_TEMPLATE_BYTES = 10_485_760L;

    private TemplateConstants() {
    }
}
