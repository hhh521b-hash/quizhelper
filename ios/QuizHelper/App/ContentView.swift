import SwiftUI
import UniformTypeIdentifiers

struct ContentView: View {
    @Environment(\.scenePhase) private var scenePhase

    @State private var bankCount = 0
    @State private var input = ""
    @State private var card: AnswerCard? = nil
    @State private var showImporter = false
    @State private var message = ""
    @State private var lockIndex = 0

    private let lockValues: [String?] = [nil, Matcher.TYPE_CHOICE, Matcher.TYPE_MULTI, Matcher.TYPE_JUDGE]
    private let lockNames = ["自动", "单选", "多选", "判断"]

    var body: some View {
        ZStack {
            NavigationStack {
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        statusRow
                        pickerRow
                        inputArea
                        actionRow
                        if !message.isEmpty {
                            Text(message)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                        if let card = card {
                            resultCard(card)
                        }
                        tips
                    }
                    .padding()
                }
                .navigationTitle("题库助手")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Text("v1.0.1")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            // 切到后台/切换器时盖住内容，避免答案留在系统缩略图里
            if scenePhase != .active {
                Rectangle()
                    .fill(.regularMaterial)
                    .ignoresSafeArea()
                    .overlay(
                        Text("题库助手")
                            .font(.headline)
                            .foregroundStyle(.secondary)
                    )
            }
        }
        .onAppear { reloadCount() }
        .fileImporter(
            isPresented: $showImporter,
            allowedContentTypes: [.plainText, .commaSeparatedText, .tabSeparatedText, .json],
            allowsMultipleSelection: false
        ) { result in
            handleImport(result)
        }
    }

    // MARK: - 区块

    private var statusRow: some View {
        HStack {
            Text("题库：\(bankCount) 条")
                .font(.subheadline)
            Spacer()
            Button("导入题库") { showImporter = true }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
            Button("清空", role: .destructive) {
                QuestionBankStore.shared.clear()
                reloadCount()
                message = "题库已清空"
            }
            .buttonStyle(.bordered)
            .controlSize(.small)
        }
    }

    private var pickerRow: some View {
        Picker("题型", selection: $lockIndex) {
            ForEach(lockNames.indices, id: \.self) { i in
                Text(lockNames[i]).tag(i)
            }
        }
        .pickerStyle(.segmented)
    }

    private var inputArea: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("题目文本（可直接粘贴 OCR 结果 / 题干）")
                .font(.caption)
                .foregroundStyle(.secondary)
            TextEditor(text: $input)
                .font(.system(size: 14))
                .frame(minHeight: 110)
                .padding(4)
                .overlay(
                    RoundedRectangle(cornerRadius: 8)
                        .stroke(Color.secondary.opacity(0.35), lineWidth: 0.5)
                )
        }
    }

    private var actionRow: some View {
        HStack(spacing: 10) {
            Button("匹配题库") { solve() }
                .buttonStyle(.borderedProminent)
                .disabled(input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            Button("清空文本") {
                input = ""
                card = nil
                message = ""
            }
            .buttonStyle(.bordered)
        }
    }

    private func resultCard(_ card: AnswerCard) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(card.cardText)
                .font(.system(size: 15, weight: card.confirmed ? .semibold : .regular))
                .textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)
            if card.rawText != card.stem {
                DisclosureGroup("识别原文") {
                    Text(card.rawText)
                        .font(.system(size: 13))
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .font(.footnote)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 12)
                .fill(Color.secondary.opacity(0.10))
        )
    }

    private var tips: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("同屏用法（快捷指令）")
                .font(.footnote.weight(.medium))
            Text("设置 → 辅助功能 → 触控 → 轻点背面 → 轻点三下 → 选择「查题」快捷指令。\n快捷指令内容：截屏 → 查题：屏幕截图 → 显示结果。\n之后在任意页面敲三下背面，答案卡直接盖在当前页顶部，不切 App、不进相册。")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(.top, 6)
    }

    // MARK: - 动作

    private func reloadCount() {
        bankCount = QuestionBankStore.shared.count()
    }

    private func solve() {
        let text = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        let bank = QuestionBankStore.shared.all()
        if bank.isEmpty {
            message = "题库为空，请先导入题库文件（txt/csv/tsv/json）"
            card = nil
            return
        }
        let locked = lockValues[lockIndex]
        card = AnswerEngine.solve(text: text, bank: bank, lockedType: locked)
        message = ""
    }

    private func handleImport(_ result: Result<[URL], Error>) {
        switch result {
        case .failure(let err):
            message = "选择文件失败：\(err.localizedDescription)"
        case .success(let urls):
            guard let url = urls.first else { return }
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            do {
                let data = try Data(contentsOf: url)
                let rows = QuestionParser.parse(data: data)
                if rows.isEmpty {
                    message = "没有解析出题目，请检查文件格式（txt/csv/tsv/json）"
                    return
                }
                let n = QuestionBankStore.shared.replaceAll(rows: rows)
                reloadCount()
                message = "已导入 \(n) 条"
            } catch {
                message = "读取失败：\(error.localizedDescription)"
            }
        }
    }
}
