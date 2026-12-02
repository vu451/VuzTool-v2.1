package com.example.ui.theme

import com.example.data.model.AppLanguage

object VuzStrings {
  fun t(lang: AppLanguage, vi: String, en: String): String =
    if (lang == AppLanguage.VI) vi else en

  // Navigation tabs
  fun navHome(l: AppLanguage) = t(l, "Tổng quan", "Dashboard")
  fun navTools(l: AppLanguage) = t(l, "Công cụ", "Tools")
  fun navAi(l: AppLanguage) = t(l, "Trợ lý AI", "AI Hub")
  fun navLicenses(l: AppLanguage) = t(l, "Giấy phép", "Licenses")
  fun navAdmin(l: AppLanguage) = t(l, "Quản trị", "Admin")
  fun navSettings(l: AppLanguage) = t(l, "Cài đặt", "Settings")

  // Auth
  fun setupSuperAdminTitle(l: AppLanguage) =
    t(l, "Khởi tạo Super Admin Duy nhất", "Initialize Single Super Admin")
  fun setupSuperAdminDesc(l: AppLanguage) =
    t(
      l,
      "Hệ thống chỉ cho phép duy nhất 1 Super Admin. Tài khoản này nắm toàn quyền cấu hình bảo mật, phân quyền Admin và cấp giấy phép.",
      "Only one Super Admin is permitted across the system. This account holds full authority over security, admin roles, and licensing.",
    )
  fun loginTitle(l: AppLanguage) = t(l, "Đăng nhập Vuz Tool", "Sign in to Vuz Tool")
  fun registerTitle(l: AppLanguage) = t(l, "Đăng ký tài khoản miễn phí", "Create Free Account")
  fun usernameLabel(l: AppLanguage) = t(l, "Tên người dùng", "Username")
  fun passwordLabel(l: AppLanguage) = t(l, "Mật khẩu", "Password")
  fun confirmPasswordLabel(l: AppLanguage) = t(l, "Nhập lại mật khẩu", "Confirm Password")
  fun signInBtn(l: AppLanguage) = t(l, "Đăng nhập", "Sign In")
  fun registerBtn(l: AppLanguage) = t(l, "Đăng ký ngay", "Register")
  fun createSuperAdminBtn(l: AppLanguage) = t(l, "Tạo Super Admin", "Create Super Admin")
  fun recoverAccountTitle(l: AppLanguage) = t(l, "Khôi phục bằng mã dự phòng", "Recover with Backup Code")
  fun recoveryCodeLabel(l: AppLanguage) = t(l, "Mã khôi phục (RCV-...)", "Recovery Code (RCV-...)")
  fun newPasswordLabel(l: AppLanguage) = t(l, "Mật khẩu mới", "New Password")
}
