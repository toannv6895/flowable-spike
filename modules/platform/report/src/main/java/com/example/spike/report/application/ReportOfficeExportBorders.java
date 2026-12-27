package com.example.spike.report.application;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Office-export border repair for merged table cells.
 *
 * <p>The JasperReports XLSX/DOCX exporters lay the print elements
 * onto a cell grid. Two merged-cell artefacts survive that layout
 * and read as broken borders in Excel/Word even when the print
 * geometry is correct:
 *
 * <ul>
 *   <li>XLSX: Excel draws a merged region's border from every
 *   cell in the range, not only the top-left cell. A range whose
 *   interior cells carry a borderless style loses its right and
 *   bottom edges. Every cell in a merged range is given the
 *   strongest border already present in that range.</li>
 *   <li>DOCX: a vertically merged cell (uncovered leaf header
 *   spanning the column-group row and the leaf row) is split
 *   into a {@code vMerge} restart/continue pair and the exporter
 *   copies all four borders to both halves, drawing a horizontal
 *   line through the middle of the merged cell. The interior
 *   edges (restart bottom, continue top) are cleared; a merged
 *   cell with no {@code tcBorders} at all gains single borders
 *   on its outer edges.</li>
 * </ul>
 *
 * <p>Only merged cells are touched: borderless title/free-text
 * areas keep their authored appearance, and a genuinely missing
 * (non-merged) table cell is never masked by inventing borders.
 */
final class ReportOfficeExportBorders {

    private ReportOfficeExportBorders() {
    }

    static byte[] fixXlsxMergedBorders(byte[] xlsx) {
        try {
            Map<String, byte[]> entries = unzip(xlsx);
            byte[] stylesBytes = entries.get("xl/styles.xml");
            if (stylesBytes == null) {
                return xlsx;
            }
            Document styles = parse(stylesBytes);
            Element borders = first(styles, "borders");
            Element cellXfs = first(styles, "cellXfs");
            if (borders == null || cellXfs == null) {
                return xlsx;
            }
            List<Element> borderList = children(borders, "border");
            List<Element> xfList = children(cellXfs, "xf");
            Map<String, Integer> xfCache = new HashMap<>();
            boolean changed = false;
            for (Map.Entry<String, byte[]> entry
                    : entries.entrySet()) {
                String name = entry.getKey();
                if (!name.startsWith("xl/worksheets/")
                        || !name.endsWith(".xml")) {
                    continue;
                }
                Document sheet = parse(entry.getValue());
                List<Element> merges = all(sheet, "mergeCell");
                if (merges.isEmpty()) {
                    continue;
                }
                Map<String, Element> cells = new HashMap<>();
                for (Element cell : all(sheet, "c")) {
                    cells.put(cell.getAttribute("r"), cell);
                }
                boolean sheetChanged = false;
                for (Element merge : merges) {
                    int[] range = parseRange(
                            merge.getAttribute("ref"));
                    if (range == null) {
                        continue;
                    }
                    int targetBorder = strongestBorder(range, cells,
                            xfList, borderList);
                    if (targetBorder < 0
                            || styledSides(borderList
                                    .get(targetBorder)) == 0) {
                        continue;
                    }
                    for (int row = range[1]; row <= range[3];
                            row++) {
                        for (int col = range[0]; col <= range[2];
                                col++) {
                            String ref = columnName(col) + row;
                            Element cell = cells.get(ref);
                            if (cell == null) {
                                cell = createCell(sheet, ref, row,
                                        col);
                                cells.put(ref, cell);
                                sheetChanged = true;
                            }
                            int styleIndex = intAttr(cell, "s", 0);
                            int borderId = styleIndex < xfList.size()
                                    ? intAttr(xfList.get(styleIndex),
                                            "borderId", 0)
                                    : 0;
                            if (borderId == targetBorder) {
                                continue;
                            }
                            String cacheKey = styleIndex + ":"
                                    + targetBorder;
                            Integer cloned = xfCache.get(cacheKey);
                            if (cloned == null) {
                                Element base = styleIndex
                                        < xfList.size()
                                        ? xfList.get(styleIndex)
                                        : xfList.get(0);
                                Element copy = (Element) styles
                                        .importNode(base, true);
                                copy.setAttribute("borderId",
                                        String.valueOf(targetBorder));
                                copy.setAttribute("applyBorder", "1");
                                cellXfs.appendChild(copy);
                                xfList.add(copy);
                                cloned = xfList.size() - 1;
                                xfCache.put(cacheKey, cloned);
                            }
                            cell.setAttribute("s",
                                    String.valueOf(cloned));
                            sheetChanged = true;
                        }
                    }
                }
                if (sheetChanged) {
                    entries.put(name, serialize(sheet));
                    changed = true;
                }
            }
            if (!changed) {
                return xlsx;
            }
            cellXfs.setAttribute("count",
                    String.valueOf(xfList.size()));
            entries.put("xl/styles.xml", serialize(styles));
            return zip(entries);
        } catch (Exception e) {
            // Border repair must never turn a valid export into a
            // failure: the unrepaired bytes are still a correct
            // spreadsheet, only a merged edge may render faint.
            return xlsx;
        }
    }

    static byte[] fixDocxMergedBorders(byte[] docx) {
        try {
            Map<String, byte[]> entries = unzip(docx);
            byte[] documentBytes = entries.get("word/document.xml");
            if (documentBytes == null) {
                return docx;
            }
            Document document = parse(documentBytes);
            String ns = document.getDocumentElement()
                    .getNamespaceURI();
            boolean changed = false;
            for (Element cell : all(document, "tc")) {
                Element tcPr = child(cell, "tcPr");
                if (tcPr == null) {
                    continue;
                }
                Element vMerge = child(tcPr, "vMerge");
                Element gridSpan = child(tcPr, "gridSpan");
                int span = gridSpan == null ? 1
                        : intAttr(gridSpan, "w:val", 1);
                if (vMerge == null && span <= 1) {
                    continue;
                }
                Element tcBorders = child(tcPr, "tcBorders");
                if (tcBorders == null) {
                    tcBorders = document.createElementNS(ns,
                            "w:tcBorders");
                    for (String side : List.of("top", "left",
                            "bottom", "right")) {
                        tcBorders.appendChild(borderSide(document,
                                ns, side, "single"));
                    }
                    tcPr.appendChild(tcBorders);
                    changed = true;
                }
                if (vMerge != null) {
                    String val = vMerge.getAttribute("w:val");
                    // Interior edge of the vertical merge: the
                    // restart half must not draw its bottom and
                    // the continue half must not draw its top, or
                    // Word shows a line through the merged cell.
                    String interior = "restart".equals(val)
                            ? "bottom" : "top";
                    Element side = child(tcBorders, interior);
                    if (side == null) {
                        side = borderSide(document, ns, interior,
                                "nil");
                        tcBorders.appendChild(side);
                        changed = true;
                    } else if (!"nil".equals(
                            side.getAttribute("w:val"))) {
                        side.setAttribute("w:val", "nil");
                        side.removeAttribute("w:sz");
                        side.removeAttribute("w:color");
                        changed = true;
                    }
                }
            }
            if (!changed) {
                return docx;
            }
            entries.put("word/document.xml", serialize(document));
            return zip(entries);
        } catch (Exception e) {
            return docx;
        }
    }

    // ---------------------------------------------------------------
    // XLSX helpers
    // ---------------------------------------------------------------

    private static int strongestBorder(int[] range,
            Map<String, Element> cells, List<Element> xfList,
            List<Element> borderList) {
        int best = -1;
        int bestSides = -1;
        for (int row = range[1]; row <= range[3]; row++) {
            for (int col = range[0]; col <= range[2]; col++) {
                Element cell = cells.get(columnName(col) + row);
                if (cell == null) {
                    continue;
                }
                int styleIndex = intAttr(cell, "s", 0);
                if (styleIndex >= xfList.size()) {
                    continue;
                }
                int borderId = intAttr(xfList.get(styleIndex),
                        "borderId", 0);
                if (borderId >= borderList.size()) {
                    continue;
                }
                int sides = styledSides(borderList.get(borderId));
                if (sides > bestSides) {
                    bestSides = sides;
                    best = borderId;
                }
            }
        }
        return best;
    }

    private static int styledSides(Element border) {
        int sides = 0;
        for (String side : List.of("left", "right", "top",
                "bottom")) {
            Element el = child(border, side);
            if (el != null && !el.getAttribute("style").isBlank()) {
                sides++;
            }
        }
        return sides;
    }

    private static Element createCell(Document sheet, String ref,
            int rowNumber, int column) {
        String ns = sheet.getDocumentElement().getNamespaceURI();
        Element sheetData = first(sheet, "sheetData");
        Element row = null;
        Element nextRow = null;
        for (Element candidate : children(sheetData, "row")) {
            int r = intAttr(candidate, "r", -1);
            if (r == rowNumber) {
                row = candidate;
                break;
            }
            if (r > rowNumber && nextRow == null) {
                nextRow = candidate;
            }
        }
        if (row == null) {
            row = sheet.createElementNS(ns, "row");
            row.setAttribute("r", String.valueOf(rowNumber));
            if (nextRow == null) {
                sheetData.appendChild(row);
            } else {
                sheetData.insertBefore(row, nextRow);
            }
        }
        Element cell = sheet.createElementNS(ns, "c");
        cell.setAttribute("r", ref);
        Element nextCell = null;
        for (Element candidate : children(row, "c")) {
            int[] parsed = parseRef(candidate.getAttribute("r"));
            if (parsed != null && parsed[0] > column) {
                nextCell = candidate;
                break;
            }
        }
        if (nextCell == null) {
            row.appendChild(cell);
        } else {
            row.insertBefore(cell, nextCell);
        }
        return cell;
    }

    private static int[] parseRange(String ref) {
        if (ref == null) {
            return null;
        }
        String[] parts = ref.split(":");
        if (parts.length == 1) {
            int[] single = parseRef(parts[0]);
            return single == null ? null
                    : new int[] {single[0], single[1], single[0],
                            single[1]};
        }
        int[] from = parseRef(parts[0]);
        int[] to = parseRef(parts[1]);
        if (from == null || to == null) {
            return null;
        }
        return new int[] {Math.min(from[0], to[0]),
                Math.min(from[1], to[1]),
                Math.max(from[0], to[0]),
                Math.max(from[1], to[1])};
    }

    private static int[] parseRef(String ref) {
        if (ref == null) {
            return null;
        }
        int i = 0;
        int column = 0;
        while (i < ref.length()
                && Character.isLetter(ref.charAt(i))) {
            column = column * 26
                    + (Character.toUpperCase(ref.charAt(i)) - 'A' + 1);
            i++;
        }
        if (column == 0 || i >= ref.length()) {
            return null;
        }
        try {
            return new int[] {column,
                    Integer.parseInt(ref.substring(i))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String columnName(int column) {
        StringBuilder name = new StringBuilder();
        int value = column;
        while (value > 0) {
            int remainder = (value - 1) % 26;
            name.insert(0, (char) ('A' + remainder));
            value = (value - 1) / 26;
        }
        return name.toString();
    }

    // ---------------------------------------------------------------
    // DOCX / XML / zip helpers
    // ---------------------------------------------------------------

    private static Element borderSide(Document document, String ns,
            String side, String val) {
        Element el = document.createElementNS(ns, "w:" + side);
        el.setAttribute("w:val", val);
        if ("single".equals(val)) {
            el.setAttribute("w:sz", "4");
            el.setAttribute("w:space", "0");
            el.setAttribute("w:color", "94A3B8");
        }
        return el;
    }

    private static Map<String, byte[]> unzip(byte[] zip)
            throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                entries.put(entry.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    private static byte[] zip(Map<String, byte[]> entries)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry
                    : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory =
                DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,
                true);
        factory.setFeature(
                "http://apache.org/xml/features/disallow-doctype-decl",
                true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml));
    }

    private static byte[] serialize(Document document)
            throws Exception {
        TransformerFactory factory =
                TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,
                true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        var transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.setOutputProperty(OutputKeys.STANDALONE, "yes");
        transformer.transform(new DOMSource(document),
                new StreamResult(out));
        return out.toByteArray();
    }

    private static Element first(Document document, String local) {
        List<Element> found = all(document, local);
        return found.isEmpty() ? null : found.get(0);
    }

    private static List<Element> all(Document document,
            String local) {
        NodeList nodes = document.getElementsByTagNameNS("*", local);
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            out.add((Element) nodes.item(i));
        }
        return out;
    }

    private static List<Element> children(Element parent,
            String local) {
        List<Element> out = new ArrayList<>();
        if (parent == null) {
            return out;
        }
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element element
                    && local.equals(element.getLocalName())) {
                out.add(element);
            }
        }
        return out;
    }

    private static Element child(Element parent, String local) {
        List<Element> found = children(parent, local);
        return found.isEmpty() ? null : found.get(0);
    }

    private static int intAttr(Element element, String name,
            int fallback) {
        try {
            String value = element.getAttribute(name);
            return value == null || value.isBlank() ? fallback
                    : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
