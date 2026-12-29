import CoreFoundation
import Foundation

/// Adds soft hyphens (U+00AD) at the break points the system's hyphenation dictionary gives,
/// so long French words in narrow columns ("Embouteillage", "Nid-de-poule") break with a
/// hyphen instead of being cut. Text that already fits is drawn unchanged.
enum SoftHyphenation {
    static let softHyphen: Character = "\u{00AD}"

    /// `text` with soft hyphens in every word of at least `minimumWordLength` letters.
    /// Returns the text as it is when the locale has no hyphenation dictionary.
    static func hyphenated(_ text: String, locale: Locale, minimumWordLength: Int = 8) -> String {
        let cfLocale = locale as CFLocale
        guard CFStringIsHyphenationAvailableForLocale(cfLocale) else { return text }
        let string = text as NSString
        let cfString = string as CFString
        var breaks: [Int] = []
        string.enumerateSubstrings(
            in: NSRange(location: 0, length: string.length),
            options: [.byWords, .localized]
        ) { word, range, _, _ in
            guard let word, word.count >= minimumWordLength else { return }
            let wordEnd = range.location + range.length
            var index = wordEnd
            while index > range.location {
                let found = CFStringGetHyphenationLocationBeforeIndex(
                    cfString,
                    index,
                    CFRange(location: range.location, length: range.length),
                    0,
                    cfLocale,
                    nil
                )
                // Keep at least two letters on each side of a break.
                guard found != kCFNotFound, found >= range.location + 2, found < index else { break }
                if found <= wordEnd - 2 { breaks.append(found) }
                index = found
            }
        }
        guard !breaks.isEmpty else { return text }
        let result = NSMutableString(string: string)
        for location in Set(breaks).sorted(by: >) {
            result.insert(String(softHyphen), at: location)
        }
        return result as String
    }

    /// `text` without soft hyphens, for accessibility labels and comparisons.
    static func removing(from text: String) -> String {
        text.replacingOccurrences(of: String(softHyphen), with: "")
    }
}
