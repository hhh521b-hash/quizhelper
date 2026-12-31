import Foundation

// 由 Android 版 Matcher.java 1:1 移植（v1.60 打分规则）。
// 纯 Foundation，无 UIKit 依赖，便于单测与复用。

public struct MatchResult {
    public var best: Double = 0
    public var second: Double = 0
    public var answer: String? = nil
    public var question: String? = nil
    public var nearQ: String? = nil
    public var bestType: String = ""
    public var maxQuick: Double = 0
    public var ambiguous = false
}

public enum Matcher {
    public static let TYPE_CHOICE = "choice"
    public static let TYPE_MULTI = "multi"
    public static let TYPE_JUDGE = "judge"

    private static let HASH_SIZE = 1024

    // MARK: - 正则工具

    private static func drop(_ s: String, _ pattern: String) -> String {
        guard let re = try? NSRegularExpression(pattern: pattern) else { return s }
        let len = (s as NSString).length
        return re.stringByReplacingMatches(in: s, range: NSRange(location: 0, length: len), withTemplate: "")
    }

    private static func fullMatch(_ s: String, _ pattern: String) -> Bool {
        guard let re = try? NSRegularExpression(pattern: pattern) else { return false }
        let len = (s as NSString).length
        return re.firstMatch(in: s, range: NSRange(location: 0, length: len)) != nil
    }

    // MARK: - 归一化

    public static func toHalfWidth(_ s: String) -> String {
        var out = ""
        for u in s.unicodeScalars {
            let v = u.value
            if v >= 0xFF01 && v <= 0xFF5E {
                if let sc = UnicodeScalar(v - 0xFEE0) { out.unicodeScalars.append(sc) }
            } else if v == 0x3000 {
                out.append(" ")
            } else {
                out.unicodeScalars.append(u)
            }
        }
        return out
    }

    /// 剥离题号与题型标签（在保留标点的文本上执行，必须先于去标点）
    public static func stripPrefix(_ s: String) -> String {
        var r = toHalfWidth(s.replacingOccurrences(of: "\u{FEFF}", with: ""))
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let patterns = [
            "^[\\s]*第[0-9一二三四五六七八九十百零〇]{1,4}[题小大][.、:：)]?\\s*",
            "^[\\s]*[\\(\\[【]?\\s*(?:不定项选择题|单项选择题|多项选择题|多选题|单选题|判断题|填空题|选择题|简答题|计算题|论述题|名词解释|案例分析)\\s*[\\)\\]】]?\\s*[:：.、]?\\s*",
            "^[\\s]*[0-9]{1,2}[.-][0-9]{1,2}\\s*[.、:：)]?\\s*",
            "^[\\s]*[(]?[0-9]{1,3}[)]\\s*[.、:：)]?\\s*",
            "^[\\s]*[0-9]{1,3}\\s*[.、:：)]\\s*",
            "^[\\s]*[一二三四五六七八九十]{1,3}[、.]\\s*"
        ]
        for _ in 0..<5 {
            let before = r
            for p in patterns { r = drop(r, p) }
            if r == before { break }
        }
        return r.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// 归一化：剥离前缀 → 全角转半角 → 转小写 → 只留字母数字
    public static func norm(_ s: String?) -> String {
        guard let s = s else { return "" }
        let r = stripPrefix(s)
        var out = ""
        for u in r.unicodeScalars {
            var v = u.value
            if v >= 0xFF01 && v <= 0xFF5E { v -= 0xFEE0 } else if v == 0x3000 { v = 0x20 }
            if v >= 65 && v <= 90 { v += 32 }
            guard let sc = UnicodeScalar(v) else { continue }
            if sc.properties.isAlphabetic || CharacterSet.decimalDigits.contains(sc) {
                out.unicodeScalars.append(sc)
            }
        }
        return out
    }

    // MARK: - 题型

    private static func isJudgeAnswer(_ x: String) -> Bool {
        if fullMatch(x, "^[对错√×✓✗TtFf]$") { return true }
        if x == "正确" || x == "错误" { return true }
        let low = x.lowercased()
        return low == "true" || low == "false"
    }

    /// 由题干推断题型
    public static func typeOf(_ q: String?) -> String {
        guard let q = q else { return "" }
        let t = q.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "　", with: " ")
        let head = t.count > 60 ? String(t.prefix(60)) : t
        if head.contains("判断题") { return TYPE_JUDGE }
        if head.contains("不定项") || head.contains("多选题") || head.contains("多项选择") { return TYPE_MULTI }
        if head.contains("单选题") || head.contains("选择题") { return TYPE_CHOICE }
        if head.contains("填空题") || head.contains("简答题") { return "" }

        var opt = 0
        for line in t.components(separatedBy: "\n") {
            let x = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if fullMatch(x, "^[A-Ha-h]\\s*[.、．)）:：].*")
                || fullMatch(x, "^[（(]\\s*[A-Ha-h]\\s*[)）].*") {
                opt += 1
            }
        }
        if opt >= 2 || inlineOptionStart(t) >= 0 { return TYPE_CHOICE }

        let judgeCues = ["判断正误", "是否正确", "判断下列", "对的打", "正确的打", "错误的打", "填「对」", "填“对”"]
        for c in judgeCues where t.contains(c) { return TYPE_JUDGE }
        if isJudgeAnswer(t) { return TYPE_JUDGE }
        return ""
    }

    /// 题干 + 答案联合推断题型
    public static func typeOf(_ q: String?, _ a: String?) -> String {
        let t = typeOf(q)
        if !t.isEmpty {
            if t == TYPE_CHOICE, let a = a, fullMatch(a, ".*[A-Ha-h].*[A-Ha-h].*") {
                return TYPE_MULTI
            }
            return t
        }
        guard let a = a else { return "" }
        let x = drop(a.trimmingCharacters(in: .whitespacesAndNewlines), "^[（(]|[)）]$")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if fullMatch(x, "^[A-Ha-h]$") { return TYPE_CHOICE }
        if fullMatch(x, ".*[A-Ha-h].*[A-Ha-h].*") { return TYPE_MULTI }
        if isJudgeAnswer(x) { return TYPE_JUDGE }
        return ""
    }

    /// 把表格题型列或题型标签归一为 choice / multi / judge / ""
    public static func normalizeType(_ s: String?) -> String {
        guard let s = s else { return "" }
        var v = ""
        for ch in s {
            if ch.isWhitespace { continue }
            if "()（）[]【】:：.、·".contains(ch) { continue }
            v.append(ch)
        }
        if v.isEmpty { return "" }
        let low = v.lowercased()
        if v.contains("判断") || v.contains("对错") || v.contains("是非")
            || low == "judge" || low == "truefalse" {
            return TYPE_JUDGE
        }
        if v.contains("不定项") || v.contains("多项选择") || v.contains("多选")
            || low == "multi" || low == "multiple" {
            return TYPE_MULTI
        }
        if v.contains("单选") || v.contains("选择") || low == "single" || low == "choice" {
            return TYPE_CHOICE
        }
        return ""
    }

    /// 题库条目最终题型：答案多字母时，声明为「选择题/单选题」的标签不可信
    public static func effectiveType(q: String, a: String, declared: String) -> String {
        let t = normalizeType(declared)
        let inferred = typeOf(q, a)
        if t == TYPE_CHOICE && inferred == TYPE_MULTI { return TYPE_MULTI }
        return t.isEmpty ? inferred : t
    }

    // MARK: - 粗筛与打分

    private static func hash(_ arr: [UInt16], _ i: Int) -> Int {
        ((Int(arr[i]) << 5) ^ Int(arr[i + 1])) & (HASH_SIZE - 1)
    }

    /// bigram 重合率粗筛（保留 Java 版原样行为）
    public static func quick(_ a: String?, _ b: String?) -> Double {
        guard let a = a, let b = b else { return 0 }
        let au = Array(a.utf16), bu = Array(b.utf16)
        let la = au.count - 1, lb = bu.count - 1
        if la < 1 || lb < 1 { return a == b ? 1.0 : 0 }
        var table = [Int](repeating: 0, count: HASH_SIZE)
        for i in 0..<la { table[hash(au, i)] += 1 }
        var hit = 0
        for i in 0..<lb {
            let k = hash(bu, i)
            if table[k] > 0 { hit += 1 }
        }
        return 2.0 * Double(hit) / Double(la + lb)
    }

    /// LCS 长度归一化（Dice 系数），输入已归一化
    public static func score(_ a: String?, _ b: String?) -> Double {
        guard let a = a, let b = b else { return 0 }
        let au = Array(a.utf16), bu = Array(b.utf16)
        let la = au.count, lb = bu.count
        if la == 0 || lb == 0 { return 0 }
        if a == b { return 1.0 }
        var prev = [Int](repeating: 0, count: lb + 1)
        var cur = [Int](repeating: 0, count: lb + 1)
        for i in 1...la {
            let ca = au[i - 1]
            for j in 1...lb {
                if ca == bu[j - 1] {
                    cur[j] = prev[j - 1] + 1
                } else {
                    cur[j] = max(prev[j], cur[j - 1])
                }
            }
            swap(&prev, &cur)
            for j in 0...lb { cur[j] = 0 }
        }
        let lcs = prev[lb]
        return 2.0 * Double(lcs) / Double(la + lb)
    }

    /// 严格包含：长度接近才认为同一题
    public static func containsMatch(_ a: String?, _ b: String?) -> Bool {
        guard let a = a, let b = b else { return false }
        let la = (a as NSString).length, lb = (b as NSString).length
        if la < 8 || lb < 8 { return false }
        let mn = min(la, lb), mx = max(la, lb)
        if mx - mn > 12 || mn * 100 < mx * 72 { return false }
        return a.contains(b) || b.contains(a)
    }

    // MARK: - 内联选项剥离

    private static let INLINE_OPT_PATTERN =
        "[A-Ha-h]\\s*[、.．)）:：]|[（(]\\s*[A-Ha-h]\\s*[)）]"

    private static func inlineBoundary(_ code: unichar) -> Bool {
        if let sc = UnicodeScalar(UInt32(code)),
           CharacterSet.whitespacesAndNewlines.contains(sc) {
            return true
        }
        switch code {
        case 0xFF0C, 0x2C, 0x3002, 0xFF1B, 0x3B, 0x3001, 0xFF09, 0x29, 0x3011, 0x5D, 0xFF1A, 0x3A:
            return true
        default:
            return false
        }
    }

    private static func optLetterAt(_ ns: NSString, _ m: NSTextCheckingResult) -> Int {
        let start = m.range.location
        let c = ns.character(at: start)
        if c == 0xFF08 || c == 0x28 {
            let end = min(start + m.range.length, ns.length)
            var i = start
            while i < end {
                let x = ns.character(at: i)
                if x >= 65 && x <= 72 { return Int(x - 65) }
                if x >= 97 && x <= 104 { return Int(x - 97) }
                i += 1
            }
            return -1
        }
        if c >= 65 && c <= 72 { return Int(c - 65) }
        if c >= 97 && c <= 104 { return Int(c - 97) }
        return -1
    }

    /// 同一行内联选项的起点（首个选项字母的下标），没有返回 -1。
    /// 规则：至少 2 个标记；首个必须紧跟空白/标点；后续字母须严格递增。
    public static func inlineOptionStart(_ s: String?) -> Int {
        guard let s = s else { return -1 }
        let ns = s as NSString
        if ns.length < 6 { return -1 }
        guard let re = try? NSRegularExpression(pattern: INLINE_OPT_PATTERN) else { return -1 }
        let ms = re.matches(in: s, range: NSRange(location: 0, length: ns.length))
        var first = -1
        var count = 0
        var lastLetter = -1
        for m in ms {
            let li = optLetterAt(ns, m)
            if li < 0 || li > 7 { continue }
            let loc = m.range.location
            let boundary = loc > 0 && inlineBoundary(ns.character(at: loc - 1))
            if first < 0 {
                if !boundary || loc < 2 { continue }
            } else {
                if li <= lastLetter { continue }
                if !boundary && li != lastLetter + 1 { continue }
            }
            if first < 0 { first = loc }
            lastLetter = li
            count += 1
        }
        return count >= 2 ? first : -1
    }

    public static func stripInlineOptions(_ line: String?) -> String {
        guard let line = line else { return "" }
        let idx = inlineOptionStart(line)
        if idx < 0 { return line }
        let ns = line as NSString
        let stem = ns.substring(to: idx).trimmingCharacters(in: .whitespacesAndNewlines)
        return stem.count >= 4 ? stem : line
    }

    public static func removeInlineOptions(_ q: String?) -> String {
        guard let q = q, !q.isEmpty else { return "" }
        return stripInlineOptions(q)
    }

    /// 截掉选项行，只留题干；OCR 把选项抄进同一行时剥掉并停止
    public static func stem(_ s: String?) -> String {
        guard let s = s else { return "" }
        var out = ""
        for line in s.components(separatedBy: "\n") {
            let t = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if t.isEmpty { continue }
            if fullMatch(t, "^[A-Ha-h]\\s*[.、．)）:：].*")
                || fullMatch(t, "^[（(]\\s*[A-Ha-h]\\s*[)）].*") {
                break
            }
            let stripped = stripInlineOptions(t)
            if stripped != t {
                out += stripped + "\n"
                break
            }
            out += t + "\n"
        }
        let r = out.trimmingCharacters(in: .whitespacesAndNewlines)
        return r.isEmpty ? s : r
    }

    public static func cut(_ s: String?, _ maxLen: Int) -> String {
        guard let s = s else { return "" }
        return s.count <= maxLen ? s : String(s.prefix(maxLen))
    }

    // MARK: - 题型冲突与选项字母

    private static func typesCompatible(_ a: String, _ b: String) -> Bool {
        if a == b { return true }
        let aMulti = a == TYPE_MULTI
        let bMulti = b == TYPE_MULTI
        if aMulti != bMulti { return false }
        let aChoice = a == TYPE_CHOICE || a == TYPE_MULTI
        let bChoice = b == TYPE_CHOICE || b == TYPE_MULTI
        return aChoice && bChoice
    }

    private static func isTypeConflict(_ queryType: String, _ itemType: String, _ hard: Bool) -> Bool {
        if queryType.isEmpty || itemType.isEmpty || typesCompatible(queryType, itemType) {
            return false
        }
        if hard { return true }
        return queryType == TYPE_JUDGE || itemType == TYPE_JUDGE
    }

    /// 提取 A-H 选项字母，按出现顺序去重
    public static func optLetters(_ s: String?) -> String {
        guard let s = s else { return "" }
        var out = ""
        for ch in s {
            guard let ascii = ch.asciiValue else { continue }
            var v = ascii
            if v >= 97 && v <= 104 { v -= 32 }
            if v >= 65 && v <= 72 {
                guard let sc = UnicodeScalar(UInt32(v)) else { continue }
                let c = Character(sc)
                if !out.contains(c) { out.append(c) }
            }
        }
        return out
    }

    // MARK: - 单条目打分

    private static func scoreItem(_ nq: String, _ it: BankItem, _ queryType: String,
                                  _ typeConflict: Bool, _ qOpts: String) -> Double {
        let itnq = cut(it.nq, 240)
        let itnormq = cut(it.normQ, 240)
        var s: Double
        var normHit = false
        if !typeConflict && (containsMatch(nq, itnq)
            || (itnormq.count >= 8 && containsMatch(nq, itnormq))) {
            s = 1.0
            normHit = true
        } else {
            s = score(nq, itnq)
            if itnormq.count >= 8 {
                let s2 = score(nq, itnormq)
                if s2 > s { s = s2 }
            }
            let cover = 2.0 * Double(min(nq.count, itnq.count)) / Double(nq.count + itnq.count)
            s = 0.75 * s + 0.25 * cover
            if typeConflict { s *= 0.20 }
        }
        if queryType == TYPE_MULTI && it.type == TYPE_MULTI {
            s = s + (1.0 - s) * 0.08
        }
        let itOpts = optLetters(it.a)
        if !qOpts.isEmpty && !itOpts.isEmpty {
            var hit = 0
            for ch in itOpts where qOpts.contains(ch) { hit += 1 }
            let optCover = Double(hit) / Double(itOpts.count)
            s = min(1.0, s + 0.10 * optCover)
        }
        if normHit && s < 1.0 { s = 1.0 }
        return s > 1.0 ? 1.0 : s
    }

    // MARK: - 检索

    public static func findBest(all: [BankItem], rawStem: String?, rawFull: String?,
                                queryType: String?, locked: Bool = false) -> MatchResult {
        var r = MatchResult()
        if all.isEmpty { return r }
        let base: String
        if let rs = rawStem, rs.count >= 4 { base = rs } else { base = rawFull ?? "" }
        var nq = cut(norm(stem(base)), 240)
        if nq.count < 4 { nq = cut(norm(stem(rawFull)), 240) }
        if nq.count < 4 { return r }

        let qt = queryType ?? ""
        let hard = locked && !qt.isEmpty
        var skipped = 0
        let qOpts = optLetters(rawFull)
        let qkThreshold = qt == TYPE_MULTI ? 0.22 : 0.28

        for it in all {
            if it.nq.count < 2 { continue }
            let itnq = cut(it.nq, 240)
            let itnormq = cut(it.normQ, 240)
            let typeConflict = isTypeConflict(qt, it.type, hard)
            var qk = quick(nq, itnq)
            if itnormq.count >= 4 {
                let qk2 = quick(nq, itnormq)
                if qk2 > qk { qk = qk2 }
            }
            if qk > r.maxQuick {
                r.maxQuick = qk
                r.nearQ = it.q
            }
            if hard && typeConflict {
                skipped += 1
                continue
            }
            if qk < qkThreshold { continue }
            let s = scoreItem(nq, it, qt, typeConflict, qOpts)
            if s > r.best {
                r.second = r.best
                r.best = s
                r.answer = it.a
                r.question = it.q
                r.bestType = it.type
            } else if s > r.second {
                r.second = s
            }
        }
        if hard && skipped > 0 && r.best < 0.34 {
            return findBest(all: all, rawStem: rawStem, rawFull: rawFull, queryType: queryType, locked: false)
        }
        r.ambiguous = r.best >= 0.55 && (r.best - r.second) < 0.06
        return r
    }

    public static func findTop3(all: [BankItem], rawStem: String?, rawFull: String?,
                                queryType: String?, locked: Bool = false) -> [MatchResult] {
        var results: [MatchResult] = []
        if all.isEmpty { return results }
        let base: String
        if let rs = rawStem, rs.count >= 4 { base = rs } else { base = rawFull ?? "" }
        var nq = cut(norm(stem(base)), 240)
        if nq.count < 4 { nq = cut(norm(stem(rawFull)), 240) }
        if nq.count < 4 { return results }

        let qt = queryType ?? ""
        let hard = locked && !qt.isEmpty
        let qkThreshold = qt == TYPE_MULTI ? 0.22 : 0.28
        var topScore = [0.0, 0.0, 0.0]
        var topAnswer: [String?] = [nil, nil, nil]
        var topQuestion: [String?] = [nil, nil, nil]
        let qOpts = optLetters(rawFull)

        for it in all {
            if it.nq.count < 2 { continue }
            let itnq = cut(it.nq, 240)
            let itnormq = cut(it.normQ, 240)
            let typeConflict = isTypeConflict(qt, it.type, hard)
            var qk = quick(nq, itnq)
            if itnormq.count >= 4 {
                let qk2 = quick(nq, itnormq)
                if qk2 > qk { qk = qk2 }
            }
            if qk < qkThreshold { continue }
            if hard && typeConflict { continue }
            let s = scoreItem(nq, it, qt, typeConflict, qOpts)
            for rank in 0..<3 {
                if s > topScore[rank] {
                    if rank < 2 {
                        for move in stride(from: 2, to: rank, by: -1) {
                            topScore[move] = topScore[move - 1]
                            topAnswer[move] = topAnswer[move - 1]
                            topQuestion[move] = topQuestion[move - 1]
                        }
                    }
                    topScore[rank] = s
                    topAnswer[rank] = it.a
                    topQuestion[rank] = it.q
                    break
                }
            }
        }
        for rank in 0..<3 {
            if let ans = topAnswer[rank] {
                var mr = MatchResult()
                mr.best = topScore[rank]
                mr.answer = ans
                mr.question = topQuestion[rank]
                results.append(mr)
            }
        }
        return results
    }
}
