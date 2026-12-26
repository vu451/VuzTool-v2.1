package com.example.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.security.LocalBotConfig
import com.example.core.security.LocalBotConfigStore
import com.example.core.security.LocalBotConfigSummary
import com.example.data.remote.BotErrorKind
import com.example.data.remote.BotResult
import com.example.data.remote.BotWebhookClient
import com.example.data.remote.LocalBotClient
import com.example.data.remote.LocalBotHealth
import com.example.data.remote.LocalBotStatus
import com.example.tools.VzBotTermuxController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LocalBotBadgeState(val labelVi: String, val labelEn: String) {
  ONLINE("Online", "Online"),
  OFFLINE("Offline", "Offline"),
  NO_TERMUX_PERM("Chưa cấp quyền Termux", "No Termux Permission"),
  INVALID_SECRET("Sai secret", "Invalid Secret"),
}

data class VzBotLocalUiState(
  val busy: Boolean = false,
  val summary: LocalBotConfigSummary = LocalBotConfigSummary(),
  val portInput: String = LocalBotConfig.DEFAULT_PORT.toString(),
  val tokenInput: String = "",
  val chatIdsInput: String = "",
  val secretInput: String = "",
  val alertsEnabled: Boolean = false,
  val badge: LocalBotBadgeState = LocalBotBadgeState.OFFLINE,
  val health: LocalBotHealth? = null,
  val status: LocalBotStatus? = null,
  val logs: List<String> = emptyList(),
  val diagReport: String = "",
  val message: String = "",
  val messageIsError: Boolean = false,
  val termuxInstalled: Boolean = false,
  val termuxPermGranted: Boolean = false,
)

class VzBotLocalServerViewModel(
  application: Application,
) : AndroidViewModel(application) {
  private val store = LocalBotConfigStore(application)
  private val client = LocalBotClient()
  private val telegramClient = BotWebhookClient()
  private val _state = MutableStateFlow(VzBotLocalUiState())
  val state: StateFlow<VzBotLocalUiState> = _state.asStateFlow()

  init {
    refreshPermissions()
    viewModelScope.launch {
      val cfg = store.getConfig()
      val sum = store.getSummary()
      _state.update {
        it.copy(
          summary = sum,
          portInput = cfg.localPort.toString(),
          chatIdsInput = cfg.allowedChatIds,
          alertsEnabled = cfg.telegramAlertsEnabled,
        )
      }
      if (cfg.localApiSecret.isNotBlank()) {
        checkConnectionInternal(silentIfOffline = true)
      }
    }
  }

  fun refreshPermissions() {
    val perm = VzBotTermuxController.inspectPermission(getApplication())
    _state.update { st ->
      val nextBadge = if (!perm.ready && st.badge == LocalBotBadgeState.OFFLINE) {
        LocalBotBadgeState.NO_TERMUX_PERM
      } else if (perm.ready && st.badge == LocalBotBadgeState.NO_TERMUX_PERM) {
        LocalBotBadgeState.OFFLINE
      } else {
        st.badge
      }
      st.copy(
        termuxInstalled = perm.termuxInstalled,
        termuxPermGranted = perm.runCommandGranted,
        badge = nextBadge,
      )
    }
  }

  fun onRunCommandPermissionResult(granted: Boolean) {
    refreshPermissions()
    postMsg(
      if (granted) {
        "Đã cấp quyền Termux RUN_COMMAND. Đảm bảo đã bật allow-external-apps=true trong Termux."
      } else {
        "Chưa được cấp quyền RUN_COMMAND. Bấm 'Cài đặt' → Quyền → bật chạy lệnh Termux."
      },
      !granted,
    )
  }

  fun fetchTelegramChatId(onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      val cfg = resolvedConfig()
      if (cfg.botToken.isBlank()) {
        _state.update {
          it.copy(
            busy = false,
            message = "Hãy dán Telegram Bot Token (từ @BotFather) trước rồi bấm 'Lấy ID'.",
            messageIsError = true,
          )
        }
        return@launch
      }
      // Save token encrypted right away so the user doesn't lose it
      store.saveConfig(botToken = cfg.botToken)
      val res = telegramClient.detectTelegramChatId(cfg.botToken)
      onAudit(
        "vzbot_local_detect_chatid",
        "ok=${res.success} found=${res.chatIds.size}",
        if (res.success) "INFO" else "WARN",
      )
      val mergedChatIds = if (res.chatIds.isNotEmpty()) {
        val current = _state.value.chatIdsInput
          .split(Regex("[,\\s;]+"))
          .map { it.trim() }
          .filter { it.isNotBlank() }
        (current + res.chatIds).distinct().joinToString(",")
      } else {
        _state.value.chatIdsInput
      }
      if (res.chatIds.isNotEmpty()) {
        store.saveConfig(allowedChatIds = mergedChatIds)
      }
      _state.update {
        it.copy(
          busy = false,
          summary = store.getSummary(),
          chatIdsInput = mergedChatIds,
          message = res.message,
          messageIsError = !res.success,
        )
      }
    }
  }

  fun onPortChange(v: String) {
    _state.update { it.copy(portInput = v.filter { ch -> ch.isDigit() }.take(5)) }
  }

  fun onTokenChange(v: String) {
    _state.update { it.copy(tokenInput = v) }
  }

  fun onChatIdsChange(v: String) {
    _state.update { it.copy(chatIdsInput = v) }
  }

  fun onSecretChange(v: String) {
    _state.update { it.copy(secretInput = v) }
  }

  fun onToggleAlerts(enabled: Boolean) {
    _state.update { it.copy(alertsEnabled = enabled) }
    viewModelScope.launch {
      store.saveConfig(telegramAlertsEnabled = enabled)
      _state.update {
        it.copy(
          summary = store.getSummary(),
          message = if (enabled) "Đã bật gửi cảnh báo Telegram." else "Đã tắt gửi cảnh báo Telegram.",
          messageIsError = false,
        )
      }
    }
  }

  fun saveLocalInputsOnly() {
    if (_state.value.busy) return
    val st = _state.value
    val port = st.portInput.toIntOrNull()
    if (port == null || !LocalBotConfig.isValidPort(port)) {
      postMsg("Cổng không hợp lệ (1024–65535, tránh 20128).", true)
      return
    }
    viewModelScope.launch {
      store.saveConfig(
        botToken = st.tokenInput.takeIf { it.isNotBlank() },
        allowedChatIds = st.chatIdsInput,
        localPort = port,
        localApiSecret = st.secretInput.takeIf { it.isNotBlank() },
        telegramAlertsEnabled = st.alertsEnabled,
      )
      _state.update {
        it.copy(
          summary = store.getSummary(),
          tokenInput = "",
          secretInput = "",
          message = "Đã lưu mã hóa AES-256-GCM trong kho bảo mật của app.",
          messageIsError = false,
        )
      }
    }
  }

  fun generateAndPushSecret(onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      val prevCfg = store.getConfig()
      val newSecret = store.generateAndSaveSecret()

      // 1) If server is already online with old secret, rotate live via POST /config (calls CFG.reload()).
      val liveRotated = if (prevCfg.localApiSecret.isNotBlank()) {
        client.updateConfig(
          port = prevCfg.localPort,
          secret = prevCfg.localApiSecret,
          newApiSecret = newSecret,
        ) is BotResult.Success
      } else {
        false
      }

      if (liveRotated) {
        onAudit("vzbot_local_secret_rotate", "mode=live_config", "INFO")
        _state.update {
          it.copy(
            summary = store.getSummary(),
            secretInput = "",
            message = "Đã xoay & nạp secret mới trực tiếp vào server. Đang kiểm tra lại...",
            messageIsError = false,
          )
        }
        delay(500L)
        checkConnectionInternal(silentIfOffline = false)
        _state.update { it.copy(busy = false) }
        return@launch
      }

      // 2) Fallback: write .env via RUN_COMMAND and restart running server so it reloads .env.
      val (dispatched, msg) = VzBotTermuxController.setEnv(getApplication(), "LOCAL_API_SECRET", newSecret)
      val serverWasOnline = client.health(prevCfg.localPort) is BotResult.Success
      var restarted = false
      if (dispatched && serverWasOnline) {
        delay(450L)
        restarted = VzBotTermuxController.restartServerSuspend(getApplication()).first
      }
      onAudit(
        "vzbot_local_secret_rotate",
        "mode=termux dispatched=$dispatched restarted=$restarted",
        if (dispatched) "INFO" else "WARN",
      )
      _state.update {
        it.copy(
          summary = store.getSummary(),
          secretInput = "",
          message = when {
            dispatched && restarted -> "Đã đẩy secret mới & khởi động lại server để nạp .env. Đang kiểm tra..."
            dispatched -> "Đã tạo & đẩy secret mới sang Termux (chmod 600). Đang kiểm tra /health + /status..."
            else -> "Đã lưu secret mới trong app, nhưng chưa đẩy được sang Termux: $msg"
          },
          messageIsError = !dispatched,
        )
      }
      if (dispatched) {
        delay(if (restarted) 2800L else 1200L)
        checkConnectionInternal(silentIfOffline = false)
      }
      _state.update { it.copy(busy = false) }
    }
  }

  fun startServer(onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      val (ok, msg) = VzBotTermuxController.startServer(getApplication())
      onAudit("vzbot_local_start", "ok=$ok", if (ok) "INFO" else "WARN")
      if (!ok) {
        val perm = VzBotTermuxController.inspectPermission(getApplication())
        _state.update {
          it.copy(
            busy = false,
            termuxInstalled = perm.termuxInstalled,
            termuxPermGranted = perm.runCommandGranted,
            badge = if (!perm.ready) LocalBotBadgeState.NO_TERMUX_PERM else LocalBotBadgeState.OFFLINE,
            message = msg,
            messageIsError = true,
          )
        }
        return@launch
      }
      postMsg("Đang bật vzbot-on... Chờ 2 giây kiểm tra /health.", false)
      delay(2000L)
      checkConnectionInternal(silentIfOffline = false)
      _state.update { it.copy(busy = false) }
    }
  }

  fun stopServer(onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      val cfg = resolvedConfig()
      val shutdownRes = if (cfg.localApiSecret.isNotBlank()) {
        client.shutdown(cfg.localPort, cfg.localApiSecret)
      } else {
        null
      }
      val (termuxOk, termuxMsg) = VzBotTermuxController.stopServer(getApplication())
      val perm = VzBotTermuxController.inspectPermission(getApplication())
      onAudit("vzbot_local_stop", "httpOk=${shutdownRes is BotResult.Success} termuxOk=$termuxOk", "INFO")
      _state.update {
        it.copy(
          busy = false,
          termuxInstalled = perm.termuxInstalled,
          termuxPermGranted = perm.runCommandGranted,
          badge = if (!perm.ready) LocalBotBadgeState.NO_TERMUX_PERM else LocalBotBadgeState.OFFLINE,
          health = null,
          status = null,
          message = when {
            shutdownRes is BotResult.Success || termuxOk -> "Đã gửi lệnh tắt VzBot Local Server."
            else -> termuxMsg
          },
          messageIsError = shutdownRes !is BotResult.Success && !termuxOk,
        )
      }
    }
  }

  fun checkConnection() {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      checkConnectionInternal(silentIfOffline = false)
      _state.update { it.copy(busy = false) }
    }
  }

  fun syncConfig(onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      val st = _state.value
      val targetPort = st.portInput.toIntOrNull()
      if (targetPort == null || !LocalBotConfig.isValidPort(targetPort)) {
        _state.update { it.copy(busy = false, message = "Cổng không hợp lệ (1024–65535, tránh 20128).", messageIsError = true) }
        return@launch
      }
      val prevCfg = store.getConfig()
      val activePort = prevCfg.localPort
      val activeSecret = st.secretInput.trim().ifBlank { prevCfg.localApiSecret }
      val newToken = st.tokenInput.trim().takeIf { it.isNotBlank() }
      val newChatIds = st.chatIdsInput.trim()

      // Save encrypted locally first
      store.saveConfig(
        botToken = newToken,
        allowedChatIds = newChatIds,
        localPort = targetPort,
        localApiSecret = st.secretInput.trim().takeIf { it.isNotBlank() },
        telegramAlertsEnabled = st.alertsEnabled,
      )

      val res = client.updateConfig(
        port = activePort,
        secret = activeSecret,
        botToken = newToken,
        allowedChatIds = newChatIds,
        newLocalPort = if (targetPort != activePort) targetPort else null,
      )
      when (res) {
        is BotResult.Success -> {
          val upd = res.data.updated.joinToString(", ")
          var note = "Đã đồng bộ [$upd] sang Termux .env (chmod 600)."
          if (res.data.restartRequired) {
            VzBotTermuxController.restartServerSuspend(getApplication())
            note += " Đã khởi động lại server cho cổng $targetPort."
            delay(1800L)
          }
          onAudit("vzbot_local_config_sync", "updated=$upd restart=${res.data.restartRequired}", "INFO")
          _state.update {
            it.copy(
              busy = false,
              summary = store.getSummary(),
              tokenInput = "",
              secretInput = "",
              message = note,
              messageIsError = false,
            )
          }
          checkConnectionInternal(silentIfOffline = true)
        }
        is BotResult.Error -> {
          onAudit("vzbot_local_config_sync", "err=${res.kind.name}", "WARN")
          _state.update {
            it.copy(
              busy = false,
              summary = store.getSummary(),
              badge = mapBadgeFromError(res.kind),
              message = "${res.message} (Đã lưu cục bộ trong app.)",
              messageIsError = true,
            )
          }
        }
      }
    }
  }

  fun sendTestMessage(dryRun: Boolean, onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      val cfg = resolvedConfig()
      val text = "🤖 Vuz Tool kiểm tra kết nối Local Bot (port ${cfg.localPort})"
      val res = client.notify(cfg.localPort, cfg.localApiSecret, text = text, dryRun = dryRun)
      when (res) {
        is BotResult.Success -> {
          val d = res.data
          val msg = if (d.dryRun) {
            "Dry-run OK: sẵn sàng gửi tới ${d.targets} chat (${d.chars} ký tự). Nhấn 'Gửi thật' để xác nhận Telegram."
          } else {
            "Đã gửi tin thử thành công (sent=${d.sent}, failed=${d.failed})."
          }
          onAudit("vzbot_local_test_notify", "dryRun=${d.dryRun} sent=${d.sent}", "INFO")
          postMsg(msg, false)
        }
        is BotResult.Error -> {
          onAudit("vzbot_local_test_notify", "err=${res.kind.name}", "WARN")
          _state.update {
            it.copy(
              badge = mapBadgeFromError(res.kind),
              message = res.message,
              messageIsError = true,
            )
          }
        }
      }
      _state.update { it.copy(busy = false) }
    }
  }

  fun loadLogs() {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      val cfg = resolvedConfig()
      when (val res = client.logs(cfg.localPort, cfg.localApiSecret, 60)) {
        is BotResult.Success -> {
          _state.update {
            it.copy(
              busy = false,
              logs = res.data.lines,
              message = "Đã tải ${res.data.lines.size} dòng log (đã che bí mật).",
              messageIsError = false,
            )
          }
        }
        is BotResult.Error -> {
          _state.update {
            it.copy(
              busy = false,
              badge = mapBadgeFromError(res.kind),
              message = res.message,
              messageIsError = true,
            )
          }
        }
      }
    }
  }

  fun runDiagnostics() {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      refreshPermissions()
      val cfg = resolvedConfig()
      val h = client.health(cfg.localPort)
      val s = if (cfg.localApiSecret.isNotBlank()) client.status(cfg.localPort, cfg.localApiSecret) else null
      val perm = VzBotTermuxController.inspectPermission(getApplication())
      val (txDispatched, txMsg) = if (perm.ready) VzBotTermuxController.checkStatus(getApplication()) else false to "Thiếu quyền Termux"
      val report = buildString {
        appendLine("• Termux: ${if (perm.termuxInstalled) "OK" else "Chưa cài"} | RUN_COMMAND: ${if (perm.runCommandGranted) "OK" else "Chưa cấp"}")
        appendLine("• /health (:${cfg.localPort}): " + when (h) {
          is BotResult.Success -> "OK v${h.data.version} bot_running=${h.data.botRunning} uptime=${h.data.uptimeSec}s"
          is BotResult.Error -> "LỖI — ${h.message}"
        })
        appendLine("• /status: " + when (s) {
          null -> "Chưa đặt LOCAL_API_SECRET"
          is BotResult.Success -> {
            val st = s.data
            "OK RAM=${st.ram?.usedPercent ?: "?"}% Disk=${st.disk?.freeGb ?: "?"}GB Bat=${st.battery.percentage ?: "n/a"}% 9Router=${if (st.router9.reachable) "OK" else "OFF"}"
          }
          is BotResult.Error -> "LỖI — ${s.message}"
        })
        append("• vzbot-status: ${if (txDispatched) "Đã gửi sang Termux" else txMsg}")
      }
      _state.update {
        it.copy(
          busy = false,
          health = (h as? BotResult.Success)?.data ?: it.health,
          status = (s as? BotResult.Success)?.data ?: it.status,
          badge = when {
            s is BotResult.Error && s.kind == BotErrorKind.INVALID_SECRET -> LocalBotBadgeState.INVALID_SECRET
            h is BotResult.Success -> LocalBotBadgeState.ONLINE
            !perm.ready -> LocalBotBadgeState.NO_TERMUX_PERM
            else -> LocalBotBadgeState.OFFLINE
          },
          diagReport = report,
          message = "Hoàn tất chẩn đoán Local Bot.",
          messageIsError = false,
        )
      }
    }
  }

  private suspend fun checkConnectionInternal(silentIfOffline: Boolean) {
    val cfg = resolvedConfig()
    when (val h = client.health(cfg.localPort)) {
      is BotResult.Success -> {
        val statusRes = if (cfg.localApiSecret.isNotBlank()) {
          client.status(cfg.localPort, cfg.localApiSecret)
        } else {
          null
        }
        val nextBadge = when {
          statusRes is BotResult.Error && statusRes.kind == BotErrorKind.INVALID_SECRET -> LocalBotBadgeState.INVALID_SECRET
          else -> LocalBotBadgeState.ONLINE
        }
        val msg = when {
          statusRes is BotResult.Success -> {
            val botTxt = if (statusRes.data.botRunning) "Telegram đang chạy" else "Telegram chưa kết nối (${statusRes.data.botError.ifBlank { "thiếu token" }})"
            "Online v${h.data.version} · $botTxt"
          }
          statusRes is BotResult.Error -> statusRes.message
          else -> "Online v${h.data.version} — hãy nhập/tạo LOCAL_API_SECRET để đọc /status."
        }
        _state.update {
          it.copy(
            badge = nextBadge,
            health = h.data,
            status = (statusRes as? BotResult.Success)?.data,
            message = msg,
            messageIsError = statusRes is BotResult.Error,
          )
        }
      }
      is BotResult.Error -> {
        val perm = VzBotTermuxController.inspectPermission(getApplication())
        val nextBadge = if (!perm.ready) LocalBotBadgeState.NO_TERMUX_PERM else LocalBotBadgeState.OFFLINE
        _state.update {
          it.copy(
            badge = nextBadge,
            health = null,
            status = null,
            message = if (silentIfOffline) it.message else h.message,
            messageIsError = if (silentIfOffline) it.messageIsError else true,
          )
        }
      }
    }
  }

  private suspend fun resolvedConfig(): LocalBotConfig {
    val saved = store.getConfig()
    val st = _state.value
    val port = st.portInput.toIntOrNull()?.takeIf { LocalBotConfig.isValidPort(it) } ?: saved.localPort
    return saved.copy(
      localPort = port,
      allowedChatIds = st.chatIdsInput.ifBlank { saved.allowedChatIds },
      localApiSecret = st.secretInput.trim().ifBlank { saved.localApiSecret },
      botToken = st.tokenInput.trim().ifBlank { saved.botToken },
      telegramAlertsEnabled = st.alertsEnabled,
    )
  }

  private fun mapBadgeFromError(kind: BotErrorKind): LocalBotBadgeState = when (kind) {
    BotErrorKind.INVALID_SECRET, BotErrorKind.SERVER_NO_SECRET -> LocalBotBadgeState.INVALID_SECRET
    BotErrorKind.NETWORK_OFFLINE, BotErrorKind.TIMEOUT -> LocalBotBadgeState.OFFLINE
    else -> _state.value.badge
  }

  private fun postMsg(msg: String, isError: Boolean) {
    _state.update { it.copy(message = msg, messageIsError = isError) }
  }
}
