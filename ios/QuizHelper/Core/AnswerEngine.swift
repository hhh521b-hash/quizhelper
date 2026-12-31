import Foundation

/// 一次查题的结果（含“让人核对”的题干原文与匹配信息）
public struct AnswerCard {
    public let confirmed: Bool
    public let answer: String?
    public let source: String
    public let best: Double
    public let second: Double
    public let stem: String
    public let rawText: String
    public let candidates: [(letter: String, score: Double)]

    /// 给快捷指令「显示结果」用的纯文本卡片
    public var cardText: String {
        var lines: [String] = []
        if confirmed, let ans = answer {
            lines.append("【答案】\(ans)")
            lines.append("【来源】\(source)")
        } else {
            lines.append("【未确认命中】\(source)")
            if let c = candidates.first {
                lines.append("【最高候选】\(c.letter)（\(pct(c.score))）")
            }
            for (i, c) in candidates.enumerated() {
                lines.append("  候选\(i + 1)：\(c.letter)  \(pct(c.score))")
            }
        }
        let showStem = stem.count > 60 ? String(stem.prefix(60)) + "…" : stem
        lines.append("【题干】\(showStem)")
        return lines.joined(separator: "\n")
    }

    private func pct(_ v: Double) -> String {
        return String(format: "%.0f%%", v * 100)
    }
}

public enum AnswerEngine {
    /// threshold 默认 0.50（与 Android Prefs 默认一致）
    public static func solve(text: String, bank: [BankItem],
                             lockedType: String? = nil,
                             threshold: Double = 0.50) -> AnswerCard {
        let stemRaw = Matcher.stem(text)
        let inferred = Matcher.typeOf(text)
        let qType = (lockedType?.isEmpty == false) ? lockedType! : inferred
        let r = Matcher.findBest(all: bank, rawStem: stemRaw, rawFull: text,
                                 queryType: qType, locked: lockedType?.isEmpty == false)
        let d = Decision.decide(best: r.best, second: r.second, threshold: threshold,
                                answer: r.answer, answerType: r.bestType, queryType: qType)
        let top3 = Matcher.findTop3(all: bank, rawStem: stemRaw, rawFull: text,
                                    queryType: qType, locked: lockedType?.isEmpty == false)
        let cands: [(letter: String, score: Double)] = top3.map { ($0.answer ?? "", $0.best) }

        if d.action == Decision.DIRECT, let ans = r.answer, !ans.isEmpty {
            let src = String(format: "题库 %.0f%%（次高 %.0f%%）", r.best * 100, r.second * 100)
            return AnswerCard(confirmed: true, answer: ans, source: src,
                              best: r.best, second: r.second, stem: stemRaw,
                              rawText: text, candidates: cands)
        }

        // 非 DIRECT：本地不替用户拍板，把候选与识别题干交回去核对
        let why: String
        switch d.reason {
        case Decision.R_AMBIGUOUS: why = "题库有近似题，分差不足"
        case Decision.R_TYPE_CONFLICT: why = "题型与题库候选冲突"
        case Decision.R_NEAR: why = "近似但未达阈值"
        case Decision.R_NO_ANSWER: why = "候选无答案"
        default: why = "题库未命中"
        }
        let src = String(format: "%@（最高 %.0f%%）", why, r.best * 100)
        return AnswerCard(confirmed: false, answer: nil, source: src,
                          best: r.best, second: r.second, stem: stemRaw,
                          rawText: text, candidates: cands)
    }
}
