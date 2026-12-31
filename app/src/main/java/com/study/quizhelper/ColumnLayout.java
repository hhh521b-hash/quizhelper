package com.study.quizhelper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 猜列：表格里哪一列是题型、哪一列是题目、哪一列是答案、哪一列是选项或解析。
 * 不靠固定位置，靠内容指纹：长度、是否像选项、是否像题型词、是否纯数字序号、是否含解析关键词。
 */
public class ColumnLayout {

    public int qCol = -1;
    public int aCol = -1;
    public int typeCol = -1;
    public int headerIndex = -1;
    public String why = "";

    public static ColumnLayout detect(List<String[]> rows) {
        ColumnLayout L = new ColumnLayout();
        if (rows == null || rows.isEmpty()) {
            return L;
        }
        int cols = 0;
        for (String[] r : rows) {
            if (r != null && r.length > cols) {
                cols = r.length;
            }
        }
        if (cols == 0) {
            return L;
        }
        if (cols == 1) {
            L.qCol = 0;
            L.why = "只有一列，没有答案列";
            return L;
        }

        // 一、表头优先：前 5 行里同时认出「题目列」和「答案列」就直接用
        int scan = Math.min(5, rows.size());
        for (int i = 0; i < scan; i++) {
            String[] r = rows.get(i);
            for (int c = 0; c < r.length; c++) {
                String v = plain(r[c]);
                if (L.qCol < 0 && (v.equals("题目") || v.equals("题干") || v.equals("问题")
                        || v.equals("内容") || v.equals("试题"))) {
                    L.qCol = c;
                }
                if (L.aCol < 0 && (v.equals("答案") || v.equals("正确答案") || v.equals("参考答案"))) {
                    L.aCol = c;
                }
                if (L.typeCol < 0 && (v.equals("题型") || v.equals("类型")
                        || v.equals("题目类型") || v.equals("题型分类")
                        || v.equalsIgnoreCase("type"))) {
                    L.typeCol = c;
                }
            }
            if (L.qCol >= 0 && L.aCol >= 0 && L.qCol != L.aCol) {
                L.headerIndex = i;
                L.why = "按表头识别";
                return L;
            }
        }
        L.qCol = -1;
        L.aCol = -1;

        // 二、内容指纹
        int sample = Math.min(rows.size(), 80);
        int[] cnt = new int[cols];
        double[] len = new double[cols];
        double[] typeR = new double[cols];
        double[] qR = new double[cols];
        double[] ansR = new double[cols];
        double[] optR = new double[cols];
        double[] anaR = new double[cols];
        double[] seqR = new double[cols];
        List<Set<String>> uniq = new ArrayList<Set<String>>();
        for (int c = 0; c < cols; c++) {
            uniq.add(new HashSet<String>());
        }

        for (int i = 0; i < sample; i++) {
            String[] r = rows.get(i);
            if (r == null) {
                continue;
            }
            for (int c = 0; c < cols && c < r.length; c++) {
                String v = r[c] == null ? "" : r[c].trim();
                if (v.length() == 0) {
                    continue;
                }
                cnt[c]++;
                len[c] += v.length();
                uniq.get(c).add(v);
                if (isTypeWord(v)) {
                    typeR[c]++;
                }
                if (isQuestionStyle(v)) {
                    qR[c]++;
                }
                if (isAnswerStyle(v)) {
                    ansR[c]++;
                }
                if (isOptionStyle(v)) {
                    optR[c]++;
                }
                if (isAnalysisStyle(v)) {
                    anaR[c]++;
                }
                if (isSeqStyle(v)) {
                    seqR[c]++;
                }
            }
        }

        int typeCol = L.typeCol >= 0 ? L.typeCol : pick(typeR, cnt, 0.45);
        L.typeCol = typeCol;
        int anaCol = cols >= 3 ? pick(anaR, cnt, 0.40) : -1;
        int seqCol = pick(seqR, cnt, 0.80);
        if (seqCol == typeCol || seqCol == anaCol) {
            seqCol = -1;
        }

        // 题目列：长度偏大 + 像题目，排除题型/解析/序号列，选项特征扣分
        double qBest = -100;
        for (int c = 0; c < cols; c++) {
            if (c == typeCol || c == anaCol || c == seqCol || cnt[c] < 2) {
                continue;
            }
            double avg = len[c] / cnt[c];
            double s = Math.min(1.0, avg / 40.0) * 0.55
                    + (qR[c] / cnt[c]) * 0.45
                    - (optR[c] / cnt[c]) * 0.35;
            if (s > qBest) {
                qBest = s;
                L.qCol = c;
            }
        }

        // 答案列：短 + 像答案，选项列扣分
        double aBest = -100;
        for (int c = 0; c < cols; c++) {
            if (c == L.qCol || c == typeCol || c == anaCol || c == seqCol || cnt[c] < 2) {
                continue;
            }
            double avg = len[c] / cnt[c];
            double s = (ansR[c] / cnt[c]) * 0.65
                    + (1 - Math.min(1.0, avg / 40.0)) * 0.35
                    - (optR[c] / cnt[c]) * 0.45;
            if (s > aBest) {
                aBest = s;
                L.aCol = c;
            }
        }

        // 三、兜底：答案列取题目列右侧第一个没被排除的列
        if (L.aCol < 0) {
            for (int c = L.qCol + 1; c < cols; c++) {
                if (c != typeCol && c != anaCol && c != seqCol && cnt[c] > 0) {
                    L.aCol = c;
                    break;
                }
            }
        }

        StringBuilder w = new StringBuilder("按内容识别");
        if (typeCol >= 0) {
            w.append(" · 题型列第").append(typeCol + 1);
        }
        if (anaCol >= 0) {
            w.append(" · 解析列第").append(anaCol + 1);
        }
        if (seqCol >= 0) {
            w.append(" · 序号列第").append(seqCol + 1);
        }
        w.append(" · 题目第").append(L.qCol + 1).append("列");
        if (L.aCol >= 0) {
            w.append(" · 答案第").append(L.aCol + 1).append("列");
        } else {
            w.append(" · 没找到答案列");
        }
        L.why = w.toString();
        return L;
    }

    /** 比例超过 gate 的列里，取样最典型的那列 */
    private static int pick(double[] hit, int[] cnt, double gate) {
        int best = -1;
        double bestR = 0;
        for (int c = 0; c < hit.length; c++) {
            if (cnt[c] < 2) {
                continue;
            }
            double r = hit[c] / cnt[c];
            if (r >= gate && r > bestR) {
                bestR = r;
                best = c;
            }
        }
        return best;
    }

    private static String plain(String s) {
        return s == null ? "" : s.trim().replace(" ", "").replace("\u3000", "");
    }

    /** 是不是「单选题 / 多选题 / 判断题 / 填空题」这类题型词 */
    public static boolean isTypeWord(String s) {
        if (s == null) {
            return false;
        }
        String v = s.trim();
        if (v.length() == 0 || v.length() > 10) {
            return false;
        }
        return v.contains("单选") || v.contains("多选") || v.contains("判断") || v.contains("填空")
                || v.contains("简答") || v.contains("问答") || v.contains("不定项")
                || v.contains("案例") || v.contains("选择") || v.contains("主观")
                || v.contains("客观") || v.equalsIgnoreCase("single")
                || v.equalsIgnoreCase("multiple") || v.equalsIgnoreCase("judge");
    }

    /** 表头单元格，导入时跳过 */
    public static boolean isHeaderCell(String s) {
        if (s == null) {
            return false;
        }
        String v = plain(s);
        return v.equals("题目") || v.equals("题干") || v.equals("问题") || v.equals("内容")
                || v.equals("试题") || v.equals("答案") || v.equals("正确答案")
                || v.equals("参考答案") || v.equals("题型") || v.equals("类型")
                || v.equals("解析") || v.equals("答案解析") || v.equals("序号")
                || v.equalsIgnoreCase("question") || v.equalsIgnoreCase("answer")
                || v.equalsIgnoreCase("type") || v.equalsIgnoreCase("no");
    }

    /** 长得像题干：够长，或有问句/括号空位/常见虚词 */
    private static boolean isQuestionStyle(String v) {
        String t = v.trim();
        if (t.length() >= 18) {
            return true;
        }
        return t.contains("（ ）") || t.contains("（）") || t.contains("( )") || t.contains("()")
                || t.contains("下列") || t.contains("关于") || t.contains("是指")
                || t.contains("不属于") || t.contains("？");
    }

    /** 长得像答案：判断题词、选项字母、很短 */
    private static boolean isAnswerStyle(String v) {
        String t = v.trim();
        if (t.equals("对") || t.equals("错") || t.equals("正确") || t.equals("错误")
                || t.equals("是") || t.equals("否") || t.equals("√") || t.equals("×")
                || t.equalsIgnoreCase("T") || t.equalsIgnoreCase("F")) {
            return true;
        }
        if (t.matches("^[A-Ha-h]$")) {
            return true;
        }
        if (t.matches("^[（(][A-Ha-h][)）].*")) {
            return true;
        }
        if (t.matches("^[A-Ha-h][、.．:：)].*")) {
            return true;
        }
        if (t.matches("^[A-Ha-h]\\s+\\S.*")) {
            return true;
        }
        return false;
    }

    /** 长得像选项区：一格塞多个选项 */
    private static boolean isOptionStyle(String v) {
        String t = v.trim();
        int hit = 0;
        if (t.contains("A、") || t.contains("A.") || t.contains("A．")) {
            hit++;
        }
        if (t.contains("B、") || t.contains("B.") || t.contains("B．")) {
            hit++;
        }
        if (t.contains("C、") || t.contains("C.") || t.contains("C．")) {
            hit++;
        }
        if (t.contains("D、") || t.contains("D.") || t.contains("D．")) {
            hit++;
        }
        return hit >= 2;
    }

    private static boolean isAnalysisStyle(String v) {
        String t = v.trim();
        return t.contains("解析") || t.contains("考点") || t.contains("知识点")
                || t.contains("答案解析") || t.contains("出处");
    }

    /** 纯数字且很短，多半是序号 */
    public static boolean isSeqStyle(String v) {
        String t = v.trim();
        return t.length() <= 4 && t.matches("\\d+");
    }
}
