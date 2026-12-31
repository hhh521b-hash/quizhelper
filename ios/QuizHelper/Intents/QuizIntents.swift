import Foundation
import AppIntents
import UIKit

// 给「快捷指令」用的两个入口：
//  1) 查题：文本   —— 接收 OCR 文本（可配合系统「从图像中提取文本」动作）
//  2) 查题：屏幕截图 —— 直接接收截屏图片，本机 Vision OCR 后匹配（推荐，一步搞定）
// 两个入口都只读本机题库文件，不联网、不写图片。

struct SolveTextIntent: AppIntent {
    static let title: LocalizedStringResource = "查题：文本"
    static let description = IntentDescription("用本机题库匹配题目文本并返回答案（离线）")
    static let openAppWhenRun: Bool = false

    @Parameter(title: "题目文本")
    var text: String

    init() {}

    init(text: String) {
        self.text = text
    }

    func perform() async throws -> some IntentResult & ReturnsValue<String> {
        let bank = QuestionBankStore.shared.all()
        let card = AnswerEngine.solve(text: text, bank: bank)
        return .result(value: card.cardText)
    }
}

struct SolveImageIntent: AppIntent {
    static let title: LocalizedStringResource = "查题：屏幕截图"
    static let description = IntentDescription("识别图片中的题目并返回答案（本机离线 OCR + 本地题库，不保存图片）")
    static let openAppWhenRun: Bool = false

    @Parameter(title: "题目图片")
    var image: IntentFile

    init() {}

    init(image: IntentFile) {
        self.image = image
    }

    func perform() async throws -> some IntentResult & ReturnsValue<String> {
        let data = (try? image.data) ?? Data()
        guard let ui = UIImage(data: data) else {
            return .result(value: "【失败】图片无法读取")
        }
        let text = OcrEngine.recognize(ui)
        if text.isEmpty {
            return .result(value: "【失败】未识别到文字（可能该页面禁止截屏）")
        }
        let bank = QuestionBankStore.shared.all()
        if bank.isEmpty {
            return .result(value: "【题库为空】请先打开「题库助手」导入题库\n识别原文：\n\(text)")
        }
        let card = AnswerEngine.solve(text: text, bank: bank)
        return .result(value: card.cardText)
    }
}
