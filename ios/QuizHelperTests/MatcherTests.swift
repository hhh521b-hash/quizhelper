import XCTest
@testable import QuizHelper

final class MatcherTests: XCTestCase {

    // MARK: - 归一化

    func testNormStripsQuestionNoAndTypeLabel() {
        let s = "第3题 【单选题】1、下列说法正确的是（ ）"
        XCTAssertEqual(Matcher.norm(s), "下列说法正确的是")
    }

    func testNormDropsPunctuationAndLowercases() {
        XCTAssertEqual(Matcher.norm("A、 foo-bar 123"), "afoobar123")
    }

    // MARK: - 内联选项

    func testInlineOptionStartFindsOptionInSameLine() {
        let line = "题干（ ）。 A、甲 B、乙 C、丙 D、丁"
        let idx = Matcher.inlineOptionStart(line)
        XCTAssertGreaterThanOrEqual(idx, 0)
        XCTAssertEqual(Matcher.stripInlineOptions(line), "题干（ ）。")
    }

    func testInlineOptionDoesNotHurtVitaminText() {
        XCTAssertEqual(Matcher.inlineOptionStart("维生素A、D的作用是什么"), -1)
        XCTAssertEqual(Matcher.stripInlineOptions("维生素A、D的作用是什么"), "维生素A、D的作用是什么")
    }

    func testInlineOptionWithBracketStyle() {
        let line = "以下说法正确的是（ ）。（A）甲（B）乙（C）丙"
        XCTAssertGreaterThanOrEqual(Matcher.inlineOptionStart(line), 0)
        XCTAssertEqual(Matcher.stripInlineOptions(line), "以下说法正确的是（ ）。")
    }

    func testStemStopsAtInlineOptions() {
        let text = "下列关于行政处罚的说法，正确的是（ ）。 A、甲 B、乙 C、丙 D、丁"
        XCTAssertEqual(Matcher.stem(text), "下列关于行政处罚的说法，正确的是（ ）。")
    }

    func testStemStopsAtOptionLine() {
        let text = "下列关于行政处罚的说法，正确的是（ ）\nA、甲\nB、乙\nC、丙\nD、丁"
        XCTAssertEqual(Matcher.stem(text), "下列关于行政处罚的说法，正确的是（ ）")
    }

    // MARK: - 题型

    func testTypeOfByLabelAndOptions() {
        XCTAssertEqual(Matcher.typeOf("（多选题）下列说法正确的是"), Matcher.TYPE_MULTI)
        XCTAssertEqual(Matcher.typeOf("1+1=2。A、对 B、错"), Matcher.TYPE_CHOICE)
        XCTAssertEqual(Matcher.typeOf("下列说法正确的是（ ）\nA、甲\nB、乙"), Matcher.TYPE_CHOICE)
        XCTAssertEqual(Matcher.typeOf("判断正误：地球是圆的"), Matcher.TYPE_JUDGE)
    }

    func testEffectiveTypeUpgradesChoiceToMultiByAnswer() {
        XCTAssertEqual(Matcher.effectiveType(q: "下列说法正确的是", a: "ABD", declared: "单选题"), Matcher.TYPE_MULTI)
        XCTAssertEqual(Matcher.effectiveType(q: "下列说法正确的是", a: "B", declared: "单选题"), Matcher.TYPE_CHOICE)
        XCTAssertEqual(Matcher.effectiveType(q: "下列说法正确的是", a: "ABD", declared: ""), Matcher.TYPE_MULTI)
    }

    func testNormalizeType() {
        XCTAssertEqual(Matcher.normalizeType("多项选择题"), Matcher.TYPE_MULTI)
        XCTAssertEqual(Matcher.normalizeType("判断题"), Matcher.TYPE_JUDGE)
        XCTAssertEqual(Matcher.normalizeType("单选题"), Matcher.TYPE_CHOICE)
        XCTAssertEqual(Matcher.normalizeType("简答题"), "")
    }

    // MARK: - 打分

    func testScoreIdenticalAndUnrelated() {
        XCTAssertEqual(Matcher.score("abc", "abc"), 1.0, accuracy: 1e-9)
        XCTAssertEqual(Matcher.score("abc", "xyz"), 0.0, accuracy: 1e-9)
        XCTAssertEqual(Matcher.score("abcd", "abce"), 0.75, accuracy: 1e-9)
    }

    func testQuickIdentical() {
        XCTAssertEqual(Matcher.quick("abcd", "abcd"), 1.0, accuracy: 1e-9)
        XCTAssertEqual(Matcher.quick("a", "a"), 1.0, accuracy: 1e-9)
    }

    func testContainsMatchRejectsLengthGap() {
        XCTAssertTrue(Matcher.containsMatch("下列说法正确的是", "下列说法正确的是"))
        XCTAssertFalse(Matcher.containsMatch("下列说法正确的是", "下列说法正确的是关于行政处罚"))
        XCTAssertFalse(Matcher.containsMatch("短", "短"))
    }

    // MARK: - 检索

    private func multiBank() -> [BankItem] {
        return [
            BankItem(q: "下列关于行政复议的说法，正确的是（ ）。 A、复议机关应当自受理申请之日起六十日内作出复议决定 B、复议期间停止执行 C、复议可以调解 D、复议决定书一经送达即发生法律效力",
                     a: "ACD", type: "多选题"),
            BankItem(q: "行政复议机关作出复议决定，下列说法正确的是（ ）。", a: "B", type: "单选题"),
            BankItem(q: "下列不属于行政处罚种类的是（ ）。", a: "C", type: "单选题")
        ]
    }

    func testInlineOptionOcrQueryHitsMultiItem() {
        let query = "多选题\n下列关于行政复议的说法，正确的是（ ）。 A、复议机关应当自受理申请之日起六十日内作出复议决定 B、复议期间停止执行 C、复议可以调解 D、复议决定书一经送达即发生法律效力"
        let bank = multiBank()
        let qType = Matcher.typeOf(query)
        XCTAssertEqual(qType, Matcher.TYPE_MULTI)
        let r = Matcher.findBest(all: bank, rawStem: Matcher.stem(query), rawFull: query,
                                 queryType: qType, locked: false)
        XCTAssertEqual(r.answer, "ACD")
        XCTAssertGreaterThanOrEqual(r.best, 0.99)
        XCTAssertGreaterThan(r.best - r.second, 0.06, "必须保住分差，否则会掉进 ambiguous")
        let d = Decision.decide(best: r.best, second: r.second, threshold: 0.5,
                                answer: r.answer, answerType: r.bestType, queryType: qType)
        XCTAssertEqual(d.action, Decision.DIRECT)
    }

    func testLockedChoiceFallsBackToSoftMatchWhenBankItemIsMulti() {
        let bank = [BankItem(q: "下列关于行政复议的说法，正确的是（ ）。", a: "ACD", type: "多选题")]
        let query = "下列关于行政复议的说法，正确的是（ ）。\nA、甲\nB、乙\nC、丙\nD、丁"
        let r = Matcher.findBest(all: bank, rawStem: Matcher.stem(query), rawFull: query,
                                 queryType: Matcher.TYPE_CHOICE, locked: true)
        XCTAssertGreaterThanOrEqual(r.best, 0.99, "硬过滤全空时应退回软匹配兜底")
        XCTAssertEqual(r.answer, "ACD")
    }

    func testFindTop3Ordered() {
        let bank = multiBank()
        let query = "下列关于行政复议的说法，正确的是（ ）。\nA、甲\nB、乙\nC、丙\nD、丁"
        let top = Matcher.findTop3(all: bank, rawStem: Matcher.stem(query), rawFull: query,
                                   queryType: Matcher.TYPE_CHOICE, locked: false)
        XCTAssertFalse(top.isEmpty)
        XCTAssertEqual(top.first?.answer, "ACD")
        if top.count >= 2 {
            XCTAssertGreaterThanOrEqual(top[0].best, top[1].best)
        }
    }

    // MARK: - 题库 / 解析

    func testBankItemStripsInlineOptionsAndUpgradesType() {
        let item = BankItem(q: "下列关于行政复议的说法，正确的是（ ）。 A、甲 B、乙 C、丙", a: "ACD", type: "单选题")
        XCTAssertEqual(item.type, Matcher.TYPE_MULTI)
        XCTAssertFalse(item.nq.contains("甲"))
    }

    func testParserTsvPipeQaCsvJson() {
        XCTAssertEqual(QuestionParser.parse(text: "1+1=2？\t对\n地球是方的\t错").count, 2)

        let pipe = QuestionParser.parse(text: "下列属于行政处罚的是？|警告")
        XCTAssertEqual(pipe.count, 1)
        XCTAssertEqual(pipe[0].q, "下列属于行政处罚的是？")
        XCTAssertEqual(pipe[0].a, "警告")

        let qa = QuestionParser.parse(text: "Q: 中国的首都是哪里？\nA: 北京")
        XCTAssertEqual(qa.count, 1)
        XCTAssertEqual(qa[0].a, "北京")

        let csv = QuestionParser.parse(text: "题目,答案\n1+1=?,2")
        XCTAssertEqual(csv.count, 1)
        XCTAssertEqual(csv[0].a, "2")

        let json = QuestionParser.parse(text: "[{\"q\":\"中国的首都是？\",\"a\":\"北京\",\"type\":\"单选题\"}]")
        XCTAssertEqual(json.count, 1)
        XCTAssertEqual(json[0].type, Matcher.TYPE_CHOICE)

        let tsv3 = QuestionParser.parse(text: "下列关于行政处罚的说法，正确的是（ ）\tABD\t多选题")
        XCTAssertEqual(tsv3.count, 1)
        XCTAssertEqual(tsv3[0].type, Matcher.TYPE_MULTI)
        XCTAssertEqual(tsv3[0].a, "ABD")
    }

    func testAnswerEngineDirectAndUnconfirmed() {
        let bank = multiBank()
        let query = "下列关于行政复议的说法，正确的是（ ）。\nA、甲\nB、乙\nC、丙\nD、丁"
        let hit = AnswerEngine.solve(text: query, bank: bank)
        XCTAssertTrue(hit.confirmed)
        XCTAssertEqual(hit.answer, "ACD")
        XCTAssertTrue(hit.cardText.contains("【答案】ACD"))

        let miss = AnswerEngine.solve(text: "完全不相关的一道题目，内容说的是量子力学中的波函数坍缩问题。", bank: bank)
        XCTAssertFalse(miss.confirmed)
        XCTAssertTrue(miss.cardText.contains("【未确认命中】"))
    }
}
