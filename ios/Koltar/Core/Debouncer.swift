import Foundation

/// Runs only the last action scheduled within the delay. Used for search as you type.
@MainActor
final class Debouncer {
    private let delay: Duration
    private var task: Task<Void, Never>?

    init(delay: Duration) {
        self.delay = delay
    }

    /// Cancels any pending action and schedules this one after the delay.
    /// Returns the task so callers and tests can await it.
    @discardableResult
    func schedule(_ action: @escaping @MainActor () async -> Void) -> Task<Void, Never> {
        task?.cancel()
        let delay = delay
        let newTask = Task { @MainActor in
            do {
                try await Task.sleep(for: delay)
            } catch {
                return
            }
            guard !Task.isCancelled else { return }
            await action()
        }
        task = newTask
        return newTask
    }

    func cancel() {
        task?.cancel()
        task = nil
    }
}
