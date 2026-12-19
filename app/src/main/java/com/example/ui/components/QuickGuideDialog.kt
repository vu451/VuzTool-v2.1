package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.ui.theme.*

enum class QuickGuideTab(val id: String) {
  START("start"),
  SECURITY("security"),
  SETUP("setup"),
}

@Composable
fun QuickGuideDialog(
  language: AppLanguage,
  supportEmail: String,
  onDismiss: () -> Unit,
  onOpenTools: () -> Unit,
  onOpenOnlineSecurity: () -> Unit,
  onOpenSetupCenter: () -> Unit,
) {
  var selectedTab by remember { mutableStateOf(QuickGuideTab.START) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surface,
    modifier = Modifier.testTag("quick_guide_dialog"),
    title = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(Icons.Filled.AutoStories, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(
          text = VuzStrings.t(language, "Hướng Dẫn Nhanh Vz Tool", "Vz Tool Quick Guide"),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          GuideTabChip(
            label = VuzStrings.t(language, "Bắt đầu", "Start"),
            selected = selectedTab == QuickGuideTab.START,
            onClick = { selectedTab = QuickGuideTab.START },
            modifier = Modifier.weight(1f).testTag("quick_guide_tab_start"),
          )
          GuideTabChip(
            label = VuzStrings.t(language, "Bảo mật", "Security"),
            selected = selectedTab == QuickGuideTab.SECURITY,
            onClick = { selectedTab = QuickGuideTab.SECURITY },
            modifier = Modifier.weight(1f).testTag("quick_guide_tab_security"),
          )
          GuideTabChip(
            label = VuzStrings.t(language, "Cài APK", "Setup"),
            selected = selectedTab == QuickGuideTab.SETUP,
            onClick = { selectedTab = QuickGuideTab.SETUP },
            modifier = Modifier.weight(1f).testTag("quick_guide_tab_setup"),
          )
        }

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          when (selectedTab) {
            QuickGuideTab.START -> {
              GuideStepCard(
                stepNum = "1",
                accent = MaterialTheme.colorScheme.primary,
                icon = Icons.Filled.Widgets,
                title = VuzStrings.t(language, "Tiện ích Hằng ngày & Két MK", "Daily Tools & AES Vault"),
                body = VuzStrings.t(
                  language,
                  "Pomodoro, Đèn pin, Ghi chú, Chi tiêu và Két Mật khẩu AES-256-GCM chạy hoàn toàn ngoại tuyến.",
                  "Pomodoro, Flashlight, Notes, Expenses, and AES-256-GCM Password Vault work fully offline.",
                ),
              )
              GuideStepCard(
                stepNum = "2",
                accent = MaterialTheme.colorScheme.secondary,
                icon = Icons.Filled.Dns,
                title = VuzStrings.t(language, "Local Server & Két API Key", "Local Server & API Key Vault"),
                body = VuzStrings.t(
                  language,
                  "Vào Online → Server & Key để bật Local Server ngay trong app (không cần tải ZIP/Termux, không lộ Admin) và lưu API Key mã hóa AES-256-GCM.",
                  "Open Online → Server & Key to launch the user-only in-app Local Server (no ZIP/Termux needed) and store encrypted API keys.",
                ),
              )
              GuideStepCard(
                stepNum = "3",
                accent = EmeraldSuccess,
                icon = Icons.Filled.VerifiedUser,
                title = VuzStrings.t(language, "Gói Pro & Hỗ trợ", "Pro License & Support"),
                body = VuzStrings.t(
                  language,
                  "Hỗ trợ tối đa 2 thiết bị băm SHA-256, dùng offline 7 ngày. Hỗ trợ kỹ thuật: $supportEmail.",
                  "Supports up to 2 SHA-256 hashed devices with 7-day offline grace. Support: $supportEmail.",
                ),
              )
            }

            QuickGuideTab.SECURITY -> {
              GuideStepCard(
                stepNum = "1",
                accent = MaterialTheme.colorScheme.primary,
                icon = Icons.Filled.Security,
                title = VuzStrings.t(language, "Quét Header, CSP & CORS Reflection", "Header, CSP & CORS Recon"),
                body = VuzStrings.t(
                  language,
                  "Kiểm tra TLS/HSTS, CSP, phản chiếu Origin CORS, HTTP OPTIONS, SRI script, robots.txt & security.txt.",
                  "Checks TLS/HSTS, CSP, CORS Origin reflection, OPTIONS methods, SRI, robots.txt & security.txt.",
                ),
              )
              GuideStepCard(
                stepNum = "2",
                accent = MaterialTheme.colorScheme.secondary,
                icon = Icons.Filled.Dns,
                title = VuzStrings.t(language, "Kiểm tra SPF / DMARC / CAA", "SPF / DMARC / CAA Posture"),
                body = VuzStrings.t(
                  language,
                  "Tra cứu cấu hình chống giả mạo email (SPF, DMARC) và giới hạn chứng chỉ CA qua DNS-over-HTTPS.",
                  "Passively audit domain email spoofing defenses (SPF, DMARC) and CAA certificate limits via DoH.",
                ),
              )
              GuideStepCard(
                stepNum = "3",
                accent = AmberWarning,
                icon = Icons.Filled.Code,
                title = VuzStrings.t(language, "Chép cấu hình vá lỗi Nginx 1 chạm", "1-Tap Nginx Hardening"),
                body = VuzStrings.t(
                  language,
                  "Sau khi quét web, mở mục gợi ý vá lỗi để sao chép ngay đoạn header bảo mật chuẩn cho máy chủ.",
                  "After any scan, expand Fixes to copy ready-to-paste Nginx security hardening headers.",
                ),
              )
            }

            QuickGuideTab.SETUP -> {
              GuideStepCard(
                stepNum = "1",
                accent = MaterialTheme.colorScheme.primary,
                icon = Icons.Filled.Download,
                title = VuzStrings.t(language, "Kiểm tra SHA-256 trước khi cài", "Verify SHA-256 Before Install"),
                body = VuzStrings.t(
                  language,
                  "Tải APK từ GitHub Releases hoặc Web Hub chính thức và đối chiếu SHA-256 bằng Kiểm tra APK trong app.",
                  "Download APK from official GitHub Releases or Web Hub and verify SHA-256 via the in-app checker.",
                ),
              )
              GuideStepCard(
                stepNum = "2",
                accent = AmberWarning,
                icon = Icons.Filled.InstallMobile,
                title = VuzStrings.t(language, "Bật quyền Cài đặt & Android 13+", "Unknown Apps & Android 13+"),
                body = VuzStrings.t(
                  language,
                  "Bật 'Cài đặt ứng dụng không xác định'. Nếu Android 13+ chặn quyền: Thông tin app → 3 chấm → Cho phép cài đặt bị hạn chế.",
                  "Enable 'Install unknown apps'. On Android 13+, open App Info → 3-dot menu → 'Allow restricted settings'.",
                ),
              )
              GuideStepCard(
                stepNum = "3",
                accent = EmeraldSuccess,
                icon = Icons.Filled.Terminal,
                title = VuzStrings.t(language, "Đồng bộ Termux & VuzBot", "Termux CLI & VuzBot Sync"),
                body = VuzStrings.t(
                  language,
                  "Mở Setup Center để kiểm tra phiên bản script vuz & VuzBot và tự động cập nhật có kiểm tra SHA-256.",
                  "Open Setup Center to check vuz CLI & VuzBot versions and update cleanly with SHA-256 verification.",
                ),
              )
            }
          }
        }

        when (selectedTab) {
          QuickGuideTab.START -> OutlinedButton(
            onClick = {
              onDismiss()
              onOpenTools()
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_guide_action_tools"),
          ) {
            Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Mở Kho Công Cụ", "Open Tools Center"))
          }
          QuickGuideTab.SECURITY -> OutlinedButton(
            onClick = {
              onDismiss()
              onOpenOnlineSecurity()
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_guide_action_online"),
          ) {
            Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Mở Bảo Mật Web & Mạng", "Open Web & Network Sec"))
          }
          QuickGuideTab.SETUP -> OutlinedButton(
            onClick = {
              onDismiss()
              onOpenSetupCenter()
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_guide_action_setup"),
          ) {
            Icon(Icons.Filled.BuildCircle, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(VuzStrings.t(language, "Mở Setup Center", "Open Setup Center"))
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onDismiss,
        modifier = Modifier.heightIn(min = 48.dp).testTag("quick_guide_close_btn"),
      ) {
        Text(VuzStrings.t(language, "Đã hiểu", "Got it"))
      }
    },
  )
}

@Composable
private fun GuideTabChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = {
      Text(
        text = label,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    },
    modifier = modifier.heightIn(min = 48.dp),
  )
}

@Composable
private fun GuideStepCard(
  stepNum: String,
  accent: Color,
  icon: ImageVector,
  title: String,
  body: String,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    shape = RoundedCornerShape(14.dp),
    border = BorderStroke(1.dp, accent.copy(alpha = 0.38f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Surface(
        color = accent.copy(alpha = 0.18f),
        shape = CircleShape,
        modifier = Modifier.size(32.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Text(
            text = stepNum,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = accent,
          )
        }
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
          Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
        Text(
          text = body,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}
