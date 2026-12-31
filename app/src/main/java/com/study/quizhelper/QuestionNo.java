package com.study.quizhelper;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从 OCR 文本开头提取阿拉伯数字题号，供「按题号顺序识别」使用 */
public final class QuestionNo {

    private static final Pattern TYPE_TAG = Pattern.compile(
            "^\\[?[(（【]?\\s*(?:不定项选择题|单项选择题|多项选择题|多选题|单选题|判断题|选择题|填空题|简答题|单选|判断)\\s*[\\])）】]?\\s*[:：.、]?\\s*");

    private static final Pattern[] PATS = new Pattern[]{
            // 第 3 题 / 第12小题
            Pattern.compile("^第\\s*(\\d{1,4})\\s*[题小大]"),
            // 1/20 / (1/20)
            Pattern.compile("^\\(?(\\d{1,4})\\s*/\\s*\\d{1,4}\\)?"),
            // (1) / （12） / 1)
            Pattern.compile("^[（(]?\\s*(\\d{1,4})\\s*[)）]"),
            // 1. / 12、 / 3． / 1: （小数点后跟数字的不算，避免误把 1.5 当题号）
            Pattern.compile("^(\\d{1,4})\\s*[.、．:：](?!\\d)"),
            // 题号：12 / Q3:
            Pattern.compile("^(?:题号|Q)\\s*[:：.]?\\s*(\\d{1,4})")
    };

    private QuestionNo() {
    }

    /** 返回题号 1~999；读不到返回 -1 */
    public static int of(String text) {
        if (text == null) {
            return -1;
        }
        String[] lines = text.split("\n");
        int limit = Math.min(lines.length, 3);
        for (int i = 0; i < limit; i++) {
            String s = toHalf(lines[i]).trim();
            if (s.length() == 0) {
                continue;
            }
            s = TYPE_TAG.matcher(s).replaceFirst("").trim();
            for (Pattern p : PATS) {
                Matcher m = p.matcher(s);
                if (m.find()) {
                    int v = Integer.parseInt(m.group(1));
                    if (v < 1 || v > 999) {
                        continue;
                    }
                    // 题号之后必须有实际题干正文（含后续行），避免把孤立的数字/页眉误当题号
                    StringBuilder rest = new StringBuilder(s.substring(m.end()));
                    for (int j = i + 1; j < limit; j++) {
                        rest.append(lines[j]);
                    }
                    if (rest.toString().replaceAll("\\s+", "").length() >= 3) {
                        return v;
                    }
                }
            }
        }
        return -1;
    }

    /** 全角数字与标点转半角 */
    public static String toHalf(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0xFF01 && c <= 0xFF5E) {
                c = (char) (c - 0xFEE0);
            } else if (c == 0x3000) {
                c = ' ';
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
