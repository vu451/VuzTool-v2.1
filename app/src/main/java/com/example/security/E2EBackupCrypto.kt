package com.example.security

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class Argon2ParamsSpec(
  val memoryKiB: Int = 16_384, // 16 MiB
  val iterations: Int = 3,
  val parallelism: Int = 1,
)

/**
 * E2E Backup cryptography using Argon2id (BouncyCastle) + AES-256-GCM
 * with authenticated header metadata via GCM AAD.
 */
object E2EBackupCrypto {
  const val MAGIC = "VUZBAK2"
  const val FORMAT_VERSION = 2
  private const val SALT_BYTES = 16
  private const val IV_BYTES = 12 // 96-bit IV
  private const val KEY_BYTES = 32 // 256-bit AES key
  private const val GCM_TAG_BITS = 128

  private val random = SecureRandom()

  fun deriveKeyArgon2id(
    password: String,
    salt: ByteArray,
    params: Argon2ParamsSpec = Argon2ParamsSpec(),
  ): ByteArray {
    val builder = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
      .withVersion(Argon2Parameters.ARGON2_VERSION_13)
      .withSalt(salt)
      .withMemoryAsKB(params.memoryKiB)
      .withIterations(params.iterations)
      .withParallelism(params.parallelism)
    val generator = Argon2BytesGenerator()
    generator.init(builder.build())
    val out = ByteArray(KEY_BYTES)
    generator.generateBytes(password.toCharArray(), out)
    return out
  }

  private fun buildCanonicalAad(
    magic: String,
    version: Int,
    params: Argon2ParamsSpec,
    saltB64: String,
    ivB64: String,
  ): ByteArray {
    val aadString = "$magic|v$version|m=${params.memoryKiB}|t=${params.iterations}|p=${params.parallelism}|s=$saltB64|iv=$ivB64"
    return aadString.toByteArray(StandardCharsets.UTF_8)
  }

  fun encrypt(
    plaintextJson: String,
    password: String,
    params: Argon2ParamsSpec = Argon2ParamsSpec(),
  ): String {
    require(password.length >= 8) { "Backup password must be at least 8 characters" }
    val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
    val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
    val saltB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(salt)
    val ivB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(iv)

    val keyBytes = deriveKeyArgon2id(password, salt, params)
    val aad = buildCanonicalAad(MAGIC, FORMAT_VERSION, params, saltB64, ivB64)

    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
    cipher.updateAAD(aad)
    val ciphertext = cipher.doFinal(plaintextJson.toByteArray(StandardCharsets.UTF_8))
    val ctB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(ciphertext)

    return JSONObject().apply {
      put("magic", MAGIC)
      put("version", FORMAT_VERSION)
      put("kdf", "argon2id")
      put("memoryKiB", params.memoryKiB)
      put("iterations", params.iterations)
      put("parallelism", params.parallelism)
      put("salt", saltB64)
      put("iv", ivB64)
      put("ciphertext", ctB64)
    }.toString(2)
  }

  /**
   * Decrypts a v2 E2E backup envelope. Throws [javax.crypto.AEADBadTagException] or
   * [IllegalArgumentException] on wrong password, tampered ciphertext, or tampered header/AAD.
   */
  fun decrypt(envelopeJson: String, password: String): String {
    val obj = JSONObject(envelopeJson)
    val magic = obj.optString("magic", "")
    val version = obj.optInt("version", 0)
    require(magic == MAGIC && version == FORMAT_VERSION) { "Unsupported backup format: $magic v$version" }
    require(obj.optString("kdf", "") == "argon2id") { "Unsupported KDF" }

    val params = Argon2ParamsSpec(
      memoryKiB = obj.getInt("memoryKiB").also { require(it in 1024..262_144) { "Invalid Argon2 memory" } },
      iterations = obj.getInt("iterations").also { require(it in 1..20) { "Invalid Argon2 iterations" } },
      parallelism = obj.getInt("parallelism").also { require(it in 1..8) { "Invalid Argon2 parallelism" } },
    )
    val saltB64 = obj.getString("salt")
    val ivB64 = obj.getString("iv")
    val ctB64 = obj.getString("ciphertext")

    val salt = Base64.getUrlDecoder().decode(saltB64)
    val iv = Base64.getUrlDecoder().decode(ivB64)
    val ciphertext = Base64.getUrlDecoder().decode(ctB64)
    require(iv.size == IV_BYTES) { "Invalid GCM IV length" }

    val keyBytes = deriveKeyArgon2id(password, salt, params)
    val aad = buildCanonicalAad(magic, version, params, saltB64, ivB64)

    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
    cipher.updateAAD(aad)
    val plain = cipher.doFinal(ciphertext)
    return String(plain, StandardCharsets.UTF_8)
  }
}
