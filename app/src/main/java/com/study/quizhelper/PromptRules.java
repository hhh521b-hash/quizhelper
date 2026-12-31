package com.study.quizhelper;

/**
 * 提示词规则：按题型生成 OCR 追加提示与作答格式约束。
 * 纯函数、无 Android 依赖，便于单测（见 _test/TestMatcher）。
 */
public final class PromptRules {

    private PromptRules() {
    }

    /** 视觉 OCR 提示词后缀：hintType 为用户锁定/推断的题型（"" / choice / multi / judge） */
    public static String ocrHint(String hintType) {
        if (Matcher.TYPE_JUDGE.equals(hintType)) {
            return "\n⑥已确认本题是判断题，只照抄判断句与「对/错」等原文选项，不要凭空补写 A/B/C/D 选项。";
        }
        if (Matcher.TYPE_MULTI.equals(hintType)) {
            return "\n⑥已确认本题是多选题，完整照抄题干和全部 A/B/C/D 选项，每个选项单独一行，"
                    + "不要把选项合并到题干同一行。";
        }
        if (Matcher.TYPE_CHOICE.equals(hintType)) {
            return "\n⑥已确认本题是选择题，完整照抄题干及 A/B/C/D 选项，每个选项单独一行，不要把它当成判断题。";
        }
        return "";
    }

    /** 作答格式规则：多选必须给全部正确字母，禁止只给一个 */
    public static String answerRule(String hintType) {
        if (Matcher.TYPE_JUDGE.equals(hintType)) {
            return "判断题只输出「对」或「错」一个字，禁止输出 A/B/C/D 字母。";
        }
        if (Matcher.TYPE_MULTI.equals(hintType)) {
            return "多选题第一行只输出全部正确选项字母，按字母顺序连写（如 ABD），"
                    + "禁止只输出一个字母、禁止加分隔符；第二行可写所选选项内容；禁止输出「对」或「错」。";
        }
        if (Matcher.TYPE_CHOICE.equals(hintType)) {
            return "单选题第一行只输出唯一正确答案字母（如 B），第二行可写选项内容，"
                    + "禁止输出「对」或「错」、禁止输出多个字母。";
        }
        return "判断题答「对」或「错」；选择题第一行给答案字母（多选题必须给全部正确字母，如 ABD，"
                + "禁止只给一个字母）；填空/简答给要点，三行以内。";
    }
}
