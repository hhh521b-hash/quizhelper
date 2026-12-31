import com.study.quizhelper.Decision;

/**
 * Decision 规则单测：覆盖正常路径 + 旧缺陷回归 + 「不建议做」的反面用例。
 * 无 JUnit，纯 main 断言，失败 exit 1，供 build.sh 当作构建闸门。
 */
public class DecisionTest {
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

    static void ok(String name, boolean cond) {
        if (cond) {
            pass++;
            System.out.println("OK   " + name);
        } else {
            fail++;
            System.out.println("FAIL " + name);
        }
    }

    public static void main(String[] args) {
        // ===== 1. 直接采用 =====
        Decision.Result r = Decision.decide(0.92, 0.40, 0.50, "B", "choice", "choice");
        eq("高置信+差距够+题型一致 -> 直接采用", Decision.DIRECT, r.action);
        ok("直接采用允许推进题号", r.advance);

        // 单选答案字母含多个（多选）不视为冲突
        r = Decision.decide(0.99, 0.30, 0.50, "ABC", "multi", "choice");
        eq("多选字母答案在单选题型下不冲突", Decision.DIRECT, r.action);

        // ===== 2. 歧义：分数高但与次高分太接近，不得直接出答案（旧缺陷回归） =====
        r = Decision.decide(0.60, 0.57, 0.50, "A", "choice", "choice");
        eq("与次高分差 0.03 < 0.06 -> 交 AI 确认，不直接出答案", Decision.AI_COMPARE, r.action);
        eq("歧义原因", Decision.R_AMBIGUOUS, r.reason);
        ok("歧义不允许推进题号", !r.advance);

        // ===== 3. 题型冲突：判断题却给出字母答案 =====
        r = Decision.decide(0.95, 0.30, 0.50, "A", "choice", "judge");
        eq("判断题型+字母答案 -> 题型冲突，交 AI 确认", Decision.AI_COMPARE, r.action);
        eq("冲突原因", Decision.R_TYPE_CONFLICT, r.reason);

        // ===== 4. 近似区间：高于 gate 但低于阈值 =====
        r = Decision.decide(0.42, 0.20, 0.50, "A", "choice", "choice");
        eq("0.42 在近似区间 -> AI 确认", Decision.AI_COMPARE, r.action);
        eq("近似原因", Decision.R_NEAR, r.reason);

        // ===== 5. 未命中：低于 gate -> AI 作答，且绝不推进题号 =====
        r = Decision.decide(0.20, 0.10, 0.50, "A", "choice", "choice");
        eq("0.20 低于 gate -> AI 作答", Decision.AI_ANSWER, r.action);
        ok("AI 作答不推进题号", !r.advance);

        // ===== 6. 无答案 =====
        r = Decision.decide(0.90, 0.10, 0.50, null, "", "choice");
        eq("无答案 -> REJECT", Decision.REJECT, r.action);
        ok("无答案不推进题号", !r.advance);
        r = Decision.decide(0.90, 0.10, 0.50, "  ", "", "choice");
        eq("空白答案 -> REJECT", Decision.REJECT, r.action);

        // ===== 7. 阈值边界 =====
        r = Decision.decide(0.50, 0.20, 0.50, "A", "choice", "choice");
        eq("正好等于阈值 -> 直接采用", Decision.DIRECT, r.action);
        r = Decision.decide(0.499, 0.20, 0.50, "A", "choice", "choice");
        eq("低于阈值 -> 不再是直接采用", Decision.AI_COMPARE, r.action);

        // ===== 8. 题号推进规则 =====
        eq("确认命中且题号等于期望 -> 推进", 2, Decision.nextExpected(1, 1, true));
        eq("确认命中且相邻下一题 -> 跟随推进到 4", 4, Decision.nextExpected(2, 3, true));
        eq("确认命中但题号跨越多个 -> 不自动跳", 1, Decision.nextExpected(1, 5, true));
        eq("确认命中但读到旧题号 -> 不推进且不回退", 5, Decision.nextExpected(5, 3, true));
        eq("确认命中但没读到题号 -> 不推进", 3, Decision.nextExpected(3, -1, true));
        eq("未确认命中（AI 推测）-> 不推进", 1, Decision.nextExpected(1, 1, false));
        eq("未确认命中（AI 失败）-> 不推进", 4, Decision.nextExpected(4, 4, false));

        // ===== 9. 「不建议做」的反面验证：把被否掉的方案跑一遍，确认它确实会出问题 =====
        // 9a. 若允许「没确认命中（AI 推测）也推进题号」：
        //     一旦 AI 把第 1 题认错/推测错，后续都从第 2 题开始对，整卷错位。
        //     现行规则把这种情况锁住：未确认 → 保持 1。
        eq("反面验证：允许 AI 推测推进会把题号带到 2", 2, looseAdvancePolicy(1, 1));
        eq("反面验证：现行规则未确认不推进，保持 1", 1, Decision.nextExpected(1, 1, false));

        // 9b. 若允许「跨多题自动跳」：expected=1 读到 5 会直接跳到 6。
        //     若 OCR 把第 3 题误读成 5，之后每道题都错位；现行规则保持 1。
        eq("反面验证：跨多题自动跳会把题号带到 6", 6, autoJumpPolicy(1, 5));
        eq("反面验证：现行规则跨多题不跳，保持 1", 1, Decision.nextExpected(1, 5, true));

        // 9c. 若只看阈值不看差距：0.55/0.54 会被当成 100% 命中直接出答案。
        //     现行规则必须有 0.06 差距，否则交给 AI 确认。
        Decision.Result noMargin = Decision.decide(0.55, 0.54, 0.50, "A", "choice", "choice");
        ok("反面验证：阈值附近无差距不会被当成直接命中", !Decision.DIRECT.equals(noMargin.action));

        System.out.println("\nPASS=" + pass + " FAIL=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }

    /** 被否决的方案 A：不管是否确认命中，读到题号就推进（仅用于反面验证） */
    private static int looseAdvancePolicy(int expected, int found) {
        return found + 1;
    }

    /** 被否决的方案 B：只要读到题号就自动跳到该题号后（仅用于反面验证） */
    private static int autoJumpPolicy(int expected, int found) {
        return found + 1;
    }
}
