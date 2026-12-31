package com.study.quizhelper;

/**
 * 单题判定规则：纯函数、无 Android 依赖，可单测，也可被离线回放工具单独跑（_test/ReplayTool）。
 *
 * 规则：
 * 1) best ≥ 阈值 且 与次高分差 ≥ MARGIN 且 题型不冲突 → 直接采用（DIRECT）
 * 2) 题库近似/歧义/题型冲突（≥ gate 但未到直接采用条件）→ AI 二次确认（AI_COMPARE）
 * 3) 低于 gate → AI 作答（AI_ANSWER）
 * 4) 无答案 → REJECT
 *
 * 只有确认命中（DIRECT 或 AI 确认同题）才允许推进题号；AI 推测不推进。
 */
public final class Decision {

    public static final String DIRECT = "direct";
    public static final String AI_COMPARE = "ai_compare";
    public static final String AI_ANSWER = "ai_answer";
    public static final String REJECT = "reject";

    public static final String R_HIT = "hit";
    public static final String R_AMBIGUOUS = "ambiguous";
    public static final String R_TYPE_CONFLICT = "type_conflict";
    public static final String R_NEAR = "near";
    public static final String R_UNMATCHED = "unmatched";
    public static final String R_NO_ANSWER = "no_answer";

    /** 最高分与次高分的最小差距，低于此值视为歧义，不直接出答案 */
    public static final double MARGIN = 0.06;
    /** 近似区间：阈值下探多少分以内交给 AI 二次确认 */
    public static final double GATE_DROP = 0.20;
    public static final double GATE_FLOOR = 0.34;

    public static final class Result {
        public final String action;
        /** 是否允许推进题号（仅 DIRECT 为 true；AI 确认同题由调用方在确认后推进） */
        public final boolean advance;
        public final String reason;
        public final double best;
        public final double second;

        public Result(String action, boolean advance, String reason, double best, double second) {
            this.action = action;
            this.advance = advance;
            this.reason = reason;
            this.best = best;
            this.second = second;
        }

        @Override
        public String toString() {
            return action + "/" + reason + " advance=" + advance
                    + " best=" + best + " second=" + second;
        }
    }

    private Decision() {
    }

    public static double gateOf(double threshold) {
        return Math.max(GATE_FLOOR, threshold - GATE_DROP);
    }

    /** 题型冲突只认「字母选项 vs 判断（对/错）」；单选与多选同属字母，不视为冲突 */
    public static boolean typeConflict(String queryType, String answerType) {
        String q = queryType == null ? "" : queryType;
        String a = answerType == null ? "" : answerType;
        boolean qJudge = Matcher.TYPE_JUDGE.equals(q);
        boolean aJudge = Matcher.TYPE_JUDGE.equals(a);
        boolean qLetter = Matcher.TYPE_CHOICE.equals(q) || Matcher.TYPE_MULTI.equals(q);
        boolean aLetter = Matcher.TYPE_CHOICE.equals(a) || Matcher.TYPE_MULTI.equals(a);
        return (qJudge && aLetter) || (qLetter && aJudge);
    }

    public static Result decide(double best, double second, double threshold,
                                String answer, String answerType, String queryType) {
        if (answer == null || answer.trim().isEmpty()) {
            return new Result(REJECT, false, R_NO_ANSWER, best, second);
        }
        double t = threshold;
        if (t <= 0) {
            t = 0.50;
        }
        if (t > 0.95) {
            t = 0.95;
        }
        double margin = best - (second > 0 ? second : 0);
        boolean conflict = typeConflict(queryType, answerType);
        if (best >= t) {
            if (conflict) {
                return new Result(AI_COMPARE, false, R_TYPE_CONFLICT, best, second);
            }
            if (margin < MARGIN) {
                return new Result(AI_COMPARE, false, R_AMBIGUOUS, best, second);
            }
            return new Result(DIRECT, true, R_HIT, best, second);
        }
        if (best >= gateOf(t)) {
            return new Result(AI_COMPARE, false, conflict ? R_TYPE_CONFLICT : R_NEAR, best, second);
        }
        return new Result(AI_ANSWER, false, R_UNMATCHED, best, second);
    }

    /**
     * 题号推进规则（v1.38 保守基线 + 必须确认命中）：
     * - 未确认命中：一律不推进（AI 推测、AI 失败、识别失败）
     * - 确认命中且 found == expected 或 expected+1：推进到 found+1（相邻跟随）
     * - 跨多题（found > expected+1）、旧题号（found < expected）、未读到（found ≤ 0）：不推进
     * 不自动跳题是刻意保留的约束：OCR 误读一次就会把后续题号整体带偏，宁可让用户点「题号」重设。
     */
    public static int nextExpected(int expectedNo, int foundNo, boolean confirmed) {
        if (!confirmed) {
            return expectedNo;
        }
        if (foundNo <= 0) {
            return expectedNo;
        }
        if (foundNo == expectedNo || foundNo == expectedNo + 1) {
            return foundNo + 1;
        }
        return expectedNo;
    }
}
