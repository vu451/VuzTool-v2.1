package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.example.R
import com.example.data.local.AppMode
import com.example.data.model.AppLanguage
import com.example.ui.components.AutonovaGradientPillButton
import com.example.ui.components.CyberCard
import com.example.ui.components.LanguageToggleButton
import com.example.ui.components.NeonBadge
import com.example.ui.components.VuzLogoHeader
import com.example.ui.theme.*
import kotlinx.coroutines.launch

private data class OnboardingPage(
  val badge: String,
  val titleVi: String,
  val titleEn: String,
  val descVi: String,
  val descEn: String,
  val highlightsVi: List<String>,
  val highlightsEn: List<String>,
  val icon: ImageVector,
  val accent: Color,
)

@Composable
fun OnboardingScreen(
  language: AppLanguage,
  onToggleLanguage: () -> Unit,
  onFinish: (AppMode) -> Unit,
  modifier: Modifier = Modifier,
) {
  val pages = listOf(
    OnboardingPage(
      badge = "EVERYDAY UTILITIES",
      titleVi = "Tiện ích cá nhân thông minh",
      titleEn = "Smart Daily Workspace",
      descVi = "Ghi chú, việc làm, chi tiêu, đèn pin, chia hóa đơn và quét QR trong một ứng dụng gọn gàng.",
      descEn = "Notes, to-dos, budget, flashlight, bill splitter, and QR scanner in one clean app.",
      highlightsVi = listOf("Ghi chú & Việc làm hằng ngày", "Quản lý thu chi & Nhắc việc", "Quét QR, Đèn pin & Máy tính"),
      highlightsEn = listOf("Daily Notes & To-do lists", "Monthly Budget & Reminders", "QR Scanner, Torch & Calc"),
      icon = Icons.Filled.Widgets,
      accent = NeonCyan,
    ),
    OnboardingPage(
      badge = "OFFLINE-FIRST",
      titleVi = "Chạy mượt cả khi ngoại tuyến",
      titleEn = "Smooth Even Offline",
      descVi = "Dữ liệu lưu an toàn trên thiết bị. Tự động tối ưu khi dùng 4G/5G và hoàn toàn không quảng cáo.",
      descEn = "Stored safely on your device. Data Saver friendly on mobile networks and zero ads.",
      highlightsVi = listOf("Tự nhận diện Wi-Fi / 4G", "Chế độ Tiết kiệm dữ liệu", "Hoàn toàn không quảng cáo"),
      highlightsEn = listOf("Wi-Fi / Cellular aware", "Built-in Data Saver mode", "Zero ads"),
      icon = Icons.Filled.CloudSync,
      accent = ElectricPurple,
    ),
    OnboardingPage(
      badge = "SMART AI & SYNC",
      titleVi = "Trợ lý AI thông minh & Đồng bộ",
      titleEn = "Smart AI & Secure Sync",
      descVi = "Dùng ngay không cần đăng nhập, hoặc đăng nhập Google để đồng bộ dữ liệu an toàn.",
      descEn = "Start immediately as a guest, or sign in with Google to keep everything synced.",
      highlightsVi = listOf("Dùng ngay không cần đăng nhập", "Hỏi đáp AI miễn phí hằng ngày", "Xuất & Xóa dữ liệu 1 chạm"),
      highlightsEn = listOf("Ready without sign-in", "Daily free AI assistant", "1-tap Export & Wipe"),
      icon = Icons.Filled.AutoAwesome,
      accent = EmeraldSuccess,
    ),
  )

  val pagerState = rememberPagerState(pageCount = { pages.size })
  val scope = rememberCoroutineScope()
  var selectedMode by remember { mutableStateOf(AppMode.NORMAL) }
  var showLegalDialog by remember { mutableStateOf(false) }
  val infiniteTransition = rememberInfiniteTransition(label = "onboarding_pulse")
  val iconScale by infiniteTransition.animateFloat(
    initialValue = 0.95f,
    targetValue = 1.05f,
    animationSpec = infiniteRepeatable(
      animation = tween(1600, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "emblem_scale",
  )

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .padding(20.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      VuzLogoHeader()
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LanguageToggleButton(language = language, onToggle = onToggleLanguage)
        TextButton(
          onClick = { onFinish(AppMode.NORMAL) },
          modifier = Modifier.heightIn(min = 48.dp).testTag("onboarding_skip_button"),
        ) {
          Text(VuzStrings.t(language, "Bỏ qua", "Skip"), color = TextSecondary)
        }
      }
    }

    Spacer(Modifier.height(12.dp))

    HorizontalPager(
      state = pagerState,
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .widthIn(max = 560.dp),
    ) { pageIndex ->
      val page = pages[pageIndex]
      Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        if (pageIndex == 0) {
          Image(
            painter = painterResource(id = R.drawable.img_autonova_hero_1796306557017),
            contentDescription = "Vz Tool AI Illustration",
            contentScale = ContentScale.Crop,
            modifier = Modifier
              .fillMaxWidth()
              .height(176.dp)
              .clip(RoundedCornerShape(22.dp)),
          )
        } else {
          Box(
            modifier = Modifier.size(136.dp).scale(iconScale),
            contentAlignment = Alignment.Center,
          ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
              drawCircle(
                brush = Brush.radialGradient(
                  colors = listOf(page.accent.copy(alpha = 0.22f), Color.Transparent),
                ),
                radius = size.minDimension / 2f,
              )
              drawCircle(
                color = page.accent.copy(alpha = 0.4f),
                radius = size.minDimension / 2.4f,
                style = Stroke(width = 2.5.dp.toPx()),
                center = Offset(size.width / 2f, size.height / 2f),
              )
            }
            Surface(
              color = SurfaceElevated,
              shape = CircleShape,
              modifier = Modifier.size(76.dp),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = page.icon,
                  contentDescription = null,
                  tint = page.accent,
                  modifier = Modifier.size(40.dp),
                )
              }
            }
          }
        }

        Spacer(Modifier.height(18.dp))
        NeonBadge(text = page.badge, color = page.accent)
        Spacer(Modifier.height(10.dp))
        Text(
          text = VuzStrings.t(language, page.titleVi, page.titleEn),
          style = MaterialTheme.typography.headlineSmall,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
          text = VuzStrings.t(language, page.descVi, page.descEn),
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
          textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))

        CyberCard(accentColor = SurfaceBorder) {
          val bullets = if (language == AppLanguage.VI) page.highlightsVi else page.highlightsEn
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            bullets.forEach { bullet ->
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = Icons.Filled.CheckCircle,
                  contentDescription = null,
                  tint = page.accent,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = bullet,
                  style = MaterialTheme.typography.bodySmall,
                  color = TextPrimary,
                )
              }
            }
          }
        }

        if (pageIndex == pages.lastIndex) {
          Spacer(Modifier.height(12.dp))
          Text(
            text = VuzStrings.t(language, "Chọn chế độ sử dụng ban đầu:", "Choose your starting mode:"),
            style = MaterialTheme.typography.labelMedium,
            color = NeonCyan,
            fontWeight = FontWeight.SemiBold,
          )
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(
              Triple(
                AppMode.NORMAL,
                VuzStrings.t(language, "Cơ bản (Khuyên dùng)", "Basic (Recommended)"),
                VuzStrings.t(language, "Ghi chú, chi tiêu, QR, AI gọn nhẹ", "Notes, budget, QR & clean AI"),
              ),
              Triple(
                AppMode.DEVELOPER,
                VuzStrings.t(language, "Nâng cao (Dev)", "Advanced (Dev)"),
                VuzStrings.t(language, "Mở Termux, Vuz Kit, X11, Shizuku", "Termux, Vuz Kit, X11 & Shizuku"),
              ),
            ).forEach { (modeOption, title, sub) ->
              val isChosen = selectedMode == modeOption
              Surface(
                onClick = { selectedMode = modeOption },
                color = if (isChosen) NeonCyan.copy(alpha = 0.14f) else SurfaceDark,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(if (isChosen) 1.5.dp else 1.dp, if (isChosen) NeonCyan else SurfaceBorder),
                modifier = Modifier
                  .weight(1f)
                  .heightIn(min = 64.dp)
                  .testTag("onboarding_mode_${modeOption.code}"),
              ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(title, style = MaterialTheme.typography.labelLarge, color = if (isChosen) NeonCyan else TextPrimary, fontWeight = FontWeight.Bold)
                  Text(sub, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 2)
                }
              }
            }
          }
        }
      }
    }

    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(vertical = 12.dp),
    ) {
      repeat(pages.size) { idx ->
        val selected = pagerState.currentPage == idx
        val dotWidth by animateDpAsState(if (selected) 26.dp else 8.dp, spring(), label = "dot_w")
        val dotColor by animateColorAsState(if (selected) NeonCyan else SurfaceBorder, label = "dot_c")
        Box(
          modifier = Modifier
            .height(8.dp)
            .width(dotWidth)
            .clip(RoundedCornerShape(4.dp))
            .background(dotColor),
        )
      }
    }

    val isLast = pagerState.currentPage == pages.lastIndex
    AutonovaGradientPillButton(
      text = if (isLast) {
        VuzStrings.t(language, "Bắt đầu ngay", "Get Started")
      } else {
        VuzStrings.t(language, "Tiếp tục", "Next")
      },
      onClick = {
        if (isLast) {
          onFinish(selectedMode)
        } else {
          scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
        }
      },
      modifier = Modifier
        .widthIn(max = 560.dp)
        .testTag("onboarding_primary_button"),
    )
    TextButton(
      onClick = { showLegalDialog = true },
      modifier = Modifier.heightIn(min = 48.dp).testTag("onboarding_legal_button"),
    ) {
      Text(
        text = VuzStrings.t(language, "Điều khoản, Quyền riêng tư & Nghị định 13/2023", "Terms, Privacy & Data Safety"),
        style = MaterialTheme.typography.labelMedium,
        color = TextSecondary,
      )
    }
  }

  if (showLegalDialog) {
    LegalAndSupportDialog(
      language = language,
      initialTab = LegalTab.PRIVACY,
      onDismiss = { showLegalDialog = false },
    )
  }
}
