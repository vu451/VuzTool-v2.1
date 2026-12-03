package com.example.ui.screens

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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AppLanguage
import com.example.ui.components.CyberCard
import com.example.ui.components.LanguageToggleButton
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
  onEmailSignIn: (String, String) -> Unit = { _, _ -> },
  onEmailRegister: (String, String) -> Unit = { _, _ -> },
  onContinueOffline: () -> Unit,
  onCreateSuperAdmin: (String, String) -> Unit,
  onLogin: (String, String) -> Unit,
  onRegisterFree: (String, String) -> Unit,
  onRecover: (String, String, String, () -> Unit) -> Unit,
  modifier: Modifier = Modifier,
) {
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

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(ObsidianBg)
      .verticalScroll(rememberScrollState())
      .padding(20.dp),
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

    Spacer(Modifier.height(16.dp))

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .widthIn(max = 560.dp)
        .height(132.dp)
        .clip(RoundedCornerShape(18.dp)),
    ) {
      Image(
        painter = painterResource(id = R.drawable.img_vuz_hero),
        contentDescription = "Vuz Tool",
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(ObsidianBg.copy(alpha = 0.52f))
          .padding(16.dp),
        contentAlignment = Alignment.BottomStart,
      ) {
        Column {
          Text(
            text = VuzStrings.t(language, "Vuz Tool", "Vuz Tool"),
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
          )
          Text(
            text = VuzStrings.t(language, "Tiện ích cá nhân • Công cụ hệ thống", "Daily Utilities • System Suite"),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
        }
      }
    }

    Spacer(Modifier.height(16.dp))

    CyberCard(
      modifier = Modifier.widthIn(max = 560.dp),
      accentColor = SurfaceBorder,
    ) {
      Text(
        text = VuzStrings.t(language, "Chọn chế độ sử dụng", "Choose Access Mode"),
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
      Spacer(Modifier.height(12.dp))
      Button(
        onClick = onGoogleSignIn,
        enabled = !googleAuthInProgress,
        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("auth_google_signin_button"),
        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
      ) {
        if (googleAuthInProgress) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ObsidianBg)
        } else {
          Icon(Icons.Filled.CloudDone, contentDescription = null)
        }
        Spacer(Modifier.width(8.dp))
        Text(VuzStrings.t(language, "Đăng nhập Google (Đồng bộ)", "Sign in with Google"))
      }
      if (!googleAuthStatus.isNullOrBlank()) {
        Spacer(Modifier.height(10.dp))
        Surface(
          color = ObsidianBg,
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.4f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(googleAuthStatus, style = MaterialTheme.typography.bodySmall, color = AmberWarning)
            OutlinedButton(
              onClick = onGoogleOneTapSignIn,
              enabled = !googleAuthInProgress,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
              Text(VuzStrings.t(language, "Thử Google One Tap", "Try Google One Tap"))
            }
          }
        }
      }
      Spacer(Modifier.height(10.dp))
      OutlinedButton(
        onClick = { showEmailCloudAuth = !showEmailCloudAuth },
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("email_cloud_toggle_button"),
      ) {
        Icon(Icons.Filled.Email, contentDescription = null, tint = ElectricPurple)
        Spacer(Modifier.width(8.dp))
        Text(
          VuzStrings.t(language, "Đăng nhập Email (Cloud Sync)", "Email & Password (Cloud Sync)"),
          color = ElectricPurple,
        )
      }
      AnimatedVisibility(
        visible = showEmailCloudAuth,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
      ) {
        Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("email_cloud_submit_button"),
          ) {
            Text(
              if (emailCloudRegisterMode) VuzStrings.t(language, "Đăng ký Email Cloud", "Register Email Cloud")
              else VuzStrings.t(language, "Đăng nhập Email Cloud", "Sign In Email Cloud"),
            )
          }
        }
      }
      Spacer(Modifier.height(10.dp))
      OutlinedButton(
        onClick = onContinueOffline,
        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("auth_guest_offline_button"),
      ) {
        Icon(Icons.Filled.OfflineBolt, contentDescription = null, tint = EmeraldSuccess)
        Spacer(Modifier.width(8.dp))
        Text(
          VuzStrings.t(language, "Dùng Ngoại tuyến", "Continue Offline"),
          color = EmeraldSuccess,
        )
      }
      Spacer(Modifier.height(6.dp))
      TextButton(
        onClick = { showLocalAuth = !showLocalAuth },
        modifier = Modifier.align(Alignment.CenterHorizontally).testTag("toggle_local_auth_button"),
      ) {
        Text(
          text = if (showLocalAuth) {
            VuzStrings.t(language, "Ẩn đăng nhập Local", "Hide Local Auth")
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
