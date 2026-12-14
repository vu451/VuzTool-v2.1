package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.data.local.PomodoroSessionEntity
import com.example.data.local.VaultEntryEntity
import com.example.data.model.AppLanguage
import android.provider.Settings
import com.example.security.ClipboardSafetyHelper
import com.example.security.CryptoVault
import com.example.tools.ReminderNotifier
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.SensitiveScreenEffect
import com.example.ui.components.TerminalOutputBox
import com.example.ui.theme.*
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class JwtDecodedResult(
  val ok: Boolean,
  val headerJson: String = "",
  val payloadJson: String = "",
  val algorithm: String = "",
  val expiresAtIso: String = "",
  val isExpired: Boolean = false,
  val warning: String = "",
  val error: String = "",
)

object DailyWorkbenchEngine {
  fun formatJson(raw: String, indentSpaces: Int = 2): Result<String> = runCatching {
    val t = raw.trim()
    require(t.isNotBlank()) { "JSON trống." }
    if (t.startsWith("[")) JSONArray(t).toString(indentSpaces) else JSONObject(t).toString(indentSpaces)
  }

  fun minifyJson(raw: String): Result<String> = runCatching {
    val t = raw.trim()
    require(t.isNotBlank()) { "JSON trống." }
    if (t.startsWith("[")) JSONArray(t).toString() else JSONObject(t).toString()
  }

  fun encodeBase64(text: String, urlSafe: Boolean): String {
    val bytes = text.toByteArray(StandardCharsets.UTF_8)
    return if (urlSafe) {
      java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    } else {
      java.util.Base64.getEncoder().encodeToString(bytes)
    }
  }

  fun decodeBase64(encoded: String, urlSafe: Boolean): Result<String> = runCatching {
    val clean = encoded.trim()
    val bytes = if (urlSafe) {
      runCatching { Base64.decode(clean, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
        .getOrElse { java.util.Base64.getUrlDecoder().decode(clean) }
    } else {
      runCatching { Base64.decode(clean, Base64.DEFAULT) }
        .getOrElse { java.util.Base64.getDecoder().decode(clean) }
    }
    String(bytes, StandardCharsets.UTF_8)
  }

  fun decodeJwt(token: String, nowSec: Long = System.currentTimeMillis() / 1000L): JwtDecodedResult {
    val parts = token.trim().split(".")
    if (parts.size < 2) return JwtDecodedResult(false, error = "JWT phải có ít nhất Header.Payload.")
    val headerRaw = decodeBase64(parts[0], urlSafe = true).getOrElse {
      return JwtDecodedResult(false, error = "Lỗi giải mã Header Base64Url: ${it.message}")
    }
    val payloadRaw = decodeBase64(parts[1], urlSafe = true).getOrElse {
      return JwtDecodedResult(false, error = "Lỗi giải mã Payload Base64Url: ${it.message}")
    }
    val headerPretty = formatJson(headerRaw).getOrDefault(headerRaw)
    val payloadPretty = formatJson(payloadRaw).getOrDefault(payloadRaw)
    val hObj = runCatching { JSONObject(headerRaw) }.getOrNull()
    val pObj = runCatching { JSONObject(payloadRaw) }.getOrNull()
    val alg = hObj?.optString("alg", "unknown").orEmpty()
    val exp = if (pObj?.has("exp") == true && !pObj.isNull("exp")) pObj.optLong("exp", 0L) else 0L
    val expired = exp > 0L && nowSec > exp
    val expIso = if (exp > 0L) {
      SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(exp * 1000L))
    } else "N/A"
    val warn = when {
      alg.equals("none", ignoreCase = true) -> "Cảnh báo: alg=none không có chữ ký!"
      expired -> "Token đã hết hạn (exp=$expIso)."
      else -> ""
    }
    return JwtDecodedResult(
      ok = true,
      headerJson = headerPretty,
      payloadJson = payloadPretty,
      algorithm = alg,
      expiresAtIso = expIso,
      isExpired = expired,
      warning = warn,
    )
  }

  fun computePasswordStrength(password: String): Pair<Int, String> {
    if (password.isBlank()) return 0 to "Trống"
    var score = 0
    if (password.length >= 8) score += 25
    if (password.length >= 14) score += 20
    if (password.any { it.isUpperCase() }) score += 15
    if (password.any { it.isLowerCase() }) score += 10
    if (password.any { it.isDigit() }) score += 15
    if (password.any { !it.isLetterOrDigit() }) score += 15
    val clamped = score.coerceIn(0, 100)
    val label = when {
      clamped >= 80 -> "Rất mạnh ($clamped/100)"
      clamped >= 55 -> "Khá mạnh ($clamped/100)"
      clamped >= 35 -> "Trung bình ($clamped/100)"
      else -> "Yếu ($clamped/100)"
    }
    return clamped to label
  }

  fun generateSecurePassword(length: Int = 20): String {
    val pool = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*_-+="
    val rng = java.security.SecureRandom()
    val safeLen = length.coerceIn(12, 64)
    return buildString(safeLen) {
      repeat(safeLen) { append(pool[rng.nextInt(pool.length)]) }
    }
  }
}

@Composable
fun PomodoroUtilityCard(
  language: AppLanguage,
  sessions: List<PomodoroSessionEntity>,
  onCompleteSession: (String, Int, Int) -> Unit,
) {
  val context = LocalContext.current
  var focusMins by remember { mutableStateOf(25) }
  var breakMins by remember { mutableStateOf(5) }
  var taskLabel by remember { mutableStateOf(VuzStrings.t(language, "Tập trung sâu", "Deep Focus")) }
  var isBreakPhase by remember { mutableStateOf(false) }
  var remainingSec by remember(focusMins, breakMins, isBreakPhase) {
    mutableStateOf((if (isBreakPhase) breakMins else focusMins) * 60)
  }
  var running by remember { mutableStateOf(false) }
  val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

  val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

  LaunchedEffect(running, isBreakPhase) {
    while (running && remainingSec > 0) {
      delay(1000L)
      remainingSec--
    }
    if (running && remainingSec == 0) {
      running = false
      if (!isBreakPhase) {
        onCompleteSession(taskLabel, focusMins, breakMins)
        ReminderNotifier.postLocalAlert(
          context = context,
          id = (System.currentTimeMillis() % 100_000L).toInt(),
          title = "Vz Tool Pomodoro",
          body = VuzStrings.t(language, "Hoàn thành $focusMins phút tập trung! Nghỉ $breakMins phút nhé.", "Completed $focusMins min focus! Take a $breakMins min break."),
        )
        isBreakPhase = true
        remainingSec = breakMins * 60
      } else {
        isBreakPhase = false
        remainingSec = focusMins * 60
      }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    CyberCard(accentColor = if (isBreakPhase) EmeraldSuccess else NeonCyan) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = VuzStrings.t(language, "Đồng hồ Pomodoro", "Pomodoro Focus Timer"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
        NeonBadge(
          text = if (isBreakPhase) VuzStrings.t(language, "NGHỈ $breakMins'", "BREAK $breakMins'") else VuzStrings.t(language, "TẬP TRUNG $focusMins'", "FOCUS $focusMins'"),
          color = if (isBreakPhase) EmeraldSuccess else NeonCyan,
        )
      }
      Spacer(Modifier.height(8.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Triple(25, 5, "25/5"), Triple(50, 10, "50/10"), Triple(15, 3, "15/3")).forEach { (f, b, lbl) ->
          FilterChip(
            selected = focusMins == f && breakMins == b,
            onClick = {
              running = false
              isBreakPhase = false
              focusMins = f
              breakMins = b
              remainingSec = f * 60
            },
            label = { Text(lbl) },
          )
        }
      }
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(
        value = taskLabel,
        onValueChange = { taskLabel = it },
        label = { Text(VuzStrings.t(language, "Nhãn công việc", "Session Label")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(Modifier.height(12.dp))
      val mins = remainingSec / 60
      val secs = remainingSec % 60
      Text(
        text = "%02d:%02d".format(mins, secs),
        style = MaterialTheme.typography.displayMedium.copy(fontFamily = FontFamily.Monospace),
        color = if (isBreakPhase) EmeraldSuccess else NeonCyan,
        modifier = Modifier.align(Alignment.CenterHorizontally),
      )
      Spacer(Modifier.height(10.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = {
            if (!running && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
              ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
              notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            running = !running
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("pomodoro_toggle_button"),
        ) {
          Icon(if (running) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null)
          Spacer(Modifier.width(6.dp))
          Text(if (running) VuzStrings.t(language, "Tạm dừng", "Pause") else VuzStrings.t(language, "Bắt đầu", "Start"))
        }
        OutlinedButton(
          onClick = {
            running = false
            isBreakPhase = false
            remainingSec = focusMins * 60
          },
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(VuzStrings.t(language, "Đặt lại", "Reset"))
        }
      }
    }

    CyberCard(accentColor = SurfaceBorder) {
      Text(
        VuzStrings.t(language, "Chu kỳ gần đây (${sessions.size})", "Recent Cycles (${sessions.size})"),
        style = MaterialTheme.typography.titleSmall,
        color = ElectricPurple,
      )
      Spacer(Modifier.height(6.dp))
      if (sessions.isEmpty()) {
        Text(VuzStrings.t(language, "Hoàn tất 1 phiên Pomodoro để lưu lịch sử.", "Finish a Pomodoro cycle to log history."), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
      } else {
        sessions.take(8).forEach { s ->
          Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${s.label} (${s.focusMinutes}' / ${s.breakMinutes}')", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
            Text(dateFmt.format(Date(s.completedAt)), style = MaterialTheme.typography.labelSmall, color = TextMuted)
          }
        }
      }
    }
  }
}

@Composable
fun PasswordVaultCard(
  language: AppLanguage,
  entries: List<VaultEntryEntity>,
  isProUser: Boolean,
  decryptSecret: (VaultEntryEntity) -> String,
  onSaveEntry: (String?, String, String, String, String, String) -> Unit,
  onDeleteEntry: (String) -> Unit,
  onNavigateLicenses: () -> Unit,
  onShowBanner: (String) -> Unit,
) {
  val context = LocalContext.current
  val canUseBiometric = remember(context) {
    val bm = BiometricManager.from(context)
    bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
  }
  var vaultUnlocked by remember { mutableStateOf(false) }
  var showNoLockWarning by remember { mutableStateOf(false) }
  var search by remember { mutableStateOf("") }
  var selectedCat by remember { mutableStateOf("ALL") }
  var showEditor by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf<VaultEntryEntity?>(null) }
  val revealedIds = remember { mutableStateMapOf<String, Boolean>() }

  SensitiveScreenEffect(enabled = vaultUnlocked)
  DisposableEffect(Unit) {
    onDispose {
      vaultUnlocked = false
      revealedIds.clear()
    }
  }

  val filtered = remember(entries, search, selectedCat) {
    entries.filter { e ->
      val catOk = selectedCat == "ALL" || e.category.equals(selectedCat, true)
      val q = search.trim().lowercase()
      val qOk = q.isBlank() || e.title.lowercase().contains(q) || e.username.lowercase().contains(q)
      catOk && qOk
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    CyberCard(accentColor = ElectricPurple) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
          VuzStrings.t(language, "Két Mật Khẩu AES-256-GCM", "AES-256-GCM Password Vault"),
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )
        NeonBadge(
          text = if (isProUser) "PRO UNLIMITED" else "${entries.size} / 5 FREE",
          color = if (isProUser) EmeraldSuccess else AmberWarning,
        )
      }
      Spacer(Modifier.height(4.dp))
      Text(
        VuzStrings.t(
          language,
          "Mật khẩu được mã hóa bằng Android Keystore AES-256-GCM trước khi lưu Room cục bộ. Free tối đa 5 mục, Pro không giới hạn.",
          "Secrets are encrypted with Android Keystore AES-256-GCM before saving to local Room DB. Free up to 5 entries, Pro unlimited.",
        ),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      Spacer(Modifier.height(8.dp))
      if (!isProUser && entries.size >= 5) {
        OutlinedButton(onClick = onNavigateLicenses, modifier = Modifier.fillMaxWidth()) {
          Icon(Icons.Filled.WorkspacePremium, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Nâng cấp Pro để lưu không giới hạn", "Upgrade Pro for Unlimited Vault"))
        }
        Spacer(Modifier.height(8.dp))
      }

      if (!vaultUnlocked) {
        if (!canUseBiometric) {
          Text(
            text = VuzStrings.t(
              language,
              "Thiết bị chưa bật khóa màn hình (PIN/Vân tay). Khuyên bạn bật khóa thiết bị trước khi mở Két mật khẩu.",
              "Device screen lock (PIN/Biometric) is disabled. Enable a screen lock in Android Settings to protect your Vault.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = AmberWarning,
          )
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = {
                runCatching {
                  context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Cài đặt khóa máy", "Device Security"), maxLines = 1)
            }
            OutlinedButton(
              onClick = { showNoLockWarning = true },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("unlock_vault_biometric_button"),
            ) {
              Text(VuzStrings.t(language, "Mở tạm", "Open Anyway"), maxLines = 1)
            }
          }
        } else {
          Button(
            onClick = {
              val act = context.findFragmentActivity()
              if (act == null) {
                onShowBanner(VuzStrings.t(language, "Không thể khởi chạy xác thực sinh trắc trên màn hình này.", "Cannot launch biometric prompt in this context."))
              } else {
                val executor = ContextCompat.getMainExecutor(context)
                val prompt = BiometricPrompt(
                  act,
                  executor,
                  object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                      vaultUnlocked = true
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                      onShowBanner("Xác thực sinh trắc: $errString")
                    }
                  }
                )
                val info = BiometricPrompt.PromptInfo.Builder()
                  .setTitle(VuzStrings.t(language, "Mở khóa Két Mật Khẩu", "Unlock Password Vault"))
                  .setSubtitle(VuzStrings.t(language, "Xác thực vân tay / PIN thiết bị", "Verify fingerprint or device PIN"))
                  .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                  .build()
                prompt.authenticate(info)
              }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("unlock_vault_biometric_button"),
          ) {
            Icon(Icons.Filled.Fingerprint, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Mở khóa bằng Sinh trắc / PIN", "Unlock with Biometric / PIN"))
          }
        }
      } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text(VuzStrings.t(language, "Tìm dịch vụ...", "Search vault...")) },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          Button(
            onClick = { editing = null; showEditor = true },
            modifier = Modifier.heightIn(min = 52.dp).testTag("add_vault_entry_button"),
          ) {
            Icon(Icons.Filled.Add, contentDescription = VuzStrings.t(language, "Thêm mật khẩu", "Add secret"))
          }
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(listOf("ALL", "WEB", "APP", "BANK", "OTHER")) { cat ->
            FilterChip(selected = selectedCat == cat, onClick = { selectedCat = cat }, label = { Text(cat) })
          }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(
            onClick = {
              ClipboardSafetyHelper.clearNow(context)
              onShowBanner(VuzStrings.t(language, "Đã xóa sạch Clipboard an toàn.", "Clipboard sanitized."))
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Xóa Clipboard", "Clear Clip"), maxLines = 1)
          }
          OutlinedButton(
            onClick = {
              vaultUnlocked = false
              revealedIds.clear()
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("lock_vault_button"),
          ) {
            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(VuzStrings.t(language, "Khóa", "Lock"), maxLines = 1)
          }
        }
      }
    }

    if (vaultUnlocked) {
      if (filtered.isEmpty()) {
        CyberCard {
          Text(VuzStrings.t(language, "Chưa có mục mật khẩu nào.", "No vault entries yet."), color = TextSecondary)
        }
      } else {
        filtered.forEach { e ->
          val revealed = revealedIds[e.id] == true
          val plain = remember(e.id, revealed, e.encryptedSecret) {
            if (revealed) decryptSecret(e) else "••••••••••••"
          }
          CyberCard(accentColor = SurfaceBorder) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text(e.title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                if (e.username.isNotBlank()) {
                  Text(e.username, style = MaterialTheme.typography.labelSmall, color = NeonCyan)
                }
              }
              NeonBadge(e.category, ElectricPurple)
            }
            Spacer(Modifier.height(4.dp))
            Text(
              text = plain,
              style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
              color = if (revealed) EmeraldSuccess else TextSecondary,
            )
            if (e.note.isNotBlank()) {
              Text(e.note, style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              OutlinedButton(
                onClick = { revealedIds[e.id] = !revealed },
                modifier = Modifier.weight(1f),
              ) {
                Text(if (revealed) VuzStrings.t(language, "Ẩn", "Hide") else VuzStrings.t(language, "Hiện", "Reveal"), maxLines = 1)
              }
              OutlinedButton(
                onClick = {
                  val secret = decryptSecret(e)
                  ClipboardSafetyHelper.copySensitive(context, "vztool_vault_secret", secret, clearAfterMs = 30_000L)
                  onShowBanner(
                    VuzStrings.t(
                      language,
                      "Đã sao chép mật khẩu (ẩn nhạy cảm & tự xóa sau 30 giây).",
                      "Secret copied (sensitive flag, auto-clears in 30s).",
                    )
                  )
                },
                modifier = Modifier.weight(1f),
              ) {
                Text("Copy", maxLines = 1)
              }
              IconButton(onClick = { editing = e; showEditor = true }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Edit, contentDescription = "Edit", tint = NeonCyan)
              }
              IconButton(onClick = { onDeleteEntry(e.id) }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete", tint = RoseDanger)
              }
            }
          }
        }
      }
    }
  }

  if (showNoLockWarning) {
    AlertDialog(
      onDismissRequest = { showNoLockWarning = false },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Thiết bị chưa có khóa màn hình", "No Device Screen Lock"), color = AmberWarning) },
      text = {
        Text(
          VuzStrings.t(
            language,
            "Máy chưa cài mã PIN hoặc sinh trắc học. Bất kỳ ai cầm máy đều có thể mở Két nếu bạn tiếp tục. Dữ liệu vẫn được mã hóa AES-256-GCM trong bộ nhớ ứng dụng.",
            "No PIN or Biometric lock is configured on this device. Anyone with unlocked access to this phone could view the Vault if you continue.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
      },
      confirmButton = {
        Button(onClick = {
          showNoLockWarning = false
          vaultUnlocked = true
        }) {
          Text(VuzStrings.t(language, "Tôi hiểu & Mở khóa", "I Understand & Open"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showNoLockWarning = false }) { Text(VuzStrings.t(language, "Hủy", "Cancel")) }
      },
    )
  }

  if (showEditor) {
    var title by remember(editing) { mutableStateOf(editing?.title.orEmpty()) }
    var user by remember(editing) { mutableStateOf(editing?.username.orEmpty()) }
    var secret by remember(editing) { mutableStateOf(editing?.let { decryptSecret(it) }.orEmpty()) }
    var cat by remember(editing) { mutableStateOf(editing?.category ?: "WEB") }
    var note by remember(editing) { mutableStateOf(editing?.note.orEmpty()) }
    var showRaw by remember { mutableStateOf(false) }
    val (strengthScore, strengthLabel) = remember(secret) { DailyWorkbenchEngine.computePasswordStrength(secret) }

    AlertDialog(
      onDismissRequest = { showEditor = false },
      containerColor = SurfaceDark,
      title = {
        Text(if (editing == null) VuzStrings.t(language, "Thêm mật khẩu mới", "Add Vault Secret") else VuzStrings.t(language, "Sửa mật khẩu", "Edit Secret"), color = NeonCyan)
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(VuzStrings.t(language, "Tên dịch vụ / Web", "Title")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("Username / Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(
            value = secret,
            onValueChange = { secret = it },
            label = { Text(VuzStrings.t(language, "Mật khẩu / Token", "Password / Secret")) },
            visualTransformation = if (showRaw) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
              IconButton(onClick = { showRaw = !showRaw }) {
                Icon(if (showRaw) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle visibility")
              }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          LinearProgressIndicator(
            progress = { strengthScore / 100f },
            modifier = Modifier.fillMaxWidth(),
            color = if (strengthScore >= 75) EmeraldSuccess else if (strengthScore >= 45) AmberWarning else RoseDanger,
          )
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(strengthLabel, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            TextButton(onClick = { secret = DailyWorkbenchEngine.generateSecurePassword(20); showRaw = true }) {
              Text(VuzStrings.t(language, "Sinh CSPRNG (20)", "Generate (20)"), color = NeonCyan)
            }
          }
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf("WEB", "APP", "BANK", "OTHER")) { c ->
              FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c) })
            }
          }
          OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text(VuzStrings.t(language, "Ghi chú", "Note")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
      },
      confirmButton = {
        Button(onClick = {
          if (title.isNotBlank() && secret.isNotBlank()) {
            onSaveEntry(editing?.id, title, user, secret, cat, note)
            showEditor = false
          }
        }) {
          Text(VuzStrings.t(language, "Mã hóa & Lưu", "Encrypt & Save"))
        }
      },
      dismissButton = {
        TextButton(onClick = { showEditor = false }) { Text(VuzStrings.t(language, "Hủy", "Cancel")) }
      },
    )
  }
}

@Composable
fun DevWorkbenchUtilityCard(
  language: AppLanguage,
  onShowBanner: (String) -> Unit,
) {
  val context = LocalContext.current
  var mode by remember { mutableStateOf("JSON") }
  var input by remember { mutableStateOf("""{"app":"Vz Tool","version":"${com.example.BuildConfig.VERSION_NAME}","gates":[2,3,4],"ok":true}""") }
  var output by remember { mutableStateOf("") }
  var urlSafe by remember { mutableStateOf(false) }

  CyberCard(accentColor = NeonCyan) {
    Text(
      VuzStrings.t(language, "Bộ Công Cụ JSON / Base64 / JWT", "JSON / Base64 / JWT Workbench"),
      style = MaterialTheme.typography.titleMedium,
      color = TextPrimary,
      fontWeight = FontWeight.Bold,
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      listOf("JSON", "Base64", "JWT").forEach { m ->
        FilterChip(
          selected = mode == m,
          onClick = {
            mode = m
            output = ""
            if (m == "JWT" && !input.contains(".")) {
              input = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiJraW12dSIsInBsYW4iOiJQUk8iLCJleHAiOjE5MDAwMDAwMDB9.sig"
            }
          },
          label = { Text(m) },
        )
      }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
      value = input,
      onValueChange = { input = it },
      label = { Text(VuzStrings.t(language, "Dữ liệu đầu vào ($mode)", "Input ($mode)")) },
      minLines = 4,
      maxLines = 8,
      textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
      modifier = Modifier.fillMaxWidth().testTag("workbench_input"),
    )
    Spacer(Modifier.height(8.dp))

    when (mode) {
      "JSON" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = {
            DailyWorkbenchEngine.formatJson(input).fold(
              onSuccess = { output = it },
              onFailure = { output = "JSON Lỗi: ${it.message}" },
            )
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Format / Validate") }
        OutlinedButton(
          onClick = {
            DailyWorkbenchEngine.minifyJson(input).fold(
              onSuccess = { output = it },
              onFailure = { output = "JSON Lỗi: ${it.message}" },
            )
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Minify") }
      }
      "Base64" -> {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Checkbox(checked = urlSafe, onCheckedChange = { urlSafe = it })
          Text("URL-Safe Base64 (no padding)", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = { output = DailyWorkbenchEngine.encodeBase64(input, urlSafe) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) { Text("Encode") }
          OutlinedButton(
            onClick = {
              DailyWorkbenchEngine.decodeBase64(input, urlSafe).fold(
                onSuccess = { output = it },
                onFailure = { output = "Decode Error: ${it.message}" },
              )
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) { Text("Decode") }
        }
      }
      "JWT" -> Button(
        onClick = {
          val res = DailyWorkbenchEngine.decodeJwt(input)
          output = if (res.ok) {
            buildString {
              appendLine("Algorithm: ${res.algorithm}")
              appendLine("Expires: ${res.expiresAtIso} (expired=${res.isExpired})")
              if (res.warning.isNotBlank()) appendLine("⚠ ${res.warning}")
              appendLine("--- HEADER ---")
              appendLine(res.headerJson)
              appendLine("--- PAYLOAD ---")
              appendLine(res.payloadJson)
            }.trim()
          } else {
            res.error
          }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("workbench_decode_jwt_button"),
      ) {
        Text(VuzStrings.t(language, "Giải mã JWT Header & Payload", "Decode JWT Header & Claims"))
      }
    }

    if (output.isNotBlank()) {
      Spacer(Modifier.height(10.dp))
      TerminalOutputBox(title = "$mode Output", lines = emptyList(), rawOutput = output)
      Spacer(Modifier.height(6.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
          onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("vztool_workbench", output))
            onShowBanner(VuzStrings.t(language, "Đã sao chép kết quả.", "Copied output."))
          },
          modifier = Modifier.weight(1f),
        ) { Text("Copy") }
        OutlinedButton(
          onClick = {
            val share = Intent(Intent.ACTION_SEND).apply {
              type = "text/plain"
              putExtra(Intent.EXTRA_TEXT, output)
            }
            context.startActivity(Intent.createChooser(share, "Share $mode"))
          },
          modifier = Modifier.weight(1f),
        ) { Text(VuzStrings.t(language, "Chia sẻ", "Share")) }
      }
    }
  }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
  is FragmentActivity -> this
  is ContextWrapper -> baseContext.findFragmentActivity()
  else -> null
}
