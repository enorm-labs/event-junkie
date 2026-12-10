// timetable_ocr.swift — the text of a running-order image, read on this Mac, contacts masked.
//
// Run through scripts/timetable-ocr.sh, which carries the usage. A visitor's screenshot must not reach
// the model (#4628), so the masking happens here, before anything is printed: no caller can see the raw
// text. Lines come out top to bottom, and boxes on one row are joined left to right.

import AppKit
import Foundation
import Vision

func fail(_ message: String) -> Never {
    FileHandle.standardError.write(Data("timetable-ocr: \(message)\n".utf8))
    exit(1)
}

let email = try! NSRegularExpression(pattern: "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
let digitRun = try! NSRegularExpression(pattern: "\\+?[0-9][0-9 ()/-]{6,}[0-9]")

// A run with nine digits or more is a phone number. A time range has eight at most, and a date like 2026-12-12 has eight.
func mask(_ text: String) -> String {
    var masked = email.stringByReplacingMatches(
        in: text, range: NSRange(text.startIndex..., in: text), withTemplate: "[email masked]")
    let runs = digitRun.matches(in: masked, range: NSRange(masked.startIndex..., in: masked))
    for run in runs.reversed() {
        guard let range = Range(run.range, in: masked) else { continue }
        if masked[range].filter(\.isNumber).count >= 9 {
            masked.replaceSubrange(range, with: "[number masked]")
        }
    }
    return masked
}

guard CommandLine.arguments.count == 2 else { fail("expected one image path") }
let url = URL(fileURLWithPath: CommandLine.arguments[1])
guard let image = NSImage(contentsOf: url),
      let cgImage = image.cgImage(forProposedRect: nil, context: nil, hints: nil)
else { fail("cannot read an image from \(url.path)") }

let request = VNRecognizeTextRequest()
request.recognitionLevel = .accurate
// Correction "fixes" act names into dictionary words.
request.usesLanguageCorrection = false
do {
    try VNImageRequestHandler(cgImage: cgImage).perform([request])
} catch {
    fail("Vision failed: \(error.localizedDescription)")
}

struct Box {
    let text: String
    let midY: CGFloat
    let minX: CGFloat
    let height: CGFloat
}

let boxes = (request.results ?? []).compactMap { observation -> Box? in
    guard let text = observation.topCandidates(1).first?.string else { return nil }
    let b = observation.boundingBox
    return Box(text: text, midY: b.midY, minX: b.minX, height: b.height)
}.sorted { $0.midY > $1.midY }

// Vision's origin is bottom left. A box joins the current row when its centre lies within half a line height.
var rows: [[Box]] = []
for box in boxes {
    if let first = rows.last?.first, abs(first.midY - box.midY) < min(first.height, box.height) / 2 {
        rows[rows.count - 1].append(box)
    } else {
        rows.append([box])
    }
}

for row in rows {
    print(mask(row.sorted { $0.minX < $1.minX }.map(\.text).joined(separator: " ")))
}
