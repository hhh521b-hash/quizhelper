package com.study.quizhelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** 题库文件解析：JSON 数组 / TSV / 竖线分隔 / Q:A 分行文本 */
public class QuestionParser {

    /** 最近一次解析猜出的列布局，导入完成后显示给用户核对 */
    public static String lastLayout = "";
    /** 最近一次解析认出的文件类型，用于排查乱码 */
    public static String lastFormat = "";

    public static class Row {
        public final String q;
        public final String a;
        /** 表格「题型」列归一后的题型：choice / judge / "" */
        public final String type;

        public Row(String q, String a) {
            this(q, a, "");
        }

        public Row(String q, String a, String type) {
            this.q = q;
            this.a = a;
            this.type = Matcher.normalizeType(type);
        }
    }

    public static List<Row> parse(byte[] data) throws Exception {
        lastLayout = "";
        lastFormat = "";
        List<Row> out = new ArrayList<Row>();
        if (data == null || data.length == 0) {
            return out;
        }
        // 老 .xls 是 OLE2 复合文档，不是 zip，硬当文本读只会得到一堆乱码
        if (isOle2(data)) {
            lastFormat = "xls(OLE2 老格式)";
            throw new Exception("这是 Excel 97-2003 的 .xls 老格式，App 读不了。"
                    + "请在 Excel / WPS 里「另存为」.xlsx 或 CSV(UTF-8) 再导入");
        }
        // 先按 xlsx 试一次（xlsx 是 zip 包，纯文本解析只会读出乱码）
        if (XlsxParser.looksLikeZip(data)) {
            lastFormat = "xlsx";
            try {
                List<Row> xlsx = XlsxParser.parse(data);
                if (xlsx != null && xlsx.size() > 0) {
                    return xlsx;
                }
            } catch (Throwable ignored) {
            }
        }
        String text = decode(data).trim();
        if (text.length() == 0) {
            return out;
        }
        char first = text.charAt(0);
        if (first == '[' || first == '{') {
            List<Row> json = tryJson(text);
            if (json != null && json.size() > 0) {
                return json;
            }
        }
        return parseLines(text);
    }

    private static String decode(byte[] d) {
        try {
            if (d.length >= 3 && d[0] == (byte) 0xEF && d[1] == (byte) 0xBB && d[2] == (byte) 0xBF) {
                lastFormat = "文本(UTF-8 BOM)";
                return new String(d, 3, d.length - 3, Charset.forName("UTF-8"));
            }
            if (d.length >= 2 && d[0] == (byte) 0xFF && d[1] == (byte) 0xFE) {
                lastFormat = "文本(UTF-16LE)";
                return new String(d, 2, d.length - 2, Charset.forName("UTF-16LE"));
            }
            if (d.length >= 2 && d[0] == (byte) 0xFE && d[1] == (byte) 0xFF) {
                lastFormat = "文本(UTF-16BE)";
                return new String(d, 2, d.length - 2, Charset.forName("UTF-16BE"));
            }
            String u = new String(d, Charset.forName("UTF-8"));
            int badU = countBad(u);
            if (badU == 0) {
                lastFormat = "文本(UTF-8)";
                return u;
            }
            String g = new String(d, Charset.forName("GBK"));
            int badG = countBad(g);
            if (badG < badU) {
                lastFormat = "文本(GBK)";
                return g;
            }
            lastFormat = "文本(UTF-8，仍有乱码)";
            return u;
        } catch (Throwable t) {
            lastFormat = "文本(未知编码)";
            return new String(d);
        }
    }

    private static int countBad(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\uFFFD') {
                n++;
            }
        }
        return n;
    }

    /** 老 .xls 的 OLE2 文件头 D0 CF 11 E0 A1 B1 1A E1 */
    private static boolean isOle2(byte[] d) {
        if (d == null || d.length < 8) {
            return false;
        }
        return (d[0] & 0xFF) == 0xD0 && (d[1] & 0xFF) == 0xCF && (d[2] & 0xFF) == 0x11
                && (d[3] & 0xFF) == 0xE0 && (d[4] & 0xFF) == 0xA1 && (d[5] & 0xFF) == 0xB1
                && (d[6] & 0xFF) == 0x1A && (d[7] & 0xFF) == 0xE1;
    }

    private static List<Row> tryJson(String text) {
        try {
            JSONArray arr = null;
            if (text.charAt(0) == '[') {
                arr = new JSONArray(text);
            } else {
                JSONObject o = new JSONObject(text);
                if (o.optJSONArray("data") != null) {
                    arr = o.optJSONArray("data");
                } else if (o.optJSONArray("list") != null) {
                    arr = o.optJSONArray("list");
                } else if (o.optJSONArray("questions") != null) {
                    arr = o.optJSONArray("questions");
                } else {
                    arr = new JSONArray();
                    arr.put(o);
                }
            }
            List<Row> list = new ArrayList<Row>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String q = firstNotEmpty(o.optString("q", ""), o.optString("question", ""));
                String a = firstNotEmpty(o.optString("a", ""), o.optString("answer", ""));
                String type = firstNotEmpty(firstNotEmpty(o.optString("type", ""),
                        o.optString("题型", "")), o.optString("questionType", ""));
                add(list, q, a, type);
            }
            return list;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String firstNotEmpty(String a, String b) {
        if (a != null && a.trim().length() > 0) {
            return a;
        }
        if (b != null && b.trim().length() > 0) {
            return b;
        }
        return "";
    }

    private static List<Row> parseLines(String text) {
        List<Row> list = new ArrayList<Row>();
        String[] lines = text.split("\r\n|\n|\r");
        String pendingQ = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0 || line.startsWith("#") || line.startsWith("//")) {
                continue;
            }

            // Q: / 问： 开头，题目与答案分两行
            String lowerQ = line.startsWith("Q:") || line.startsWith("Q：") ? line.substring(2).trim()
                    : (line.startsWith("问：") || line.startsWith("问:") ? line.substring(2).trim() : null);
            if (lowerQ != null) {
                pendingQ = lowerQ;
                continue;
            }
            String headA = null;
            if (line.startsWith("A:") || line.startsWith("A：")) {
                headA = line.substring(2).trim();
            } else if (line.startsWith("答：") || line.startsWith("答:")) {
                headA = line.substring(2).trim();
            } else if (line.startsWith("答案：") || line.startsWith("答案:")) {
                headA = line.substring(3).trim();
            }
            if (headA != null) {
                if (pendingQ != null && pendingQ.length() > 0) {
                    add(list, pendingQ, headA);
                    pendingQ = null;
                }
                continue;
            }

            String q = null;
            String a = null;
            String type = "";

            if (line.indexOf('\t') > 0) {
                String[] row = pickRow(line.split("\t"));
                if (row != null) {
                    q = row[0];
                    a = row[1];
                    type = row[2];
                }
            } else if (line.indexOf('｜') > 0) {
                int p = line.indexOf('｜');
                q = line.substring(0, p);
                a = line.substring(p + 1);
            } else if (line.indexOf('|') > 0) {
                int p = line.indexOf('|');
                q = line.substring(0, p);
                a = line.substring(p + 1);
            } else if (line.indexOf("=>") > 0) {
                int p = line.indexOf("=>");
                q = line.substring(0, p);
                a = line.substring(p + 2);
            } else if (line.indexOf("答案：") > 0) {
                int p = line.indexOf("答案：");
                q = line.substring(0, p);
                a = line.substring(p + 3);
            } else if (line.indexOf("答案:") > 0) {
                int p = line.indexOf("答案:");
                q = line.substring(0, p);
                a = line.substring(p + 3);
            } else {
                String[] row = pickRow(splitCsv(line));
                if (row != null) {
                    q = row[0];
                    a = row[1];
                    type = row[2];
                }
            }

            if (q != null) {
                if (isHeaderCell(q) || isHeaderCell(a)) {
                    continue;
                }
                add(list, q, a, type);
            }
        }
        return list;
    }

    /** 简易 CSV 拆分（支持双引号包裹） */
    private static String[] splitCsv(String line) {
        if (line.indexOf(',') < 0 && line.indexOf('，') < 0) {
            return null;
        }
        List<String> parts = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        boolean inQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                inQuote = !inQuote;
                continue;
            }
            char sep = line.indexOf(',') >= 0 ? ',' : '，';
            if (ch == sep && !inQuote) {
                parts.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(ch);
            }
        }
        parts.add(sb.toString());
        if (parts.size() < 2) {
            return null;
        }
        return parts.toArray(new String[0]);
    }

    /** 多列时先认出题型列并保留，剩下的按长度分：长的是题目、短的是答案 */
    private static String[] pickRow(String[] cols) {
        if (cols == null || cols.length < 2) {
            return null;
        }
        if (cols.length == 2) {
            return new String[]{cols[0], cols[1], ""};
        }
        int typeIdx = -1;
        for (int i = 0; i < cols.length && i < 4; i++) {
            if (isTypeWord(cols[i])) {
                typeIdx = i;
                break;
            }
        }
        int qi = -1;
        int ai = -1;
        for (int i = 0; i < cols.length && i < 4; i++) {
            if (i == typeIdx) {
                continue;
            }
            if (ColumnLayout.isSeqStyle(cols[i]) || isHeaderCell(cols[i])) {
                continue;
            }
            if (qi < 0) {
                qi = i;
            } else if (ai < 0) {
                ai = i;
            }
        }
        if (qi < 0) {
            qi = 0;
        }
        if (ai < 0) {
            ai = qi == 0 ? 1 : 0;
        }
        if (cols[qi].length() < cols[ai].length()) {
            int t = qi;
            qi = ai;
            ai = t;
        }
        String type = typeIdx >= 0 ? cols[typeIdx] : "";
        return new String[]{cols[qi], cols[ai], type};
    }

    /** 是不是「单选题 / 多选题 / 判断题 / 填空题」这类题型词 */
    public static boolean isTypeWord(String s) {
        return ColumnLayout.isTypeWord(s);
    }

    /** 表头单元格，导入时跳过 */
    public static boolean isHeaderCell(String s) {
        return ColumnLayout.isHeaderCell(s);
    }

    private static void add(List<Row> list, String q, String a) {
        add(list, q, a, "");
    }

    private static void add(List<Row> list, String q, String a, String type) {
        if (q == null || a == null) {
            return;
        }
        q = q.trim();
        a = a.trim();
        if (q.replaceAll("\\s", "").length() < 2 || a.length() < 1) {
            return;
        }
        list.add(new Row(q, a, type));
    }
}
