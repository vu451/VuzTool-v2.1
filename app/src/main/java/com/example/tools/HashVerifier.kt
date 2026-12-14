package com.example.tools

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class ContentRangeInfo(
  val start: Long,
  val end: Long,
  val total: Long?,
)

object HashVerifier {

  private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
  private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

  /**
   * Normalizes SHA-256 strings across OTA manifests, plugin catalogs, GitHub API digests, and user clipboard inputs:
   * strips surrounding whitespace, internal spaces, and optional `sha256:` / `sha-256:` prefixes, then lowercases.
   */
  fun normalizeSha256(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    var cleaned = raw.trim()
      .replace(Regex("\\s+"), "")
      .lowercase()
    cleaned = cleaned
      .removePrefix("sha256:")
      .removePrefix("sha-256:")
      .trim()
    return cleaned
  }

  fun isValidSha256Hex(raw: String?): Boolean =
    SHA256_REGEX.matches(normalizeSha256(raw))

  fun verifySha256(actualRaw: String?, expectedRaw: String?): Boolean {
    val actual = normalizeSha256(actualRaw)
    val expected = normalizeSha256(expectedRaw)
    if (expected.isEmpty()) return true
    if (!SHA256_REGEX.matches(actual) || !SHA256_REGEX.matches(expected)) return false
    return actual == expected
  }

  fun computeFileSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(16 * 1024)
    FileInputStream(file).use { input ->
      while (true) {
        val n = input.read(buf)
        if (n <= 0) break
        digest.update(buf, 0, n)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  fun computeBytesSha256(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    return digest.digest(bytes).joinToString("") { "%02x".format(it) }
  }

  /**
   * Parses an HTTP `Content-Range` header such as `bytes 1024-2047/4096` or `bytes 0-511/(unknown)`.
   */
  fun parseContentRange(headerValue: String?): ContentRangeInfo? {
    val clean = headerValue?.trim().orEmpty()
    if (clean.isEmpty()) return null
    val match = CONTENT_RANGE_REGEX.matchEntire(clean) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    if (end < start) return null
    val totalStr = match.groupValues[3]
    val total = if (totalStr == "*") null else totalStr.toLongOrNull()?.takeIf { it > end } ?: return null
    return ContentRangeInfo(start = start, end = end, total = total)
  }
}
