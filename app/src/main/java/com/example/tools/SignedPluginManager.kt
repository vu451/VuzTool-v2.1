package com.example.tools

import android.util.Base64
import com.example.data.local.PluginEntity
import com.example.security.CryptoVault
import com.example.security.Ed25519Verifier
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

enum class VuzPluginType(val code: String, val labelVi: String, val labelEn: String) {
  DECLARATIVE("DECLARATIVE", "Khai báo JSON", "Declarative"),
  WEBAPP("WEBAPP", "WebApp Sandbox", "WebApp"),
  THEME("THEME", "Giao diện Theme", "Theme"),
  APK("APK", "APK Tiện ích", "APK Utility"),
  SCRIPT("SCRIPT", "Script (Cổng sau)", "Script (Next Gate)");

  companion object {
    fun fromCode(code: String): VuzPluginType =
      entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: DECLARATIVE
  }
}

data class SignedCatalogPlugin(
  val id: String,
  val nameVi: String,
  val nameEn: String,
  val descriptionVi: String,
  val descriptionEn: String,
  val version: String,
  val author: String,
  val category: String,
  val pluginType: VuzPluginType,
  val downloadUrl: String,
  val sha256: String,
  val signerCertSha256: String,
  val permissions: List<String>,
  val accentHex: String,
  val manifestJson: String,
  val trustLevel: String = "OFFICIAL",
  val licenseType: String = "MIT",
  val sourceUrl: String = "",
  val entrypoint: String = "",
  val signatureEd25519B64: String = "",
  val authorPublicKeyHex: String = "",
  val installCount: Int = 0,
  val ratingAvg: Double = 0.0,
  val ratingCount: Int = 0,
) {
  val packageName: String
    get() = runCatching { JSONObject(manifestJson).optString("package_name", "") }.getOrDefault("")

  val webAppUrl: String
    get() = runCatching {
      JSONObject(manifestJson).optString("url", downloadUrl)
    }.getOrDefault(downloadUrl)

  val themePackId: String
    get() = runCatching {
      JSONObject(manifestJson).optString("theme_pack_id", id)
    }.getOrDefault(id)
}

data class VerifiedPluginCatalog(
  val catalogVersion: Int,
  val issuedAt: Long,
  val revokedIds: Set<String>,
  val plugins: List<SignedCatalogPlugin>,
  val signatureVerified: Boolean,
  val source: String,
)

object SignedPluginManager {

  // Ed25519 public key matching the official Vz Tool GitHub/Offline plugin catalog
  const val DEFAULT_CATALOG_PUBLIC_KEY_HEX =
    "a521e13af21f609623aff034d6d6e57bb06de29be27484b8646beaad0130a696"

  private const val BUILTIN_CATALOG_SIG_B64 =
    "T7x0Gc6DOUCiqLXE4WGGB8W3zs6pn_-IYFj2F_SnbWmlRU3pIj6pVhunGtVXPyNku2Q-4h7oFvWmLOMulqwoAQ"

  private val BUILTIN_CANONICAL_PAYLOAD_JSON =
    """{"catalog_version":1,"issued_at":1796380000000,"plugins":[{"accent_hex":"#00F0FF","author":"Kim Vu Official","category":"WebApp","description_en":"Official Kim Vu APK releases inside sandboxed HTTPS WebView.","description_vi":"Trang phat hanh APK va ma nguon Kim Vu (WebView HTTPS Sandbox).","download_url":"https://github.com/vu451/VuzTool-v2.1/releases","id":"webapp_kimvu_docs","manifest_json":"{\"action\":\"open_sandbox_webapp\",\"url\":\"https://github.com/vu451/VuzTool-v2.1/releases\"}","name_en":"Kim Vu GitHub Releases","name_vi":"Kim Vu GitHub Releases","permissions":["INTERNET"],"plugin_type":"WEBAPP","sha256":"860fa13b48e8b3155acc93cb348360789529681289ce9f424a02c2dc3b7cb948","signer_cert_sha256":"","version":"1.0.0"},{"accent_hex":"#8B5CF6","author":"Kim Vu Official","category":"WebApp","description_en":"Open CyberChef workbench in isolated HTTPS WebView.","description_vi":"Mo cong cu xu ly chuoi, giai ma va hex/base64 HTTPS cach ly.","download_url":"https://gchq.github.io/CyberChef/","id":"webapp_regex_play","manifest_json":"{\"action\":\"open_sandbox_webapp\",\"url\":\"https://gchq.github.io/CyberChef/\"}","name_en":"CyberChef Web Sandbox","name_vi":"CyberChef Web Sandbox","permissions":["INTERNET"],"plugin_type":"WEBAPP","sha256":"965e7c5c27e01c4cc381d86c1889442a80d9598eee680afe36169d176ac2b8bc","signer_cert_sha256":"","version":"1.0.0"},{"accent_hex":"#FF6EC7","author":"Kim Vu Official","category":"Theme","description_en":"Neon rose & deep violet Material 3 palette applied live.","description_vi":"Bang mau hong neon & tim tram ap dung dong bo toan app.","download_url":"","id":"theme_cyber_sakura","manifest_json":"{\"action\":\"apply_theme\",\"theme_pack_id\":\"theme_cyber_sakura\"}","name_en":"Cyber Sakura Theme","name_vi":"Theme Cyber Sakura","permissions":[],"plugin_type":"THEME","sha256":"2dabb02d1a13a67112678b47a4f24de6ebf9c02c16bcad78659a0cec75a63656","signer_cert_sha256":"","version":"1.0.0"},{"accent_hex":"#34D399","author":"Kim Vu Official","category":"Theme","description_en":"Emerald green & cyan low-glare dark theme pack.","description_vi":"Tong xanh ngoc luc bao ket hop cyan ky thuat diu mat.","download_url":"","id":"theme_emerald_matrix","manifest_json":"{\"action\":\"apply_theme\",\"theme_pack_id\":\"theme_emerald_matrix\"}","name_en":"Emerald Matrix Theme","name_vi":"Theme Emerald Matrix","permissions":[],"plugin_type":"THEME","sha256":"4c11389bb82c8bd8014bc0ac4a2b37888bc94d4f785abac361b915d1f652521c","signer_cert_sha256":"","version":"1.0.0"},{"accent_hex":"#FBBF24","author":"Kim Vu Official","category":"Theme","description_en":"Amber & solar gold high-contrast Material 3 palette.","description_vi":"Tong ho phach va vang dong tuong phan cao.","download_url":"","id":"theme_solar_gold","manifest_json":"{\"action\":\"apply_theme\",\"theme_pack_id\":\"theme_solar_gold\"}","name_en":"Solar Gold Theme","name_vi":"Theme Solar Gold","permissions":[],"plugin_type":"THEME","sha256":"62323d407c16e29581715d90dc203c6a06873d6b04e070d88ad6e5c8f6e29aa3","signer_cert_sha256":"","version":"1.0.0"},{"accent_hex":"#00F0FF","author":"termux/termux-app","category":"APK Utility","description_en":"Official GitHub Termux release with pinned SHA-256 & cert pin.","description_vi":"Moi truong Linux & dong lenh GitHub chinh thuc (kiem tra SHA-256 & cert).","download_url":"https://github.com/termux/termux-app/releases/download/v0.118.1/termux-app_v0.118.1+github-debug_arm64-v8a.apk","id":"apk_termux","manifest_json":"{\"package_name\":\"com.termux\",\"install_mode\":\"shizuku_or_package_installer\"}","name_en":"Termux Terminal (ARM64)","name_vi":"Termux Terminal (ARM64)","permissions":["REQUEST_INSTALL_PACKAGES"],"plugin_type":"APK","sha256":"f7c8a5e0e43e5d7a912a98b0e0f7d7f4b52c91a62135a4b8d0c7e62f3a110118","signer_cert_sha256":"c2e19c6b77f809b3135e67d0377c5f1f047311a847467b2ea22f93e7c6d4a001","version":"0.118.1"},{"accent_hex":"#8B5CF6","author":"RikkaApps/Shizuku","category":"APK Utility","description_en":"Non-root ADB bridge app from official RikkaApps GitHub.","description_vi":"Cau noi quyen ADB khong can Root tu RikkaApps GitHub.","download_url":"https://github.com/RikkaApps/Shizuku/releases/download/v13.5.4/shizuku-v13.5.4.r1049.0e53409-release.apk","id":"apk_shizuku","manifest_json":"{\"package_name\":\"moe.shizuku.privileged.api\",\"install_mode\":\"shizuku_or_package_installer\"}","name_en":"Shizuku Service Bridge","name_vi":"Shizuku Service Bridge","permissions":["REQUEST_INSTALL_PACKAGES"],"plugin_type":"APK","sha256":"a49c0e70e5b96f6b21a3519e3c68122f978df3156a62ef06f0cb53b27ab13540","signer_cert_sha256":"542a9d163c27d9b0047a43be9e41d2e56280ab009911a91f7a387562d9f81354","version":"13.5.4"},{"accent_hex":"#10B981","author":"ImranR98/Obtainium","category":"APK Utility","description_en":"Update open-source APK releases directly from GitHub.","description_vi":"Cap nhat truc tiep APK ma nguon mo tu GitHub Releases.","download_url":"https://github.com/ImranR98/Obtainium/releases/download/v1.1.38/app-arm64-v8a-release.apk","id":"apk_obtainium","manifest_json":"{\"package_name\":\"dev.imranr.obtainium\",\"install_mode\":\"shizuku_or_package_installer\"}","name_en":"Obtainium Updater","name_vi":"Obtainium Updater","permissions":["REQUEST_INSTALL_PACKAGES"],"plugin_type":"APK","sha256":"9c21d48a10f2cb8a62ef5b43c19a7605421077e3d4c056091e2b337f92b11380","signer_cert_sha256":"871d2c845a3e00894f2c3f629d4b0f6c1732e7d211d3448a5b9c71e80b4d1138","version":"1.1.38"},{"accent_hex":"#F59E0B","author":"Kim Vu Official","category":"Script","description_en":"Signed sandboxed script runner reserved for the next gate.","description_vi":"Khe mo rong Script sandbox co chu ky se kich hoat o cong sau.","download_url":"","id":"script_gate_next","manifest_json":"{\"status\":\"NEXT_GATE\",\"executable\":false}","name_en":"Automation Script (Next Gate)","name_vi":"Script tu dong (Cong sau)","permissions":[],"plugin_type":"SCRIPT","sha256":"e750e55a03a16e11a12ad15bb1294ebe1e6318de7402fef3bc14b082cae2a277","signer_cert_sha256":"","version":"0.9.0-preview"}],"revoked_ids":[]}"""

  fun builtInEnvelopeJson(): String {
    val pb64 = java.util.Base64.getUrlEncoder().withoutPadding()
      .encodeToString(BUILTIN_CANONICAL_PAYLOAD_JSON.toByteArray(StandardCharsets.UTF_8))
    return JSONObject().apply {
      put("payload_b64", pb64)
      put("signature_b64", BUILTIN_CATALOG_SIG_B64)
      put("public_key_hex", DEFAULT_CATALOG_PUBLIC_KEY_HEX)
    }.toString()
  }

  fun verifyAndParseCatalog(
    envelopeJson: String,
    publicKeyHex: String = DEFAULT_CATALOG_PUBLIC_KEY_HEX,
    source: String = "GitHub Signed Catalog",
  ): Result<VerifiedPluginCatalog> {
    val effectiveKey = publicKeyHex.trim().ifBlank { DEFAULT_CATALOG_PUBLIC_KEY_HEX }
    return Ed25519Verifier.verifySignedJsonEnvelope(envelopeJson, effectiveKey).map { obj ->
      val revoked = buildSet {
        val arr = obj.optJSONArray("revoked_ids")
        if (arr != null) {
          for (i in 0 until arr.length()) {
            arr.optString(i).trim().takeIf { it.isNotBlank() }?.let { add(it) }
          }
        }
      }
      val arr = obj.optJSONArray("plugins") ?: JSONArray()
      val items = buildList {
        for (i in 0 until arr.length()) {
          val p = arr.optJSONObject(i) ?: continue
          val id = p.optString("id", "").trim()
          if (id.isBlank() || id in revoked) continue
          val perms = buildList {
            val pArr = p.optJSONArray("capabilities") ?: p.optJSONArray("permissions")
            if (pArr != null) {
              for (j in 0 until pArr.length()) {
                pArr.optString(j).trim().takeIf { it.isNotBlank() }?.let { add(it) }
              }
            }
          }
          val manifest = p.optString("manifest_json", "{}")
          val sha = HashVerifier.normalizeSha256(p.optString("sha256", "")).ifBlank { CryptoVault.sha256Hex(manifest) }
          fun normalizeBrand(s: String): String =
            s.replace("Kim Vũ", "Vz Tool").replace("Kim Vu", "Vz Tool")
          val fallbackName = p.optString("name", id)
          val fallbackDesc = p.optString("description", "")
          add(
            SignedCatalogPlugin(
              id = id,
              nameVi = normalizeBrand(p.optString("name_vi", fallbackName)),
              nameEn = normalizeBrand(p.optString("name_en", fallbackName)),
              descriptionVi = normalizeBrand(p.optString("description_vi", fallbackDesc)),
              descriptionEn = normalizeBrand(p.optString("description_en", fallbackDesc)),
              version = p.optString("version", "1.0.0"),
              author = normalizeBrand(p.optString("author", "Vz Tool Official")),
              category = p.optString("category", "General"),
              pluginType = VuzPluginType.fromCode(p.optString("plugin_type", "DECLARATIVE")),
              downloadUrl = p.optString("download_url", ""),
              sha256 = sha,
              signerCertSha256 = HashVerifier.normalizeSha256(p.optString("signer_cert_sha256", "")),
              permissions = perms,
              accentHex = p.optString("accent_hex", "#00F0FF"),
              manifestJson = manifest,
              trustLevel = p.optString("trust_level", "OFFICIAL").ifBlank { "OFFICIAL" },
              licenseType = p.optString("license_type", "MIT").ifBlank { "MIT" },
              sourceUrl = p.optString("source_url", ""),
              entrypoint = p.optString("entrypoint", ""),
              signatureEd25519B64 = p.optString("signature_ed25519_b64", ""),
              authorPublicKeyHex = p.optString("author_public_key_hex", ""),
              installCount = p.optInt("install_count", 0),
              ratingAvg = p.optDouble("rating_avg", 0.0),
              ratingCount = p.optInt("rating_count", 0),
            )
          )
        }
      }
      VerifiedPluginCatalog(
        catalogVersion = obj.optInt("catalog_version", 1),
        issuedAt = obj.optLong("issued_at", 0L),
        revokedIds = revoked,
        plugins = items,
        signatureVerified = true,
        source = source,
      )
    }
  }

  fun loadBuiltInVerifiedCatalog(): VerifiedPluginCatalog =
    verifyAndParseCatalog(
      envelopeJson = builtInEnvelopeJson(),
      publicKeyHex = DEFAULT_CATALOG_PUBLIC_KEY_HEX,
      source = "Embedded Ed25519 Signed Catalog",
    ).getOrThrow()

  fun isAllowedHttpsUrl(rawUrl: String): Boolean {
    val clean = rawUrl.trim()
    if (clean.startsWith("https://", ignoreCase = true)) return true
    if (clean.startsWith("http://127.0.0.1") || clean.startsWith("http://localhost")) return true
    return false
  }

  fun toPluginEntity(item: SignedCatalogPlugin, existing: PluginEntity? = null): PluginEntity {
    val isNextGateScript = item.pluginType == VuzPluginType.SCRIPT
    val keepPrevVersion = if (existing != null && existing.version != item.version) existing.version else existing?.previousVersion.orEmpty()
    val keepPrevManifest = if (existing != null && existing.workflowJson != item.manifestJson) existing.workflowJson else existing?.previousWorkflowJson.orEmpty()
    return PluginEntity(
      id = item.id,
      name = item.nameVi,
      version = item.version,
      description = item.descriptionVi,
      author = item.author,
      category = item.category,
      sha256 = item.sha256,
      workflowJson = item.manifestJson,
      isTrusted = !isNextGateScript,
      isEnabled = !isNextGateScript,
      pluginType = item.pluginType.code,
      status = if (isNextGateScript) "NEXT_GATE" else "INSTALLED",
      previousVersion = keepPrevVersion,
      previousWorkflowJson = keepPrevManifest,
      signerCertSha256 = item.signerCertSha256,
      permissionsCsv = item.permissions.joinToString(","),
      downloadUrl = item.downloadUrl,
      accentHex = item.accentHex,
      isRevoked = false,
    )
  }
}
