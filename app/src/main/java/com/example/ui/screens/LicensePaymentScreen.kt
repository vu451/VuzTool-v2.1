package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.example.data.model.AppLanguage
import com.example.data.model.AuthSessionState
import com.example.data.model.LicenseStatusSummary
import com.example.ui.components.CyberCard
import com.example.ui.components.NeonBadge
import com.example.ui.theme.*
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LicensePaymentScreen(
  session: AuthSessionState,
  language: AppLanguage,
  settings: SystemSettingsState,
  license: LicenseStatusSummary?,
  plans: List<LicensePlanEntity>,
  campaigns: List<CampaignEntity>,
  payments: List<PaymentRequestEntity>,
  licenseHistory: List<UserLicenseEntity>,
  onRedeemCode: (String) -> Unit,
  onRequestPayment: (String, String) -> Unit,
  onClaimCampaign: (CampaignEntity, String) -> Unit,
  onRefreshLicense: () -> Unit,
  onTransferDevice: () -> Unit,
  onShowBanner: (String) -> Unit = {},
) {
  val context = LocalContext.current
  var activationCode by remember { mutableStateOf("") }
  var campaignProofCode by remember { mutableStateOf("") }
  var selectedPayMethod by remember { mutableStateOf("BANK_TRANSFER") }
  var showLegalDialog by remember { mutableStateOf(false) }
  var legalTab by remember { mutableStateOf(LegalTab.TERMS) }
  val vndFmt = remember { NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")) }
  val dateFmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }

  val visiblePlans = remember(plans) {
    plans.filter { it.isActive && it.code in setOf("FREE", "MONTHLY", "YEARLY") }
  }
  val boundCount = (license?.boundDeviceHashes?.size ?: 0).coerceAtLeast(if (license?.deviceBound == true) 1 else 0)

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
    contentPadding = PaddingValues(vertical = 12.dp),
  ) {
    // Active License Status
    item {
      CyberCard(accentColor = if (license?.isActive == true) NeonCyan else RoseDanger) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text(VuzStrings.t(language, "Giấy phép hiện tại", "Current License"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          NeonBadge(
            text = license?.planCode ?: "FREE",
            color = if (license?.isActive == true) EmeraldSuccess else RoseDanger,
          )
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = "${VuzStrings.t(language, "Thiết bị gắn kết", "Bound Devices")}: $boundCount / ${license?.maxDevices ?: 2} (${license?.deviceId ?: session.deviceId})",
          style = MaterialTheme.typography.labelSmall,
          color = NeonCyan,
        )
        Text(
          text = "${VuzStrings.t(language, "Gia hạn ngoại tuyến 7 ngày đến", "7-Day Offline Grace Until")}: ${license?.offlineGraceUntil?.takeIf { it < Long.MAX_VALUE }?.let { dateFmt.format(Date(it)) } ?: "∞"}",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Text(
          text = VuzStrings.t(
            language,
            "Hết hạn gói Pro sẽ tự động chuyển về Free và giữ nguyên toàn bộ dữ liệu cá nhân.",
            "Expired Pro plans automatically revert to Free without deleting any personal data.",
          ),
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
        if (license?.anomalyDetected == true) {
          Spacer(Modifier.height(6.dp))
          NeonBadge(VuzStrings.t(language, "Cảnh báo bất thường giấy phép!", "License anomaly flagged!"), RoseDanger)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick = onRefreshLicense, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text(VuzStrings.t(language, "Xác thực lại", "Re-verify"))
          }
          OutlinedButton(onClick = onTransferDevice, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text(VuzStrings.t(language, "Gắn máy này ($boundCount/2)", "Bind Device ($boundCount/2)"))
          }
        }
      }
    }

    // Free vs Pro Plan Comparison Matrix
    item {
      CyberCard(accentColor = ElectricPurple.copy(alpha = 0.55f)) {
        Text(VuzStrings.t(language, "So sánh gói Free vs Pro", "Free vs Pro Feature Matrix"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(8.dp))
        listOf(
          VuzStrings.t(language, "• Free: Công cụ cơ bản, AI 20 lượt/ngày, Két tối đa 5 mục, 1 thiết bị", "• Free: Core tools, AI 20/day, max 5 Vault entries, 1 device"),
          VuzStrings.t(language, "• Pro: Mở khóa VPN DNS, HUD nổi, Quét LAN sâu, xuất APK Inspector, Termux/Shizuku Bridge, AI & Két không giới hạn", "• Pro: Unlocks DNS VPN, Floating HUD, Deep LAN, APK export, Shizuku/Termux Bridge, unlimited AI & Vault"),
          VuzStrings.t(language, "• Quyền lợi Pro: Dùng trên tối đa 2 thiết bị + Ngoại tuyến tối đa 7 ngày", "• Pro Limits: Up to 2 bound devices + 7-day offline grace"),
        ).forEach { line ->
          Text(line, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
      }
    }

    // Redeem Activation Code
    item {
      CyberCard(accentColor = ElectricPurple) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Icon(Icons.Filled.ConfirmationNumber, contentDescription = null, tint = ElectricPurple)
          Text(VuzStrings.t(language, "Nhập mã kích hoạt (VUZ-...)", "Redeem Activation Code"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(
            value = activationCode,
            onValueChange = { activationCode = it },
            placeholder = { Text("VUZ-XXXX-XXXX-XXXX-XXXX") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("redeem_code_input"),
          )
          Button(
            onClick = { onRedeemCode(activationCode); activationCode = "" },
            enabled = activationCode.isNotBlank(),
            modifier = Modifier.height(52.dp).testTag("redeem_code_button"),
          ) {
            Text(VuzStrings.t(language, "Kích hoạt", "Redeem"))
          }
        }
      }
    }

    // Payment Method Selection & Plans Catalog
    item {
      Text(VuzStrings.t(language, "Chọn hình thức ghi nhận thanh toán", "Payment Recording Method"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
      Spacer(Modifier.height(6.dp))
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
          selected = selectedPayMethod == "BANK_TRANSFER",
          onClick = { selectedPayMethod = "BANK_TRANSFER" },
          shape = SegmentedButtonDefaults.itemShape(0, 2),
          label = { Text(VuzStrings.t(language, "Chuyển khoản VietQR", "Bank Transfer"), maxLines = 1) },
        )
        SegmentedButton(
          selected = selectedPayMethod == "MOMO",
          onClick = { selectedPayMethod = "MOMO" },
          shape = SegmentedButtonDefaults.itemShape(1, 2),
          label = { Text("Ví Momo", maxLines = 1) },
        )
      }
      Spacer(Modifier.height(6.dp))
      Text(
        if (selectedPayMethod == "MOMO") {
          VuzStrings.t(
            language,
            "Ghi nhận thanh toán Momo: Ứng dụng tạo mã tham chiếu MOMO-... duy nhất (không xử lý thẻ/tiền trong APK). Admin đối chiếu & duyệt qua Web Admin.",
            "Momo Recording: Generates a unique MOMO-... transfer code (zero in-app billing). Approved via standalone Web Admin.",
          )
        } else {
          VuzStrings.t(
            language,
            "Chuyển khoản tới ${settings.bankName} • ${settings.bankAccountNo} (${settings.bankAccountHolder}). Hệ thống cấp mã tham chiếu VUZ-... để Web Admin đối chiếu sao kê.",
            "Transfer to ${settings.bankName} • ${settings.bankAccountNo} (${settings.bankAccountHolder}). Reconciled via standalone Web Admin.",
          )
        },
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    }

    items(visiblePlans, key = { it.id }) { plan ->
      CyberCard(accentColor = if (plan.code == "MONTHLY" || plan.code == "YEARLY") NeonCyan else SurfaceBorder) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(if (language == AppLanguage.VI) plan.nameVi else plan.nameEn, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(plan.promoText, style = MaterialTheme.typography.bodySmall, color = NeonCyan)
            Text(
              text = if (plan.durationDays == 0) VuzStrings.t(language, "Không giới hạn ngày", "Unlimited days") else "${plan.durationDays} ${VuzStrings.t(language, "ngày", "days")} • ${plan.maxDeviceTransfers.coerceAtMost(2)} ${VuzStrings.t(language, "thiết bị", "devices")}",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted,
            )
          }
          Column(horizontalAlignment = Alignment.End) {
            Text(
              text = if (plan.priceVnd <= 0) VuzStrings.t(language, "Miễn phí", "Free") else "${vndFmt.format(plan.priceVnd)} đ",
              style = MaterialTheme.typography.titleMedium,
              color = ElectricPurple,
            )
            if (plan.priceVnd > 0) {
              Spacer(Modifier.height(6.dp))
              Button(
                onClick = { onRequestPayment(plan.code, selectedPayMethod) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("request_pay_${plan.code}"),
              ) {
                Text(
                  if (selectedPayMethod == "MOMO") VuzStrings.t(language, "Tạo mã Momo", "Momo Ref")
                  else VuzStrings.t(language, "Tạo mã VietQR", "Bank Ref")
                )
              }
            }
          }
        }
      }
    }

    // Legal & Support Card
    item {
      CyberCard(accentColor = SurfaceBorder) {
        Text(VuzStrings.t(language, "Pháp lý, Hoàn tiền & Hỗ trợ", "Legal, Refund & Support"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { legalTab = LegalTab.TERMS; showLegalDialog = true },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Điều khoản", "Terms"), maxLines = 1)
          }
          OutlinedButton(
            onClick = { legalTab = LegalTab.REFUND; showLegalDialog = true },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Hoàn tiền", "Refund"), maxLines = 1)
          }
          FilledTonalButton(
            onClick = { legalTab = LegalTab.SUPPORT; showLegalDialog = true },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Hỗ trợ", "Support"), maxLines = 1)
          }
        }
      }
    }

    // Transaction & License History
    item {
      Text(VuzStrings.t(language, "Lịch sử giao dịch & Giấy phép", "Transaction & License History"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
    }
    items(payments.take(10), key = { it.id }) { pay ->
      val color = when (pay.status) {
        "APPROVED" -> EmeraldSuccess
        "REJECTED" -> RoseDanger
        else -> AmberWarning
      }
      CyberCard(accentColor = color) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("${pay.planCode} (${pay.method})", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          NeonBadge(pay.status, color)
        }
        Text("${VuzStrings.t(language, "Mã đối chiếu", "Ref")}: ${pay.transferRef}", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
        Text(dateFmt.format(Date(pay.createdAt)), style = MaterialTheme.typography.bodySmall, color = TextMuted)
      }
    }
    items(licenseHistory.take(6), key = { it.id }) { lh ->
      CyberCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("License ${lh.planCode}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          NeonBadge(if (lh.isRevoked) "REVOKED" else "ISSUED", if (lh.isRevoked) RoseDanger else NeonCyan)
        }
        Text("Device: ${lh.deviceId} • ${dateFmt.format(Date(lh.activatedAt))}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      }
    }
  }

  if (showLegalDialog) {
    LegalAndSupportDialog(
      language = language,
      initialTab = legalTab,
      onDismiss = { showLegalDialog = false },
      onShowBanner = onShowBanner,
    )
  }
}
