package com.study.quizhelper;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把题库 / AI 给的答案拆成「选项字母 + 主答案 + 补充说明」。
 * 选择题尽量把 A~H 提出来单独高亮，正文放下面；题目解析挪到小字区。
 */
public class AnswerFormat {

    public String letter = "";   // 可含多字母，如 "AD"，按出现顺序去重
    public String main = "";
    public String note = "";

    private static final String LETTERS = "ABCDEFGHabcdefgh";
    private static final Pattern INLINE = Pattern.compile(
            "(?:正确答案|答案|选项|选)\\s*(?:是|为|:|：)?\\s*[（(]?([A-Ha-h])[)）]?");

    /** 提取文本里所有出现的选项字母，按出现顺序去重，大写 */
    private static String extractLetters(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (LETTERS.indexOf(ch) >= 0 && ch != 'h' && ch != 'H') {
                String u = upper(ch);
                if (sb.indexOf(u) < 0) {
                    sb.append(u);
                }
            }
        }
        return sb.toString();
    }

    public static AnswerFormat of(String raw) {
        AnswerFormat o = new AnswerFormat();
        String s = raw == null ? "" : raw.trim();
        if (s.length() == 0) {
            o.main = "—";
            return o;
        }
        s = s.replaceAll("^(正确答案|参考答案|答案|答)\\s*[：:.、]\\s*", "").trim();

        String[] lines = s.split("\n");
        String first = lines[0].trim();
        String rest = first;
        String letter = "";

        // 形态一：首字符是选项字母，后面跟 分隔符 或 更多字母（多选 AD / A.D）
        if (rest.length() >= 1 && LETTERS.indexOf(rest.charAt(0)) >= 0 && rest.charAt(0) != 'h') {
            // 先看是否整段都是字母+分隔符组合，如 "AD" "A.D" "A、D"
            String headLetters = extractLetters(rest);
            if (headLetters.length() > 0) {
                // 把开头连续的字母/分隔符都剥掉，剩下当正文
                int cut = 0;
                while (cut < rest.length()
                        && (LETTERS.indexOf(rest.charAt(cut)) >= 0
                            || "、.．:： )）】]".indexOf(rest.charAt(cut)) >= 0)) {
                    cut++;
                }
                letter = headLetters;
                rest = rest.substring(cut).trim();
                // 如果剥完剩下是空，letter 就单独显示
            }
        }

        // 形态二：（A）xxx / (A) xxx / （AD）xxx 多选
        if (letter.length() == 0 && rest.length() >= 3
                && (rest.charAt(0) == '（' || rest.charAt(0) == '(')) {
            int end = -1;
            for (int i = 1; i < rest.length(); i++) {
                if (rest.charAt(i) == '）' || rest.charAt(i) == ')') {
                    end = i;
                    break;
                }
            }
            if (end > 1) {
                String inner = rest.substring(1, end);
                String innerLetters = extractLetters(inner);
                if (innerLetters.length() > 0) {
                    letter = innerLetters;
                    rest = rest.substring(end + 1).trim();
                }
            }
        }

        // 形态三：句中出现「答案是 A」「选 B」「答案：AD」
        if (letter.length() == 0) {
            Matcher m = INLINE.matcher(first);
            if (m.find()) {
                letter = upper(m.group(1).charAt(0));
            }
            if (letter.length() == 0) {
                String head = extractLetters(first);
                if (head.length() > 0 && head.length() <= 4) {
                    letter = head;
                }
            }
        }

        o.letter = letter;
        if (letter.length() > 0) {
            o.main = rest.length() > 0 ? letter + "、" + rest : letter;
        } else {
            o.main = first;
        }

        StringBuilder note = new StringBuilder();
        for (int i = 1; i < lines.length; i++) {
            String t = lines[i].trim();
            if (t.length() == 0) {
                continue;
            }
            if (note.length() > 0) {
                note.append('\n');
            }
            note.append(t);
        }

        // 主答案太长就截断，多出来的挪到补充区
        if (o.main.length() > 60) {
            if (note.length() > 0) {
                note.insert(0, '\n');
            }
            note.insert(0, o.main.substring(60));
            o.main = o.main.substring(0, 60) + "…";
        }
        o.note = note.toString().trim();
        return o;
    }

    private static String upper(char c) {
        return String.valueOf(Character.toUpperCase(c));
    }
}
