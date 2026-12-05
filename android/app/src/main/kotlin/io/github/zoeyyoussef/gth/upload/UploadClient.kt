package io.github.zoeyyoussef.gth.upload

import java.io.File
import java.io.IOException

/**
 * The three requests of the protocol (docs/upload.md, "Requests"). An interface so the
 * worker's state machine is tested against a fake ([UploadWorker]'s tests) without a
 * network.
 *
 * Every method throws [IOException] when the Mac can't be reached or answers with a server
 * error (retry later) and [UploadRefused] when it refuses the request for good (4xx: a
 * retry would be refused again).
 */
interface UploadClient {
    /** `GET /v1/recordings/{key}`. */
    fun status(key: String): StatusReport?

    /** `PUT /v1/recordings/{key}/files/{name}` with `X-Sha256`. Idempotent. */
    fun putFile(key: String, name: String, file: File, sha256: String)

    /** `POST /v1/recordings/{key}/commit`; [manifestJson] is [Protocol.manifestJson]. */
    fun commit(key: String, manifestJson: String): StatusReport?
}

/** The Mac refused a request and will refuse it again: [code] is the response's `code`. */
class UploadRefused(val httpStatus: Int, val code: String, message: String) : Exception(message)

/**
 * [UploadClient] over HTTPS to the paired Mac.
 */
// TODO(B5): implement with HttpsURLConnection (no OkHttp):
// - trust: an SSLContext whose X509TrustManager accepts exactly the leaf certificate whose
//   DER SHA-256 equals pairing.certSha256 (compare with MessageDigest.isEqual) and nothing
//   else, and a HostnameVerifier that accepts any name (the pin is the identity; the cert
//   is self-signed for no particular host). Never fall back to the system trust store.
// - address: `resolve` gives the host and port (NsdManager discovery of
//   Protocol.SERVICE_TYPE, else the pairing's own); a discovered address is only a hint,
//   the pin still decides.
// - every request carries `Authorization: Bearer <token>`; the token never appears in a
//   log or an exception message.
// - PUT streams the file (setFixedLengthStreamingMode), never reading it whole into memory.
// - map responses: 2xx parse the body with StatusReport.parse; 4xx throw UploadRefused
//   with the body's `code`; 5xx and connection failures throw IOException.
// Test with a local HTTPS server using a generated key in `src/test` (JVM): a matching pin
// succeeds, another certificate fails, a wrong token is UploadRefused(401).
class HttpsUploadClient(
    private val pairing: Pairing,
    private val resolve: () -> Pair<String, Int>,
) : UploadClient {
    override fun status(key: String): StatusReport? = throw IOException(NOT_YET)

    override fun putFile(key: String, name: String, file: File, sha256: String): Unit =
        throw IOException(NOT_YET)

    override fun commit(key: String, manifestJson: String): StatusReport? =
        throw IOException(NOT_YET)

    private companion object {
        const val NOT_YET = "uploads aren't implemented yet (B5)"
    }
}
