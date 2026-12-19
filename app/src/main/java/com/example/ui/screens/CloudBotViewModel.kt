package com.example.ui.screens

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.security.CloudBotConfig
import com.example.core.security.CloudBotConfigStore
import com.example.core.security.CloudBotSummary
import com.example.core.security.NotifyChannel
import com.example.data.remote.CloudBotClient
import com.example.data.remote.CloudErrorKind
import com.example.data.remote.CloudResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CloudChatMessage(
  val id: Long,
  val isUser: Boolean,
  val text: String,
  val isError: Boolean = false,
)

data class CloudBotUiState(
  val busy: Boolean = false,
  val askingAi: Boolean = false,
  val summary: CloudBotSummary = CloudBotSummary(),
  val baseUrlInput: String = "",
  val pairingCodeInput: String = "",
  val deviceNameInput: String = Build.MODEL?.take(40).orEmpty().ifBlank { "Điện thoại" },
  val chatInput: String = "",
  val chatMessages: List<CloudChatMessage> = emptyList(),
  val message: String = "",
  val messageIsError: Boolean = false,
  val healthText: String = "",
)

class CloudBotViewModel(
  application: Application,
) : AndroidViewModel(application) {
  private val store = CloudBotConfigStore(application)
  private val client = CloudBotClient()
  private val _state = MutableStateFlow(CloudBotUiState())
  val state: StateFlow<CloudBotUiState> = _state.asStateFlow()

  private var nextMsgId = 1L

  init {
    viewModelScope.launch {
      val sum = store.getSummary()
      _state.update {
        it.copy(
          summary = sum,
          baseUrlInput = sum.baseUrl,
        )
      }
      if (sum.isPaired) {
        refreshMeInternal(silentIfOffline = true)
      }
    }
  }

  fun onBaseUrlChange(v: String) {
    _state.update { it.copy(baseUrlInput = v.trim()) }
  }

  fun onPairingCodeChange(v: String) {
    _state.update { it.copy(pairingCodeInput = CloudBotConfig.formatPairingCode(v)) }
  }

  fun onDeviceNameChange(v: String) {
    _state.update { it.copy(deviceNameInput = v.take(40)) }
  }

  fun onChatInputChange(v: String) {
    _state.update { it.copy(chatInput = v.take(2000)) }
  }

  fun setNotifyChannel(channel: NotifyChannel, onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    viewModelScope.launch {
      store.setNotifyChannel(channel)
      onAudit("cloud_bot_notify_channel", channel.name, "INFO")
      _state.update {
        it.copy(
          summary = store.getSummary(),
          message = "Đã chọn kênh cảnh báo: ${channel.labelVi}.",
          messageIsError = false,
        )
      }
    }
  }

  fun checkHealth() {
    if (_state.value.busy) return
    val url = _state.value.baseUrlInput.trim()
    viewModelScope.launch {
      _state.update { it.copy(busy = true, healthText = "") }
      when (val res = client.health(url)) {
        is CloudResult.Success -> {
          store.saveBaseUrl(url)
          _state.update {
            it.copy(
              busy = false,
              summary = store.getSummary(),
              healthText = "Cloud OK: ${res.data.name} v${res.data.version}",
              message = "Kết nối HTTPS tới ${res.data.name} v${res.data.version} thành công.",
              messageIsError = false,
            )
          }
        }
        is CloudResult.Error -> {
          _state.update {
            it.copy(
              busy = false,
              healthText = "",
              message = res.message,
              messageIsError = true,
            )
          }
        }
      }
    }
  }

  fun claimPairing(onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    if (_state.value.busy) return
    val st = _state.value
    viewModelScope.launch {
      _state.update { it.copy(busy = true, message = "", messageIsError = false) }
      when (val res = client.claimPair(st.baseUrlInput, st.pairingCodeInput, st.deviceNameInput)) {
        is CloudResult.Success -> {
          val cleanUrl = st.baseUrlInput.trim().trimEnd('/')
          store.savePairedDevice(
            baseUrl = cleanUrl,
            token = res.data.token,
            deviceId = res.data.deviceId,
            deviceName = res.data.deviceName,
          )
          // Automatically route notifications to Cloud if user previously had nothing paired
          val currentChannel = store.getSummary().notifyChannel
          if (currentChannel == NotifyChannel.TERMUX_LOCAL) {
            store.setNotifyChannel(NotifyChannel.BOTH)
          }
          onAudit("cloud_bot_pair_claim", "deviceId=${res.data.deviceId}", "INFO")
          _state.update {
            it.copy(
              summary = store.getSummary(),
              pairingCodeInput = "",
              message = "Đã ghép đôi! Đang đồng bộ thông tin thiết bị (thử tối đa 3 lần)...",
              messageIsError = false,
            )
          }
          // Cloudflare KV propagation lag retry: up to 3 attempts, 2s apart
          when (val meRes = client.fetchMeWithRetry(cleanUrl, res.data.token, maxAttempts = 3, delayMs = 2000L)) {
            is CloudResult.Success -> {
              store.updateMeSnapshot(
                deviceId = meRes.data.deviceId,
                deviceName = meRes.data.deviceName,
                model = meRes.data.model,
                quotaUsed = meRes.data.quotaUsed,
                quotaLimit = meRes.data.quotaLimit,
              )
              _state.update {
                it.copy(
                  busy = false,
                  summary = store.getSummary(),
                  message = "Ghép đôi thành công: ${meRes.data.deviceName} [${meRes.data.deviceId}] · ${meRes.data.model}",
                  messageIsError = false,
                )
              }
            }
            is CloudResult.Error -> {
              if (meRes.kind == CloudErrorKind.UNAUTHORIZED) {
                store.clearPairing()
              }
              _state.update {
                it.copy(
                  busy = false,
                  summary = store.getSummary(),
                  message = if (meRes.kind == CloudErrorKind.UNAUTHORIZED) {
                    "Thiết bị đã bị thu hồi, hãy ghép đôi lại."
                  } else {
                    "Đã lưu ghép đôi nhưng chưa đọc được /api/me: ${meRes.message}"
                  },
                  messageIsError = true,
                )
              }
            }
          }
        }
        is CloudResult.Error -> {
          onAudit("cloud_bot_pair_claim", "err=${res.kind.name}", "WARN")
          _state.update {
            it.copy(
              busy = false,
              message = res.message,
              messageIsError = true,
            )
          }
        }
      }
    }
  }

  fun refreshMe() {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      refreshMeInternal(silentIfOffline = false)
      _state.update { it.copy(busy = false) }
    }
  }

  private suspend fun refreshMeInternal(silentIfOffline: Boolean) {
    val cfg = store.getConfig()
    if (!cfg.isPaired) return
    when (val res = client.me(cfg.baseUrl, cfg.token)) {
      is CloudResult.Success -> {
        store.updateMeSnapshot(
          deviceId = res.data.deviceId,
          deviceName = res.data.deviceName,
          model = res.data.model,
          quotaUsed = res.data.quotaUsed,
          quotaLimit = res.data.quotaLimit,
        )
        _state.update {
          it.copy(
            summary = store.getSummary(),
            message = if (silentIfOffline) it.message else "Đã cập nhật trạng thái: ${res.data.quotaUsed}/${res.data.quotaLimit} lượt AI hôm nay.",
            messageIsError = if (silentIfOffline) it.messageIsError else false,
          )
        }
      }
      is CloudResult.Error -> {
        if (res.kind == CloudErrorKind.UNAUTHORIZED) {
          store.clearPairing()
          _state.update {
            it.copy(
              summary = store.getSummary(),
              message = "Thiết bị đã bị thu hồi, hãy ghép đôi lại.",
              messageIsError = true,
            )
          }
        } else if (!silentIfOffline) {
          _state.update { it.copy(message = res.message, messageIsError = true) }
        }
      }
    }
  }

  fun sendTestNotify(onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      val cfg = store.getConfig()
      if (!cfg.isPaired) {
        _state.update { it.copy(busy = false, message = "Thiết bị chưa ghép đôi Cloud Bot.", messageIsError = true) }
        return@launch
      }
      val text = "☁️ Vuz Tool Cloud Bot test thành công từ ${cfg.deviceName.ifBlank { "Android" }} [${cfg.deviceId}]."
      when (val res = client.notify(cfg.baseUrl, cfg.token, text)) {
        is CloudResult.Success -> {
          onAudit("cloud_bot_test_notify", "ok=true", "INFO")
          _state.update { it.copy(busy = false, message = "Đã gửi tin thử về Telegram qua Cloud Bot.", messageIsError = false) }
        }
        is CloudResult.Error -> {
          if (res.kind == CloudErrorKind.UNAUTHORIZED) {
            store.clearPairing()
          }
          onAudit("cloud_bot_test_notify", "err=${res.kind.name}", "WARN")
          _state.update {
            it.copy(
              busy = false,
              summary = store.getSummary(),
              message = res.message,
              messageIsError = true,
            )
          }
        }
      }
    }
  }

  fun sendAskAi(onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    val st = _state.value
    if (st.askingAi) return
    val prompt = st.chatInput.trim()
    if (prompt.isEmpty()) return
    viewModelScope.launch {
      val userMsg = CloudChatMessage(id = nextMsgId++, isUser = true, text = prompt)
      _state.update {
        it.copy(
          askingAi = true,
          chatInput = "",
          chatMessages = (it.chatMessages + userMsg).takeLast(30),
        )
      }
      val cfg = store.getConfig()
      if (!cfg.isPaired) {
        val errMsg = CloudChatMessage(id = nextMsgId++, isUser = false, text = "Thiết bị chưa ghép đôi Cloud Bot.", isError = true)
        _state.update { it.copy(askingAi = false, chatMessages = (it.chatMessages + errMsg).takeLast(30)) }
        return@launch
      }
      when (val res = client.ask(cfg.baseUrl, cfg.token, prompt)) {
        is CloudResult.Success -> {
          val botMsg = CloudChatMessage(id = nextMsgId++, isUser = false, text = res.data.reply)
          onAudit("cloud_bot_ask_ai", "ok=true", "INFO")
          _state.update {
            it.copy(
              askingAi = false,
              chatMessages = (it.chatMessages + botMsg).takeLast(30),
            )
          }
          // Refresh quota silently in background after asking AI
          refreshMeInternal(silentIfOffline = true)
        }
        is CloudResult.Error -> {
          if (res.kind == CloudErrorKind.UNAUTHORIZED) {
            store.clearPairing()
          }
          val display = if (res.kind == CloudErrorKind.AI_ERROR && res.reply.isNotBlank()) res.reply else res.message
          val errMsg = CloudChatMessage(id = nextMsgId++, isUser = false, text = display, isError = true)
          onAudit("cloud_bot_ask_ai", "err=${res.kind.name}", "WARN")
          _state.update {
            it.copy(
              askingAi = false,
              summary = store.getSummary(),
              chatMessages = (it.chatMessages + errMsg).takeLast(30),
              message = if (res.kind == CloudErrorKind.UNAUTHORIZED) "Thiết bị đã bị thu hồi, hãy ghép đôi lại." else "",
              messageIsError = res.kind == CloudErrorKind.UNAUTHORIZED,
            )
          }
        }
      }
    }
  }

  fun clearChat() {
    _state.update { it.copy(chatMessages = emptyList()) }
  }

  fun unpair(onAudit: (String, String, String) -> Unit = { _, _, _ -> }) {
    if (_state.value.busy) return
    viewModelScope.launch {
      _state.update { it.copy(busy = true) }
      val cfg = store.getConfig()
      if (cfg.isPaired) {
        client.unpair(cfg.baseUrl, cfg.token)
      }
      store.clearPairing()
      onAudit("cloud_bot_unpair", "done=true", "INFO")
      _state.update {
        it.copy(
          busy = false,
          summary = store.getSummary(),
          chatMessages = emptyList(),
          message = "Đã hủy ghép đôi thiết bị khỏi Cloud Bot.",
          messageIsError = false,
        )
      }
    }
  }
}
