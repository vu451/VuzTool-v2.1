package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.SystemSettingsState
import com.example.data.model.*
import com.example.data.remote.NetworkStatus
import com.example.data.repo.SyncRunSummary
import com.example.tools.ToolDefinitions
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.components.PulsingStatusDot
import com.example.ui.theme.*
import com.google.firebase.auth.FirebaseUser
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun ProfileScreen(
  language: AppLanguage,
  firebaseUser: FirebaseUser?,
  localSession: AuthSessionState?,
  license: LicenseStatusSummary?,
  networkStatus: NetworkStatus,
  settings: SystemSettingsState,
  pendingSyncCount: Int,
  isSyncing: Boolean,
  lastSyncSummary: SyncRunSummary?,
  googleAuthInProgress: Boolean = false,
  googleAuthStatus: String? = null,
  onSignInGoogle: () -> Unit,
  onSignInGoogleOneTap: () -> Unit = {},
  onSignOutGoogle: () -> Unit,
  onSyncNow: () -> Unit,
  onSwitchToLocalAuth: () -> Unit,
  onNavigateSettings: () -> Unit,
  onNavigateLicenses: () -> Unit,
  onOpenSetupCenter: () -> Unit = {},
) {
  val context = LocalContext.current
  val fmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(vertical = 12.dp),
  ) {
    // Google & Firebase Identity Card
    item {
      CyberCard(accentColor = if (firebaseUser != null) EmeraldSuccess.copy(alpha = 0.5f) else SurfaceBorder) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          val initial = (firebaseUser?.displayName ?: firebaseUser?.email ?: localSession?.username ?: "G")
            .firstOrNull()?.uppercaseChar()?.toString() ?: "G"
          Box(
            modifier = Modifier
              .size(56.dp)
              .clip(CircleShape)
              .background(if (firebaseUser != null) EmeraldSuccess.copy(alpha = 0.2f) else NeonCyan.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = initial,
              style = MaterialTheme.typography.headlineSmall,
              color = if (firebaseUser != null) EmeraldSuccess else NeonCyan,
              fontWeight = FontWeight.Bold,
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = firebaseUser?.displayName?.takeIf { it.isNotBlank() }
                ?: localSession?.username
                ?: VuzStrings.t(language, "Khách (Chế độ ngoại tuyến)", "Guest (Offline Mode)"),
              style = MaterialTheme.typography.titleLarge,
              color = TextPrimary,
            )
            Text(
              text = firebaseUser?.email ?: VuzStrings.t(language, "Chưa liên kết tài khoản Google", "Google account not linked"),
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            if (firebaseUser != null) {
              Text(
                text = "UID: ${firebaseUser.uid.take(12)}...",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
              )
            }
          }
        }
        Spacer(Modifier.height(14.dp))
        if (firebaseUser != null) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = onSyncNow,
              enabled = networkStatus.isOnline && !isSyncing,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("profile_sync_now_button"),
            ) {
              if (isSyncing) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ObsidianBg)
              } else {
                Icon(Icons.Filled.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
              }
              Spacer(Modifier.width(6.dp))
              Text(VuzStrings.t(language, "Đồng bộ ngay", "Sync Now"))
            }
            OutlinedButton(
              onClick = onSignOutGoogle,
              modifier = Modifier.heightIn(min = 48.dp).testTag("profile_google_signout_button"),
              colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDanger),
            ) {
              Text(VuzStrings.t(language, "Ngắt Google", "Sign Out"))
            }
          }
        } else {
          Button(
            onClick = onSignInGoogle,
            enabled = !googleAuthInProgress,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("profile_google_signin_button"),
          ) {
            if (googleAuthInProgress) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ObsidianBg)
            } else {
              Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null)
            }
            Spacer(Modifier.width(8.dp))
            Text(VuzStrings.t(language, "Đăng nhập Google để đồng bộ Firebase", "Sign in with Google to Sync"))
          }
          val diag = remember(context) { com.example.data.remote.GoogleAuthHelper.diagnose(context) }
          if (!googleAuthStatus.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Surface(
              color = ObsidianBg,
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(googleAuthStatus, style = MaterialTheme.typography.bodySmall, color = AmberWarning)
                if (diag.apkSha1.isNotBlank()) {
                  Text(
                    "Project: ${diag.firebaseProjectId} • SHA-1: ${diag.apkSha1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                  )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                  OutlinedButton(
                    onClick = onSignInGoogleOneTap,
                    enabled = !googleAuthInProgress,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Text(VuzStrings.t(language, "Thử One Tap", "One Tap"), maxLines = 1)
                  }
                  if (diag.apkSha1.isNotBlank()) {
                    OutlinedButton(
                      onClick = {
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("vuz_sha1", diag.apkSha1))
                      },
                      modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                      Text(VuzStrings.t(language, "Chép SHA-1", "Copy SHA-1"), maxLines = 1)
                    }
                  }
                }
              }
            }
          }
        }
      }
    }

    // Sync Queue & Status Card
    item {
      CyberCard(accentColor = SurfaceBorder) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(VuzStrings.t(language, "Đồng bộ Cloud", "Cloud Sync"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PulsingStatusDot(online = networkStatus.isOnline)
            NeonBadge(
              text = if (networkStatus.isOnline) networkStatus.transportLabel else "OFFLINE",
              color = if (networkStatus.isOnline) EmeraldSuccess else AmberWarning,
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          text = VuzStrings.t(language, "Mục chờ đồng bộ: $pendingSyncCount", "Pending sync queue: $pendingSyncCount"),
          style = MaterialTheme.typography.bodySmall,
          color = if (pendingSyncCount > 0) AmberWarning else EmeraldSuccess,
        )
        val lastSyncText = if (settings.lastCloudSyncAt > 0L) {
          fmt.format(Date(settings.lastCloudSyncAt))
        } else {
          VuzStrings.t(language, "Chưa đồng bộ", "Never synced")
        }
        Text(
          text = VuzStrings.t(language, "Đồng bộ gần nhất: $lastSyncText", "Last sync: $lastSyncText"),
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        lastSyncSummary?.let { sum ->
          Spacer(Modifier.height(4.dp))
          Text(sum.message, style = MaterialTheme.typography.labelSmall, color = NeonCyan)
        }
      }
    }

    // Local Account & License Role Card
    item {
      CyberCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(VuzStrings.t(language, "Tài khoản & Giấy phép", "Account & License"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            if (localSession != null) {
              Text(
                text = "${localSession.username} • ${localSession.role.dbValue.uppercase()} • ${license?.planCode ?: "FREE"}",
                style = MaterialTheme.typography.bodySmall,
                color = NeonCyan,
              )
            } else {
              Text(
                text = VuzStrings.t(language, "Chế độ dùng nhanh", "Guest mode"),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
              )
            }
          }
          if (localSession != null) {
            OutlinedButton(onClick = onNavigateLicenses, modifier = Modifier.heightIn(min = 48.dp)) {
              Text(VuzStrings.t(language, "Giấy phép", "Licenses"))
            }
          } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(onClick = onNavigateLicenses, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(VuzStrings.t(language, "Giấy phép", "Licenses"), maxLines = 1)
              }
              OutlinedButton(onClick = onSwitchToLocalAuth, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(VuzStrings.t(language, "Local", "Local"), maxLines = 1)
              }
            }
          }
        }
      }
    }

    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = onOpenSetupCenter,
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("profile_setup_center_button"),
        ) {
          Icon(Icons.Filled.VerifiedUser, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Trung tâm Thiết lập & Kiểm tra", "Setup & Diagnostics Center"))
        }
        OutlinedButton(
          onClick = onNavigateSettings,
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("profile_settings_button"),
        ) {
          Icon(Icons.Filled.Settings, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Cài đặt & Sao lưu", "Settings & Backup"))
        }
      }
    }
  }
}

private data class CategoryTileData(
  val titleVi: String,
  val titleEn: String,
  val subtitleVi: String,
  val subtitleEn: String,
  val icon: ImageVector,
  val onClick: () -> Unit,
)

@Composable
fun CategoriesScreen(
  language: AppLanguage,
  onOpenPersonalTab: (PersonalTab, DailyUtilityTool) -> Unit,
  onOpenOnlineCenter: () -> Unit,
  onOpenToolCategory: (ToolCategory) -> Unit,
) {
  val dailyItems = listOf(
    CategoryTileData("Pomodoro Tập trung", "Pomodoro Focus", "Chu kỳ 25/5 & lịch sử", "25/5 timer & cycle log", Icons.Filled.AvTimer) {
      onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.POMODORO)
    },
    CategoryTileData("Két mật khẩu AES", "Password Vault", "Mã hóa AES-256-GCM cục bộ", "Local AES-256-GCM vault", Icons.Filled.Key) {
      onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.VAULT)
    },
    CategoryTileData("JSON / Base64 / JWT", "JSON / Base64 / JWT", "Format, Encode & Decode JWT", "Format, Encode & Decode JWT", Icons.Filled.DataObject) {
      onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.DEV_WORKBENCH)
    },
    CategoryTileData("Ghi chú & Kho AES", "Notes & Vault", "Ghi chú nhanh & mã hóa khóa", "Quick notes & encrypted vault", Icons.Filled.EditNote) {
      onOpenPersonalTab(PersonalTab.NOTES, DailyUtilityTool.CALCULATOR)
    },
    CategoryTileData("Việc làm & Lịch", "To-dos & Reminders", "Theo dõi việc & nhắc thông báo", "Tasks, due dates & alerts", Icons.Filled.Checklist) {
      onOpenPersonalTab(PersonalTab.TODOS, DailyUtilityTool.CALCULATOR)
    },
    CategoryTileData("Chi tiêu & Ngân sách", "Expenses & Budget", "Thu/chi hằng ngày & biểu đồ", "Spending log & monthly limit", Icons.Filled.AccountBalanceWallet) {
      onOpenPersonalTab(PersonalTab.EXPENSES, DailyUtilityTool.CALCULATOR)
    },
    CategoryTileData("Máy tính & Đơn vị", "Calc & Units", "Khoa học + 7 nhóm quy đổi", "Scientific calc + 7 categories", Icons.Filled.Calculate) {
      onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.CALCULATOR)
    },
    CategoryTileData("Tạo & Quét QR", "QR Gen & Scan", "CameraX trực tiếp & Wi-Fi QR", "Live CameraX & Photo Picker", Icons.Filled.QrCode2) {
      onOpenPersonalTab(PersonalTab.UTILITIES, DailyUtilityTool.QR)
    },
    CategoryTileData("Trung tâm Online", "Online Center", "Speed test, URL cleaner, IP/DNS", "Speed test, URL cleaner, IP/DNS", Icons.Filled.Public) {
      onOpenOnlineCenter()
    },
  )

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(vertical = 12.dp),
  ) {
    item {
      Text(
        text = VuzStrings.t(language, "Hằng ngày & Online", "Daily & Online"),
        style = MaterialTheme.typography.titleMedium,
        color = NeonCyan,
      )
    }
    items(dailyItems.chunked(2)) { pair ->
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        pair.forEach { item ->
          Surface(
            modifier = Modifier
              .weight(1f)
              .clickable(onClick = item.onClick),
            color = SurfaceDark,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, SurfaceBorder),
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Icon(item.icon, contentDescription = null, tint = NeonCyan)
              Text(VuzStrings.t(language, item.titleVi, item.titleEn), style = MaterialTheme.typography.titleSmall, color = TextPrimary)
              Text(VuzStrings.t(language, item.subtitleVi, item.subtitleEn), style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1)
            }
          }
        }
        if (pair.size == 1) Spacer(Modifier.weight(1f))
      }
    }

    item {
      Spacer(Modifier.height(4.dp))
      Text(
        text = VuzStrings.t(language, "Nhóm Công cụ (${ToolDefinitions.allTools.size})", "Tool Categories (${ToolDefinitions.allTools.size})"),
        style = MaterialTheme.typography.titleMedium,
        color = ElectricPurple,
      )
    }
    items(ToolCategory.entries.chunked(2)) { pair ->
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        pair.forEach { cat ->
          val count = ToolDefinitions.allTools.count { it.category == cat }
          Surface(
            modifier = Modifier
              .weight(1f)
              .clickable { onOpenToolCategory(cat) },
            color = SurfaceDark,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, SurfaceBorder),
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Build, contentDescription = null, tint = ElectricPurple, modifier = Modifier.size(18.dp))
                NeonBadge(text = "$count", color = ElectricPurple)
              }
              Text(if (language == AppLanguage.VI) cat.labelVi else cat.labelEn, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            }
          }
        }
      }
    }
  }
}
