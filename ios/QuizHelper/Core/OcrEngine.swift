import UIKit
import Vision

/// 本机离线 OCR：Vision 框架中文识别，不联网、不落盘。
public enum OcrEngine {
    public static func recognize(_ image: UIImage) -> String {
        guard let cg = image.cgImage else { return "" }
        let orientation = cgOrientation(image.imageOrientation)
        return recognize(cgImage: cg, orientation: orientation)
    }

    public static func recognize(cgImage: CGImage, orientation: CGImagePropertyOrientation = .up) -> String {
        let req = VNRecognizeTextRequest()
        req.recognitionLevel = .accurate
        req.recognitionLanguages = ["zh-Hans", "en-US"]
        req.usesLanguageCorrection = true
        let handler = VNImageRequestHandler(cgImage: cgImage, orientation: orientation, options: [:])
        do {
            try handler.perform([req])
        } catch {
            return ""
        }
        let obs = req.results ?? []
        // Vision 坐标系原点在左下：midY 越大越靠上
        let sorted = obs.sorted { a, b in
            let ay = a.boundingBox.midY
            let by = b.boundingBox.midY
            if abs(ay - by) > 0.01 { return ay > by }
            return a.boundingBox.minX < b.boundingBox.minX
        }
        var lines: [String] = []
        for o in sorted {
            guard let top = o.topCandidates(1).first else { continue }
            let s = top.string.trimmingCharacters(in: .whitespacesAndNewlines)
            if s.isEmpty { continue }
            if isStatusNoise(s) { continue }
            lines.append(s)
        }
        return lines.joined(separator: "\n")
    }

    private static func isStatusNoise(_ s: String) -> Bool {
        if s.range(of: "^\\d{1,2}:\\d{2}$", options: .regularExpression) != nil { return true }
        if s.range(of: "^\\d{1,3}%$", options: .regularExpression) != nil { return true }
        return false
    }

    private static func cgOrientation(_ o: UIImage.Orientation) -> CGImagePropertyOrientation {
        switch o {
        case .up: return .up
        case .down: return .down
        case .left: return .left
        case .right: return .right
        case .upMirrored: return .upMirrored
        case .downMirrored: return .downMirrored
        case .leftMirrored: return .leftMirrored
        case .rightMirrored: return .rightMirrored
        @unknown default: return .up
        }
    }
}
