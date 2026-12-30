import Foundation

/// Maps failures to string keys. Backend and shared-module errors carry a stable code
/// that becomes `error.<code>`; anything unknown falls back to a generic message.
enum ErrorMessage {
    static func key(forCode code: String?, hasKey: (String) -> Bool = { L10n.hasKey($0) }) -> String {
        guard let code, !code.isEmpty else { return "error.unknown" }
        let key = "error.\(code)"
        return hasKey(key) ? key : "error.unknown"
    }

    static func key(for error: any Error, hasKey: (String) -> Bool = { L10n.hasKey($0) }) -> String {
        if let coded = error as? CodedError {
            return key(forCode: coded.code, hasKey: hasKey)
        }
        if let urlError = error as? URLError {
            switch urlError.code {
            case .notConnectedToInternet, .networkConnectionLost, .dataNotAllowed, .cannotConnectToHost, .cannotFindHost, .timedOut:
                return "error.no_connection"
            default:
                return "error.unknown"
            }
        }
        return "error.unknown"
    }
}

/// An error with a stable code from the backend or the shared module.
struct CodedError: Error, Equatable, Sendable {
    var code: String
    /// When the same request would be taken again, for waits such as report_cooldown.
    var retryAt: Date?

    init(code: String, retryAt: Date? = nil) {
        self.code = code
        self.retryAt = retryAt
    }
}
