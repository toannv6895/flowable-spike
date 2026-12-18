package com.example.spike.content.application;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.content.domain.ContentException;
import com.example.spike.content.domain.TemplateConstants;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * DOC-09 render engine, replacing the commercial Aspose engine
 * Enterprise uses [own-decision]: Apache POI XWPF (Apache-2.0) renders
 * .docx templates, Apache PDFBox (Apache-2.0) writes real PDFs from the
 * rendered paragraphs/tables. Template syntax is {@code ${path}}
 * (dotted paths into nested variable maps, same as the email templates)
 * plus {@code <<[path]>>} so an Aspose-style placeholder still resolves;
 * paragraph-level {@code {{#if path}}}...{@code {{/if}}} blocks are
 * dropped when the value is falsy. A placeholder whose variable is
 * missing fails the render with the variable named — a generated
 * letter must never silently ship with blanks.
 */
@Service
public class DocumentRenderService {

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\$\\{\\s*([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\s*}"
                    + "|<<\\[\\s*([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\s*]>>");
    private static final Pattern IF_OPEN = Pattern.compile(
            "^\\{\\{#if\\s+([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)}}$");
    private static final String IF_CLOSE = "{{/if}}";

    private static final float PDF_MARGIN = 56f;
    private static final float PDF_FONT_SIZE = 11f;
    private static final float PDF_LEADING = 15f;

    private final String pdfFontPath;

    public DocumentRenderService(
            @Value("${spike.documents.pdf-font:}") String pdfFontPath) {
        this.pdfFontPath = pdfFontPath;
    }

    /** Render a .docx template; returns the rendered .docx bytes. */
    public byte[] renderDocx(byte[] templateBytes,
                             Map<String, Object> variables) {
        Set<String> missing = new LinkedHashSet<>();
        try (XWPFDocument document = new XWPFDocument(
                new ByteArrayInputStream(templateBytes));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            renderParagraphs(document.getParagraphs(), variables, missing);
            for (XWPFTable table : document.getTables()) {
                renderTable(table, variables, missing);
            }
            document.getHeaderList().forEach(header ->
                    renderParagraphs(header.getParagraphs(), variables, missing));
            document.getFooterList().forEach(footer ->
                    renderParagraphs(footer.getParagraphs(), variables, missing));
            requireResolved(missing);
            document.write(out);
            return out.toByteArray();
        } catch (ContentException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw renderFailed("Template is not a readable .docx: "
                    + e.getMessage());
        }
    }

    /** Render a text template (Enterprise Freemarker slot, ${} syntax). */
    public String renderText(String template, Map<String, Object> variables) {
        Set<String> missing = new LinkedHashSet<>();
        List<String> lines = new ArrayList<>();
        boolean skipping = false;
        for (String line : template.split("\n", -1)) {
            String trimmed = line.trim();
            Matcher ifOpen = IF_OPEN.matcher(trimmed);
            if (ifOpen.matches()) {
                skipping = !truthy(resolve(ifOpen.group(1), variables));
                continue;
            }
            if (IF_CLOSE.equals(trimmed)) {
                skipping = false;
                continue;
            }
            if (!skipping) {
                lines.add(replace(line, variables, missing));
            }
        }
        requireResolved(missing);
        return String.join("\n", lines);
    }

    /**
     * Real PDF from rendered .docx bytes: paragraphs and table rows laid
     * out as text. Layout fidelity is lower than Aspose/LibreOffice
     * conversion (no columns/images) — recorded as partial in the
     * status doc; the file is a genuine PDF with the rendered content.
     */
    public byte[] docxToPdf(byte[] docxBytes) {
        List<String> lines = new ArrayList<>();
        try (XWPFDocument document = new XWPFDocument(
                new ByteArrayInputStream(docxBytes))) {
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                lines.add(paragraph.getText());
            }
            for (XWPFTable table : document.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    List<String> cells = new ArrayList<>();
                    for (XWPFTableCell cell : row.getTableCells()) {
                        cells.add(cell.getText());
                    }
                    lines.add(String.join("  |  ", cells));
                }
            }
        } catch (IOException | RuntimeException e) {
            throw renderFailed("Rendered document unreadable for PDF: "
                    + e.getMessage());
        }
        return textToPdf(lines);
    }

    /** Real PDF from plain text lines. */
    public byte[] textToPdf(List<String> lines) {
        try (PDDocument pdf = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDFont font = loadFont(pdf);
            float width = PDRectangle.A4.getWidth() - 2 * PDF_MARGIN;
            PDPage page = new PDPage(PDRectangle.A4);
            pdf.addPage(page);
            PDPageContentStream stream =
                    new PDPageContentStream(pdf, page);
            float y = PDRectangle.A4.getHeight() - PDF_MARGIN;
            for (String line : lines) {
                for (String wrapped : wrap(line, font, width)) {
                    if (y < PDF_MARGIN) {
                        stream.close();
                        page = new PDPage(PDRectangle.A4);
                        pdf.addPage(page);
                        stream = new PDPageContentStream(pdf, page);
                        y = PDRectangle.A4.getHeight() - PDF_MARGIN;
                    }
                    if (!wrapped.isEmpty()) {
                        stream.beginText();
                        stream.setFont(font, PDF_FONT_SIZE);
                        stream.newLineAtOffset(PDF_MARGIN, y);
                        stream.showText(wrapped);
                        stream.endText();
                    }
                    y -= PDF_LEADING;
                }
            }
            stream.close();
            pdf.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw renderFailed("PDF generation failed: " + e.getMessage());
        }
    }

    /** Build a simple .docx from paragraphs (seed template authoring). */
    public byte[] buildDocx(List<String> paragraphs) {
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String text : paragraphs) {
                XWPFParagraph paragraph = document.createParagraph();
                XWPFRun run = paragraph.createRun();
                run.setText(text);
            }
            document.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw renderFailed("Could not build .docx: " + e.getMessage());
        }
    }

    /** Plain text of a .docx (tests + PDF fallback checks). */
    public String docxText(byte[] docxBytes) {
        try (XWPFDocument document = new XWPFDocument(
                new ByteArrayInputStream(docxBytes))) {
            List<String> lines = new ArrayList<>();
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                lines.add(paragraph.getText());
            }
            for (XWPFTable table : document.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    for (XWPFTableCell cell : row.getTableCells()) {
                        lines.add(cell.getText());
                    }
                }
            }
            return String.join("\n", lines);
        } catch (IOException | RuntimeException e) {
            throw renderFailed("Not a readable .docx: " + e.getMessage());
        }
    }

    // --- internals ---------------------------------------------------------

    private void renderTable(XWPFTable table, Map<String, Object> variables,
                             Set<String> missing) {
        for (XWPFTableRow row : table.getRows()) {
            for (XWPFTableCell cell : row.getTableCells()) {
                renderParagraphs(cell.getParagraphs(), variables, missing);
            }
        }
    }

    private void renderParagraphs(List<XWPFParagraph> paragraphs,
                                  Map<String, Object> variables,
                                  Set<String> missing) {
        boolean skipping = false;
        for (XWPFParagraph paragraph : paragraphs) {
            String text = paragraph.getText();
            String trimmed = text == null ? "" : text.trim();
            Matcher ifOpen = IF_OPEN.matcher(trimmed);
            if (ifOpen.matches()) {
                skipping = !truthy(resolve(ifOpen.group(1), variables));
                clearParagraph(paragraph);
                continue;
            }
            if (IF_CLOSE.equals(trimmed)) {
                skipping = false;
                clearParagraph(paragraph);
                continue;
            }
            if (skipping) {
                clearParagraph(paragraph);
                continue;
            }
            if (text == null || !PLACEHOLDER.matcher(text).find()) {
                continue;
            }
            String rendered = replace(text, variables, missing);
            List<XWPFRun> runs = paragraph.getRuns();
            if (runs.isEmpty()) {
                paragraph.createRun().setText(rendered);
                continue;
            }
            // Placeholder may span runs (Word splits freely): the whole
            // rendered text lands in the first run, keeping its style.
            runs.get(0).setText(rendered, 0);
            for (int i = 1; i < runs.size(); i++) {
                runs.get(i).setText("", 0);
            }
        }
    }

    private void clearParagraph(XWPFParagraph paragraph) {
        for (XWPFRun run : paragraph.getRuns()) {
            run.setText("", 0);
        }
    }

    private String replace(String text, Map<String, Object> variables,
                           Set<String> missing) {
        Matcher matcher = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String path = matcher.group(1) != null
                    ? matcher.group(1) : matcher.group(2);
            Object value = resolve(path, variables);
            if (value == null) {
                missing.add(path);
                matcher.appendReplacement(out, "");
            } else {
                matcher.appendReplacement(out,
                        Matcher.quoteReplacement(String.valueOf(value)));
            }
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private Object resolve(String path, Map<String, Object> variables) {
        if (variables == null) {
            return null;
        }
        Object current = variables;
        for (String part : path.split("\\.")) {
            if (current instanceof Map<?, ?> map) {
                current = map.get(part);
            } else {
                return null;
            }
            if (current == null) {
                return null;
            }
        }
        return current;
    }

    private boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        String text = String.valueOf(value).trim();
        return !text.isEmpty() && !"false".equalsIgnoreCase(text);
    }

    private void requireResolved(Set<String> missing) {
        if (!missing.isEmpty()) {
            throw renderFailed("Missing template variable(s): "
                    + String.join(", ", missing));
        }
    }

    private PDFont loadFont(PDDocument pdf) throws IOException {
        List<String> candidates = new ArrayList<>();
        if (pdfFontPath != null && !pdfFontPath.isBlank()) {
            candidates.add(pdfFontPath);
        }
        // Unicode TTF so Vietnamese text survives; standard Helvetica is
        // the last resort (WinAnsi only).
        candidates.add("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf");
        candidates.add("/usr/share/fonts/truetype/liberation"
                + "/LiberationSans-Regular.ttf");
        for (String candidate : candidates) {
            File file = new File(candidate);
            if (file.isFile()) {
                return PDType0Font.load(pdf, file);
            }
        }
        return new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    }

    private List<String> wrap(String line, PDFont font, float width)
            throws IOException {
        if (line == null || line.isEmpty()) {
            return List.of("");
        }
        List<String> wrapped = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : line.split(" ")) {
            String candidate = current.isEmpty()
                    ? word : current + " " + word;
            float candidateWidth = font.getStringWidth(candidate)
                    / 1000f * PDF_FONT_SIZE;
            if (candidateWidth > width && !current.isEmpty()) {
                wrapped.add(current.toString());
                current = new StringBuilder(word);
            } else {
                current = new StringBuilder(candidate);
            }
        }
        wrapped.add(current.toString());
        return wrapped;
    }

    private ContentException renderFailed(String message) {
        return ContentException.invalid(
                TemplateConstants.PROBLEM_RENDER_FAILED, message);
    }

    /** UTF-8 bytes helper for text output. */
    public byte[] textBytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
