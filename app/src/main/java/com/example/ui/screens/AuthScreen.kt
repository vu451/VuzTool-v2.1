package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.AppLanguage
import com.example.ui.components.AutonovaGradientPillButton
import com.example.ui.components.CyberCard
import com.example.ui.components.LanguageToggleButton
import com.example.ui.components.NeonBadge
import com.example.ui.components.VuzLogoHeader
import com.example.ui.theme.*

private enum class AuthTab { LOGIN, REGISTER, RECOVER }

@Composable
fun AuthScreen(
  language: AppLanguage,
  superAdminExists: Boolean,
  googleAuthInProgress: Boolean = false,
  googleAuthStatus: String? = null,
  onToggleLanguage: () -> Unit,
  onGoogleSignIn: () -> Unit,
  onGoogleOneTapSignIn: () -> Unit = {},
  onDismissAuthStatus: () -> Unit = {},
  onEmailSignIn: (String, String) -> Unit = { _, _ -> },
  onEmailRegister: (String, String) -> Unit = { _, _ -> },
  onContinueOffline: () -> Unit,
  onCreateSuperAdmin: (String, String) -> Unit,
  onLogin: (String, String) -> Unit,
  onRegisterFree: (String, String) -> Unit,
  onRecover: (String, String, String, () -> Unit) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  var showSuperSetup by remember(superAdminExists) { mutableStateOf(false) }
  var showLocalAuth by remember { mutableStateOf(false) }
  var showEmailCloudAuth by remember { mutableStateOf(false) }
  var emailCloudRegisterMode by remember { mutableStateOf(false) }
  var cloudEmail by remember { mutableStateOf("") }
  var cloudPass by remember { mutableStateOf("") }
  var tab by remember { mutableStateOf(AuthTab.LOGIN) }

  var username by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  var confirmPassword by remember { mutableStateOf("") }
  var recoveryCode by remember { mutableStateOf("") }
  var showPassword by remember { mutableStateOf(false) }
  var localError by remember { mutableStateOf<String?>(null) }
  var shaCopied by remember { mutableStateOf(false) }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(
          colors = listOf(VioletDeep.copy(alpha = 0.72f), ObsidianBg, ObsidianBg),
        )
      ),
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        VuzLogoHeader()
        LanguageToggleButton(language = language, onToggle = onToggleLanguage)
      }

      Spacer(Modifier.height(18.dp))

      // Autonova-inspired bold hero headline + subtitle
      Column(
        modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp),
        horizontalAlignment = Alignment.Start,
      ) {
        Text(
          text = VuzStrings.t(
            language,
            "Tự động hóa.\nTối ưu. Làm chủ.",
            "Automate.\nOptimize. Scale.",
          ),
          style = MaterialTheme.typography.headlineLarge.copy(
            fontWeight = FontWeight.ExtraBold,
            lineHeight = 38.sp,
          ),
          color = TextPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
          text = VuzStrings.t(
            language,
            "Trợ lý AI • Lập trình & Kết nối • 74 Tiện ích hằng ngày",
            "AI Copilot • Dev Studio • 74 Everyday & Pro Utilities",
          ),
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
        )
      }

      Spacer(Modifier.height(14.dp))

      // Seamless 3D AI Automation Hero Artwork
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 560.dp)
          .height(210.dp)
          .clip(RoundedCornerShape(24.dp)),
      ) {
        Image(
          painter = painterResource(id = R.drawable.img_autonova_hero_1796306557017),
          contentDescription = "Vuz Tool AI Automation",
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(
              Brush.verticalGradient(
                colors = listOf(
                  Color.Transparent,
                  Color.Transparent,
                  ObsidianBg.copy(alpha = 0.85f),
                )
              )
            ),
        )
        Row(
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          NeonBadge("AI ↔ Code", NeonCyan)
          NeonBadge("Local-First", EmeraldSuccess)
          NeonBadge("Cloud Sync", ElectricPurple)
        }
      }

      Spacer(Modifier.height(16.dp))

      // Primary Access Dock (Clean, uncluttered)
      CyberCard(
        modifier = Modifier.widthIn(max = 560.dp),
        accentColor = ElectricPurple.copy(alpha = 0.55f),
      ) {
        AutonovaGradientPillButton(
          text = VuzStrings.t(language, "Bắt đầu với Google (Đồng bộ)", "Get Started with Google"),
          onClick = onGoogleSignIn,
          isLoading = googleAuthInProgress,
          leadingIcon = Icons.Filled.CloudDone,
          modifier = Modifier.testTag("auth_google_signin_button"),
        )

        if (!googleAuthStatus.isNullOrBlank()) {
          Spacer(Modifier.height(10.dp))
          val diag = remember(context, googleAuthStatus) { com.example.data.remote.GoogleAuthHelper.diagnose(context) }
          var sha256Copied by remember { mutableStateOf(false) }
          Surface(
            color = SurfaceElevated,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(
              1.dp,
              if (!diag.sha1MatchesBundledConfig) RoseDanger.copy(alpha = 0.65f) else AmberWarning.copy(alpha = 0.45f),
            ),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
              ) {
                Text(
                  text = googleAuthStatus,
                  style = MaterialTheme.typography.bodySmall,
                  color = if (!diag.sha1MatchesBundledConfig) RoseDanger else AmberWarning,
                  modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismissAuthStatus, modifier = Modifier.size(28.dp)) {
                  Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = TextMuted, modifier = Modifier.size(16.dp))
                }
              }
              Text(
                text = buildString {
                  appendLine("Package: ${diag.packageName}")
                  if (diag.firebaseProjectId.isNotBlank()) appendLine("Firebase Project: ${diag.firebaseProjectId}")
                  if (diag.apkSha1.isNotBlank()) {
                    appendLine("APK SHA-1: ${diag.apkSha1}")
                    append(
                      if (diag.sha1MatchesBundledConfig) {
                        VuzStrings.t(language, "Trạng thái: SHA-1 khớp google-services.json", "Status: SHA-1 matches google-services.json")
                      } else {
                        VuzStrings.t(
                          language,
                          "Cảnh báo: SHA-1 không khớp bản gốc (${diag.expectedBundledSha1}). Hãy thêm SHA-1 này vào Firebase Console > Project Settings.",
                          "Warning: SHA-1 differs from bundled (${diag.expectedBundledSha1}). Add this SHA-1 in Firebase Console.",
                        )
                      }
                    )
                  }
                },
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
              Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                  onClick = onGoogleOneTapSignIn,
                  enabled = !googleAuthInProgress,
                  modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                  contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                  Text(VuzStrings.t(language, "One Tap", "One Tap"), maxLines = 1)
                }
                if (diag.apkSha1.isNotBlank()) {
                  OutlinedButton(
                    onClick = {
                      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                      cm.setPrimaryClip(ClipData.newPlainText("vuz_sha1", diag.apkSha1))
                      shaCopied = true
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                  ) {
                    Text(
                      if (shaCopied) VuzStrings.t(language, "Đã chép", "Copied") else "SHA-1",
                      maxLines = 1,
                    )
                  }
                }
                if (diag.apkSha256.isNotBlank()) {
                  OutlinedButton(
                    onClick = {
                      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                      cm.setPrimaryClip(ClipData.newPlainText("vuz_sha256", diag.apkSha256))
                      sha256Copied = true
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                  ) {
                    Text(
                      if (sha256Copied) VuzStrings.t(language, "Đã chép", "Copied") else "SHA-256",
                      maxLines = 1,
                    )
                  }
                }
              }
            }
          }
        }

        Spacer(Modifier.height(12.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = { showEmailCloudAuth = !showEmailCloudAuth },
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, ElectricPurple.copy(alpha = 0.55f)),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("email_cloud_toggle_button"),
          ) {
            Icon(Icons.Filled.Email, contentDescription = null, tint = ElectricPurple, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
              VuzStrings.t(language, "Email Cloud", "Email Cloud"),
              color = ElectricPurple,
              maxLines = 1,
            )
          }
          OutlinedButton(
            onClick = onContinueOffline,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.55f)),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("auth_guest_offline_button"),
          ) {
            Icon(Icons.Filled.OfflineBolt, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
              VuzStrings.t(language, "Ngoại tuyến", "Offline"),
              color = EmeraldSuccess,
              maxLines = 1,
            )
          }
        }

        AnimatedVisibility(
          visible = showEmailCloudAuth,
          enter = fadeIn() + expandVertically(),
          exit = fadeOut() + shrinkVertically(),
        ) {
          Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              FilterChip(
                selected = !emailCloudRegisterMode,
                onClick = { emailCloudRegisterMode = false },
                label = { Text(VuzStrings.signInBtn(language)) },
              )
              FilterChip(
                selected = emailCloudRegisterMode,
                onClick = { emailCloudRegisterMode = true },
                label = { Text(VuzStrings.t(language, "Tạo tài khoản Email", "Sign Up Email")) },
              )
            }
            OutlinedTextField(
              value = cloudEmail,
              onValueChange = { cloudEmail = it },
              label = { Text("Email") },
              leadingIcon = { Icon(Icons.Filled.AlternateEmail, contentDescription = null) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("email_cloud_input"),
            )
            OutlinedTextField(
              value = cloudPass,
              onValueChange = { cloudPass = it },
              label = { Text(VuzStrings.passwordLabel(language)) },
              leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
              singleLine = true,
              visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
              trailingIcon = {
                IconButton(onClick = { showPassword = !showPassword }) {
                  Icon(if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle password")
                }
              },
              modifier = Modifier.fillMaxWidth().testTag("email_cloud_password_input"),
            )
            Button(
              onClick = {
                if (emailCloudRegisterMode) onEmailRegister(cloudEmail, cloudPass)
                else onEmailSignIn(cloudEmail, cloudPass)
              },
              enabled = !googleAuthInProgress && cloudEmail.isNotBlank() && cloudPass.length >= 6,
              colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple, contentColor = TextPrimary),
              shape = RoundedCornerShape(50),
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("email_cloud_submit_button"),
            ) {
              Text(
                if (emailCloudRegisterMode) VuzStrings.t(language, "Đăng ký Email Cloud", "Register Email Cloud")
                else VuzStrings.t(language, "Đăng nhập Email Cloud", "Sign In Email Cloud"),
              )
            }
          }
        }

        Spacer(Modifier.height(4.dp))
        TextButton(
          onClick = { showLocalAuth = !showLocalAuth },
          modifier = Modifier.align(Alignment.CenterHorizontally).testTag("toggle_local_auth_button"),
        ) {
          Text(
            text = if (showLocalAuth) {
              VuzStrings.t(language, "Ẩn tài khoản Local", "Hide Local Auth")
            } else {
              VuzStrings.t(language, "Tài khoản Local / Admin", "Local / Admin Account")
            },
            color = TextSecondary,
          )
        }
      }

      AnimatedVisibility(
        visible = showLocalAuth,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
      ) {
        Column {
          Spacer(Modifier.height(12.dp))
          if (showSuperSetup && !superAdminExists) {
            CyberCard(
              modifier = Modifier.widthIn(max = 560.dp),
              accentColor = ElectricPurple,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.AdminPanelSettings, contentDescription = null, tint = ElectricPurple)
                Text(VuzStrings.setupSuperAdminTitle(language), style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              }
              Spacer(Modifier.height(12.dp))
              OutlinedTextField(
                value = username,
                onValueChange = { username = it; localError = null },
                label = { Text(VuzStrings.usernameLabel(language)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("superadmin_username_input"),
              )
              Spacer(Modifier.height(10.dp))
              OutlinedTextField(
                value = password,
                onValueChange = { password = it; localError = null },
                label = { Text(VuzStrings.passwordLabel(language)) },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                  IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                      if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                      contentDescription = "Toggle password",
                    )
                  }
                },
                modifier = Modifier.fillMaxWidth().testTag("superadmin_password_input"),
              )
              Spacer(Modifier.height(10.dp))
              OutlinedTextField(
                value = confirmPassword,
                onValueChange = { confirmPassword = it; localError = null },
                label = { Text(VuzStrings.confirmPasswordLabel(language)) },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().testTag("superadmin_confirm_input"),
              )
              localError?.let {
                Spacer(Modifier.height(8.dp))
                Text(text = it, color = RoseDanger, style = MaterialTheme.typography.bodySmall)
              }
              Spacer(Modifier.height(14.dp))
              Button(
                onClick = {
                  if (password != confirmPassword) {
                    localError = VuzStrings.t(language, "Hai mật khẩu không khớp.", "Passwords do not match.")
                  } else {
                    onCreateSuperAdmin(username, password)
                  }
                },
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("create_superadmin_button"),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
              ) {
                Text(VuzStrings.createSuperAdminBtn(language))
              }
              TextButton(
                onClick = { showSuperSetup = false; tab = AuthTab.REGISTER },
                modifier = Modifier.align(Alignment.CenterHorizontally),
              ) {
                Text(VuzStrings.t(language, "Đăng ký tài khoản thường", "Register User"), color = NeonCyan)
              }
            }
          } else {
            CyberCard(
              modifier = Modifier.widthIn(max = 560.dp),
              accentColor = SurfaceBorder,
            ) {
              SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val tabs = listOf(
                  AuthTab.LOGIN to VuzStrings.signInBtn(language),
                  AuthTab.REGISTER to VuzStrings.t(language, "Đăng ký", "Register"),
                  AuthTab.RECOVER to VuzStrings.t(language, "Khôi phục", "Recover"),
                )
                tabs.forEachIndexed { idx, (item, label) ->
                  SegmentedButton(
                    selected = tab == item,
                    onClick = { tab = item; localError = null },
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
                    label = { Text(label, maxLines = 1) },
                  )
                }
              }
              Spacer(Modifier.height(12.dp))
              OutlinedTextField(
                value = username,
                onValueChange = { username = it; localError = null },
                label = { Text(VuzStrings.usernameLabel(language)) },
                leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("auth_username_input"),
              )
              Spacer(Modifier.height(10.dp))
              if (tab == AuthTab.RECOVER) {
                OutlinedTextField(
                  value = recoveryCode,
                  onValueChange = { recoveryCode = it; localError = null },
                  label = { Text(VuzStrings.recoveryCodeLabel(language)) },
                  leadingIcon = { Icon(Icons.Filled.Key, contentDescription = null) },
                  singleLine = true,
                  modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
              }
              OutlinedTextField(
                value = password,
                onValueChange = { password = it; localError = null },
                label = {
                  Text(if (tab == AuthTab.RECOVER) VuzStrings.newPasswordLabel(language) else VuzStrings.passwordLabel(language))
                },
                leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                trailingIcon = {
                  IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                      if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                      contentDescription = "Toggle password",
                    )
                  }
                },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().testTag("auth_password_input"),
              )
              if (tab == AuthTab.REGISTER) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                  value = confirmPassword,
                  onValueChange = { confirmPassword = it; localError = null },
                  label = { Text(VuzStrings.confirmPasswordLabel(language)) },
                  singleLine = true,
                  visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                  modifier = Modifier.fillMaxWidth().testTag("auth_confirm_input"),
                )
              }
              localError?.let {
                Spacer(Modifier.height(8.dp))
                Text(text = it, color = RoseDanger, style = MaterialTheme.typography.bodySmall)
              }
              Spacer(Modifier.height(14.dp))
              Button(
                onClick = {
                  when (tab) {
                    AuthTab.LOGIN -> onLogin(username, password)
                    AuthTab.REGISTER -> {
                      if (password != confirmPassword) {
                        localError = VuzStrings.t(language, "Hai mật khẩu không khớp.", "Passwords do not match.")
                      } else {
                        onRegisterFree(username, password)
                      }
                    }
                    AuthTab.RECOVER -> onRecover(username, recoveryCode, password) { tab = AuthTab.LOGIN }
                  }
                },
                modifier = Modifier.fillMaxWidth().height(50.dp).testTag("auth_submit_button"),
              ) {
                Text(
                  when (tab) {
                    AuthTab.LOGIN -> VuzStrings.signInBtn(language)
                    AuthTab.REGISTER -> VuzStrings.registerBtn(language)
                    AuthTab.RECOVER -> VuzStrings.t(language, "Đặt lại mật khẩu", "Reset Password")
                  }
                )
              }
              if (!superAdminExists) {
                TextButton(
                  onClick = { showSuperSetup = true },
                  modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                  Text(VuzStrings.t(language, "Tạo Super Admin", "Init Super Admin"), color = ElectricPurple)
                }
              }
            }
          }
        }
      }
    }
  }
}
