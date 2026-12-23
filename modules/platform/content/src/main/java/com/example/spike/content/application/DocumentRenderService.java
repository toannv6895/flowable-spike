package com.example.spike.content.application;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.content.api.ContentException;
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
import org.apache.poi.xwpf.usermodel.IBodyElement;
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
        } catch (IOException | IllegalArgumentException e) {
            // IllegalArgumentException: a glyph the font cannot
            // encode — a clear render failure, never a raw 500.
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


    /** One editable template block [own-decision editor model]. */
    public record Block(String type, String text,
                        List<List<String>> rows) {
    }

    public static final String BLOCK_PARAGRAPH = "paragraph";
    public static final String BLOCK_HEADING1 = "heading1";
    public static final String BLOCK_HEADING2 = "heading2";
    public static final String BLOCK_BULLET = "bullet";
    public static final String BLOCK_TABLE = "table";

    /** Extract editable blocks in document order (paragraphs + tables). */
    public List<Block> extractBlocks(byte[] docxBytes) {
        try (XWPFDocument document = new XWPFDocument(
                new ByteArrayInputStream(docxBytes))) {
            List<Block> blocks = new ArrayList<>();
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String style = paragraph.getStyle() == null
                            ? "" : paragraph.getStyle();
                    String text = paragraph.getText() == null
                            ? "" : paragraph.getText();
                    String type = BLOCK_PARAGRAPH;
                    if (style.startsWith("Heading1")
                            || "Title".equals(style)) {
                        type = BLOCK_HEADING1;
                    } else if (style.startsWith("Heading")) {
                        type = BLOCK_HEADING2;
                    } else if (style.contains("List")
                            || style.contains("Bullet")) {
                        type = BLOCK_BULLET;
                        text = text.replaceFirst("^\u2022\\s*", "");
                    }
                    blocks.add(new Block(type, text, null));
                } else if (element instanceof XWPFTable table) {
                    List<List<String>> rows = new ArrayList<>();
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            cells.add(cell.getText() == null
                                    ? "" : cell.getText());
                        }
                        rows.add(cells);
                    }
                    blocks.add(new Block(BLOCK_TABLE, "", rows));
                }
            }
            return blocks;
        } catch (IOException | RuntimeException e) {
            throw renderFailed("Not a readable .docx: " + e.getMessage());
        }
    }

    /** Rebuild a .docx from edited blocks (round-trip of extractBlocks). */
    public byte[] buildDocxBlocks(List<Block> blocks) {
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (Block block : blocks) {
                if (BLOCK_TABLE.equals(block.type())) {
                    List<List<String>> rows = block.rows() == null
                            ? List.of() : block.rows();
                    if (rows.isEmpty()) {
                        continue;
                    }
                    int cols = rows.stream().mapToInt(List::size)
                            .max().orElse(1);
                    XWPFTable table = document.createTable(
                            rows.size(), Math.max(1, cols));
                    for (int r = 0; r < rows.size(); r++) {
                        for (int c = 0; c < rows.get(r).size(); c++) {
                            XWPFTableCell cell = table.getRow(r)
                                    .getCell(c);
                            cell.setText(rows.get(r).get(c));
                        }
                    }
                    continue;
                }
                XWPFParagraph paragraph = document.createParagraph();
                XWPFRun run = paragraph.createRun();
                String text = block.text() == null ? "" : block.text();
                switch (block.type() == null ? "" : block.type()) {
                    case BLOCK_HEADING1 -> {
                        paragraph.setStyle("Heading1");
                        run.setBold(true);
                        run.setFontSize(16);
                    }
                    case BLOCK_HEADING2 -> {
                        paragraph.setStyle("Heading2");
                        run.setBold(true);
                        run.setFontSize(13);
                    }
                    case BLOCK_BULLET -> {
                        paragraph.setStyle("ListBullet");
                        text = "\u2022 " + text;
                    }
                    default -> {
                    }
                }
                run.setText(text);
            }
            document.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw renderFailed("Could not build .docx: " + e.getMessage());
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

    /** Bundled Unicode font (DejaVu Sans, see fonts/LICENSE-DejaVu):
     *  PDF generation must not depend on host font packages — the
     *  production Alpine image ships none, and Helvetica/WinAnsi
     *  cannot encode Vietnamese (e.g. U+0110 D with stroke). */
    private static final String BUNDLED_FONT = "/fonts/DejaVuSans.ttf";

    private PDFont loadFont(PDDocument pdf) throws IOException {
        if (pdfFontPath != null && !pdfFontPath.isBlank()) {
            File configured = new File(pdfFontPath);
            if (configured.isFile()) {
                return PDType0Font.load(pdf, configured);
            }
            throw renderFailed("Configured PDF font not found: "
                    + pdfFontPath);
        }
        try (InputStream bundled = DocumentRenderService.class
                .getResourceAsStream(BUNDLED_FONT)) {
            if (bundled != null) {
                return PDType0Font.load(pdf, bundled);
            }
        }
        // Host fallbacks if the bundled resource is ever stripped.
        for (String candidate : List.of(
                "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
                "/usr/share/fonts/dejavu-sans-fonts/DejaVuSans.ttf",
                "/usr/share/fonts/truetype/liberation"
                        + "/LiberationSans-Regular.ttf")) {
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
