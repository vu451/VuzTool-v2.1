package com.example.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import com.example.R
import com.example.data.model.AppLanguage
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object VuzStrings {
  @Volatile private var appContext: Context? = null
  private val localizedCache = ConcurrentHashMap<String, Context>()

  fun init(context: Context) {
    appContext = context.applicationContext
  }

  private fun res(lang: AppLanguage, @StringRes id: Int, fallbackVi: String, fallbackEn: String): String {
    val ctx = appContext ?: return t(lang, fallbackVi, fallbackEn)
    val locCtx = localizedCache.getOrPut(lang.code) {
      val locale = if (lang == AppLanguage.EN) Locale.ENGLISH else Locale.forLanguageTag("vi")
      val cfg = Configuration(ctx.resources.configuration).apply { setLocale(locale) }
      ctx.createConfigurationContext(cfg)
    }
    return runCatching { locCtx.getString(id) }.getOrElse { t(lang, fallbackVi, fallbackEn) }
  }

  fun t(lang: AppLanguage, vi: String, en: String): String =
    if (lang == AppLanguage.VI) vi else en

  // Navigation tabs (resolved from strings.xml / values-en/strings.xml when Context initialized)
  fun navHome(l: AppLanguage) = res(l, R.string.nav_home, "Trang chủ", "Home")
  fun navDaily(l: AppLanguage) = res(l, R.string.nav_daily, "Hằng ngày", "Daily")
  fun navTools(l: AppLanguage) = res(l, R.string.nav_tools, "Công cụ", "Tools")
  fun navAi(l: AppLanguage) = res(l, R.string.nav_ai, "AI", "AI")
  fun navProfile(l: AppLanguage) = res(l, R.string.nav_profile, "Tôi", "Me")
  fun navDevStudio(l: AppLanguage) = res(l, R.string.nav_dev_studio, "Dev", "Dev")
  fun navCategories(l: AppLanguage) = res(l, R.string.nav_categories, "Danh mục", "Categories")
  fun navOnline(l: AppLanguage) = res(l, R.string.nav_online, "Trực tuyến", "Online")
  fun navLicenses(l: AppLanguage) = res(l, R.string.nav_licenses, "Giấy phép", "Licenses")
  fun navAdmin(l: AppLanguage) = res(l, R.string.nav_admin, "Quản trị", "Admin")
  fun navSettings(l: AppLanguage) = res(l, R.string.nav_settings, "Cài đặt", "Settings")
  fun navStore(l: AppLanguage) = res(l, R.string.nav_store, "Kho gói", "Store")

  // Auth
  fun setupSuperAdminTitle(l: AppLanguage) =
    res(l, R.string.auth_setup_superadmin_title, "Khởi tạo Super Admin Duy nhất", "Initialize Single Super Admin")
  fun setupSuperAdminDesc(l: AppLanguage) =
    res(
      l,
      R.string.auth_setup_superadmin_desc,
      "Hệ thống chỉ cho phép duy nhất 1 Super Admin để cấu hình bảo mật và phân quyền.",
      "Only one Super Admin is permitted across the system for security and role governance.",
    )
  fun loginTitle(l: AppLanguage) = res(l, R.string.auth_login_title, "Đăng nhập Vz Tool", "Sign in to Vz Tool")
  fun registerTitle(l: AppLanguage) = res(l, R.string.auth_register_title, "Đăng ký tài khoản miễn phí", "Create Free Account")
  fun usernameLabel(l: AppLanguage) = res(l, R.string.auth_username_label, "Tên người dùng", "Username")
  fun passwordLabel(l: AppLanguage) = res(l, R.string.auth_password_label, "Mật khẩu", "Password")
  fun confirmPasswordLabel(l: AppLanguage) = res(l, R.string.auth_confirm_password_label, "Nhập lại mật khẩu", "Confirm Password")
  fun signInBtn(l: AppLanguage) = res(l, R.string.auth_sign_in_btn, "Đăng nhập", "Sign In")
  fun registerBtn(l: AppLanguage) = res(l, R.string.auth_register_btn, "Đăng ký ngay", "Register")
  fun createSuperAdminBtn(l: AppLanguage) = res(l, R.string.auth_create_superadmin_btn, "Tạo Super Admin", "Create Super Admin")
  fun recoverAccountTitle(l: AppLanguage) = res(l, R.string.auth_recover_title, "Khôi phục bằng mã dự phòng", "Recover with Backup Code")
  fun recoveryCodeLabel(l: AppLanguage) = res(l, R.string.auth_recovery_code_label, "Mã khôi phục (RCV-...)", "Recovery Code (RCV-...)")
  fun newPasswordLabel(l: AppLanguage) = res(l, R.string.auth_new_password_label, "Mật khẩu mới", "New Password")
}
