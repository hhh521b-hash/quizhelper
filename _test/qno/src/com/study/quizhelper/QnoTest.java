package com.study.quizhelper;

/**
 * QuestionNo 提取规则回归测试：断言式，失败以非 0 退出码让 build.sh 直接中断。
 * 直接编译主源码里的 QuestionNo（不再保留 _test 下的副本，避免两份代码漂移）。
 */
public class QnoTest {

    private static int pass = 0;
    private static int fail = 0;

    private static void eq(String name, int expect, int actual) {
        if (expect == actual) {
            pass++;
        } else {
            fail++;
            System.out.println("FAIL " + name + " expect=" + expect + " actual=" + actual);
        }
    }

    public static void main(String[] a) {
        // 标准格式必须能读到题号
        eq("1. 题干", 1, QuestionNo.of("1. 下列关于细胞结构的说法，正确的是？\nA. 细胞膜"));
        eq("12、题干", 12, QuestionNo.of("12、下列说法正确的是（ ）"));
        eq("第 3 题", 3, QuestionNo.of("第 3 题 以下哪一项不属于…"));
        eq("（7）判断题", 7, QuestionNo.of("（7）判断题： DNA 只存在于细胞核中"));
        eq("1/20 单选题", 1, QuestionNo.of("1/20 单选题 光合作用的主要场所是"));
        eq("【单选题】5.", 5, QuestionNo.of("【单选题】5. 关于酶的特性"));
        eq("全角 １．", 1, QuestionNo.of("１．全角题号测试正文"));
        eq("题号：18", 18, QuestionNo.of("题号：18 光合作用…"));
        eq("Q3:", 3, QuestionNo.of("Q3: Which one is correct?"));
        eq("第 4 题换行题干", 4, QuestionNo.of("第 4 题\n下列关于细胞的说法"));

        // 误判防线：这些都不能被当成题号
        eq("孤立数字行（已知限制：返回 -1）", -1, QuestionNo.of("12\n\n下列关于细胞的说法"));
        eq("纯数字", -1, QuestionNo.of("12"));
        eq("1.5 分不是题号", -1, QuestionNo.of("1.5分 这是成绩不是题号"));
        eq("时间 01:23", -1, QuestionNo.of("01:23"));
        eq("年份 2026年", -1, QuestionNo.of("2026年考试说明"));
        eq("选项行 A. B.", -1, QuestionNo.of("A. 选项一\nB. 选项二"));

        // 每个样本的期望值都来自运行结果核对，不再只打印
        System.out.println("QnoTest PASS=" + pass + " FAIL=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}
