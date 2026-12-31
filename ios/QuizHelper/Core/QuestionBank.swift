import Foundation

/// 题库条目（内存结构，与 Android QuestionBank.Item 对齐）
public struct BankItem {
    public let q: String
    public let a: String
    public let nq: String
    public let type: String
    public let normQ: String

    public init(q: String, a: String, nq: String? = nil, type: String = "", normQ: String = "") {
        self.q = q
        self.a = a
        let stemSrc = Matcher.removeInlineOptions(q)
        if stemSrc == q {
            self.nq = nq ?? Matcher.norm(q)
        } else {
            self.nq = Matcher.norm(stemSrc)
        }
        self.type = Matcher.effectiveType(q: q, a: a, declared: type)
        self.normQ = normQ
    }
}

/// 题库存储：Documents/bank.json 落盘 + 内存缓存；检索只走内存。
public final class QuestionBankStore {
    public static let shared = QuestionBankStore()

    private struct SavedRow: Codable {
        var q: String
        var a: String
        var type: String
    }

    private let lock = NSLock()
    private var items: [BankItem] = []
    private var loaded = false

    private var fileURL: URL {
        let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return dir.appendingPathComponent("bank.json")
    }

    private init() {}

    public func all() -> [BankItem] {
        lock.lock()
        defer { lock.unlock() }
        if !loaded { loadLocked() }
        return items
    }

    public func count() -> Int {
        return all().count
    }

    /// 用新解析结果整体替换题库，返回条数；写盘失败不抛错（内存仍生效）
    @discardableResult
    public func replaceAll(rows: [QuestionParser.Row]) -> Int {
        let built = rows.map { BankItem(q: $0.q, a: $0.a, type: $0.type) }
        lock.lock()
        items = built
        loaded = true
        let saved = rows.map { SavedRow(q: $0.q, a: $0.a, type: $0.type) }
        lock.unlock()
        if let data = try? JSONEncoder().encode(saved) {
            try? data.write(to: fileURL, options: .atomic)
        }
        return built.count
    }

    public func clear() {
        lock.lock()
        items = []
        loaded = true
        lock.unlock()
        try? FileManager.default.removeItem(at: fileURL)
    }

    private func loadLocked() {
        loaded = true
        guard let data = try? Data(contentsOf: fileURL),
              let saved = try? JSONDecoder().decode([SavedRow].self, from: data) else {
            items = []
            return
        }
        items = saved.map { BankItem(q: $0.q, a: $0.a, type: $0.type) }
    }
}
