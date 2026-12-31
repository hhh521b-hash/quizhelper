package com.study.quizhelper;
public class QnoTest {
    public static void main(String[] a) {
        String[] samples = {
            "1. 下列关于细胞结构的说法，正确的是？\nA. 细胞膜",
            "12、下列说法正确的是（ ）",
            "第 3 题 以下哪一项不属于…",
            "（7）判断题： DNA 只存在于细胞核中",
            "1/20 单选题 光合作用的主要场所是",
            "【单选题】5. 关于酶的特性",
            "１．全角题号测试正文",
            "题号：18 光合作用…",
            "Q3: Which one is correct?",
            "第 4 题\n下列关于细胞的说法",
            "12\n\n下列关于细胞的说法",
            "12",
            "1.5分 这是成绩不是题号",
            "01:23",
            "2026年考试说明",
            "A. 选项一\nB. 选项二"
        };
        for (String s : samples) System.out.println(QuestionNo.of(s) + " <= " + s.replace("\n", " / "));
    }
}
