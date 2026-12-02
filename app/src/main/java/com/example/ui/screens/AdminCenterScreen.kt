package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.unit.dp
import com.example.data.local.*
import com.example.data.model.*
import com.example.data.remote.BackendProbeResult
import com.example.tools.ToolDefinitions
import com.example.ui.components.CyberBarChart
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AdminTab { OVERVIEW, USERS, PAYMENTS, PLANS_TOOLS, SECURITY_AUDIT }

@Composable
fun AdminCenterScreen(
  session: AuthSessionState,
  language: AppLanguage,
  settings: SystemSettingsState,
  users: List<UserEntity>,
  sessions: List<SessionEntity>,
  payments: List<PaymentRequestEntity>,
  codes: List<ActivationCodeEntity>,
  plans: List<LicensePlanEntity>,
  toolConfigs: List<ToolConfigEntity>,
  auditLogs: List<AuditLogEntity>,
  allHistory: List<ToolHistoryEntity>,
  backendProbe: BackendProbeResult?,
  onCreateAdmin: (String, String, Set<AdminPermission>) -> Unit,
  onToggleUserLock: (UserEntity) -> Unit,
  onResetDevice: (Long) -> Unit,
  onGrantPlan: (Long, String?) -> Unit,
  onResolvePayment: (Long, Boolean) -> Unit,
  onGenerateCode: (String, Int, (String) -> Unit) -> Unit,
  onUpdatePlan: (LicensePlanEntity) -> Unit,
  onToggleToolEnabled: (String, Boolean) -> Unit,
  onPublishUpdate: (String, String, String, Boolean) -> Unit,
  onBroadcastNotif: (String, String, String) -> Unit,
  onRevokeSession: (String) -> Unit,
  onProbeBackend: (String) -> Unit,
  onExportBackup: (String, (String) -> Unit) -> Unit,
  onRestoreBackup: (String, String) -> Unit,
) {
  var tab by remember { mutableStateOf(AdminTab.OVERVIEW) }
  var showCreateAdmin by remember { mutableStateOf(false) }
  var lastGeneratedCode by remember { mutableStateOf<String?>(null) }

  val isSuper = session.role == UserRole.SUPER_ADMIN
  fun can(perm: AdminPermission) = isSuper || perm in session.permissions

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
  ) {
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Column {
        Text(
          text = if (isSuper) "SUPER ADMIN CONTROL CENTER" else "ADMIN CONTROL CENTER",
          style = MaterialTheme.typography.titleMedium,
          color = ElectricPurple,
        )
        Text(
          text = "${session.username} • ${session.permissions.size}/7 ${VuzStrings.t(language, "quyền", "permissions")}",
          style = MaterialTheme.typography.labelSmall,
          color = NeonCyan,
        )
      }
      NeonBadge(text = if (isSuper) "ROOT AUTHORITY" else "DELEGATED", color = if (isSuper) VuzRed else NeonCyan)
    }

    Spacer(Modifier.height(8.dp))
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
      val tabs = listOf(
        AdminTab.OVERVIEW to VuzStrings.t(language, "Tổng", "Stats"),
        AdminTab.USERS to VuzStrings.t(language, "Users", "Users"),
        AdminTab.PAYMENTS to VuzStrings.t(language, "Thu/Mã", "Pay"),
        AdminTab.PLANS_TOOLS to VuzStrings.t(language, "Gói/App", "Plans"),
        AdminTab.SECURITY_AUDIT to VuzStrings.t(language, "Audit", "Audit"),
      )
      tabs.forEachIndexed { idx, (item, label) ->
        SegmentedButton(
          selected = tab == item,
          onClick = { tab = item },
          shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
          label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
        )
      }
    }
    Spacer(Modifier.height(10.dp))

    when (tab) {
      AdminTab.OVERVIEW -> {
        val pendingCount = payments.count { it.status == "PENDING" }
        val alertCount = auditLogs.count { it.severity == "ALERT" }
        val chartData = listOf(
          "Users" to users.size,
          "Sessions" to sessions.size,
          "Pending" to pendingCount,
          "Runs" to allHistory.size,
          "Alerts" to alertCount,
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
          item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              CyberCard(modifier = Modifier.weight(1f), accentColor = NeonCyan) {
                Text("USERS", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Text("${users.size}", style = MaterialTheme.typography.headlineMedium, color = NeonCyan)
              }
              CyberCard(modifier = Modifier.weight(1f), accentColor = AmberWarning) {
                Text("PENDING PAY", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Text("$pendingCount", style = MaterialTheme.typography.headlineMedium, color = AmberWarning)
              }
              CyberCard(modifier = Modifier.weight(1f), accentColor = RoseDanger) {
                Text("ALERTS", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Text("$alertCount", style = MaterialTheme.typography.headlineMedium, color = RoseDanger)
              }
            }
          }
          item {
            CyberBarChart(
              title = VuzStrings.t(language, "Biểu đồ giám sát hệ sinh thái", "Ecosystem Telemetry Chart"),
              entries = chartData,
              barColor = ElectricPurple,
            )
          }
          item {
            CyberCard(accentColor = NeonCyan) {
              Text(VuzStrings.t(language, "Đồng bộ Vuz Backend Python", "Vuz Python Backend Sync"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              var serverUrl by remember(settings.backendUrl) { mutableStateOf(settings.backendUrl) }
              Spacer(Modifier.height(8.dp))
              OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("vuz_server.py URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              Spacer(Modifier.height(8.dp))
              Button(onClick = { onProbeBackend(serverUrl) }) {
                Text(VuzStrings.t(language, "Kiểm tra kết nối Server", "Probe Backend Health"))
              }
              backendProbe?.let { p ->
                Spacer(Modifier.height(6.dp))
                Text(
                  text = "${if (p.reachable) "ONLINE" else "OFFLINE"} • HTTP ${p.statusCode} (${p.latencyMs}ms): ${p.detail}",
                  style = MaterialTheme.typography.labelSmall,
                  color = if (p.reachable) EmeraldSuccess else AmberWarning,
                )
              }
            }
          }
        }
      }

      AdminTab.USERS -> {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
          if (isSuper) {
            item {
              Button(
                onClick = { showCreateAdmin = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("open_create_admin_button"),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
              ) {
                Icon(Icons.Filled.PersonAdd, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(VuzStrings.t(language, "Tạo Admin phân quyền mới (Chỉ Super Admin)", "Create Delegated Admin (Super Admin Only)"))
              }
            }
          }
          if (!can(AdminPermission.USERS_MANAGE) && !can(AdminPermission.LICENSES_MANAGE)) {
            item {
              CyberCard { Text(VuzStrings.t(language, "Bạn chưa được cấp quyền quản lý tài khoản.", "Missing users.manage permission."), color = RoseDanger) }
            }
          } else {
            items(users, key = { it.id }) { u ->
              val role = UserRole.fromDb(u.role)
              CyberCard(accentColor = if (u.isLocked) RoseDanger else if (role == UserRole.SUPER_ADMIN) ElectricPurple else SurfaceBorder) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(u.username, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Text("Role: ${u.role} • Fails: ${u.failedAttempts}", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
                    if (u.permissionsCsv.isNotBlank() && role == UserRole.ADMIN) {
                      Text("Perms: ${u.permissionsCsv}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                  }
                  NeonBadge(if (u.isLocked) "LOCKED" else "ACTIVE", if (u.isLocked) RoseDanger else EmeraldSuccess)
                }
                if (role != UserRole.SUPER_ADMIN) {
                  Spacer(Modifier.height(8.dp))
                  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (can(AdminPermission.USERS_MANAGE)) {
                      OutlinedButton(onClick = { onToggleUserLock(u) }) {
                        Text(if (u.isLocked) VuzStrings.t(language, "Mở khóa", "Unlock") else VuzStrings.t(language, "Khóa", "Lock"))
                      }
                    }
                    if (can(AdminPermission.LICENSES_MANAGE)) {
                      OutlinedButton(onClick = { onGrantPlan(u.id, PlanType.MONTHLY.code) }) {
                        Text("+Pro 30d")
                      }
                      OutlinedButton(onClick = { onResetDevice(u.id) }) {
                        Text("Reset Dev")
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }

      AdminTab.PAYMENTS -> {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
          if (can(AdminPermission.CODES_MANAGE)) {
            item {
              var selectedPlan by remember { mutableStateOf(PlanType.MONTHLY.code) }
              var daysText by remember { mutableStateOf("30") }
              CyberCard(accentColor = NeonCyan) {
                Text(VuzStrings.t(language, "Tạo mã kích hoạt một lần (SHA-256)", "Generate One-Time Activation Code"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  listOf(PlanType.TRIAL.code, PlanType.MONTHLY.code, PlanType.YEARLY.code, PlanType.LIFETIME.code).forEach { code ->
                    FilterChip(selected = selectedPlan == code, onClick = { selectedPlan = code }, label = { Text(code) })
                  }
                }
                OutlinedTextField(
                  value = daysText,
                  onValueChange = { daysText = it },
                  label = { Text(VuzStrings.t(language, "Số ngày hiệu lực (0 = Trọn đời)", "Duration days (0 = Lifetime)")) },
                  singleLine = true,
                  modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                  onGenerateCode(selectedPlan, daysText.toIntOrNull() ?: 30) { lastGeneratedCode = it }
                }) {
                  Text(VuzStrings.t(language, "Sinh mã ngay", "Generate Code"))
                }
                lastGeneratedCode?.let {
                  Spacer(Modifier.height(6.dp))
                  Text("Generated: $it", style = MaterialTheme.typography.titleMedium, color = EmeraldSuccess)
                }
              }
            }
          }
          if (can(AdminPermission.PAYMENTS_CONFIRM)) {
            item {
              Text(VuzStrings.t(language, "Hàng đợi thanh toán & vượt liên kết", "Payments & Campaign Claims Queue"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            }
            items(payments, key = { it.id }) { p ->
              CyberCard(accentColor = if (p.status == "PENDING") AmberWarning else SurfaceBorder) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                  Text("${p.username} -> ${p.planCode}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                  NeonBadge(p.status, if (p.status == "APPROVED") EmeraldSuccess else if (p.status == "PENDING") AmberWarning else RoseDanger)
                }
                Text("Ref: ${p.transferRef} • ${p.method} • ${p.amountVnd}đ", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
                if (p.status == "PENDING") {
                  Spacer(Modifier.height(8.dp))
                  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                      onClick = { onResolvePayment(p.id, true) },
                      colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = ObsidianBg),
                      modifier = Modifier.weight(1f),
                    ) { Text(VuzStrings.t(language, "Duyệt", "Approve")) }
                    OutlinedButton(
                      onClick = { onResolvePayment(p.id, false) },
                      colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseDanger),
                      modifier = Modifier.weight(1f),
                    ) { Text(VuzStrings.t(language, "Từ chối", "Reject")) }
                  }
                }
              }
            }
          }
        }
      }

      AdminTab.PLANS_TOOLS -> {
        var releaseVersion by remember(settings.latestPublishedVersion) { mutableStateOf(settings.latestPublishedVersion) }
        var releaseChannel by remember(settings.updateChannel) { mutableStateOf(settings.updateChannel) }
        var releaseNotes by remember(settings.updateReleaseNotes) { mutableStateOf(settings.updateReleaseNotes) }
        var notifTitle by remember { mutableStateOf("") }
        var notifBody by remember { mutableStateOf("") }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
          if (can(AdminPermission.NOTIFICATIONS_MANAGE)) {
            item {
              CyberCard(accentColor = NeonCyan) {
                Text(VuzStrings.t(language, "Phát thông báo hệ thống", "Broadcast Notification"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = notifTitle, onValueChange = { notifTitle = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = notifBody, onValueChange = { notifBody = it }, label = { Text("Message") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                  if (notifTitle.isNotBlank()) {
                    onBroadcastNotif(notifTitle, notifBody, "INFO")
                    notifTitle = ""; notifBody = ""
                  }
                }) { Text(VuzStrings.t(language, "Gửi thông báo", "Broadcast")) }
              }
            }
          }
          if (can(AdminPermission.TOOLS_MANAGE)) {
            item {
              CyberCard(accentColor = ElectricPurple) {
                Text(VuzStrings.t(language, "Quản lý phát hành & cập nhật", "Release & Update Manager"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = releaseVersion, onValueChange = { releaseVersion = it }, label = { Text("Version") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  listOf("Stable", "Beta", "Dev").forEach { ch ->
                    FilterChip(selected = releaseChannel == ch, onClick = { releaseChannel = ch }, label = { Text(ch) })
                  }
                }
                OutlinedTextField(value = releaseNotes, onValueChange = { releaseNotes = it }, label = { Text("Release Notes") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  Button(onClick = { onPublishUpdate(releaseVersion, releaseChannel, releaseNotes, false) }, modifier = Modifier.weight(1f)) {
                    Text(VuzStrings.t(language, "Phát hành", "Publish"))
                  }
                  OutlinedButton(onClick = { onPublishUpdate(releaseVersion, releaseChannel, releaseNotes, true) }, modifier = Modifier.weight(1f)) {
                    Text(VuzStrings.t(language, "Tạm dừng", "Pause"))
                  }
                }
              }
            }
            if (isSuper) {
              items(plans, key = { it.id }) { plan ->
                var priceStr by remember(plan.id) { mutableStateOf(plan.priceVnd.toString()) }
                var graceStr by remember(plan.id) { mutableStateOf(plan.offlineGraceHours.toString()) }
                CyberCard {
                  Text("${plan.code} — ${plan.nameVi}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                  Spacer(Modifier.height(6.dp))
                  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = priceStr, onValueChange = { priceStr = it }, label = { Text("VND") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = graceStr, onValueChange = { graceStr = it }, label = { Text("Grace (h)") }, modifier = Modifier.weight(1f))
                  }
                  Spacer(Modifier.height(6.dp))
                  Button(onClick = {
                    onUpdatePlan(
                      plan.copy(
                        priceVnd = priceStr.toLongOrNull() ?: plan.priceVnd,
                        offlineGraceHours = graceStr.toIntOrNull() ?: plan.offlineGraceHours,
                      )
                    )
                  }) { Text(VuzStrings.t(language, "Lưu gói", "Save Plan")) }
                }
              }
            }
            item {
              Text(VuzStrings.t(language, "Bật/Tắt nhanh công cụ", "Quick Tool Toggle"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            }
            val cfgMap = toolConfigs.associateBy { it.toolId }
            items(ToolDefinitions.allTools.take(15), key = { it.id }) { t ->
              val enabled = cfgMap[t.id]?.isEnabled ?: true
              Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(if (language == AppLanguage.VI) t.nameVi else t.nameEn, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
                Switch(checked = enabled, onCheckedChange = { onToggleToolEnabled(t.id, it) })
              }
            }
          }
        }
      }

      AdminTab.SECURITY_AUDIT -> {
        val context = LocalContext.current
        var backupPass by remember { mutableStateOf("") }
        var pendingExportData by remember { mutableStateOf<String?>(null) }

        val createBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
          if (uri != null && pendingExportData != null) {
            context.contentResolver.openOutputStream(uri)?.use { os ->
              os.write(pendingExportData!!.toByteArray(StandardCharsets.UTF_8))
            }
            pendingExportData = null
          }
        }
        val restoreBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
          if (uri != null && backupPass.isNotBlank()) {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
            onRestoreBackup(content, backupPass)
          }
        }

        val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
          item {
            CyberCard(accentColor = ElectricPurple) {
              Text(VuzStrings.t(language, "Sao lưu & Khôi phục mã hóa (.vuzbak)", "Encrypted Backup & Restore (.vuzbak)"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              Spacer(Modifier.height(6.dp))
              OutlinedTextField(
                value = backupPass,
                onValueChange = { backupPass = it },
                label = { Text(VuzStrings.t(language, "Mật khẩu mã hóa (>= 8 ký tự)", "Backup Passphrase (>= 8 chars)")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              Spacer(Modifier.height(8.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                  onClick = {
                    onExportBackup(backupPass) { encrypted ->
                      pendingExportData = encrypted
                      createBackupLauncher.launch("vuztool-backup.vuzbak")
                    }
                  },
                  modifier = Modifier.weight(1f),
                ) { Text(VuzStrings.t(language, "Xuất Backup", "Export")) }
                OutlinedButton(
                  onClick = { restoreBackupLauncher.launch(arrayOf("*/*")) },
                  modifier = Modifier.weight(1f),
                ) { Text(VuzStrings.t(language, "Khôi phục", "Restore")) }
              }
            }
          }

          if (can(AdminPermission.USERS_MANAGE)) {
            item {
              Text(VuzStrings.t(language, "Phiên đăng nhập hoạt động (${sessions.size})", "Active Sessions (${sessions.size})"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            }
            items(sessions.take(8), key = { it.token }) { s ->
              CyberCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                  Column(Modifier.weight(1f)) {
                    Text("${s.username} • ${s.deviceName}", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Text("${s.deviceId} • ${dateFmt.format(Date(s.createdAt))}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                  }
                  if (s.token != session.sessionToken) {
                    TextButton(onClick = { onRevokeSession(s.token) }) { Text("Revoke", color = RoseDanger) }
                  } else {
                    NeonBadge("CURRENT", NeonCyan)
                  }
                }
              }
            }
          }

          if (can(AdminPermission.AUDIT_VIEW)) {
            item {
              Text(VuzStrings.t(language, "Nhật ký kiểm tra bảo mật (Audit Logs)", "Security Audit Logs"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            }
            items(auditLogs.take(40), key = { it.id }) { log ->
              val c = when (log.severity) {
                "ALERT" -> RoseDanger
                "WARN" -> AmberWarning
                else -> NeonCyan
              }
              CyberCard(accentColor = c.copy(alpha = 0.6f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                  Text("${log.actor} • ${log.action}", style = MaterialTheme.typography.labelSmall, color = c)
                  Text(dateFmt.format(Date(log.timestamp)), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                Text("Target: ${log.target} | ${log.details}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
              }
            }
          }
        }
      }
    }
  }

  if (showCreateAdmin) {
    CreateAdminDialog(
      language = language,
      onDismiss = { showCreateAdmin = false },
      onCreate = { u, p, perms ->
        onCreateAdmin(u, p, perms)
        showCreateAdmin = false
      },
    )
  }
}

@Composable
private fun CreateAdminDialog(
  language: AppLanguage,
  onDismiss: () -> Unit,
  onCreate: (String, String, Set<AdminPermission>) -> Unit,
) {
  var username by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  val selectedPerms = remember { mutableStateMapOf<AdminPermission, Boolean>() }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    title = { Text(VuzStrings.t(language, "Tạo Admin phân quyền", "Create Delegated Admin"), color = TextPrimary) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Username") }, singleLine = true)
        OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password (>= 8 chars)") }, singleLine = true)
        Text(VuzStrings.t(language, "Chọn quyền được cấp:", "Select granted permissions:"), style = MaterialTheme.typography.labelLarge, color = NeonCyan)
        AdminPermission.entries.forEach { perm ->
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
              checked = selectedPerms[perm] == true,
              onCheckedChange = { selectedPerms[perm] = it },
            )
            Text(if (language == AppLanguage.VI) perm.labelVi else perm.labelEn, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
          }
        }
      }
    },
    confirmButton = {
      Button(onClick = {
        val perms = selectedPerms.filterValues { it }.keys.toSet()
        onCreate(username, password, perms)
      }) {
        Text(VuzStrings.t(language, "Tạo Admin", "Create"))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(VuzStrings.t(language, "Hủy", "Cancel")) }
    },
  )
}
