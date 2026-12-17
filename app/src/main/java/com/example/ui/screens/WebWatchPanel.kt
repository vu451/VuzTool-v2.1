package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PriceCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.WebWatchEntity
import com.example.data.model.AppLanguage
import com.example.tools.WebWatchManager
import com.example.ui.components.CyberCard
import com.example.ui.components.EmptyState
import com.example.ui.components.NeonBadge
import com.example.ui.components.VuzFormatters
import com.example.ui.theme.*

@Composable
fun WebWatchPanel(
  language: AppLanguage,
  watches: List<WebWatchEntity>,
  checkingId: String?,
  onAddWatch: (title: String, url: String, targetPriceVnd: Long?, targetDropPct: Int?) -> Unit,
  onCheckNow: (String) -> Unit,
  onDelete: (String) -> Unit,
  onShowBanner: (String) -> Unit,
) {
  val context = LocalContext.current
  val vuzColors = LocalVuzColors.current

  var titleInput by remember { mutableStateOf("") }
  var urlInput by remember { mutableStateOf("") }
  var targetPriceInput by remember { mutableStateOf("") }
  var targetDropInput by remember { mutableStateOf("10") }

  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
    modifier = Modifier.fillMaxSize(),
  ) {
    item {
      CyberCard(accentColor = MaterialTheme.colorScheme.primary) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.PriceCheck, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(
              text = VuzStrings.t(language, "Theo dõi giá & Săn Sale", "Web Watch & Sale Hunter"),
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
          NeonBadge("15m MIN", MaterialTheme.colorScheme.secondary)
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = VuzStrings.t(
            language,
            "Kiểm tra lịch sự (tối thiểu 15 phút/lần), tôn trọng robots.txt, không vượt CAPTCHA/anti-bot và không tự đặt hàng. Khi chạm giá mục tiêu sẽ gửi thông báo để bạn tự mở trang mua.",
            "Polite polling (min 15m cooldown), respects robots.txt, never bypasses CAPTCHA/bot protection, and never auto-purchases. Sends a local alert so you can open and buy.",
          ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
          value = titleInput,
          onValueChange = { titleInput = it },
          label = { Text(VuzStrings.t(language, "Tên sản phẩm / ghi chú", "Product name")) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("webwatch_title_input"),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
          value = urlInput,
          onValueChange = { urlInput = it },
          label = { Text("URL (https://...)") },
          placeholder = { Text("https://example.com/product") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("webwatch_url_input"),
        )
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = targetPriceInput,
            onValueChange = { raw -> targetPriceInput = raw.filter { it.isDigit() } },
            label = { Text(VuzStrings.t(language, "Giá mục tiêu (đ)", "Target Price")) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.weight(1.3f).testTag("webwatch_price_input"),
          )
          OutlinedTextField(
            value = targetDropInput,
            onValueChange = { raw -> targetDropInput = raw.filter { it.isDigit() }.take(2) },
            label = { Text(VuzStrings.t(language, "Hoặc giảm (%)", "Drop (%)")) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("webwatch_drop_input"),
          )
        }
        Spacer(Modifier.height(10.dp))
        Button(
          onClick = {
            val targetPrice = targetPriceInput.toLongOrNull()
            val targetDrop = targetDropInput.toIntOrNull()
            onAddWatch(titleInput, urlInput, targetPrice, targetDrop)
            if (urlInput.trim().startsWith("http")) {
              titleInput = ""
              urlInput = ""
            }
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("webwatch_add_button"),
        ) {
          Icon(Icons.Filled.AddAlert, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(VuzStrings.t(language, "Thêm theo dõi giá", "Add Price Watch"))
        }
      }
    }

    if (watches.isEmpty()) {
      item {
        EmptyState(
          icon = Icons.Filled.PriceCheck,
          title = VuzStrings.t(language, "Chưa có sản phẩm nào được theo dõi", "No price watches yet"),
          message = VuzStrings.t(
            language,
            "Dán liên kết trang sản phẩm HTTPS công khai và đặt giá mong muốn để Vz Tool cảnh báo khi giảm giá.",
            "Paste a public HTTPS product URL and set your target price to get notified on drops.",
          ),
        )
      }
    } else {
      items(watches, key = { it.id }) { watch ->
        val badgeColor = when (watch.status) {
          WebWatchManager.STATUS_ALERT -> vuzColors.success
          WebWatchManager.STATUS_BOT_BLOCKED, WebWatchManager.STATUS_ROBOTS_DISALLOWED -> vuzColors.warning
          WebWatchManager.STATUS_RATE_LIMITED, WebWatchManager.STATUS_ERROR -> vuzColors.danger
          else -> MaterialTheme.colorScheme.primary
        }
        CyberCard(accentColor = badgeColor.copy(alpha = 0.75f)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = watch.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = watch.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Spacer(Modifier.width(8.dp))
            NeonBadge(text = watch.status, color = badgeColor)
          }
          Spacer(Modifier.height(8.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = VuzStrings.t(language, "Giá gần nhất", "Last price"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                text = watch.lastPriceVnd?.let { VuzFormatters.formatVnd(it) } ?: "—",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
              )
            }
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = VuzStrings.t(language, "Mục tiêu", "Target"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              val targetLabel = buildString {
                if (watch.targetPriceVnd != null) append(VuzFormatters.formatVnd(watch.targetPriceVnd))
                if (watch.targetDropPct != null) {
                  if (isNotEmpty()) append(" / ")
                  append("-${watch.targetDropPct}%")
                }
              }.ifBlank { "—" }
              Text(
                text = targetLabel,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }
          }
          if (watch.lastError.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
              text = watch.lastError,
              style = MaterialTheme.typography.bodySmall,
              color = badgeColor,
            )
          }
          Spacer(Modifier.height(10.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
              onClick = { onCheckNow(watch.id) },
              enabled = checkingId != watch.id,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("webwatch_check_${watch.id}"),
            ) {
              if (checkingId == watch.id) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              } else {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
              }
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Kiểm tra", "Check"), maxLines = 1)
            }
            Button(
              onClick = {
                val intent = WebWatchManager.buildOpenToBuyIntent(watch.url)
                if (intent != null) {
                  runCatching { context.startActivity(intent) }
                    .onFailure { onShowBanner(it.message ?: "Không thể mở trình duyệt.") }
                } else {
                  onShowBanner(VuzStrings.t(language, "URL không an toàn để mở.", "Unsafe URL blocked."))
                }
              },
              modifier = Modifier.weight(1.1f).heightIn(min = 48.dp).testTag("webwatch_open_${watch.id}"),
            ) {
              Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(VuzStrings.t(language, "Mở trang tự mua", "Open to Buy"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
              onClick = { onDelete(watch.id) },
              modifier = Modifier.size(48.dp).testTag("webwatch_delete_${watch.id}"),
            ) {
              Icon(
                Icons.Filled.DeleteOutline,
                contentDescription = VuzStrings.t(language, "Xóa theo dõi", "Delete watch"),
                tint = vuzColors.danger,
              )
            }
          }
        }
      }
    }
  }
}
