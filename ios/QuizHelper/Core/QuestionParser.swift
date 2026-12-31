import Foundation
import CoreFoundation

/// 题库文件解析：JSON / TSV / 竖线分隔 / Q:A 分行文本 / CSV（与 Android QuestionParser 对齐，暂不含 xlsx）
public enum QuestionParser {
    public struct Row {
        public let q: String
        public let a: String
        public let type: String

        public init(q: String, a: String, type: String = "") {
            self.q = q
            self.a = a
            self.type = Matcher.normalizeType(type)
        }
    }

    public static func parse(data: Data) -> [Row] {
        if data.isEmpty { return [] }
        let text = decode(data).trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty { return [] }
        if let first = text.first, first == "[" || first == "{" {
            if let rows = tryJSON(text), !rows.isEmpty { return rows }
        }
        return parseLines(text)
    }

    public static func parse(text: String) -> [Row] {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty { return [] }
        if let first = t.first, first == "[" || first == "{" {
            if let rows = tryJSON(t), !rows.isEmpty { return rows }
        }
        return parseLines(t)
    }

    // MARK: - 编码

    private static func decode(_ d: Data) -> String {
        if d.count >= 3 && d[0] == 0xEF && d[1] == 0xBB && d[2] == 0xBF {
            if let s = String(data: d.subdata(in: 3..<d.count), encoding: .utf8) { return s }
        }
        if d.count >= 2 && d[0] == 0xFF && d[1] == 0xFE {
            if let s = String(data: d.subdata(in: 2..<d.count), encoding: .utf16LittleEndian) { return s }
        }
        if d.count >= 2 && d[0] == 0xFE && d[1] == 0xFF {
            if let s = String(data: d.subdata(in: 2..<d.count), encoding: .utf16BigEndian) { return s }
        }
        if let s = String(data: d, encoding: .utf8) { return s }
        let gb = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(
            CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
        if let s = String(data: d, encoding: gb) { return s }
        return String(data: d, encoding: .utf8) ?? ""
    }

    // MARK: - JSON

    private static func tryJSON(_ text: String) -> [Row]? {
        guard let data = text.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) else { return nil }
        var arr: [[String: Any]] = []
        if let list = obj as? [[String: Any]] {
            arr = list
        } else if let dict = obj as? [String: Any] {
            if let l = dict["data"] as? [[String: Any]] { arr = l }
            else if let l = dict["list"] as? [[String: Any]] { arr = l }
            else if let l = dict["questions"] as? [[String: Any]] { arr = l }
            else { arr = [dict] }
        }
        var out: [Row] = []
        for o in arr {
            let q = firstNotEmpty(o["q"] as? String, o["question"] as? String)
            let a = firstNotEmpty(o["a"] as? String, o["answer"] as? String)
            let type = firstNotEmpty(firstNotEmpty(o["type"] as? String, o["题型"] as? String),
                                     o["questionType"] as? String)
            add(&out, q, a, type)
        }
        return out.isEmpty ? nil : out
    }

    private static func firstNotEmpty(_ a: String?, _ b: String?) -> String {
        if let a = a, !a.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return a }
        if let b = b, !b.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return b }
        return ""
    }

    // MARK: - 文本行

    private static func parseLines(_ text: String) -> [Row] {
        var out: [Row] = []
        let normalized = text.replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
        var pendingQ: String? = nil

        for rawLine in normalized.components(separatedBy: "\n") {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            if line.isEmpty || line.hasPrefix("#") || line.hasPrefix("//") { continue }

            // Q: / 问： 两行格式
            if line.hasPrefix("Q:") || line.hasPrefix("Q：") {
                pendingQ = String(line.dropFirst(2)).trimmingCharacters(in: .whitespacesAndNewlines)
                continue
            }
            if line.hasPrefix("问:") || line.hasPrefix("问：") {
                pendingQ = String(line.dropFirst(2)).trimmingCharacters(in: .whitespacesAndNewlines)
                continue
            }
            var headA: String? = nil
            if line.hasPrefix("A:") || line.hasPrefix("A：") {
                headA = String(line.dropFirst(2)).trimmingCharacters(in: .whitespacesAndNewlines)
            } else if line.hasPrefix("答：") || line.hasPrefix("答:") {
                headA = String(line.dropFirst(2)).trimmingCharacters(in: .whitespacesAndNewlines)
            } else if line.hasPrefix("答案：") || line.hasPrefix("答案:") {
                headA = String(line.dropFirst(3)).trimmingCharacters(in: .whitespacesAndNewlines)
            }
            if let a = headA {
                if let q = pendingQ, !q.isEmpty { add(&out, q, a, "") }
                pendingQ = nil
                continue
            }

            var q: String? = nil
            var a: String? = nil
            var type = ""

            if let p = line.firstIndex(of: "\t") {
                let cols = line.components(separatedBy: "\t")
                if let row = pickRow(cols) {
                    q = row.0; a = row.1; type = row.2
                }
                _ = p
            } else if let p = line.firstIndex(of: "｜") {
                q = String(line[..<p]); a = String(line[line.index(after: p)...])
            } else if let p = line.firstIndex(of: "|") {
                q = String(line[..<p]); a = String(line[line.index(after: p)...])
            } else if let r = line.range(of: "=>") {
                q = String(line[..<r.lowerBound]); a = String(line[r.upperBound...])
            } else if let r = line.range(of: "答案：") {
                q = String(line[..<r.lowerBound]); a = String(line[r.upperBound...])
            } else if let r = line.range(of: "答案:") {
                q = String(line[..<r.lowerBound]); a = String(line[r.upperBound...])
            } else if let cols = splitCsv(line), let row = pickRow(cols) {
                q = row.0; a = row.1; type = row.2
            }

            if let q = q, let a = a {
                if isHeaderCell(q) || isHeaderCell(a) { continue }
                add(&out, q, a, type)
            }
        }
        return out
    }

    private static func splitCsv(_ line: String) -> [String]? {
        guard line.contains(",") || line.contains("，") else { return nil }
        let sep: Character = line.contains(",") ? "," : "，"
        var parts: [String] = []
        var cur = ""
        var inQuote = false
        for ch in line {
            if ch == "\"" { inQuote.toggle(); continue }
            if ch == sep && !inQuote {
                parts.append(cur); cur = ""
            } else {
                cur.append(ch)
            }
        }
        parts.append(cur)
        return parts.count >= 2 ? parts : nil
    }

    private static func pickRow(_ cols: [String]) -> (String, String, String)? {
        let cs = cols.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        if cs.count < 2 { return nil }
        if cs.count == 2 {
            if cs[0].isEmpty || cs[1].isEmpty { return nil }
            return (cs[0], cs[1], "")
        }
        var typeIdx = -1
        for i in 0..<min(cs.count, 4) where isTypeWord(cs[i]) { typeIdx = i; break }
        var qi = -1, ai = -1
        for i in 0..<min(cs.count, 4) {
            if i == typeIdx { continue }
            if isSeqStyle(cs[i]) || isHeaderCell(cs[i]) { continue }
            if qi < 0 { qi = i } else if ai < 0 { ai = i }
        }
        if qi < 0 { qi = 0 }
        if ai < 0 { ai = qi == 0 ? 1 : 0 }
        if cs[qi].count < cs[ai].count { swap(&qi, &ai) }
        let type = typeIdx >= 0 ? cs[typeIdx] : ""
        return (cs[qi], cs[ai], type)
    }

    public static func isTypeWord(_ s: String) -> Bool {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty || t.count > 12 { return false }
        let words = ["单选", "多选", "判断", "选择", "填空", "简答", "不定项", "single", "multi", "judge", "choice"]
        let low = t.lowercased()
        for w in words where low.contains(w) { return true }
        return false
    }

    public static func isHeaderCell(_ s: String) -> Bool {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if t.isEmpty { return false }
        let words = ["题目", "题干", "问题", "答案", "题型", "question", "answer", "type", "序号", "编号"]
        for w in words where t == w || (t.count <= 8 && t.contains(w)) { return true }
        return false
    }

    private static func isSeqStyle(_ s: String) -> Bool {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty { return false }
        return t.range(of: "^[0-9]{1,5}$", options: .regularExpression) != nil
    }

    private static func add(_ list: inout [Row], _ q: String?, _ a: String?, _ type: String) {
        guard let q = q, let a = a else { return }
        let qt = q.trimmingCharacters(in: .whitespacesAndNewlines)
        let at = a.trimmingCharacters(in: .whitespacesAndNewlines)
        if qt.replacingOccurrences(of: "\\s", with: "", options: .regularExpression).count < 2 { return }
        if at.isEmpty { return }
        list.append(Row(q: qt, a: at, type: type))
    }
}
