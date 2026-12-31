import com.study.quizhelper.ColumnLayout;
import com.study.quizhelper.Decision;
import com.study.quizhelper.Matcher;
import com.study.quizhelper.PromptRules;
import com.study.quizhelper.QuestionBank;
import com.study.quizhelper.QuestionParser;
import java.util.Arrays;
import java.util.List;

public class TestMatcher {
    static int pass = 0, fail = 0;

    static void eq(String name, Object expect, Object actual) {
        if (expect == null ? actual == null : expect.equals(actual)) {
            pass++;
            System.out.println("OK   " + name);
        } else {
            fail++;
            System.out.println("FAIL " + name + " | expect=" + expect + " actual=" + actual);
        }
    }

    public static void main(String[] args) {
        String plain = Matcher.norm("下列说法正确的是");
        eq("题号 1.", plain, Matcher.norm("1. 下列说法正确的是"));
        eq("题号 12、", plain, Matcher.norm("12、下列说法正确的是"));
        eq("题号 (3)", plain, Matcher.norm("(3) 下列说法正确的是"));
        eq("第3题", plain, Matcher.norm("第3题 下列说法正确的是"));
        eq("叠加题型标签", plain, Matcher.norm("12.【单选题】下列说法正确的是"));
        eq("第3题(判断题)叠加", plain, Matcher.norm("第3题 (判断题) 下列说法正确的是"));
        eq("中文大题号", plain, Matcher.norm("三、下列说法正确的是"));
        eq("小节号 1.2", plain, Matcher.norm("1.2 下列说法正确的是"));
        eq("全角题号", plain, Matcher.norm("１．下列说法正确的是"));
        eq("年份不误删", "2024年发生了什么", Matcher.norm("2024年发生了什么"));

        eq("题型-单选标签", Matcher.TYPE_CHOICE,
                Matcher.typeOf("12.【单选题】下列说法正确的是\nA.甲\nB.乙"));
        eq("题型-判断标签", Matcher.TYPE_JUDGE,
                Matcher.typeOf("5. (判断题) 地球是圆的"));
        eq("题型-靠选项", Matcher.TYPE_CHOICE,
                Matcher.typeOf("1. 下列说法正确的是\nA、甲\nB、乙\nC、丙\nD、丁"));
        eq("题型-判断指令", Matcher.TYPE_JUDGE,
                Matcher.typeOf("8. 地球是圆的，是否正确？"));
        eq("题型-靠答案A", Matcher.TYPE_CHOICE, Matcher.typeOf("下列说法正确的是", "A"));
        eq("题型-靠答案对", Matcher.TYPE_JUDGE, Matcher.typeOf("下列说法正确的是", "对"));
        eq("题型-说法-correct不一刀切", "", Matcher.typeOf("下列说法正确的是（ ）"));

        eq("严格包含-短不吞长", false,
                Matcher.containsMatch(Matcher.norm("下列说法正确的是"),
                        Matcher.norm("下列说法正确的是（ ）A甲B乙C丙D丁")));
        eq("严格包含-仅题号差异", true,
                Matcher.containsMatch(Matcher.norm("1. 下列说法正确的是"),
                        Matcher.norm("下列说法正确的是")));

        List<QuestionBank.Item> bank = Arrays.asList(
                new QuestionBank.Item("下列说法正确的是（ ）", "A",
                        Matcher.norm("下列说法正确的是（ ）")),
                new QuestionBank.Item("下列说法正确的是", "对",
                        Matcher.norm("下列说法正确的是")),
                new QuestionBank.Item("地球是圆的", "对",
                        Matcher.norm("地球是圆的")),
                new QuestionBank.Item("下列关于细胞结构的说法错误的是（ ）", "C",
                        Matcher.norm("下列关于细胞结构的说法错误的是（ ）"))
        );

        String choiceQ = "15.【单选题】下列说法正确的是（ ）\nA.甲\nB.乙\nC.丙\nD.丁";
        Matcher.MatchResult r1 = Matcher.findBest(bank, choiceQ, choiceQ, Matcher.typeOf(choiceQ));
        eq("单选不误判为判断", "A", r1.answer);

        String judgeQ = "6.(判断题)下列说法正确的是";
        Matcher.MatchResult r2 = Matcher.findBest(bank, judgeQ, judgeQ, Matcher.typeOf(judgeQ));
        eq("判断不误判为单选", "对", r2.answer);

        String withNum = "7. 下列关于细胞结构的说法错误的是（ ）\nA.甲\nB.乙";
        Matcher.MatchResult r3 = Matcher.findBest(bank, withNum, withNum, Matcher.typeOf(withNum));
        eq("带题号精确命中", "C", r3.answer);

        // 核心场景：题库题号与答题页题号必然不同
        List<QuestionBank.Item> diffNumBank = Arrays.asList(
                new QuestionBank.Item("3. 下列说法正确的是（ ）", "A",
                        Matcher.norm("3. 下列说法正确的是（ ）")),
                new QuestionBank.Item("28. 地球是圆的", "对",
                        Matcher.norm("28. 地球是圆的"))
        );
        String examQ = "15.【单选题】下列说法正确的是（ ）\nA.甲\nB.乙";
        Matcher.MatchResult r4 = Matcher.findBest(diffNumBank, examQ, examQ, Matcher.typeOf(examQ));
        eq("题库3题号 vs 答题15题号", "A", r4.answer);
        eq("跨题号得分应为满分", 1.0, r4.best);

        String examJudge = "4.(判断题)地球是圆的";
        Matcher.MatchResult r5 = Matcher.findBest(diffNumBank, examJudge, examJudge, Matcher.typeOf(examJudge));
        eq("题库28题号 vs 答题4题号", "对", r5.answer);
        eq("跨题号判断得分应为满分", 1.0, r5.best);

        // ===== 表格题型列与锁定模式 =====
        eq("题型归一-单选题", Matcher.TYPE_CHOICE, Matcher.normalizeType("单选题"));
        eq("题型归一-多选题", Matcher.TYPE_MULTI, Matcher.normalizeType("多选题"));
        eq("题型归一-不定项", Matcher.TYPE_MULTI, Matcher.normalizeType("不定项选择题"));
        eq("题型归一-判断题", Matcher.TYPE_JUDGE, Matcher.normalizeType("判断题"));
        eq("题型归一-填空不消歧", "", Matcher.normalizeType("填空题"));

        // 多选题型判断
        eq("题型-答案AD多选", Matcher.TYPE_MULTI,
                Matcher.typeOf("下列说法正确的是", "AD"));
        eq("题型-答案A/D多选", Matcher.TYPE_MULTI,
                Matcher.typeOf("下列说法正确的是", "A/D"));
        eq("题型-答案单字母单选", Matcher.TYPE_CHOICE,
                Matcher.typeOf("下列说法正确的是", "A"));

        List<QuestionBank.Item> typedBank = Arrays.asList(
                new QuestionBank.Item("15. 细胞是生命活动的基本单位（ ）", "B",
                        Matcher.norm("细胞是生命活动的基本单位（ ）"), "单选题"),
                new QuestionBank.Item("16. 细胞是生命活动的基本单位", "对",
                        Matcher.norm("细胞是生命活动的基本单位"), "判断题")
        );
        // 题干开头被截断导致自动识别不到题型时，用户锁定题型应直接定到正确那条
        String ambiguousStem = "37. 细胞是生命活动的基本单位";
        Matcher.MatchResult rLockJudge = Matcher.findBest(typedBank, ambiguousStem, ambiguousStem,
                Matcher.TYPE_JUDGE, true);
        eq("锁定判断命中判断条目", "对", rLockJudge.answer);
        Matcher.MatchResult rLockChoice = Matcher.findBest(typedBank, ambiguousStem, ambiguousStem,
                Matcher.TYPE_CHOICE, true);
        eq("锁定单选命中选择条目", "B", rLockChoice.answer);

        // 表格导入保留题型列
        byte[] tsv = ("题型\t题目\t答案\n单选题\t下列关于细胞结构的说法（ ）\tA\n判断题\t地球是圆的\t对\n")
                .getBytes(java.nio.charset.Charset.forName("UTF-8"));
        try {
            List<QuestionParser.Row> rows = QuestionParser.parse(tsv);
            eq("TSV 行数", 2, rows.size());
            eq("TSV 题型列-单选", Matcher.TYPE_CHOICE, rows.get(0).type);
            eq("TSV 题型列-判断", Matcher.TYPE_JUDGE, rows.get(1).type);
        } catch (Exception e) {
            eq("TSV 解析异常", "none", e.toString());
        }

        java.util.List<String[]> matrix = Arrays.asList(
                new String[]{"序号", "题型", "题目", "答案"},
                new String[]{"1", "单选题", "细胞结构正确的是（ ）", "A"},
                new String[]{"2", "判断题", "地球是圆的", "对"}
        );
        ColumnLayout layout = ColumnLayout.detect(matrix);
        eq("表头识别题型列", 1, layout.typeCol);
        eq("表头识别题目列", 2, layout.qCol);
        eq("表头识别答案列", 3, layout.aCol);

        // ===== 多选题匹配专项 =====
        List<QuestionBank.Item> multiBank = Arrays.asList(
                new QuestionBank.Item("下列关于光合作用的说法正确的是（ ）", "AD",
                        Matcher.norm("下列关于光合作用的说法正确的是（ ）"), "多选题"),
                new QuestionBank.Item("光合作用产生氧气", "对",
                        Matcher.norm("光合作用产生氧气"), "判断题"),
                new QuestionBank.Item("叶绿体进行光合作用", "A",
                        Matcher.norm("叶绿体进行光合作用"), "单选题")
        );

        // 答题页是多选，题库也是多选，题号不同
        String examMulti = "22.【多选题】下列关于光合作用的说法正确的是（ ）\nA.产生氧气\nB.吸收二氧化碳\nC.产生葡萄糖\nD.发生在线粒体";
        Matcher.MatchResult rm = Matcher.findBest(multiBank, examMulti, examMulti,
                Matcher.typeOf(examMulti));
        eq("多选题精确命中多选条目", "AD", rm.answer);
        eq("多选题得分应为满分", 1.0, rm.best);

        // 自动模式下：单选锁定不应把多选条目硬挡掉（choice 与 multi 兼容）
        Matcher.MatchResult rmAuto = Matcher.findBest(multiBank, examMulti, examMulti,
                Matcher.TYPE_CHOICE, false);
        eq("自动模式单选查询也能命中多选条目", "AD", rmAuto.answer);

        // 锁定多选时，单选条目应被兼容（不硬冲突）
        Matcher.MatchResult rmLockMulti = Matcher.findBest(multiBank, examMulti, examMulti,
                Matcher.TYPE_MULTI, true);
        eq("锁定多选命中多选条目", "AD", rmLockMulti.answer);

        // ===== 多选「比对不出」专项：题库题型列误写「选择题」，答案是 ABCD =====
        String multiQ = "监管部门监督检查方式可以采用（    ）。 A、暗访调查 B、随机抽查 C、异地交叉检查 D、专项检查";
        QuestionBank.Item badLabel = new QuestionBank.Item(multiQ, "ABCD",
                Matcher.norm(multiQ), "选择题");
        eq("答案多字母时题型以答案为准（标签写选择题也要判为多选）",
                Matcher.TYPE_MULTI, badLabel.type);

        List<QuestionBank.Item> misBank = Arrays.asList(
                badLabel,
                new QuestionBank.Item("监管部门监督检查的方式包括（ ）", "ABC",
                        Matcher.norm("监管部门监督检查的方式包括（ ）"), "多选题"),
                new QuestionBank.Item("生产经营单位应当建立什么制度", "A",
                        Matcher.norm("生产经营单位应当建立什么制度"), "单选题")
        );
        String ocrMulti = "92.【多选题】监管部门监督检查方式可以采用（ ）。\nA、暗访调查\nB、随机抽查\nC、异地交叉检查\nD、专项检查";
        Matcher.MatchResult rmBad = Matcher.findBest(misBank, ocrMulti, ocrMulti,
                Matcher.typeOf(ocrMulti), false);
        eq("误标条目的多选题仍能命中", "ABCD", rmBad.answer);
        eq("误标条目的多选题得分过阈值", true, rmBad.best >= 0.55);

        // 未锁定题型：单选查询不应把多选条目打成 0.2 折
        Matcher.MatchResult rmChoiceAuto = Matcher.findBest(misBank, ocrMulti, ocrMulti,
                Matcher.TYPE_CHOICE, false);
        eq("未锁定单选查询不被异题型惩罚掉", "ABCD", rmChoiceAuto.answer);
        eq("未锁定单选查询分数仍过阈值", true, rmChoiceAuto.best >= 0.55);

        // 锁定时仍要严格分开（保持题型消歧能力）
        Matcher.MatchResult rmLockedChoice = Matcher.findBest(misBank,
                "下列说法正确的是（ ）\nA.甲\nB.乙", "下列说法正确的是（ ）\nA.甲\nB.乙",
                Matcher.TYPE_CHOICE, true);
        eq("锁定单选仍排除多选条目", false, "ABCD".equals(rmLockedChoice.answer));

        // ===== v1.61：OCR 把选项抄在同一行（内联选项）=====
        String inlineQ = "监管部门监督检查方式可以采用（ ）。 A、暗访调查 B、随机抽查 C、异地交叉检查 D、专项检查";
        eq("内联选项剥离只剩题干", "监管部门监督检查方式可以采用（ ）。",
                Matcher.stripInlineOptions(inlineQ));
        eq("内联选项起点是 A 的位置", inlineQ.indexOf('A'), Matcher.inlineOptionStart(inlineQ));
        eq("正文维生素A、D不误判为选项", -1, Matcher.inlineOptionStart("维生素A、D属于脂溶性维生素"));
        eq("内联括号选项剥离", "关于光合作用的说法正确的是（ ）",
                Matcher.stripInlineOptions("关于光合作用的说法正确的是（ ）（A）产生氧气（B）吸收二氧化碳"));
        eq("stem 剥掉行内选项", "监管部门监督检查方式可以采用（ ）。", Matcher.stem(inlineQ));
        eq("题型-行内选项推断为选择题", Matcher.TYPE_CHOICE,
                Matcher.typeOf("22. 监管部门监督检查方式可以采用（ ）。 A、暗访调查 B、随机抽查 C、异地交叉检查 D、专项检查"));

        // 行内选项 OCR 文本 + 近似干扰项：题干剥干净后应满分直达，不再掉到 0.6x 靠阈值硬过
        List<QuestionBank.Item> inlineBank = Arrays.asList(
                new QuestionBank.Item("监管部门监督检查方式可以采用（ ）。", "ABCD",
                        Matcher.norm("监管部门监督检查方式可以采用（ ）。"), "选择题"),
                new QuestionBank.Item("监管部门监督检查的方式包括（ ）", "ABC",
                        Matcher.norm("监管部门监督检查的方式包括（ ）"), "多选题"),
                new QuestionBank.Item("生产经营单位应当建立什么制度", "A",
                        Matcher.norm("生产经营单位应当建立什么制度"), "单选题")
        );
        String ocrInline = "22.【多选题】监管部门监督检查方式可以采用（ ）。 A、暗访调查 B、随机抽查 C、异地交叉检查 D、专项检查";
        String ocrStem = Matcher.stem(ocrInline);
        String ocrType = Matcher.typeOf(ocrInline);
        Matcher.MatchResult rInline = Matcher.findBest(inlineBank, ocrStem, ocrInline, ocrType, false);
        eq("行内选项OCR命中多选条目", "ABCD", rInline.answer);
        eq("行内选项OCR得分接近满分", true, rInline.best >= 0.95);
        Decision.Result dInline = Decision.decide(rInline.best, rInline.second, 0.50,
                rInline.answer, Matcher.typeOf("", rInline.answer), ocrType);
        eq("行内选项OCR直接采用", Decision.DIRECT, dInline.action);

        // ===== v1.61：AI 兜底的多选提示 =====
        eq("OCR提示-多选要求逐行照抄", true,
                PromptRules.ocrHint(Matcher.TYPE_MULTI).contains("多选题")
                        && PromptRules.ocrHint(Matcher.TYPE_MULTI).contains("单独一行"));
        eq("答题规则-多选要求全部正确字母", true,
                PromptRules.answerRule(Matcher.TYPE_MULTI).contains("全部正确选项字母")
                        && PromptRules.answerRule(Matcher.TYPE_MULTI).contains("禁止只输出一个字母"));
        eq("答题规则-通用规则覆盖多选", true,
                PromptRules.answerRule("").contains("多选题"));
        eq("答题规则-判断不混入多选", false,
                PromptRules.answerRule(Matcher.TYPE_JUDGE).contains("多选"));

        System.out.println("\nPASS=" + pass + " FAIL=" + fail);
        if (fail > 0) System.exit(1);
    }
}
