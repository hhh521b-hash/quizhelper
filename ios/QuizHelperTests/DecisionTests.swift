import XCTest
@testable import QuizHelper

final class DecisionTests: XCTestCase {

    func testGateOf() {
        XCTAssertEqual(Decision.gateOf(0.50), 0.34, accuracy: 1e-9)
        XCTAssertEqual(Decision.gateOf(0.80), 0.60, accuracy: 1e-9)
        XCTAssertEqual(Decision.gateOf(0.30), 0.34, accuracy: 1e-9)
    }

    func testTypeConflictOnlyJudgeVsLetter() {
        XCTAssertFalse(Decision.typeConflict(queryType: "choice", answerType: "multi"))
        XCTAssertFalse(Decision.typeConflict(queryType: "multi", answerType: "choice"))
        XCTAssertTrue(Decision.typeConflict(queryType: "judge", answerType: "multi"))
        XCTAssertTrue(Decision.typeConflict(queryType: "choice", answerType: "judge"))
        XCTAssertFalse(Decision.typeConflict(queryType: "", answerType: "judge"))
    }

    func testDirectWhenAboveThresholdAndMargin() {
        let r = Decision.decide(best: 1.0, second: 0.5, threshold: 0.5,
                                answer: "A", answerType: "choice", queryType: "choice")
        XCTAssertEqual(r.action, Decision.DIRECT)
        XCTAssertEqual(r.reason, Decision.R_HIT)
        XCTAssertTrue(r.advance)
    }

    func testAmbiguousGoesToAiCompare() {
        let r = Decision.decide(best: 0.66, second: 0.62, threshold: 0.5,
                                answer: "A", answerType: "choice", queryType: "choice")
        XCTAssertEqual(r.action, Decision.AI_COMPARE)
        XCTAssertEqual(r.reason, Decision.R_AMBIGUOUS)
        XCTAssertFalse(r.advance)
    }

    func testTypeConflictGoesToAiCompare() {
        let r = Decision.decide(best: 0.90, second: 0.10, threshold: 0.5,
                                answer: "对", answerType: "judge", queryType: "choice")
        XCTAssertEqual(r.action, Decision.AI_COMPARE)
        XCTAssertEqual(r.reason, Decision.R_TYPE_CONFLICT)
        XCTAssertFalse(r.advance)
    }

    func testNearRegionGoesToAiCompare() {
        let r = Decision.decide(best: 0.45, second: 0.10, threshold: 0.5,
                                answer: "A", answerType: "choice", queryType: "choice")
        XCTAssertEqual(r.action, Decision.AI_COMPARE)
        XCTAssertEqual(r.reason, Decision.R_NEAR)
        XCTAssertFalse(r.advance)
    }

    func testBelowGateGoesToAiAnswer() {
        let r = Decision.decide(best: 0.20, second: 0.10, threshold: 0.5,
                                answer: "A", answerType: "choice", queryType: "choice")
        XCTAssertEqual(r.action, Decision.AI_ANSWER)
        XCTAssertEqual(r.reason, Decision.R_UNMATCHED)
        XCTAssertFalse(r.advance)
    }

    func testEmptyAnswerRejected() {
        let r = Decision.decide(best: 1.0, second: 0.0, threshold: 0.5,
                                answer: "   ", answerType: "choice", queryType: "choice")
        XCTAssertEqual(r.action, Decision.REJECT)
        XCTAssertEqual(r.reason, Decision.R_NO_ANSWER)
        XCTAssertFalse(r.advance)
    }

    func testNilAnswerRejected() {
        let r = Decision.decide(best: 0.9, second: 0.0, threshold: 0.5,
                                answer: nil, answerType: "", queryType: "")
        XCTAssertEqual(r.action, Decision.REJECT)
    }
}
