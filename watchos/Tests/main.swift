import Foundation
import CryptoKit

// Cross-language protocol check: uses the same vectors as Android's ProtocolTest.kt.
func hex(_ data: Data) -> String {
    data.map { String(format: "%02x", $0) }.joined()
}

func require(_ condition: @autoclosure () -> Bool, _ message: String) {
    if !condition() {
        print("FAIL: \(message)")
        exit(1)
    }
}

// 1. PBKDF2 vector (same as Kotlin Crypto.deriveKey("ABCD2345")).
let key = Pairing.deriveKey("ABCD2345")!
let keyData = key.withUnsafeBytes { Data($0) }
require(hex(keyData) == "4862c3b7a38d400dfd2d35fb6e22f5b67a0e4f0c5686edf14852d328634067ab", "derived key matches Kotlin vector")
require(Pairing.deriveKey("abcd-2345").map { hex($0.withUnsafeBytes { Data($0) }) } == hex(keyData), "pairing normalization")
require(Pairing.deriveKey("SHORT") == nil, "reject short code")

// 2. Sealed vector produced by Android Crypto.seal (fixed nonce, JSON payload).
let sealed = Data(base64Encoded: "AAECAwQFBgcICQoL9P4rdNAImbcNSkkoGDY6kljPM09eo1bw4of064w5uzhdmCYuyUG6QVMsyNJ52jpUmzSA5onV7kx1f2GV7yHERyCOXwGg2Qe6bY860nbr/+srEzUOi0QGgzDYmDv1KCToI7D/PQCzTQKNEQOABTu7B6dje7UNN6He4L6pdg==")!
let payload = RelayProtocol.decode(sealed: sealed, key: key)
require(payload?.id == "test-1", "id decrypts")
require(payload?.app == "WhatsApp", "app decrypts")
require(payload?.title == "WhatsApp", "title decrypts")
require(payload?.text == "Hi from Android", "text decrypts")
require(payload?.ts == 1700000000000, "timestamp decrypts")
require(payload?.pr == 3, "priority decrypts")

// 3. Wrong code must fail authentication (GCM tag).
let wrongKey = Pairing.deriveKey("ZZZZ9999")!
require(RelayProtocol.decode(sealed: sealed, key: wrongKey) == nil, "wrong pairing code rejected")

// 4. Chunk reassembly across several MTU sizes.
for chunkSize in [19, 63, 180, 511] {
    var reassembler = RelayProtocol.Reassembler()
    var offset = 0
    var complete: Data?
    while offset < sealed.count {
        let end = min(offset + chunkSize, sealed.count)
        var chunk = Data([end < sealed.count ? RelayProtocol.flagMore : RelayProtocol.flagLast])
        chunk.append(sealed[offset..<end])
        complete = reassembler.accept(chunk) ?? complete
        offset = end
    }
    require(complete == sealed, "reassembled blob for chunk size \(chunkSize)")
    let decoded = RelayProtocol.decode(sealed: complete!, key: key)
    require(decoded?.text == "Hi from Android", "payload decrypts after chunking at \(chunkSize)")
}

// 5. Formatting helpers.
require(Pairing.format("abcd2345") == "ABCD-2345", "format pairing code")
print("SWIFT PROTOCOL TESTS PASSED")
