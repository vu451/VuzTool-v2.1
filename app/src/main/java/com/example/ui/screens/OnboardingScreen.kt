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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.example.R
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
  onFinish: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val pages = listOf(
    OnboardingPage(
      badge = "DAILY + 73 TOOLS",
      titleVi = "Tiện ích & 73 công cụ",
      titleEn = "Daily & 73 Pro Tools",
      descVi = "Ghi chú, việc làm, chi tiêu, đèn pin, chia bill và QR trong một ứng dụng.",
      descEn = "Notes, to-dos, budget, flashlight, bill splitter, and QR in one workspace.",
      highlightsVi = listOf("Kho ghi chú AES-GCM", "Ngân sách, Lịch & Nhắc việc", "Quét QR, Đèn pin & Máy tính"),
      highlightsEn = listOf("AES-GCM Vault Notes", "Budget, Calendar & Reminders", "QR Scanner, Torch & Calc"),
      icon = Icons.Filled.Widgets,
      accent = NeonCyan,
    ),
    OnboardingPage(
      badge = "OFFLINE + ONLINE",
      titleVi = "Chạy mượt cả Offline",
      titleEn = "Offline-First & Online",
      descVi = "Lưu cục bộ bằng Room. Kết nối mạng để đo tốc độ và tra cứu.",
      descEn = "Stored locally via Room. Test speed and inspect network online.",
      highlightsVi = listOf("Nhận diện Wi-Fi / 4G", "Chế độ Tiết kiệm dữ liệu", "Không quảng cáo"),
      highlightsEn = listOf("Wi-Fi / Cellular status", "Data Saver mode", "Zero ads"),
      icon = Icons.Filled.CloudSync,
      accent = ElectricPurple,
    ),
    OnboardingPage(
      badge = "FIREBASE + AI",
      titleVi = "Đồng bộ & Trợ lý AI",
      titleEn = "Sync & AI Assistant",
      descVi = "Đăng nhập Google để đồng bộ, hoặc dùng AI ngay không cần khóa.",
      descEn = "Google Sign-In for cloud sync, plus zero-key Firebase AI.",
      highlightsVi = listOf("Dùng không cần đăng nhập", "Firebase AI & BYOK", "Xuất / Xóa dữ liệu 1 chạm"),
      highlightsEn = listOf("Guest Offline ready", "Firebase AI & BYOK", "1-tap JSON Export & Wipe"),
      icon = Icons.Filled.AutoAwesome,
      accent = EmeraldSuccess,
    ),
  )

  val pagerState = rememberPagerState(pageCount = { pages.size })
  val scope = rememberCoroutineScope()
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
          onClick = onFinish,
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
            contentDescription = "Vuz Tool AI Illustration",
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
          onFinish()
        } else {
          scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
        }
      },
      modifier = Modifier
        .widthIn(max = 560.dp)
        .testTag("onboarding_primary_button"),
    )
  }
}
