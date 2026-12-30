import Foundation
import Testing
@testable import KoltarApp

@MainActor
@Suite("Map packs")
struct MapPackStoreTests {
    private func folder() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appending(path: "koltar-packs-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    /// A pack file served from disk, with its listing.
    private func source(_ bytes: [UInt8], name: String, in folder: URL, sha: String? = nil) throws -> ReleasePack {
        let file = folder.appending(path: "src-" + name)
        try Data(bytes).write(to: file)
        return ReleasePack(
            id: name.hasPrefix("rod") ? "rod" : "mu",
            fileName: name,
            url: file.absoluteString,
            sha256: try sha ?? MapPackStore.sha256(of: file),
            bytes: Int64(bytes.count)
        )
    }

    @Test("A listed pack is fetched, checked and kept, and read online until then")
    func fetchesAndKeeps() async throws {
        let src = try folder()
        let packs = try folder()
        defer { try? FileManager.default.removeItem(at: src); try? FileManager.default.removeItem(at: packs) }
        let mu = try source(Array(0..<200), name: "mauritius.pmtiles", in: src)
        let store = MapPackStore(directory: packs, session: .shared)
        #expect(store.packs == MapPack.defaults)

        await store.update { [mu] }
        let kept = packs.appending(path: "mauritius.pmtiles")
        #expect(FileManager.default.fileExists(atPath: kept.path(percentEncoded: false)))
        #expect(try MapPackStore.sha256(of: kept) == mu.sha256)
        #expect(store.packs.first { $0.id == "mu" }?.onlineURL == mu.url)
        #expect(store.packs.contains { $0.id == "rod" }, "a pack the list leaves out keeps its default")
        #expect(store.revision > 0)

        // The next start knows the packs before it is online.
        let again = MapPackStore(directory: packs, session: .shared)
        #expect(again.packs.first { $0.id == "mu" }?.onlineURL == mu.url)
    }

    @Test("A pack that does not match its checksum is not kept")
    func refusesAMismatch() async throws {
        let src = try folder()
        let packs = try folder()
        defer { try? FileManager.default.removeItem(at: src); try? FileManager.default.removeItem(at: packs) }
        let bad = try source(Array(0..<50), name: "rodrigues.pmtiles", in: src, sha: String(repeating: "0", count: 64))
        let store = MapPackStore(directory: packs, session: .shared)
        await store.update { [bad] }
        #expect(!FileManager.default.fileExists(atPath: packs.appending(path: "rodrigues.pmtiles").path(percentEncoded: false)))
    }

    @Test("No manifest leaves the packs as they are")
    func noManifest() async throws {
        let packs = try folder()
        defer { try? FileManager.default.removeItem(at: packs) }
        let store = MapPackStore(directory: packs, session: .shared)
        await store.update { throw URLError(.notConnectedToInternet) }
        #expect(store.packs == MapPack.defaults)
        #expect(store.revision == 0)
    }

    @Test("A pack read online takes its release address")
    func onlineAddress() throws {
        let release = "https://github.com/Faryaan-Khan/koltar/releases/download/tiles-2026-12-29/mauritius.pmtiles"
        let endpoints = MapStyleProvider.Endpoints(
            tilesBase: "https://tiles.example.org",
            glyphs: "",
            sprite: "",
            downloadedPacks: [:],
            packs: [MapPack(id: "mu", fileName: "mauritius.pmtiles", onlineURL: release), .rodrigues]
        )
        #expect(MapStyleProvider.packURL(pack: "mu", endpoints: endpoints) == "pmtiles://" + release)
        #expect(MapStyleProvider.packURL(pack: "rod", endpoints: endpoints) == "pmtiles://https://tiles.example.org/rodrigues.pmtiles")
    }
}
