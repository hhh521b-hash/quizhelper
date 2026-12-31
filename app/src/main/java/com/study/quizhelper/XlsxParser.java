package com.study.quizhelper;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * .xlsx 解析：xlsx 就是 zip 包，里面 sharedStrings.xml 存文本、worksheets/sheetN.xml 存单元格。
 * 列布局不写死：先认表头（题目/内容/答案），认不出再按列数与首列内容推断，
 * 这样「题型 + 题目 + 答案」三列的表也能正确取到题目和答案。
 */
public class XlsxParser {

    public static boolean looksLikeZip(byte[] data) {
        if (data == null || data.length < 4) {
            return false;
        }
        return data[0] == 'P' && data[1] == 'K' && data[2] == 3 && data[3] == 4;
    }

    public static List<QuestionParser.Row> parse(byte[] data) throws Exception {
        String sharedXml = null;
        List<String> sheetXmls = new ArrayList<String>();

        ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(data));
        try {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null) {
                    continue;
                }
                String lower = name.toLowerCase();
                if (lower.endsWith("sharedstrings.xml")) {
                    sharedXml = readEntry(zis);
                } else if (lower.startsWith("xl/worksheets/") && lower.endsWith(".xml")) {
                    sheetXmls.add(readEntry(zis));
                }
            }
        } finally {
            try {
                zis.close();
            } catch (Throwable ignored) {
            }
        }

        if (sheetXmls.isEmpty()) {
            // 不是 xlsx（比如 docx），交给上层按文本处理
            return null;
        }

        List<String> shared = parseSharedStrings(sharedXml);
        List<QuestionParser.Row> rows = new ArrayList<QuestionParser.Row>();
        for (int i = 0; i < sheetXmls.size(); i++) {
            rows.addAll(mapRows(parseSheetRaw(sheetXmls.get(i), shared)));
        }
        return rows;
    }

    private static String readEntry(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static List<String> parseSharedStrings(String xml) throws Exception {
        List<String> list = new ArrayList<String>();
        if (xml == null) {
            return list;
        }
        XmlPullParser p = Xml.newPullParser();
        p.setInput(new StringReader(xml));
        StringBuilder cur = null;
        int ev;
        while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                String n = p.getName();
                if ("si".equals(n)) {
                    cur = new StringBuilder();
                } else if ("t".equals(n) && cur != null) {
                    cur.append(p.nextText());
                }
            } else if (ev == XmlPullParser.END_TAG) {
                if ("si".equals(p.getName())) {
                    list.add(cur == null ? "" : cur.toString());
                    cur = null;
                }
            }
        }
        return list;
    }

    /** 把一张工作表读成「行 → (列序号 → 单元格文本)」 */
    private static List<Map<Integer, String>> parseSheetRaw(String xml, List<String> shared) throws Exception {
        List<Map<Integer, String>> out = new ArrayList<Map<Integer, String>>();
        XmlPullParser p = Xml.newPullParser();
        p.setInput(new StringReader(xml));

        Map<Integer, String> cur = null;
        int curCol = -1;
        String cellType = null;
        StringBuilder cellText = null;

        int ev;
        while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                String n = p.getName();
                if ("row".equals(n)) {
                    cur = new HashMap<Integer, String>();
                    curCol = -1;
                } else if ("c".equals(n)) {
                    curCol = colIndex(columnOf(p.getAttributeValue(null, "r")));
                    cellType = p.getAttributeValue(null, "t");
                    cellText = new StringBuilder();
                } else if ("v".equals(n)) {
                    String v = p.nextText();
                    if (cellText != null && v != null) {
                        if ("s".equals(cellType)) {
                            try {
                                int idx = Integer.parseInt(v.trim());
                                if (idx >= 0 && idx < shared.size()) {
                                    cellText.append(shared.get(idx));
                                }
                            } catch (Throwable ignored) {
                            }
                        } else {
                            cellText.append(v);
                        }
                    }
                } else if ("t".equals(n) && cellText != null) {
                    // inlineStr 形式
                    cellText.append(p.nextText());
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String n = p.getName();
                if ("c".equals(n)) {
                    if (cur != null && curCol >= 0 && cellText != null) {
                        String text = cellText.toString().trim();
                        if (text.length() > 0) {
                            cur.put(curCol, text);
                        }
                    }
                    cellText = null;
                    curCol = -1;
                } else if ("row".equals(n)) {
                    if (cur != null && !cur.isEmpty()) {
                        out.add(cur);
                    }
                    cur = null;
                }
            }
        }
        return out;
    }

    /** 把表格排成矩阵，交给 ColumnLayout 猜出题目列和答案列，再逐行取数 */
    private static List<QuestionParser.Row> mapRows(List<Map<Integer, String>> raw) {
        List<QuestionParser.Row> out = new ArrayList<QuestionParser.Row>();
        if (raw.isEmpty()) {
            return out;
        }
        int cols = 0;
        for (Map<Integer, String> r : raw) {
            for (Integer k : r.keySet()) {
                if (k != null && k + 1 > cols) {
                    cols = k + 1;
                }
            }
        }
        if (cols <= 0) {
            return out;
        }

        List<String[]> matrix = new ArrayList<String[]>();
        for (Map<Integer, String> r : raw) {
            String[] arr = new String[cols];
            for (int c = 0; c < cols; c++) {
                String v = r.get(c);
                arr[c] = v == null ? "" : v;
            }
            matrix.add(arr);
        }

        ColumnLayout layout = ColumnLayout.detect(matrix);
        QuestionParser.lastLayout = layout.why;
        if (layout.qCol < 0) {
            return out;
        }

        int start = layout.headerIndex >= 0 ? layout.headerIndex + 1 : 0;
        for (int i = start; i < matrix.size(); i++) {
            String[] arr = matrix.get(i);
            String q = layout.qCol < arr.length ? arr[layout.qCol].trim() : "";
            String a = layout.aCol >= 0 && layout.aCol < arr.length ? arr[layout.aCol].trim() : "";
            String tp = layout.typeCol >= 0 && layout.typeCol < arr.length ? arr[layout.typeCol].trim() : "";
            if (q.length() < 2 || a.length() < 1) {
                continue;
            }
            if (QuestionParser.isHeaderCell(q) || QuestionParser.isHeaderCell(a)) {
                continue;
            }
            out.add(new QuestionParser.Row(q, a, tp));
        }
        return out;
    }

    /** 从 "B12" 里取出列字母并转成序号，A=0 */
    private static String columnOf(String ref) {
        if (ref == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                sb.append(ch);
            } else if (ch >= 'a' && ch <= 'z') {
                sb.append((char) (ch - 32));
            } else {
                break;
            }
        }
        return sb.toString();
    }

    private static int colIndex(String letters) {
        if (letters == null || letters.length() == 0) {
            return -1;
        }
        int v = 0;
        for (int i = 0; i < letters.length(); i++) {
            v = v * 26 + (letters.charAt(i) - 'A' + 1);
        }
        return v - 1;
    }
}
