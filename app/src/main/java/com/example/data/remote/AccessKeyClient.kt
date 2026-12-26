package com.example.data.remote

import com.example.core.security.AccessKeyStore
import com.example.core.security.AccessKeyTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AccessKeyVerifyResponse(
  val ok: Boolean,
  val tier: AccessKeyTier,
  val cycleId: String = "",
  val expiresAtMs: Long = 0L,
  val errorMessage: String = "",
)

/**
 * HTTPS client verifying 24h Link4m access keys against the owner's Cloudflare Worker / backend.
 * Zero signing secrets are embedded inside the APK.
 */
class AccessKeyClient(
  private val allowInsecureForTest: Boolean = false,
  private val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(8, TimeUnit.SECONDS)
    .callTimeout(10, TimeUnit.SECONDS)
    .followRedirects(false)
    .build(),
) {
  private val jsonMedia = "application/json; charset=utf-8".toMediaType()

  suspend fun verifyKey(
    serverBaseUrl: String,
    rawKey: String,
    tier: AccessKeyTier,
    deviceId: String = "",
  ): AccessKeyVerifyResponse = withContext(Dispatchers.IO) {
    val cleanBase = serverBaseUrl.trim().trimEnd('/')
    val cleanKey = rawKey.trim().uppercase()
    if (!AccessKeyStore.isSafeHttpsUrl(cleanBase, allowLoopbackHttp = allowInsecureForTest)) {
      return@withContext AccessKeyVerifyResponse(
        ok = false,
        tier = tier,
        errorMessage = "URL máy chủ xác minh phải dùng https://",
      )
    }
    if (cleanKey.length < 4 || cleanKey.length > 40) {
      return@withContext AccessKeyVerifyResponse(
        ok = false,
        tier = tier,
        errorMessage = "Định dạng key không hợp lệ.",
      )
    }
    val payload = JSONObject()
      .put("key", cleanKey)
      .put("tier", tier.code)
      .put("deviceId", deviceId.take(64))
      .toString()

    val req = Request.Builder()
      .url("$cleanBase/api/access-key/verify")
      .post(payload.toRequestBody(jsonMedia))
      .header("Accept", "application/json")
      .build()

    try {
      client.newCall(req).execute().use { resp ->
        val bodyText = resp.body?.string().orEmpty().take(4096)
        val obj = runCatching { JSONObject(bodyText) }.getOrNull()
        if (resp.isSuccessful && obj?.optBoolean("ok", false) == true) {
          val resolvedTier = AccessKeyTier.fromCode(obj.optString("tier", tier.code))
          val expiresAt = obj.optLong("expiresAtMs", 0L)
          if (expiresAt <= 0L) {
            return@withContext AccessKeyVerifyResponse(
              ok = false,
              tier = tier,
              errorMessage = "Máy chủ không trả về hạn sử dụng 24h hợp lệ.",
            )
          }
          AccessKeyVerifyResponse(
            ok = true,
            tier = resolvedTier,
            cycleId = obj.optString("cycleId", ""),
            expiresAtMs = expiresAt,
          )
        } else {
          val msg = obj?.optString("error").orEmpty().ifBlank {
            when (resp.code) {
              403 -> "Key sai hoặc đã hết hạn chu kỳ 24h."
              400 -> "Định dạng key không hợp lệ."
              503 -> "Máy chủ chưa cấu hình KEY_SIGNING_SECRET."
              else -> "Xác minh thất bại (HTTP ${resp.code})."
            }
          }
          AccessKeyVerifyResponse(ok = false, tier = tier, errorMessage = msg)
        }
      }
    } catch (e: Exception) {
      AccessKeyVerifyResponse(
        ok = false,
        tier = tier,
        errorMessage = "Không kết nối được máy chủ xác minh key (${e.javaClass.simpleName}).",
      )
    }
  }
}
