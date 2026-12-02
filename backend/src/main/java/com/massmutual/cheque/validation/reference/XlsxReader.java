package com.massmutual.cheque.validation.reference;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** Minimal read-only .xlsx reader (JDK only): one worksheet by name -> rows keyed by the header row. The file is opened read-only and never modified. */
public final class XlsxReader {
    private XlsxReader() {}

    public static List<Map<String, String>> readSheet(Path xlsx, String sheetName) throws IOException {
        try (ZipFile zip = new ZipFile(xlsx.toFile())) {
            String target = sheetTarget(zip, sheetName);
            List<String> shared = sharedStrings(zip);
            List<List<String>> rows = new ArrayList<>();
            ZipEntry e = zip.getEntry("xl/" + target.replaceFirst("^/?(xl/)?", ""));
            if (e == null) throw new IOException("Worksheet part not found: " + target);
            try (InputStream in = zip.getInputStream(e)) {
                XMLStreamReader r = factory().createXMLStreamReader(in);
                List<String> row = null;
                String type = null;
                int col = -1;
                while (r.hasNext()) {
                    int ev = r.next();
                    if (ev == XMLStreamConstants.START_ELEMENT) {
                        switch (r.getLocalName()) {
                            case "row" -> row = new ArrayList<>();
                            case "c" -> { type = r.getAttributeValue(null, "t"); col = colIndex(r.getAttributeValue(null, "r")); }
                            case "v" -> put(row, col, value(type, r.getElementText(), shared));
                            case "is" -> put(row, col, inlineText(r));
                            default -> { }
                        }
                    } else if (ev == XMLStreamConstants.END_ELEMENT && "row".equals(r.getLocalName()) && row != null) {
                        rows.add(row);
                        row = null;
                    }
                }
            }
            List<Map<String, String>> out = new ArrayList<>();
            if (rows.isEmpty()) return out;
            List<String> header = rows.get(0);
            for (int i = 1; i < rows.size(); i++) {
                Map<String, String> m = new LinkedHashMap<>();
                for (int c = 0; c < header.size(); c++) {
                    String h = header.get(c);
                    if (h != null && !h.isBlank()) m.put(h, c < rows.get(i).size() ? rows.get(i).get(c) : null);
                }
                if (m.values().stream().anyMatch(v -> v != null && !v.isBlank())) out.add(m);
            }
            return out;
        } catch (XMLStreamException ex) {
            throw new IOException("Workbook XML could not be read", ex);
        }
    }

    private static XMLInputFactory factory() {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return f;
    }

    private static void put(List<String> row, int col, String v) {
        if (row == null || col < 0) return;
        while (row.size() <= col) row.add(null);
        row.set(col, v);
    }

    private static String value(String type, String raw, List<String> shared) {
        if ("s".equals(type)) return shared.get(Integer.parseInt(raw.trim()));
        return raw;
    }

    private static String inlineText(XMLStreamReader r) throws XMLStreamException {
        StringBuilder sb = new StringBuilder();
        while (r.hasNext()) {
            int ev = r.next();
            if (ev == XMLStreamConstants.START_ELEMENT && "t".equals(r.getLocalName())) sb.append(r.getElementText());
            else if (ev == XMLStreamConstants.END_ELEMENT && "is".equals(r.getLocalName())) break;
        }
        return sb.toString();
    }

    static int colIndex(String ref) {
        int n = 0;
        for (char ch : ref.toCharArray()) { if (!Character.isLetter(ch)) break; n = n * 26 + (Character.toUpperCase(ch) - 'A' + 1); }
        return n - 1;
    }

    private static List<String> sharedStrings(ZipFile zip) throws IOException, XMLStreamException {
        List<String> out = new ArrayList<>();
        ZipEntry e = zip.getEntry("xl/sharedStrings.xml");
        if (e == null) return out;
        try (InputStream in = zip.getInputStream(e)) {
            XMLStreamReader r = factory().createXMLStreamReader(in);
            StringBuilder cur = null;
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    if ("si".equals(r.getLocalName())) cur = new StringBuilder();
                    else if ("t".equals(r.getLocalName()) && cur != null) cur.append(r.getElementText());
                } else if (ev == XMLStreamConstants.END_ELEMENT && "si".equals(r.getLocalName())) { out.add(cur == null ? "" : cur.toString()); cur = null; }
            }
        }
        return out;
    }

    private static String sheetTarget(ZipFile zip, String sheetName) throws IOException, XMLStreamException {
        String rid = null;
        try (InputStream in = zip.getInputStream(zip.getEntry("xl/workbook.xml"))) {
            XMLStreamReader r = factory().createXMLStreamReader(in);
            while (r.hasNext()) if (r.next() == XMLStreamConstants.START_ELEMENT && "sheet".equals(r.getLocalName()) && sheetName.equals(r.getAttributeValue(null, "name"))) {
                for (int i = 0; i < r.getAttributeCount(); i++) if ("id".equals(r.getAttributeLocalName(i))) rid = r.getAttributeValue(i);
            }
        }
        if (rid == null) throw new IOException("Worksheet not found: " + sheetName);
        Map<String, String> rels = new HashMap<>();
        try (InputStream in = zip.getInputStream(zip.getEntry("xl/_rels/workbook.xml.rels"))) {
            XMLStreamReader r = factory().createXMLStreamReader(in);
            while (r.hasNext()) if (r.next() == XMLStreamConstants.START_ELEMENT && "Relationship".equals(r.getLocalName())) rels.put(r.getAttributeValue(null, "Id"), r.getAttributeValue(null, "Target"));
        }
        String t = rels.get(rid);
        if (t == null) throw new IOException("Worksheet relationship not found");
        return t;
    }
}
