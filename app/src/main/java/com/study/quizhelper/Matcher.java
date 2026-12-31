package com.study.quizhelper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 题干归一化、题型识别与相似度打分。
 * norm() 在保留标点时先剥离题号/题型标签，再做字符归一化；
 * findBest() 统一处理题型消歧、长度约束与相似题提示。
 */
public class Matcher {

    public static final String TYPE_CHOICE = "choice"; // 单选
    public static final String TYPE_MULTI = "multi";   // 多选
    public static final String TYPE_JUDGE = "judge";   // 判断

    private static final int HASH_SIZE = 1024;

    /** 匹配结果，含最高分、次高分与相似题标记 */
    public static class MatchResult {
        public double best = 0;
        public double second = 0;
        public String answer = null;
        public String question = null;
        public String nearQ = null;
        public double maxQuick = 0;
        public boolean ambiguous = false;
    }

    /** 归一化：先剥离题号/题型标签，再全角转半角、去标点、转小写 */
    public static String norm(String s) {
        if (s == null) {
            return "";
        }
        String r = stripPrefix(s.trim());
        StringBuilder sb = new StringBuilder(r.length());
        for (int i = 0; i < r.length(); i++) {
            char ch = r.charAt(i);
            if (ch >= 0xFF01 && ch <= 0xFF5E) {
                ch = (char) (ch - 0xFEE0);
            } else if (ch == 0x3000) {
                ch = ' ';
            }
            if (ch >= 'A' && ch <= 'Z') {
                ch = (char) (ch + 32);
            }
            if (Character.isLetterOrDigit(ch)) {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    /**
     * 在保留标点的原始文本上剥离题号与题型标签。
     * 必须先于去标点执行，否则「1.」变成「1」，正则里的点号永远匹配不到。
     * 循环处理「1.【单选题】」「第3题 (判断题)」这类叠加前缀。
     */
    public static String stripPrefix(String s) {
        String r = toHalfWidth(s.replace("\uFEFF", "")).trim();
        for (int guard = 0; guard < 5; guard++) {
            String before = r;
            // 第3题 / 第12小题
            r = r.replaceAll("^[\\s]*第[0-9一二三四五六七八九十百零〇]{1,4}[题小大][.、:：)]?\\s*", "");
            // 【单选题】 / (判断题) / 单选题：
            r = r.replaceAll("^[\\s]*[((\\[【]?\\s*(?:不定项选择题|单项选择题|多项选择题|多选题|单选题|判断题|填空题|选择题|简答题|计算题|论述题|名词解释|案例分析)\\s*[)\\]】]?\\s*[:：.、]?\\s*", "");
            // 1.2 / 1-2 小节号（必须放在普通题号前，否则「1.」会先被剥掉）
            r = r.replaceAll("^[\\s]*[0-9]{1,2}[.-][0-9]{1,2}\\s*[.、:：)]?\\s*", "");
            // (1) / （12） / 1)
            r = r.replaceAll("^[\\s]*[(]?[0-9]{1,3}[)]\\s*[.、:：)]?\\s*", "");
            // 1. / 12、 / 3) / 1．
            r = r.replaceAll("^[\\s]*[0-9]{1,3}\\s*[.、:：)]\\s*", "");
            // 一、 / （二）
            r = r.replaceAll("^[\\s]*[一二三四五六七八九十]{1,3}[、.]\\s*", "");
            if (r.equals(before)) {
                break;
            }
        }
        return r.trim();
    }

    /** 全角数字与全角标点转半角，保留汉字 */
    private static String toHalfWidth(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0xFF01 && ch <= 0xFF5E) {
                ch = (char) (ch - 0xFEE0);
            } else if (ch == 0x3000) {
                ch = ' ';
            }
            sb.append(ch);
        }
        return sb.toString();
    }

    /** 根据题干与答案推断题型：choice / judge / ""（不确定） */
    public static String typeOf(String q, String a) {
        String t = typeOf(q);
        if (!t.isEmpty()) {
            // 题干推断为选择题，但答案含多个字母，升级为多选
            if (TYPE_CHOICE.equals(t) && a != null && a.matches(".*[A-Ha-h].*[A-Ha-h].*")) {
                return TYPE_MULTI;
            }
            return t;
        }
        if (a == null) {
            return "";
        }
        String x = a.trim().replaceAll("^[（(]|[)）]$", "").trim();
        if (x.matches("^[A-Ha-h]$")) {
            return TYPE_CHOICE;
        }
        // 多选答案：包含多个选项字母，如 AD / A/D / A、D / A,B / A,B,C
        if (x.matches(".*[A-Ha-h].*[A-Ha-h].*")) {
            return TYPE_MULTI;
        }
        if (isJudgeAnswer(x)) {
            return TYPE_JUDGE;
        }
        return "";
    }

    /** 把表格题型列或题干标签归一为 choice / judge / ""（其他题型不参与消歧） */
    public static String normalizeType(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isWhitespace(ch) || ch == '(' || ch == ')' || ch == '（' || ch == '）'
                    || ch == '[' || ch == ']' || ch == '【' || ch == '】'
                    || ch == ':' || ch == '：' || ch == '.' || ch == '、' || ch == '·') {
                continue;
            }
            sb.append(ch);
        }
        String v = sb.toString();
        if (v.length() == 0) {
            return "";
        }
        if (v.contains("判断") || v.contains("对错") || v.contains("是非")
                || v.equalsIgnoreCase("judge") || v.equalsIgnoreCase("truefalse")) {
            return TYPE_JUDGE;
        }
        if (v.contains("不定项") || v.contains("多项选择") || v.contains("多选")
                || v.equalsIgnoreCase("multi") || v.equalsIgnoreCase("multiple")) {
            return TYPE_MULTI;
        }
        if (v.contains("单选") || v.contains("选择")
                || v.equalsIgnoreCase("single") || v.equalsIgnoreCase("choice")) {
            return TYPE_CHOICE;
        }
        return "";
    }

    /** 根据题干/选项文本推断题型 */
    public static String typeOf(String s) {
        if (s == null) {
            return "";
        }
        String t = s.trim().replace('　', ' ');
        String head = t.length() > 60 ? t.substring(0, 60) : t;
        // 显式题型标签最可靠：先多选，再单选，避免「多选题」误归单选
        if (head.contains("判断题")) {
            return TYPE_JUDGE;
        }
        if (head.contains("不定项") || head.contains("多选题") || head.contains("多项选择")) {
            return TYPE_MULTI;
        }
        if (head.contains("单选题") || head.contains("选择题")) {
            return TYPE_CHOICE;
        }
        if (head.contains("填空题") || head.contains("简答题")) {
            return "";
        }
        // 至少两行选项，或同一行内联了 ≥2 个选项 = 选择题
        int opt = 0;
        String[] lines = t.split("\n");
        for (String line : lines) {
            String x = line.trim();
            if (x.matches("^[A-Ha-h]\\s*[.、．)）:：].*")
                    || x.matches("^[（(]\\s*[A-Ha-h]\\s*[)）].*")) {
                opt++;
            }
        }
        if (opt >= 2 || inlineOptionStart(t) >= 0) {
            return TYPE_CHOICE;
        }
        // 题干里明确的判断指令
        if (t.contains("判断正误") || t.contains("是否正确") || t.contains("判断下列")
                || t.contains("对的打") || t.contains("正确的打") || t.contains("错误的打")
                || t.contains("填「对」") || t.contains("填“对”")) {
            return TYPE_JUDGE;
        }
        if (isJudgeAnswer(t)) {
            return TYPE_JUDGE;
        }
        return "";
    }

    private static boolean isJudgeAnswer(String x) {
        return x.matches("^[对错√×✓✗TtFf]$")
                || x.equals("正确") || x.equals("错误")
                || x.equalsIgnoreCase("true") || x.equalsIgnoreCase("false");
    }

    private static int hash(String s, int i) {
        return (int) (((s.charAt(i) << 5) ^ s.charAt(i + 1)) & (HASH_SIZE - 1));
    }

    /** bigram 重合率粗筛，返回 0~1，用于快速排除无关条目 */
    public static double quick(String a, String b) {
        if (a == null || b == null) {
            return 0;
        }
        int la = a.length() - 1;
        int lb = b.length() - 1;
        if (la < 1 || lb < 1) {
            return a.equals(b) ? 1.0 : 0;
        }
        int[] table = new int[HASH_SIZE];
        for (int i = 0; i < la; i++) {
            table[hash(a, i)]++;
        }
        int hit = 0;
        for (int i = 0; i < lb; i++) {
            int k = hash(b, i);
            if (table[k] > 0) {
                hit++;
            }
        }
        return 2.0 * hit / (la + lb);
    }

    /** LCS 长度归一化打分（Dice 系数），输入已归一化 */
    public static double score(String a, String b) {
        if (a == null || b == null) {
            return 0;
        }
        int la = a.length();
        int lb = b.length();
        if (la == 0 || lb == 0) {
            return 0;
        }
        if (a.equals(b)) {
            return 1.0;
        }
        int[] prev = new int[lb + 1];
        int[] cur = new int[lb + 1];
        for (int i = 1; i <= la; i++) {
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= lb; j++) {
                if (ca == b.charAt(j - 1)) {
                    cur[j] = prev[j - 1] + 1;
                } else {
                    cur[j] = prev[j] > cur[j - 1] ? prev[j] : cur[j - 1];
                }
            }
            int[] t = prev;
            prev = cur;
            cur = t;
            Arrays.fill(cur, 0);
        }
        int lcs = prev[lb];
        return 2.0 * lcs / (la + lb);
    }

    /**
     * 严格包含判断：只有长度接近时才认为两题相同。
     * 避免「下列说法正确的是」把「下列说法正确的是（ ）A…」直接吞成 100% 命中。
     */
    public static boolean containsMatch(String a, String b) {
        if (a == null || b == null || a.length() < 8 || b.length() < 8) {
            return false;
        }
        int min = Math.min(a.length(), b.length());
        int max = Math.max(a.length(), b.length());
        if (max - min > 12 || min * 100 < max * 72) {
            return false;
        }
        return a.contains(b) || b.contains(a);
    }

    /** 在题库中寻找最匹配的一条，统一处理题号、题型消歧与相似题提示 */
    public static MatchResult findBest(List<QuestionBank.Item> all, String rawStem,
                                       String rawFull, String queryType) {
        return findBest(all, rawStem, rawFull, queryType, false);
    }

    /**
     * locked=true 表示题型由用户手动锁定：直接排除异题型条目，而不是只降权。
     * 若排除后一条都没命中（可能是题库自动推断的题型有误），自动退回软匹配兜底。
     */
    public static MatchResult findBest(List<QuestionBank.Item> all, String rawStem,
                                       String rawFull, String queryType, boolean locked) {
        MatchResult r = new MatchResult();
        if (all == null || all.isEmpty()) {
            return r;
        }
        String base = (rawStem != null && rawStem.length() >= 4) ? rawStem : rawFull;
        String nq = cut(norm(stem(base)), 240);
        if (nq.length() < 4) {
            nq = cut(norm(stem(rawFull)), 240);
        }
        if (nq.length() < 4) {
            return r;
        }
        if (queryType == null) {
            queryType = "";
        }
        boolean hard = locked && !queryType.isEmpty();
        int skipped = 0;
        String qOpts = optLetters(rawFull);   // 循环外算一次，避免每条目重复解析
        for (int i = 0; i < all.size(); i++) {
            QuestionBank.Item it = all.get(i);
            if (it.nq == null || it.nq.length() < 2) {
                continue;
            }
            String itnq = cut(it.nq, 240);
            // AI 标准化后的标准题干（去题号、去题型标签），与它比对更精准
            String itnormq = cut(it.normQ, 240);
            boolean typeConflict = isTypeConflict(queryType, it.type, hard);
            double qk = quick(nq, itnq);
            if (itnormq.length() >= 4) {
                double qk2 = quick(nq, itnormq);
                if (qk2 > qk) {
                    qk = qk2;
                }
            }
            if (qk > r.maxQuick) {
                r.maxQuick = qk;
                r.nearQ = it.q;
            }
            if (hard && typeConflict) {
                skipped++;
                continue;
            }
            double qkThreshold = TYPE_MULTI.equals(queryType) ? 0.22 : 0.28;
            if (qk < qkThreshold) {
                continue;
            }
            double s = scoreItem(nq, it, queryType, typeConflict, qOpts);
            if (s > r.best) {
                r.second = r.best;
                r.best = s;
                r.answer = it.a;
                r.question = it.q;
            } else if (s > r.second) {
                r.second = s;
            }
        }
        // 硬过滤过于严格（题库题型推断错了）时退回软匹配，避免漏掉本来存在的题
        if (hard && skipped > 0 && r.best < 0.34) {
            return findBest(all, rawStem, rawFull, queryType, false);
        }
        r.ambiguous = r.best >= 0.55 && (r.best - r.second) < 0.06;
        return r;
    }

    /** 在题库里找前 3 名最匹配的条目，供近似区间时多点对比。每个 MatchResult 只填 best/answer/question。 */
    public static List<MatchResult> findTop3(List<QuestionBank.Item> all, String rawStem,
                                              String rawFull, String queryType, boolean locked) {
        List<MatchResult> results = new ArrayList<MatchResult>();
        if (all == null || all.isEmpty()) {
            return results;
        }
        String base = (rawStem != null && rawStem.length() >= 4) ? rawStem : rawFull;
        String nq = cut(norm(stem(base)), 240);
        if (nq.length() < 4) {
            nq = cut(norm(stem(rawFull)), 240);
        }
        if (nq.length() < 4) {
            return results;
        }
        if (queryType == null) {
            queryType = "";
        }
        boolean hard = locked && !queryType.isEmpty();
        double qkThreshold = TYPE_MULTI.equals(queryType) ? 0.22 : 0.28;

        double[] topScore = {0, 0, 0};
        String[] topAnswer = {null, null, null};
        String[] topQuestion = {null, null, null};
        String qOpts = optLetters(rawFull);   // 循环外算一次，避免每条目重复解析

        for (int i = 0; i < all.size(); i++) {
            QuestionBank.Item it = all.get(i);
            if (it.nq == null || it.nq.length() < 2) {
                continue;
            }
            String itnq = cut(it.nq, 240);
            String itnormq = cut(it.normQ, 240);
            boolean typeConflict = isTypeConflict(queryType, it.type, hard);
            double qk = quick(nq, itnq);
            if (itnormq.length() >= 4) {
                double qk2 = quick(nq, itnormq);
                if (qk2 > qk) {
                    qk = qk2;
                }
            }
            if (qk < qkThreshold) {
                continue;
            }
            if (hard && typeConflict) {
                continue;
            }
            double s = scoreItem(nq, it, queryType, typeConflict, qOpts);
            // 插入到 top3
            for (int rank = 0; rank < 3; rank++) {
                if (s > topScore[rank]) {
                    for (int move = 2; move > rank; move--) {
                        topScore[move] = topScore[move - 1];
                        topAnswer[move] = topAnswer[move - 1];
                        topQuestion[move] = topQuestion[move - 1];
                    }
                    topScore[rank] = s;
                    topAnswer[rank] = it.a;
                    topQuestion[rank] = it.q;
                    break;
                }
            }
        }
        for (int rank = 0; rank < 3; rank++) {
            if (topAnswer[rank] != null) {
                MatchResult mr = new MatchResult();
                mr.best = topScore[rank];
                mr.answer = topAnswer[rank];
                mr.question = topQuestion[rank];
                results.add(mr);
            }
        }
        return results;
    }

    /**
     * 单条目打分：findBest 与 findTop3 共用同一套规则，避免两处漂移
     * （以前 findBest 命中包含匹配会强制 1.0，findTop3 没有，导致候选分与命中分不一致）。
     */
    private static double scoreItem(String nq, QuestionBank.Item it, String queryType,
                                    boolean typeConflict, String qOpts) {
        String itnq = cut(it.nq, 240);
        String itnormq = cut(it.normQ, 240);
        double s;
        boolean normHit = false;
        if (!typeConflict && (containsMatch(nq, itnq)
                || (itnormq.length() >= 8 && containsMatch(nq, itnormq)))) {
            s = 1.0;
            normHit = true;
        } else {
            s = score(nq, itnq);
            if (itnormq.length() >= 8) {
                double s2 = score(nq, itnormq);
                if (s2 > s) {
                    s = s2;
                }
            }
            // 长度覆盖惩罚：开头相同但长度悬殊的两题不能算高分
            double cover = 2.0 * Math.min(nq.length(), itnq.length())
                    / (nq.length() + itnq.length());
            s = 0.75 * s + 0.25 * cover;
            if (typeConflict) {
                s *= 0.20;
            }
        }
        // 多选对多选轻微倾斜：避免被单选条目抢走；
        // 但不能用「×1.15+0.05」把 0.8 的相似多选抬到 0.95，否则真命中 1.0 与它分差 <0.06，
        // 每题都会掉进 ambiguous → AI 二次确认（v1.61 修复）
        if (TYPE_MULTI.equals(queryType) && TYPE_MULTI.equals(it.type)) {
            s = s + (1.0 - s) * 0.08;
        }
        // 选项字母覆盖加分：题库答案字母与查询题目出现的选项字母重叠越多，分越高
        String itOpts = optLetters(it.a);
        if (qOpts != null && qOpts.length() > 0 && itOpts.length() > 0) {
            int hit = 0;
            for (int k = 0; k < itOpts.length(); k++) {
                if (qOpts.indexOf(itOpts.charAt(k)) >= 0) {
                    hit++;
                }
            }
            double optCover = (double) hit / itOpts.length();
            s = Math.min(1.0, s + 0.10 * optCover);
        }
        if (normHit && s < 1.0) {
            s = 1.0;
        }
        return s > 1.0 ? 1.0 : s;
    }

    /** 从文本里提取选项字母 A-H，按出现顺序去重，大写。用于多选选项覆盖加分。 */
    private static String optLetters(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 'A' && ch <= 'H') {
                String u = String.valueOf(ch);
                if (sb.indexOf(u) < 0) {
                    sb.append(u);
                }
            } else if (ch >= 'a' && ch <= 'h') {
                String u = String.valueOf(Character.toUpperCase(ch));
                if (sb.indexOf(u) < 0) {
                    sb.append(u);
                }
            }
        }
        return sb.toString();
    }

    /**
     * 题型冲突判定：
     * - 用户锁定题型（hard）：单选与多选严格分开，冲突即降权/排除
     * - 未锁定：题型是 OCR 文本推断出来的，多选/单选容易互判，同属选择题不算冲突；
     *   只有判断题与选择题之间才算真冲突
     */
    private static boolean isTypeConflict(String queryType, String itemType, boolean hard) {
        if (queryType.isEmpty() || itemType.isEmpty() || typesCompatible(queryType, itemType)) {
            return false;
        }
        if (hard) {
            return true;
        }
        return TYPE_JUDGE.equals(queryType) || TYPE_JUDGE.equals(itemType);
    }

    /** 判断两个题型是否兼容：单选与多选不互斥（同属选择题），但锁定题型时需严格分开；只有与判断题冲突才算真冲突 */
    private static boolean typesCompatible(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        boolean aMulti = TYPE_MULTI.equals(a);
        boolean bMulti = TYPE_MULTI.equals(b);
        // 单选与多选不兼容：锁定单选时不应匹配到多选题，反之亦然
        if (aMulti != bMulti) {
            return false;
        }
        boolean aChoice = TYPE_CHOICE.equals(a) || TYPE_MULTI.equals(a);
        boolean bChoice = TYPE_CHOICE.equals(b) || TYPE_MULTI.equals(b);
        return aChoice && bChoice;
    }

    /**
     * 去掉题干里「内联」的选项（题库常见写法：「题干（ ）。 A、甲 B、乙 C、丙 D、丁」）。
     * 至少发现 2 个选项标记才截断，避免误伤正文里的 A、B 字样；
     * 不剥掉的话题库 nq 会带上选项，和 OCR 截出的纯题干长度差太大，containsMatch 直接判否、Dice 掉到 0.6 左右。
     */
    public static String removeInlineOptions(String q) {
        if (q == null || q.length() == 0) {
            return "";
        }
        return stripInlineOptions(q);
    }

    /** 选项标记：A、 A. A) （A） 等 */
    private static final java.util.regex.Pattern INLINE_OPT = java.util.regex.Pattern.compile(
            "[A-Ha-h]\\s*[、.．)）:：]|[（(]\\s*[A-Ha-h]\\s*[)）]");

    private static boolean inlineBoundary(char c) {
        return Character.isWhitespace(c) || c == '，' || c == ',' || c == '。' || c == '；'
                || c == ';' || c == '、' || c == '）' || c == ')' || c == '】' || c == ']'
                || c == '：' || c == ':';
    }

    private static char optLetterAt(String s, java.util.regex.Matcher m) {
        char c = s.charAt(m.start());
        if (c == '（' || c == '(') {
            for (int i = m.start(); i < m.end(); i++) {
                char x = s.charAt(i);
                if ((x >= 'A' && x <= 'H') || (x >= 'a' && x <= 'h')) {
                    return Character.toUpperCase(x);
                }
            }
            return '?';
        }
        return Character.toUpperCase(c);
    }

    /**
     * 同一行内联选项的起点（第一个选项字母的下标），没有则返回 -1。
     * 判定规则：至少 2 个选项标记；第一个必须紧跟空白/标点（避免「维生素A、D」误判）；
     * 后续选项需字母严格递增，紧贴上一选项内容时必须是紧接着的下一个字母。
     * 例：「题干（ ）。 A、甲 B、乙 C、丙 D、丁」→ 'A' 的下标；「维生素A、D的作用」→ -1。
     */
    public static int inlineOptionStart(String s) {
        if (s == null || s.length() < 6) {
            return -1;
        }
        java.util.regex.Matcher m = INLINE_OPT.matcher(s);
        int first = -1;
        int count = 0;
        int lastLetter = -1;
        while (m.find()) {
            char letter = optLetterAt(s, m);
            if (letter < 'A' || letter > 'H') {
                continue;
            }
            int li = letter - 'A';
            boolean boundary = m.start() > 0 && inlineBoundary(s.charAt(m.start() - 1));
            if (first < 0) {
                // 首个选项标记：必须在行内（不能是行首的选项行），且前面紧跟空白/标点
                if (!boundary || m.start() < 2) {
                    continue;
                }
            } else {
                if (li <= lastLetter) {
                    continue;
                }
                if (!boundary && li != lastLetter + 1) {
                    continue;
                }
            }
            if (first < 0) {
                first = m.start();
            }
            lastLetter = li;
            count++;
        }
        return count >= 2 ? first : -1;
    }

    /**
     * 剥掉同一行里内联的选项，只留前面的题干。
     * 例：「题干（ ）。 A、甲 B、乙 C、丙 D、丁」→「题干（ ）。」；不足 2 个标记或题干过短则原样返回。
     */
    public static String stripInlineOptions(String line) {
        if (line == null) {
            return "";
        }
        int idx = inlineOptionStart(line);
        if (idx < 0) {
            return line;
        }
        String stem = line.substring(0, idx).trim();
        return stem.length() >= 4 ? stem : line;
    }

    /**
     * 题库条目最终题型：答案是多字母（多选）时，表格里写「选择题/单选题」的标签不可信，以答案为准。
     * 否则查询被识别为多选时该条目会被当成异题型惩罚到 0.2 倍，永远命中不了。
     */
    public static String effectiveType(String q, String a, String declared) {
        String t = normalizeType(declared);
        String inferred = typeOf(q, a);
        if (TYPE_CHOICE.equals(t) && TYPE_MULTI.equals(inferred)) {
            return TYPE_MULTI;
        }
        return t.isEmpty() ? inferred : t;
    }

    /** 截掉选项行，只留题干；OCR 把选项一起读出时避免污染题干比对 */
    public static String stem(String s) {
        if (s == null) {
            return "";
        }
        String[] lines = s.split("\n");
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            String t = line.trim();
            if (t.length() == 0) {
                continue;
            }
            if (t.matches("^[A-Ha-h]\\s*[.、．)）:：].*")
                    || t.matches("^[（(]\\s*[A-Ha-h]\\s*[)）].*")) {
                break;
            }
            // OCR 把选项抄在同一行时，剥掉内联选项并停止（后面都是选项）
            String stripped = stripInlineOptions(t);
            if (!stripped.equals(t)) {
                sb.append(stripped).append('\n');
                break;
            }
            sb.append(t).append('\n');
        }
        String r = sb.toString().trim();
        return r.length() > 0 ? r : s;
    }

    /** 截断到指定长度，避免长题干把 DP 表撑得过大 */
    public static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
