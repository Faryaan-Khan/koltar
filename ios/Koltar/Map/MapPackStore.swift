import CryptoKit
import Foundation
import Observation

/// One pack of a tiles release, as the manifest lists it.
struct ReleasePack: Codable, Equatable, Sendable {
    var id: String
    var fileName: String
    /// The file's address in the release.
    var url: String
    /// SHA-256 of the file, 64 lower-case hex digits.
    var sha256: String
    var bytes: Int64

    var mapPack: MapPack { MapPack(id: id, fileName: fileName, onlineURL: url) }
}

/// Keeps the map packs of the current tiles release (tiles-current) on the phone.
///
/// `update` reads the release's manifest, keeps its pack list so the next start knows the packs
/// before it is online, and fetches each pack whose copy on the phone is missing or not the
/// listed one. Packs are fetched only on Wi-Fi or wired networks; on cellular, and in Low Data
/// Mode, the map reads them online from the release address instead. A fetched file is checked
/// against the manifest's size and SHA-256 before it is moved into place, with its checksum
/// beside it (`<file>.sha256`).
@MainActor
@Observable
final class MapPackStore {
    /// The packs the map styles use: from the manifest once it has been read.
    private(set) var packs: [MapPack]
    /// Bumped whenever `packs` changes or a pack arrives, so the map loads its style again.
    private(set) var revision = 0

    @ObservationIgnored private let directory: URL
    @ObservationIgnored private let session: URLSession
    @ObservationIgnored private var updating = false

    /// No cellular data and none in Low Data Mode: a refused request leaves the pack online.
    static let unmeteredSession: URLSession = {
        let configuration = URLSessionConfiguration.default
        configuration.allowsExpensiveNetworkAccess = false
        configuration.allowsConstrainedNetworkAccess = false
        configuration.timeoutIntervalForResource = 600
        return URLSession(configuration: configuration)
    }()

    static let maxPackBytes: Int64 = 200 * 1024 * 1024

    init(directory: URL = MapPacks.directory, session: URLSession = MapPackStore.unmeteredSession) {
        self.directory = directory
        self.session = session
        packs = Self.saved(in: directory).map(Self.mapPacks) ?? MapPack.defaults
    }

    /// Reads the manifest with `fetch` and fetches what is out of date. Does nothing more when
    /// the manifest cannot be read; the map keeps the packs it knows.
    func update(fetch: () async throws -> [ReleasePack]) async {
        guard !updating else { return }
        updating = true
        defer { updating = false }
        guard let listed = try? await fetch(), !listed.isEmpty else { return }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        set(Self.mapPacks(listed))
        var arrived = false
        for pack in listed where installedSHA256(of: pack) != pack.sha256 {
            if (try? await download(pack)) != nil { arrived = true }
        }
        // Kept last, so a start that finds the list also finds its packs, or reads them online.
        if let data = try? JSONEncoder().encode(listed) {
            try? data.write(to: Self.listFile(in: directory), options: .atomic)
        }
        if arrived { revision += 1 }
    }

    private func set(_ new: [MapPack]) {
        guard new != packs else { return }
        packs = new
        revision += 1
    }

    private func download(_ pack: ReleasePack) async throws {
        guard pack.bytes > 0, pack.bytes <= Self.maxPackBytes, let url = URL(string: pack.url) else {
            throw URLError(.badURL)
        }
        let (temporary, response) = try await session.download(from: url)
        defer { try? FileManager.default.removeItem(at: temporary) }
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw URLError(.badServerResponse)
        }
        guard try Self.size(of: temporary) == pack.bytes, try Self.sha256(of: temporary) == pack.sha256 else {
            throw URLError(.cannotDecodeContentData)
        }
        let target = directory.appending(path: pack.fileName, directoryHint: .notDirectory)
        if FileManager.default.fileExists(atPath: target.path(percentEncoded: false)) {
            _ = try FileManager.default.replaceItemAt(target, withItemAt: temporary)
        } else {
            try FileManager.default.moveItem(at: temporary, to: target)
        }
        try Data(pack.sha256.utf8).write(to: Self.checksumFile(for: pack.fileName, in: directory), options: .atomic)
    }

    private func installedSHA256(of pack: ReleasePack) -> String? {
        let file = directory.appending(path: pack.fileName, directoryHint: .notDirectory)
        guard FileManager.default.fileExists(atPath: file.path(percentEncoded: false)),
              let data = try? Data(contentsOf: Self.checksumFile(for: pack.fileName, in: directory))
        else { return nil }
        return String(decoding: data, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: Files

    private static func listFile(in directory: URL) -> URL {
        directory.appending(path: "packs.json", directoryHint: .notDirectory)
    }

    private static func checksumFile(for fileName: String, in directory: URL) -> URL {
        directory.appending(path: fileName + ".sha256", directoryHint: .notDirectory)
    }

    private static func saved(in directory: URL) -> [ReleasePack]? {
        guard let data = try? Data(contentsOf: listFile(in: directory)),
              let list = try? JSONDecoder().decode([ReleasePack].self, from: data), !list.isEmpty
        else { return nil }
        return list
    }

    /// The listed packs, plus the defaults for any pack the list leaves out.
    private static func mapPacks(_ listed: [ReleasePack]) -> [MapPack] {
        let packs = listed.map(\.mapPack)
        return packs + MapPack.defaults.filter { pack in !packs.contains { $0.id == pack.id } }
    }

    private static func size(of file: URL) throws -> Int64 {
        let attributes = try FileManager.default.attributesOfItem(atPath: file.path(percentEncoded: false))
        return (attributes[.size] as? NSNumber)?.int64Value ?? -1
    }

    static func sha256(of file: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: file)
        defer { try? handle.close() }
        var hasher = SHA256()
        while let chunk = try handle.read(upToCount: 1 << 16), !chunk.isEmpty {
            hasher.update(data: chunk)
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }
}
