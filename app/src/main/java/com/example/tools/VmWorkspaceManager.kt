package com.example.tools

import android.app.ActivityManager
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class VmResourceEstimate(
  val profileId: String,
  val labelVi: String,
  val labelEn: String,
  val estimatedRamMb: Int,
  val estimatedCpuCores: Int,
  val launchCommand: String,
)

enum class VmSessionStatus {
  RUNNING,
  STOPPED,
}

data class VmSessionRecord(
  val sessionId: String,
  val profileId: String,
  val title: String,
  val estimatedRamMb: Int,
  val estimatedCpuCores: Int,
  val status: VmSessionStatus,
  val startedAtMs: Long,
)

data class VmStartDecision(
  val allowed: Boolean,
  val reasonVi: String,
  val reasonEn: String,
  val lowRamWarning: Boolean = false,
)

data class VmWorkspaceState(
  val sessions: List<VmSessionRecord> = emptyList(),
  val availableRamMb: Long = 0L,
  val totalRamMb: Long = 0L,
) {
  val activeCount: Int get() = sessions.count { it.status == VmSessionStatus.RUNNING }
  val reservedRamMb: Int get() = sessions.filter { it.status == VmSessionStatus.RUNNING }.sumOf { it.estimatedRamMb }
}

/**
 * Unified VM / Virtual Workspace coordinator built cleanly over Termux:X11 profiles.
 * Provides RAM/CPU budget estimation, low-RAM safety warning, and Free vs Key Pro 24h session caps.
 */
object VmWorkspaceManager {
  const val FREE_MAX_SESSIONS = 1
  const val PRO_MAX_SESSIONS = 2
  const val LOW_RAM_MULTIPLIER = 1.4

  private val _state = MutableStateFlow(VmWorkspaceState())
  val state: StateFlow<VmWorkspaceState> = _state.asStateFlow()

  fun maxSessionsForTier(isProUser: Boolean): Int =
    if (isProUser) PRO_MAX_SESSIONS else FREE_MAX_SESSIONS

  fun estimateProfileResources(profile: X11DesktopProfile): VmResourceEstimate {
    val (ramMb, cpuCores) = when (profile.id) {
      "x11_base" -> 180 to 1
      "lxqt_desktop" -> 480 to 2
      "xfce4_desktop" -> 640 to 2
      "vnc_tiger" -> 220 to 1
      "code_server_dev" -> 760 to 2
      "full_dev_suite" -> 900 to 2
      else -> (profile.estimatedSizeMb * 2).coerceIn(256, 1024) to 1
    }
    return VmResourceEstimate(
      profileId = profile.id,
      labelVi = profile.nameVi,
      labelEn = profile.nameEn,
      estimatedRamMb = ramMb,
      estimatedCpuCores = cpuCores,
      launchCommand = profile.launchCommand,
    )
  }

  fun allEstimates(): List<VmResourceEstimate> =
    TermuxX11Manager.profiles.map(::estimateProfileResources)

  fun isLowRamForProfile(availableRamMb: Long, estimatedRamMb: Int): Boolean {
    if (availableRamMb <= 0L) return false
    return availableRamMb.toDouble() < estimatedRamMb.toDouble() * LOW_RAM_MULTIPLIER
  }

  fun canStartSession(
    profileId: String,
    isProUser: Boolean,
    availableRamMb: Long,
    currentSessions: List<VmSessionRecord> = _state.value.sessions,
  ): VmStartDecision {
    val estimate = allEstimates().firstOrNull { it.profileId == profileId }
      ?: return VmStartDecision(
        allowed = false,
        reasonVi = "Không tìm thấy cấu hình máy ảo: $profileId",
        reasonEn = "Unknown VM profile: $profileId",
      )

    val running = currentSessions.filter { it.status == VmSessionStatus.RUNNING }
    val maxSessions = maxSessionsForTier(isProUser)
    if (running.size >= maxSessions) {
      return VmStartDecision(
        allowed = false,
        reasonVi = if (isProUser) {
          "Đã đạt giới hạn $maxSessions phiên VM song song (Key Pro 24h). Hãy dừng bớt phiên đang chạy."
        } else {
          "Gói Free tối đa $maxSessions phiên VM song song. Kích hoạt Key Pro 24h để mở tối đa $PRO_MAX_SESSIONS phiên."
        },
        reasonEn = if (isProUser) {
          "Reached limit of $maxSessions concurrent VM sessions (24h Pro Key). Stop one session first."
        } else {
          "Free tier allows $maxSessions concurrent VM session. Activate a 24h Pro Key for up to $PRO_MAX_SESSIONS."
        },
      )
    }

    val reservedMb = running.sumOf { it.estimatedRamMb }
    val effectiveAvail = if (availableRamMb > 0L) (availableRamMb - reservedMb).coerceAtLeast(0L) else 0L
    val lowRam = isLowRamForProfile(effectiveAvail, estimate.estimatedRamMb)
    return VmStartDecision(
      allowed = true,
      reasonVi = if (lowRam) {
        "Cảnh báo RAM trống thấp (${effectiveAvail} MB khả dụng, cần ~${estimate.estimatedRamMb} MB) — nên dùng LXQt hoặc đóng app nền."
      } else {
        "Đủ tài nguyên khởi chạy (${estimate.estimatedRamMb} MB RAM • ${estimate.estimatedCpuCores} vCPU ước tính)."
      },
      reasonEn = if (lowRam) {
        "Low available RAM (${effectiveAvail} MB free, ~${estimate.estimatedRamMb} MB estimated) — prefer LXQt or close background apps."
      } else {
        "Sufficient resources (~${estimate.estimatedRamMb} MB RAM • ${estimate.estimatedCpuCores} vCPU)."
      },
      lowRamWarning = lowRam,
    )
  }

  fun refreshMemoryStats(context: Context) {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
    val info = ActivityManager.MemoryInfo()
    am.getMemoryInfo(info)
    val availMb = info.availMem / (1024L * 1024L)
    val totalMb = info.totalMem / (1024L * 1024L)
    _state.value = _state.value.copy(availableRamMb = availMb, totalRamMb = totalMb)
  }

  fun recordSessionStarted(
    profile: X11DesktopProfile,
    nowMs: Long = System.currentTimeMillis(),
  ): VmSessionRecord {
    val est = estimateProfileResources(profile)
    val rec = VmSessionRecord(
      sessionId = "vm_${profile.id}_$nowMs",
      profileId = profile.id,
      title = profile.nameEn,
      estimatedRamMb = est.estimatedRamMb,
      estimatedCpuCores = est.estimatedCpuCores,
      status = VmSessionStatus.RUNNING,
      startedAtMs = nowMs,
    )
    _state.value = _state.value.copy(
      sessions = (_state.value.sessions.filterNot { it.profileId == profile.id && it.status == VmSessionStatus.RUNNING } + rec).takeLast(12),
    )
    return rec
  }

  fun stopSession(sessionId: String) {
    _state.value = _state.value.copy(
      sessions = _state.value.sessions.map {
        if (it.sessionId == sessionId) it.copy(status = VmSessionStatus.STOPPED) else it
      },
    )
  }

  fun stopAllSessions() {
    _state.value = _state.value.copy(
      sessions = _state.value.sessions.map { it.copy(status = VmSessionStatus.STOPPED) },
    )
  }

  fun clearForTests() {
    _state.value = VmWorkspaceState()
  }
}
