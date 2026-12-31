import Foundation

/// 单题判定规则：由 Android 版 Decision.java 1:1 移植，纯函数，可单测。
public enum Decision {
    public static let DIRECT = "direct"
    public static let AI_COMPARE = "ai_compare"
    public static let AI_ANSWER = "ai_answer"
    public static let REJECT = "reject"

    public static let R_HIT = "hit"
    public static let R_AMBIGUOUS = "ambiguous"
    public static let R_TYPE_CONFLICT = "type_conflict"
    public static let R_NEAR = "near"
    public static let R_UNMATCHED = "unmatched"
    public static let R_NO_ANSWER = "no_answer"

    public static let MARGIN = 0.06
    public static let GATE_DROP = 0.20
    public static let GATE_FLOOR = 0.34

    public struct Result {
        public let action: String
        public let advance: Bool
        public let reason: String
        public let best: Double
        public let second: Double
    }

    public static func gateOf(_ threshold: Double) -> Double {
        return max(GATE_FLOOR, threshold - GATE_DROP)
    }

    /// 题型冲突只认「字母选项 vs 判断（对/错）」
    public static func typeConflict(queryType: String?, answerType: String?) -> Bool {
        let q = queryType ?? ""
        let a = answerType ?? ""
        let qJudge = q == Matcher.TYPE_JUDGE
        let aJudge = a == Matcher.TYPE_JUDGE
        let qLetter = q == Matcher.TYPE_CHOICE || q == Matcher.TYPE_MULTI
        let aLetter = a == Matcher.TYPE_CHOICE || a == Matcher.TYPE_MULTI
        return (qJudge && aLetter) || (qLetter && aJudge)
    }

    public static func decide(best: Double, second: Double, threshold: Double,
                              answer: String?, answerType: String?, queryType: String?) -> Result {
        guard let ans = answer, !ans.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return Result(action: REJECT, advance: false, reason: R_NO_ANSWER, best: best, second: second)
        }
        var t = threshold
        if t <= 0 { t = 0.50 }
        if t > 0.95 { t = 0.95 }
        let margin = best - (second > 0 ? second : 0)
        let conflict = typeConflict(queryType: queryType, answerType: answerType)
        if best >= t {
            if conflict {
                return Result(action: AI_COMPARE, advance: false, reason: R_TYPE_CONFLICT, best: best, second: second)
            }
            if margin < MARGIN {
                return Result(action: AI_COMPARE, advance: false, reason: R_AMBIGUOUS, best: best, second: second)
            }
            return Result(action: DIRECT, advance: true, reason: R_HIT, best: best, second: second)
        }
        if best >= gateOf(t) {
            return Result(action: AI_COMPARE, advance: false,
                          reason: conflict ? R_TYPE_CONFLICT : R_NEAR, best: best, second: second)
        }
        return Result(action: AI_ANSWER, advance: false, reason: R_UNMATCHED, best: best, second: second)
    }
}
