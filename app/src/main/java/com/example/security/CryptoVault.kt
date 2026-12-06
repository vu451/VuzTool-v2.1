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
  private const val SCRYPT_N = 16_384
  private const val SCRYPT_R = 8
  private const val SCRYPT_P = 1
  private const val SCRYPT_DK_LEN = 32
  private const val SALT_BYTES = 16
  private const val KEY_BITS = 256
  private const val GCM_TAG_BITS = 128
  private const val GCM_IV_BYTES = 12

  private val random = SecureRandom()

  private fun isJvmTestEnvironment(): Boolean {
    val runtime = System.getProperty("java.runtime.name").orEmpty()
    val vmName = System.getProperty("java.vm.name").orEmpty()
    val robolectric = System.getProperty("robolectric.offline") != null ||
      runCatching { Class.forName("org.robolectric.Robolectric") }.isSuccess
    return robolectric || (!runtime.contains("Android", ignoreCase = true) && !vmName.contains("Dalvik", ignoreCase = true))
  }

  // Fallback ephemeral key ONLY for Robolectric/JVM unit tests where AndroidKeyStore is absent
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
    val dk = scrypt(password.toByteArray(StandardCharsets.UTF_8), salt, SCRYPT_N, SCRYPT_R, SCRYPT_P, SCRYPT_DK_LEN)
    return "scrypt\$$SCRYPT_N\$$SCRYPT_R\$$SCRYPT_P\$${b64Url(salt)}\$${b64Url(dk)}"
  }

  fun needsPasswordRehash(stored: String): Boolean = !stored.startsWith("scrypt\$")

  fun verifyPassword(password: String, stored: String): Boolean {
    if (stored.startsWith("scrypt\$")) {
      val parts = stored.split("$")
      if (parts.size != 6) return false
      val n = parts[1].toIntOrNull() ?: return false
      val r = parts[2].toIntOrNull() ?: return false
      val p = parts[3].toIntOrNull() ?: return false
      if (n < 1024 || r < 1 || p < 1 || (n and (n - 1)) != 0) return false
      val salt = runCatching { unb64Url(parts[4]) }.getOrNull() ?: return false
      val expected = runCatching { unb64Url(parts[5]) }.getOrNull() ?: return false
      val actual = scrypt(password.toByteArray(StandardCharsets.UTF_8), salt, n, r, p, expected.size)
      return MessageDigest.isEqual(actual, expected)
    }
    val parts = stored.split("$")
    if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
    val iter = parts[1].toIntOrNull() ?: return false
    val salt = runCatching { unb64(parts[2]) }.getOrNull() ?: return false
    val expected = runCatching { unb64(parts[3]) }.getOrNull() ?: return false
    val actual = pbkdf2(password.toCharArray(), salt, iter, expected.size * 8)
    return MessageDigest.isEqual(actual, expected)
  }

  fun hashRecoveryCode(rawCode: String): String =
    hashPassword(rawCode.trim().uppercase())

  fun verifyRecoveryCode(rawCode: String, storedHash: String): Boolean {
    val normalized = rawCode.trim().uppercase()
    if (storedHash.startsWith("scrypt\$") || storedHash.startsWith("pbkdf2_sha256\$")) {
      return verifyPassword(normalized, storedHash)
    }
    // Legacy unsalted SHA-256 recovery code support
    val legacyHex = sha256Hex(normalized)
    return MessageDigest.isEqual(
      legacyHex.toByteArray(StandardCharsets.UTF_8),
      storedHash.trim().lowercase().toByteArray(StandardCharsets.UTF_8),
    )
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
    }.getOrElse { err ->
      if (isJvmTestEnvironment()) jvmFallbackAesKey
      else throw SecurityException("AndroidKeyStore AES key unavailable: ${err.message}", err)
    }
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
    }.getOrElse { err ->
      if (isJvmTestEnvironment()) jvmFallbackHmacKey
      else throw SecurityException("AndroidKeyStore HMAC key unavailable: ${err.message}", err)
    }
  }

  private fun pbkdf2(chars: CharArray, salt: ByteArray, iterations: Int, bits: Int): ByteArray {
    val spec = PBEKeySpec(chars, salt, iterations, bits)
    return SecretKeyFactory.getInstance(PBKDF2_ALGO).generateSecret(spec).encoded
  }

  private fun pbkdf2Bytes(password: ByteArray, salt: ByteArray, iterations: Int, dkLen: Int): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(password, "HmacSHA256"))
    val hLen = mac.macLength
    val l = (dkLen + hLen - 1) / hLen
    val out = ByteArray(l * hLen)
    val u = ByteArray(hLen)
    val t = ByteArray(hLen)
    val blockInput = ByteArray(salt.size + 4)
    System.arraycopy(salt, 0, blockInput, 0, salt.size)
    for (i in 1..l) {
      blockInput[salt.size] = ((i ushr 24) and 0xFF).toByte()
      blockInput[salt.size + 1] = ((i ushr 16) and 0xFF).toByte()
      blockInput[salt.size + 2] = ((i ushr 8) and 0xFF).toByte()
      blockInput[salt.size + 3] = (i and 0xFF).toByte()
      var prev = mac.doFinal(blockInput)
      System.arraycopy(prev, 0, t, 0, hLen)
      for (c in 2..iterations) {
        prev = mac.doFinal(prev)
        for (k in 0 until hLen) {
          t[k] = (t[k].toInt() xor prev[k].toInt()).toByte()
        }
      }
      System.arraycopy(t, 0, out, (i - 1) * hLen, hLen)
    }
    return out.copyOf(dkLen)
  }

  // RFC 7914 scrypt KDF using PBKDF2-HMAC-SHA256 + Salsa20/8 core
  private fun scrypt(password: ByteArray, salt: ByteArray, n: Int, r: Int, p: Int, dkLen: Int): ByteArray {
    val mflen = 128 * r
    val b = pbkdf2Bytes(password, salt, 1, p * mflen)
    val xy = ByteArray(2 * mflen)
    val v = ByteArray(n * mflen)
    for (i in 0 until p) {
      smix(b, i * mflen, r, n, v, xy)
    }
    return pbkdf2Bytes(password, b, 1, dkLen)
  }

  private fun smix(b: ByteArray, bi: Int, r: Int, n: Int, v: ByteArray, xy: ByteArray) {
    val xi = 0
    val yi = 128 * r
    System.arraycopy(b, bi, xy, xi, yi)
    for (i in 0 until n) {
      System.arraycopy(xy, xi, v, i * yi, yi)
      blockMix(xy, xi, yi, r)
    }
    for (i in 0 until n) {
      val j = integerify(xy, xi, r) and (n - 1)
      xorBytes(xy, xi, v, j * yi, yi)
      blockMix(xy, xi, yi, r)
    }
    System.arraycopy(xy, xi, b, bi, yi)
  }

  private fun blockMix(xy: ByteArray, xi: Int, yi: Int, r: Int) {
    val x = ByteArray(64)
    System.arraycopy(xy, xi + (2 * r - 1) * 64, x, 0, 64)
    for (i in 0 until 2 * r) {
      xorBytes(x, 0, xy, xi + i * 64, 64)
      salsa208(x)
      System.arraycopy(x, 0, xy, yi + i * 64, 64)
    }
    for (i in 0 until r) {
      System.arraycopy(xy, yi + (i * 2) * 64, xy, xi + i * 64, 64)
    }
    for (i in 0 until r) {
      System.arraycopy(xy, yi + (i * 2 + 1) * 64, xy, xi + (i + r) * 64, 64)
    }
  }

  private fun salsa208(b: ByteArray) {
    val b32 = IntArray(16)
    val x = IntArray(16)
    for (i in 0 until 16) {
      b32[i] = (b[i * 4].toInt() and 0xFF) or
        ((b[i * 4 + 1].toInt() and 0xFF) shl 8) or
        ((b[i * 4 + 2].toInt() and 0xFF) shl 16) or
        ((b[i * 4 + 3].toInt() and 0xFF) shl 24)
      x[i] = b32[i]
    }
    fun rotl(v: Int, c: Int) = (v shl c) or (v ushr (32 - c))
    for (i in 0 until 8 step 2) {
      x[4] = x[4] xor rotl(x[0] + x[12], 7); x[8] = x[8] xor rotl(x[4] + x[0], 9)
      x[12] = x[12] xor rotl(x[8] + x[4], 13); x[0] = x[0] xor rotl(x[12] + x[8], 18)
      x[9] = x[9] xor rotl(x[5] + x[1], 7); x[13] = x[13] xor rotl(x[9] + x[5], 9)
      x[1] = x[1] xor rotl(x[13] + x[9], 13); x[5] = x[5] xor rotl(x[1] + x[13], 18)
      x[14] = x[14] xor rotl(x[10] + x[6], 7); x[2] = x[2] xor rotl(x[14] + x[10], 9)
      x[6] = x[6] xor rotl(x[2] + x[14], 13); x[10] = x[10] xor rotl(x[6] + x[2], 18)
      x[3] = x[3] xor rotl(x[15] + x[11], 7); x[7] = x[7] xor rotl(x[3] + x[15], 9)
      x[11] = x[11] xor rotl(x[7] + x[3], 13); x[15] = x[15] xor rotl(x[11] + x[7], 18)

      x[1] = x[1] xor rotl(x[0] + x[3], 7); x[2] = x[2] xor rotl(x[1] + x[0], 9)
      x[3] = x[3] xor rotl(x[2] + x[1], 13); x[0] = x[0] xor rotl(x[3] + x[2], 18)
      x[6] = x[6] xor rotl(x[5] + x[4], 7); x[7] = x[7] xor rotl(x[6] + x[5], 9)
      x[4] = x[4] xor rotl(x[7] + x[6], 13); x[5] = x[5] xor rotl(x[4] + x[7], 18)
      x[11] = x[11] xor rotl(x[10] + x[9], 7); x[8] = x[8] xor rotl(x[11] + x[10], 9)
      x[9] = x[9] xor rotl(x[8] + x[11], 13); x[10] = x[10] xor rotl(x[9] + x[8], 18)
      x[12] = x[12] xor rotl(x[15] + x[14], 7); x[13] = x[13] xor rotl(x[12] + x[15], 9)
      x[14] = x[14] xor rotl(x[13] + x[12], 13); x[15] = x[15] xor rotl(x[14] + x[13], 18)
    }
    for (i in 0 until 16) {
      val v = b32[i] + x[i]
      b[i * 4] = (v and 0xFF).toByte()
      b[i * 4 + 1] = ((v ushr 8) and 0xFF).toByte()
      b[i * 4 + 2] = ((v ushr 16) and 0xFF).toByte()
      b[i * 4 + 3] = ((v ushr 24) and 0xFF).toByte()
    }
  }

  private fun integerify(b: ByteArray, bi: Int, r: Int): Int {
    val off = bi + (2 * r - 1) * 64
    return (b[off].toInt() and 0xFF) or
      ((b[off + 1].toInt() and 0xFF) shl 8) or
      ((b[off + 2].toInt() and 0xFF) shl 16) or
      ((b[off + 3].toInt() and 0xFF) shl 24)
  }

  private fun xorBytes(dest: ByteArray, di: Int, src: ByteArray, si: Int, len: Int) {
    for (i in 0 until len) {
      dest[di + i] = (dest[di + i].toInt() xor src[si + i].toInt()).toByte()
    }
  }

  private fun b64(bytes: ByteArray): String =
    runCatching { Base64.encodeToString(bytes, Base64.NO_WRAP) }
      .getOrElse { java.util.Base64.getEncoder().encodeToString(bytes) }

  private fun unb64(str: String): ByteArray =
    runCatching { Base64.decode(str, Base64.NO_WRAP) }
      .getOrElse { java.util.Base64.getDecoder().decode(str) }

  private fun b64Url(bytes: ByteArray): String =
    runCatching { Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
      .getOrElse { java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) }

  private fun unb64Url(str: String): ByteArray =
    runCatching { Base64.decode(str, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
      .getOrElse { java.util.Base64.getUrlDecoder().decode(str) }

  fun generateToken(bytesCount: Int = 32): String {
    val buf = ByteArray(bytesCount)
    random.nextBytes(buf)
    return runCatching { Base64.encodeToString(buf, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
      .getOrElse { java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(buf) }
  }
}
