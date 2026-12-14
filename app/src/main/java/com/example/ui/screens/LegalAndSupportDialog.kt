package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.model.AppLanguage
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*

enum class LegalTab(val labelVi: String, val labelEn: String) {
  TERMS("Điều khoản", "Terms"),
  PRIVACY("Riêng tư", "Privacy"),
  REFUND("Hoàn tiền", "Refund"),
  SUPPORT("Hỗ trợ", "Support"),
}

val KIM_VU_SUPPORT_EMAIL: String
  get() = BuildConfig.SUPPORT_EMAIL.ifBlank { "support@vuztool.example" }

@Composable
fun LegalAndSupportDialog(
  language: AppLanguage,
  initialTab: LegalTab = LegalTab.TERMS,
  onDismiss: () -> Unit,
  onShowBanner: (String) -> Unit = {},
) {
  val context = LocalContext.current
  var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Policy, contentDescription = null, tint = NeonCyan)
        Text(
          VuzStrings.t(language, "Pháp lý & Hỗ trợ Vz Tool", "Vz Tool Legal & Support"),
          color = TextPrimary,
          style = MaterialTheme.typography.titleMedium,
        )
      }
    },
    text = {
      Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScrollableTabRow(
          selectedTabIndex = LegalTab.entries.indexOf(selectedTab),
          containerColor = ObsidianBg,
          contentColor = NeonCyan,
          edgePadding = 4.dp,
        ) {
          LegalTab.entries.forEach { tab ->
            Tab(
              selected = selectedTab == tab,
              onClick = { selectedTab = tab },
              text = {
                Text(
                  if (language == AppLanguage.VI) tab.labelVi else tab.labelEn,
                  maxLines = 1,
                )
              },
            )
          }
        }

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 200.dp, max = 360.dp)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          when (selectedTab) {
            LegalTab.TERMS -> {
              Text(
                VuzStrings.t(language, "ĐIỀU KHOẢN SỬ DỤNG VZ TOOL v${com.example.BuildConfig.VERSION_NAME}", "VZ TOOL TERMS OF USE v${com.example.BuildConfig.VERSION_NAME}"),
                fontWeight = FontWeight.Bold,
                color = NeonCyan,
                style = MaterialTheme.typography.labelLarge,
              )
              Text(
                VuzStrings.t(
                  language,
                  """
                  1. Phạm vi dịch vụ: Vz Tool cung cấp bộ công cụ tiện ích cá nhân, trợ lý AI (BYOK/Firebase), Dev Studio, plugin ký số Ed25519 và quản lý thiết bị hợp pháp.
                  2. Tài khoản & Giấy phép: Gói Free miễn phí với hạn mức hàng ngày. Gói Pro (Tháng/Năm) mở toàn bộ tính năng, tối đa 2 thiết bị định danh (băm SHA-256) và tối đa 7 ngày dùng ngoại tuyến trước khi cần kết nối xác thực lại. Hết hạn sẽ tự chuyển về Free mà không xóa dữ liệu cá nhân.
                  3. Chính sách sử dụng hợp lệ: Nghiêm cấm sử dụng công cụ mạng, kiểm tra cổng hay cầu nối hệ thống cho mục đích xâm nhập trái phép, tấn công mạng hoặc vi phạm pháp luật.
                  4. Phân phối ngoài & Plugin: Chỉ cài plugin từ danh mục ký Ed25519 hợp lệ hoặc APK chính chủ. Người dùng chịu trách nhiệm khi tự chọn cài tệp APK cục bộ qua trình xác nhận hệ thống Android.
                  """.trimIndent(),
                  """
                  1. Scope: Vz Tool provides daily productivity tools, AI Hub (BYOK/Firebase), Dev Studio, Ed25519-signed plugins, and lawful device diagnostics.
                  2. Accounts & Licensing: Free tier offers core utilities with daily quotas. Pro (Monthly/Yearly) unlocks all modules for up to 2 bound devices (SHA-256 hashed IDs) with a 7-day offline grace window. Expired licenses automatically revert to Free without deleting personal data.
                  3. Acceptable Use: You must not use network, LAN, or developer diagnostics for unauthorized access or unlawful activities.
                  4. Plugins & Sideloading: Only Ed25519-signed catalog plugins use verified automated checks. User-picked local APKs always require explicit Android system PackageInstaller confirmation.
                  """.trimIndent(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
              )
            }

            LegalTab.PRIVACY -> {
              Text(
                VuzStrings.t(language, "CHÍNH SÁCH QUYỀN RIÊNG TƯ & NGHỊ ĐỊNH 13/2023", "PRIVACY POLICY & DATA SAFETY"),
                fontWeight = FontWeight.Bold,
                color = EmeraldSuccess,
                style = MaterialTheme.typography.labelLarge,
              )
              Text(
                VuzStrings.t(
                  language,
                  """
                  1. Nguyên tắc Local-First: Ghi chú, Việc cần làm, Chi tiêu, Pomodoro và Két mật khẩu được lưu cục bộ trên máy bằng Room SQLite. Không theo dõi quảng cáo bên thứ ba và không bán dữ liệu.
                  2. Mã hóa & Truyền tải an toàn: Khóa API (BYOK), Bot Token và Két mật khẩu được mã hóa AES-256-GCM bởi Android Keystore. Mọi kết nối mạng đều dùng HTTPS/TLS; khóa không bị ghi log và Clipboard nhạy cảm tự xóa sau 30 giây.
                  3. Quyền tối thiểu (Data Safety): Không thu thập vị trí nền hay quyền đọc toàn bộ ảnh/video (dùng Android Photo Picker không cần quyền). Chỉ lưu giá trị băm SHA-256 mã thiết bị cho giới hạn 2 máy Pro.
                  4. Quyền chủ thể dữ liệu (Nghị định 13/2023/NĐ-CP): Bạn có toàn quyền biết, đồng ý rõ ràng (trước khi gửi prompt AI), truy cập, xuất JSON và XÓA VĨNH VIỄN tài khoản + toàn bộ dữ liệu ngay trong Cài đặt → Quyền riêng tư & Xóa tài khoản, hoặc liên hệ $KIM_VU_SUPPORT_EMAIL.
                  """.trimIndent(),
                  """
                  1. Local-First Storage: Notes, To-dos, Expenses, Pomodoro, and Password Vault entries are stored locally in Room SQLite with zero ad tracking and zero data selling.
                  2. Hardware Encryption & Transit Security: BYOK API keys, Bot tokens, and Vault secrets use Android Keystore AES-256-GCM. Network calls enforce HTTPS/TLS, secrets are never logged, and sensitive clipboard items auto-clear after 30s.
                  3. Play Data Safety & Least-Privilege: Zero background location or broad storage permissions (uses zero-permission Android Photo Picker). Only SHA-256 hashed device IDs are stored for 2-device licensing.
                  4. Data Subject Rights (VN Decree 13/2023): You have the right to notice, explicit AI consent, JSON export, and instant PERMANENT ACCOUNT & DATA DELETION in Settings → Delete Account & All Data, or via $KIM_VU_SUPPORT_EMAIL.
                  """.trimIndent(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
              )
            }

            LegalTab.REFUND -> {
              Text(
                VuzStrings.t(language, "CHÍNH SÁCH THANH TOÁN & HOÀN TIỀN", "PAYMENT & REFUND POLICY"),
                fontWeight = FontWeight.Bold,
                color = AmberWarning,
                style = MaterialTheme.typography.labelLarge,
              )
              Text(
                VuzStrings.t(
                  language,
                  """
                  1. Ghi nhận thanh toán minh bạch: Ứng dụng không xử lý thẻ hay thu tiền tự động trong APK. Người dùng tạo mã tham chiếu (VietQR/Momo) hoặc nhập mã kích hoạt 1 lần; quản trị viên đối chiếu qua Web Admin trước khi cấp Pro.
                  2. Thời hạn hoàn tiền: Hỗ trợ hoàn tiền 100% trong vòng 7 ngày kể từ khi kích hoạt gói Pro Tháng/Năm nếu lỗi kỹ thuật nghiêm trọng từ phía ứng dụng không thể khắc phục hoặc chuyển nhầm gói.
                  3. Trường hợp không hoàn tiền: Đã dùng mã khuyến mãi miễn phí, vi phạm Điều khoản sử dụng (cố ý giả mạo giấy phép/can thiệp hệ thống) hoặc yêu cầu sau 7 ngày sử dụng.
                  4. Quy trình: Gửi email tới $KIM_VU_SUPPORT_EMAIL kèm tên tài khoản và mã tham chiếu giao dịch (VUZ-... / MOMO-...). Thời gian xử lý tối đa 3 ngày làm việc.
                  """.trimIndent(),
                  """
                  1. Transparent Payment Recording: No direct card billing happens inside the APK. Users generate a unique VietQR/Momo reference code or redeem a single-use activation code; admins reconcile via Web Admin before issuing Pro licenses.
                  2. Refund Window: 100% refund within 7 days of Monthly/Yearly Pro activation for unresolved critical app defects or accidental plan purchases.
                  3. Exclusions: Free promotional codes, license tampering/abuse violations, or requests made after 7 days.
                  4. How to Request: Email $KIM_VU_SUPPORT_EMAIL with your username and transfer reference (VUZ-... / MOMO-...). Processed within 3 business days.
                  """.trimIndent(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
              )
            }

            LegalTab.SUPPORT -> {
              CyberCard(accentColor = NeonCyan.copy(alpha = 0.6f)) {
                Text(
                  VuzStrings.t(language, "Kênh hỗ trợ chính thức Vz Tool", "Official Vz Tool Support"),
                  style = MaterialTheme.typography.titleSmall,
                  color = TextPrimary,
                )
                Spacer(Modifier.height(4.dp))
                NeonBadge(KIM_VU_SUPPORT_EMAIL, NeonCyan)
                Spacer(Modifier.height(8.dp))
                Text(
                  VuzStrings.t(
                    language,
                    "Hỗ trợ kích hoạt Pro, khôi phục 2 thiết bị, báo lỗi OTA/Plugin và yêu cầu hoàn tiền.",
                    "Support for Pro activation, 2-device license resets, OTA/Plugin issues, and refund requests.",
                  ),
                  style = MaterialTheme.typography.bodySmall,
                  color = TextSecondary,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  Button(
                    onClick = {
                      val intent = Intent(Intent.ACTION_SENDTO).apply {
                        data = Uri.parse("mailto:$KIM_VU_SUPPORT_EMAIL")
                        putExtra(Intent.EXTRA_SUBJECT, "[Vz Tool v${com.example.BuildConfig.VERSION_NAME}] Support Request")
                      }
                      val launched = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                      if (!launched) {
                        onShowBanner(VuzStrings.t(language, "Không tìm thấy app Email. Hãy sao chép địa chỉ $KIM_VU_SUPPORT_EMAIL.", "No email client found. Copy $KIM_VU_SUPPORT_EMAIL instead."))
                      }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("support_send_email_button"),
                  ) {
                    Icon(Icons.Filled.Email, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(VuzStrings.t(language, "Gửi Email", "Email Us"))
                  }
                  OutlinedButton(
                    onClick = {
                      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                      cm.setPrimaryClip(ClipData.newPlainText("vztool_support_email", KIM_VU_SUPPORT_EMAIL))
                      onShowBanner(VuzStrings.t(language, "Đã sao chép $KIM_VU_SUPPORT_EMAIL", "Copied $KIM_VU_SUPPORT_EMAIL"))
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("support_copy_email_button"),
                  ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(VuzStrings.t(language, "Sao chép", "Copy"))
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {
      Button(onClick = onDismiss, modifier = Modifier.testTag("legal_dialog_close_button")) {
        Text(VuzStrings.t(language, "Đóng", "Close"))
      }
    },
  )
}
