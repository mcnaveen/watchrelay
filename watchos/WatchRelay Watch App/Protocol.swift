import Foundation
import CryptoKit
import CommonCrypto

/// Pairing code helpers. Mirrors `Pairing` + `Crypto` on the Android side.
enum Pairing {
    static let codeLength = 8
    static let salt = "WatchRelay/v1/pairing"
    static let iterations: UInt32 = 120_000
    static let keyBytes = 32

    static func normalize(_ code: String) -> String {
        String(code.uppercased().filter { ($0 >= "A" && $0 <= "Z") || ($0 >= "0" && $0 <= "9") })
    }

    static func format(_ code: String) -> String {
        let n = normalize(code)
        guard n.count == codeLength else { return n }
        let mid = n.index(n.startIndex, offsetBy: 4)
        return "\(n[..<mid])-\(n[mid...])"
    }

    /// PBKDF2-HMAC-SHA256(pairingCode, "WatchRelay/v1/pairing", 120000, 32) → 256-bit AES key.
    static func deriveKey(_ code: String) -> SymmetricKey? {
        let normalized = normalize(code)
        guard normalized.count == codeLength else { return nil }
        let password = Array(normalized.utf8)
        let saltBytes = Array(salt.utf8)
        var derived = [UInt8](repeating: 0, count: keyBytes)
        let status = password.withUnsafeBytes { pwRaw in
            saltBytes.withUnsafeBytes { saltRaw in
                CCKeyDerivationPBKDF(
                    CCPBKDFAlgorithm(kCCPBKDF2),
                    pwRaw.bindMemory(to: Int8.self).baseAddress,
                    password.count,
                    saltRaw.bindMemory(to: UInt8.self).baseAddress,
                    saltBytes.count,
                    CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                    iterations,
                    &derived,
                    derived.count
                )
            }
        }
        guard status == kCCSuccess else { return nil }
        return SymmetricKey(data: Data(derived))
    }
}

/// JSON payload sent by the Android app inside the encrypted blob.
struct RelayPayload: Codable, Identifiable, Equatable {
    let v: Int?
    let id: String
    let app: String
    let title: String
    let text: String
    let ts: Double
    let pr: Int?

    var displayTitle: String { title.isEmpty ? app : title }

    enum CodingKeys: String, CodingKey {
        case v, id, app, title, text, ts, pr
    }
}

/// BLE framing shared with Android: chunk = [flag][data...], 0x01 = more, 0x00 = last.
/// The sealed blob layout (nonce || ciphertext || tag) matches CryptoKit's
/// `AES.GCM.SealedBox(combined:)` exactly.
enum RelayProtocol {
    static let flagMore: UInt8 = 0x01
    static let flagLast: UInt8 = 0x00

    struct Reassembler {
        private var buffer = Data()

        mutating func accept(_ chunk: Data) -> Data? {
            guard let flag = chunk.first else { return nil }
            buffer.append(chunk.dropFirst())
            if flag == RelayProtocol.flagLast {
                let complete = buffer
                buffer.removeAll(keepingCapacity: true)
                return complete
            }
            return nil
        }

        mutating func reset() {
            buffer.removeAll(keepingCapacity: true)
        }
    }

    /// Seals a small JSON control message (e.g. the APNs token) and splits it
    /// into [flag][chunk] frames for writes on the RX characteristic.
    static func encodeControl(_ object: [String: Any], key: SymmetricKey, maxChunkSize: Int = 180) -> [Data] {
        guard let json = try? JSONSerialization.data(withJSONObject: object),
              let sealed = try? AES.GCM.seal(json, using: key),
              let combined = sealed.combined else { return [] }
        let bytes = [UInt8](combined)
        let per = max(2, maxChunkSize) - 1
        var frames: [Data] = []
        var offset = 0
        while offset < bytes.count {
            let end = min(offset + per, bytes.count)
            var frame = Data([end < bytes.count ? flagMore : flagLast])
            frame.append(contentsOf: bytes[offset..<end])
            frames.append(frame)
            offset = end
        }
        return frames
    }

    static func decode(sealed: Data, key: SymmetricKey) -> RelayPayload? {
        guard sealed.count > 12 else { return nil }
        do {
            let box = try AES.GCM.SealedBox(combined: sealed)
            let plain = try AES.GCM.open(box, using: key)
            return try JSONDecoder().decode(RelayPayload.self, from: plain)
        } catch {
            return nil
        }
    }
}
