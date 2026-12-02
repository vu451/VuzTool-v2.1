package com.example.security

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object CryptoVault {
  private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
  private const val MASTER_ALIAS = "vuz_tool_master_aes_v1"
  private const val HMAC_ALIAS = "vuz_tool_license_hmac_v1"
  private const val PBKDF2_ALGO = "PBKDF2WithHmacSHA256"
  private const val PBKDF2_ITERATIONS = 120_000
  private const val SALT_BYTES = 16
  private const val KEY_BITS = 256
  private const val GCM_TAG_BITS = 128
  private const val GCM_IV_BYTES = 12

  private val random = SecureRandom()

  // Fallback ephemeral key for Robolectric JVM tests where AndroidKeyStore is absent
  private val jvmFallbackAesKey: SecretKey by lazy {
    val bytes = ByteArray(32).also { random.nextBytes(it) }
    SecretKeySpec(bytes, "AES")
  }
  private val jvmFallbackHmacKey: SecretKey by lazy {
    val bytes = ByteArray(32).also { random.nextBytes(it) }
    SecretKeySpec(bytes, "HmacSHA256")
  }

  fun hashPassword(password: String): String {
    val salt = ByteArray(SALT_BYTES)
    random.nextBytes(salt)
    val hash = pbkdf2(password.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
    return "pbkdf2_sha256\$$PBKDF2_ITERATIONS\$${b64(salt)}\$${b64(hash)}"
  }

  fun verifyPassword(password: String, stored: String): Boolean {
    val parts = stored.split("$")
    if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
    val iter = parts[1].toIntOrNull() ?: return false
    val salt = runCatching { unb64(parts[2]) }.getOrNull() ?: return false
    val expected = runCatching { unb64(parts[3]) }.getOrNull() ?: return false
    val actual = pbkdf2(password.toCharArray(), salt, iter, expected.size * 8)
    return MessageDigest.isEqual(actual, expected)
  }

  fun passwordProblem(password: String, username: String): String? {
    if (password.length < 8) return "Mật khẩu phải có ít nhất 8 ký tự / Password must be at least 8 characters"
    if (password.equals(username, ignoreCase = true)) return "Mật khẩu không được trùng tên đăng nhập / Password cannot match username"
    val hasLetter = password.any { it.isLetter() }
    val hasDigitOrSymbol = password.any { !it.isLetter() }
    if (!hasLetter || !hasDigitOrSymbol) return "Mật khẩu cần kết hợp chữ và số hoặc ký tự / Use letters and numbers or symbols"
    return null
  }

  fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
  }

  fun sha256Bytes(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
  }

  fun generateActivationCode(): String {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    val groups = (1..4).map {
      (1..4).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }
    return "VUZ-${groups.joinToString("-")}"
  }

  fun generateRecoveryCodes(count: Int = 4): List<String> {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    return (1..count).map {
      val a = (1..4).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
      val b = (1..4).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
      "RCV-$a-$b"
    }
  }

  fun maskApiKey(rawKey: String): String {
    val trimmed = rawKey.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.length <= 8) return "••••" + trimmed.takeLast(2)
    return trimmed.take(4) + "••••" + trimmed.takeLast(4)
  }

  fun encryptSecret(plaintext: String): String {
    if (plaintext.isEmpty()) return ""
    val key = getOrCreateMasterAesKey()
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    val ct = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
    return "v1:${b64(iv)}:${b64(ct)}"
  }

  fun decryptSecret(ciphertext: String): String {
    if (ciphertext.isEmpty()) return ""
    val parts = ciphertext.split(":")
    if (parts.size != 3 || parts[0] != "v1") return ""
    return runCatching {
      val iv = unb64(parts[1])
      val ct = unb64(parts[2])
      val key = getOrCreateMasterAesKey()
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
      String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }.getOrDefault("")
  }

  @JsonClass(generateAdapter = true)
  data class EncryptedEnvelope(
    val format: String,
    val iter: Int,
    val salt: String,
    val iv: String,
    val data: String,
  )

  private val envelopeAdapter by lazy {
    Moshi.Builder().add(KotlinJsonAdapterFactory()).build().adapter(EncryptedEnvelope::class.java).indent("  ")
  }

  fun encryptWithPassphrase(plaintext: String, passphrase: String): String {
    val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
    val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
    val derived = pbkdf2(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
    val key = SecretKeySpec(derived, "AES")
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
    val ct = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
    return envelopeAdapter.toJson(
      EncryptedEnvelope(
        format = "vuztool-backup-v1",
        iter = PBKDF2_ITERATIONS,
        salt = b64(salt),
        iv = b64(iv),
        data = b64(ct),
      )
    )
  }

  fun decryptWithPassphrase(encryptedJson: String, passphrase: String): String? {
    return runCatching {
      val env = envelopeAdapter.fromJson(encryptedJson) ?: return null
      if (env.format != "vuztool-backup-v1") return null
      val salt = unb64(env.salt)
      val iv = unb64(env.iv)
      val ct = unb64(env.data)
      val derived = pbkdf2(passphrase.toCharArray(), salt, env.iter, KEY_BITS)
      val key = SecretKeySpec(derived, "AES")
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
      String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }.getOrNull()
  }

  fun signLicensePayload(payload: String): String {
    val key = getOrCreateHmacKey()
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(key)
    return mac.doFinal(payload.toByteArray(StandardCharsets.UTF_8))
      .joinToString("") { "%02x".format(it) }
  }

  fun verifyLicensePayload(payload: String, expectedHex: String): Boolean {
    if (expectedHex.isBlank()) return false
    val actual = signLicensePayload(payload)
    return MessageDigest.isEqual(
      actual.toByteArray(StandardCharsets.UTF_8),
      expectedHex.toByteArray(StandardCharsets.UTF_8),
    )
  }

  fun computeDeviceId(context: Context): String {
    val prefs = context.getSharedPreferences("vuz_device_id", Context.MODE_PRIVATE)
    val existing = prefs.getString("device_id", null)
    if (!existing.isNullOrBlank()) return existing
    val androidId = runCatching {
      Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
    }.getOrNull().orEmpty()
    val raw = "${Build.MANUFACTURER}:${Build.MODEL}:${Build.BOARD}:$androidId:${generateToken(16)}"
    val fp = "DEV-" + sha256Hex(raw).take(16).uppercase()
    prefs.edit().putString("device_id", fp).apply()
    return fp
  }

  fun checkKeystoreIntegrity(): Pair<Boolean, String> {
    return runCatching {
      val ks = KeyStore.getInstance(KEYSTORE_PROVIDER)
      ks.load(null)
      getOrCreateMasterAesKey()
      true to "AndroidKeyStore AES-256-GCM active"
    }.getOrElse {
      false to "Fallback cipher active (${it.javaClass.simpleName})"
    }
  }

  private fun getOrCreateMasterAesKey(): SecretKey {
    return runCatching {
      val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
      val existing = ks.getKey(MASTER_ALIAS, null) as? SecretKey
      if (existing != null) return existing
      val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
      gen.init(
        KeyGenParameterSpec.Builder(
          MASTER_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(256)
          .build()
      )
      gen.generateKey()
    }.getOrElse { jvmFallbackAesKey }
  }

  private fun getOrCreateHmacKey(): SecretKey {
    return runCatching {
      val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
      val existing = ks.getKey(HMAC_ALIAS, null) as? SecretKey
      if (existing != null) return existing
      val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE_PROVIDER)
      gen.init(
        KeyGenParameterSpec.Builder(HMAC_ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
          .build()
      )
      gen.generateKey()
    }.getOrElse { jvmFallbackHmacKey }
  }

  private fun pbkdf2(chars: CharArray, salt: ByteArray, iterations: Int, bits: Int): ByteArray {
    val spec = PBEKeySpec(chars, salt, iterations, bits)
    return SecretKeyFactory.getInstance(PBKDF2_ALGO).generateSecret(spec).encoded
  }

  private fun b64(bytes: ByteArray): String =
    runCatching { Base64.encodeToString(bytes, Base64.NO_WRAP) }
      .getOrElse { java.util.Base64.getEncoder().encodeToString(bytes) }

  private fun unb64(str: String): ByteArray =
    runCatching { Base64.decode(str, Base64.NO_WRAP) }
      .getOrElse { java.util.Base64.getDecoder().decode(str) }

  fun generateToken(bytesCount: Int = 32): String {
    val buf = ByteArray(bytesCount)
    random.nextBytes(buf)
    return runCatching { Base64.encodeToString(buf, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
      .getOrElse { java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(buf) }
  }
}
