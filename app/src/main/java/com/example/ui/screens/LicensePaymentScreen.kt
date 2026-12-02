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
  onRequestBankTransfer: (String) -> Unit,
  onClaimCampaign: (CampaignEntity, String) -> Unit,
  onRefreshLicense: () -> Unit,
  onTransferDevice: () -> Unit,
) {
  val context = LocalContext.current
  var activationCode by remember { mutableStateOf("") }
  var campaignProofCode by remember { mutableStateOf("") }
  val vndFmt = remember { NumberFormat.getNumberInstance(Locale("vi", "VN")) }
  val dateFmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }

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
          text = "${VuzStrings.t(language, "Thiết bị gắn kết", "Bound Device")}: ${license?.deviceId ?: session.deviceId}",
          style = MaterialTheme.typography.labelSmall,
          color = NeonCyan,
        )
        Text(
          text = "${VuzStrings.t(language, "Số lần chuyển máy", "Device Transfers")}: ${license?.transferCount ?: 0} / ${license?.maxTransfers ?: 1}",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Text(
          text = "${VuzStrings.t(language, "Gia hạn ngoại tuyến đến", "Offline Grace Until")}: ${license?.offlineGraceUntil?.takeIf { it < Long.MAX_VALUE }?.let { dateFmt.format(Date(it)) } ?: "∞"}",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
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
            Text(VuzStrings.t(language, "Chuyển sang máy này", "Bind This Device"))
          }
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

    // Plans Catalog & Bank Transfer Request
    item {
      Text(VuzStrings.t(language, "Các gói Giấy phép & Thanh toán", "License Plans & Bank Transfer"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
      Spacer(Modifier.height(4.dp))
      Text(
        VuzStrings.t(
          language,
          "Chuyển khoản tới ${settings.bankName} • ${settings.bankAccountNo} (${settings.bankAccountHolder}). Hệ thống cấp mã tham chiếu duy nhất để Admin đối chiếu sao kê — KHÔNG nhận ảnh chụp màn hình.",
          "Transfer to ${settings.bankName} • ${settings.bankAccountNo} (${settings.bankAccountHolder}). Unique reference code used for statement reconciliation — screenshots are never accepted.",
        ),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    }

    items(plans.filter { it.isActive }, key = { it.id }) { plan ->
      CyberCard(accentColor = if (plan.code == "MONTHLY" || plan.code == "YEARLY") NeonCyan else SurfaceBorder) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(if (language == AppLanguage.VI) plan.nameVi else plan.nameEn, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(plan.promoText, style = MaterialTheme.typography.bodySmall, color = NeonCyan)
            Text(
              text = if (plan.durationDays == 0) VuzStrings.t(language, "Không giới hạn ngày", "Unlimited days") else "${plan.durationDays} ${VuzStrings.t(language, "ngày", "days")}",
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
                onClick = { onRequestBankTransfer(plan.code) },
                modifier = Modifier.heightIn(min = 48.dp),
              ) {
                Text(VuzStrings.t(language, "Tạo mã CK", "Request Pay"))
              }
            }
          }
        }
      }
    }

    // Link-Bypass Reward Campaigns
    if (campaigns.any { it.isActive }) {
      item {
        Text(VuzStrings.t(language, "Nhiệm vụ vượt liên kết nhận thưởng", "Link-Bypass Reward Campaigns"), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
      }
      items(campaigns.filter { it.isActive }, key = { it.id }) { camp ->
        CyberCard(accentColor = AmberWarning) {
          Text(camp.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          Text(
            "${camp.stepsCount} ${VuzStrings.t(language, "bước", "steps")} • ${VuzStrings.t(language, "Thưởng", "Reward")}: ${camp.rewardPlanCode} (${camp.rewardDays}d) • Cooldown ${camp.cooldownHours}h",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          Spacer(Modifier.height(8.dp))
          OutlinedTextField(
            value = campaignProofCode,
            onValueChange = { campaignProofCode = it },
            label = { Text(VuzStrings.t(language, "Mã xác nhận nhận được sau vượt link", "Verification code from link")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = {
                runCatching {
                  context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(camp.targetUrl)))
                }
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Mở liên kết", "Open Link"))
            }
            Button(
              onClick = { onClaimCampaign(camp, campaignProofCode); campaignProofCode = "" },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Nhận thưởng", "Claim Reward"))
            }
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
}
