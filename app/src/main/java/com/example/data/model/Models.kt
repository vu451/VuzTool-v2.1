package com.example.data.model

enum class AppLanguage(val code: String, val label: String) {
  VI("vi", "VI"),
  EN("en", "EN"),
}

enum class UserRole(val dbValue: String) {
  USER("user"),
  ADMIN("admin"),
  SUPER_ADMIN("super_admin");

  companion object {
    fun fromDb(value: String): UserRole =
      entries.firstOrNull { it.dbValue == value } ?: USER
  }
}

enum class AdminPermission(val key: String, val labelVi: String, val labelEn: String) {
  USERS_MANAGE("users.manage", "Quản lý tài khoản", "Manage Users"),
  LICENSES_MANAGE("licenses.manage", "Quản lý giấy phép & thiết bị", "Manage Licenses & Devices"),
  PAYMENTS_CONFIRM("payments.confirm", "Xác nhận thanh toán & chiến dịch", "Confirm Payments & Campaigns"),
  CODES_MANAGE("codes.manage", "Tạo & thu hồi mã kích hoạt", "Manage Activation Codes"),
  TOOLS_MANAGE("tools.manage", "Cấu hình công cụ & cập nhật", "Manage Tools & Updates"),
  NOTIFICATIONS_MANAGE("notifications.manage", "Gửi thông báo hệ thống", "Broadcast Notifications"),
  AUDIT_VIEW("audit.view", "Xem nhật ký kiểm tra", "View Audit Logs"),
}

enum class PlanType(val code: String, val labelVi: String, val labelEn: String) {
  FREE("FREE", "Miễn phí", "Free"),
  TRIAL("TRIAL", "Dùng thử", "Trial"),
  MONTHLY("MONTHLY", "Hàng tháng", "Monthly"),
  YEARLY("YEARLY", "Hàng năm", "Yearly"),
  LIFETIME("LIFETIME", "Trọn đời", "Lifetime"),
  CUSTOM("CUSTOM", "Tùy chỉnh", "Custom"),
}

enum class ToolCategory(val id: String, val labelVi: String, val labelEn: String) {
  NETWORK("network", "Mạng", "Network"),
  CYBERSECURITY("security", "An ninh mạng", "Cybersecurity"),
  SYSTEM("system", "Hệ thống", "System"),
  AI("ai", "Công cụ AI", "AI Tools"),
  DEVELOPER("developer", "Nhà phát triển", "Developer"),
  FILE("file", "Tập tin", "Files"),
  DIAGNOSTIC("diagnostic", "Chẩn đoán", "Diagnostics"),
  PRIVACY("privacy", "Bảo mật", "Privacy & Vault"),
}

enum class RiskLevel(val labelVi: String, val labelEn: String) {
  SAFE("An toàn", "Safe"),
  LOW("Thấp", "Low"),
  MEDIUM("Trung bình", "Medium"),
  HIGH("Cao", "High"),
  CRITICAL("Quan trọng", "Critical"),
}

enum class AiProvider(
  val id: String,
  val displayName: String,
  val defaultModel: String,
  val defaultBaseUrl: String,
) {
  FIREBASE_AI("firebase_ai", "Firebase AI (Gemini)", "gemini-4-hydrogen", "firebase-ai-logic"),
  OPENAI("openai", "OpenAI", "gpt-4o-mini", "https://api.openai.com/v1"),
  GEMINI("gemini", "Google Gemini (BYOK)", "gemini-3.5-flash-lite", "https://generativelanguage.googleapis.com/v1beta"),
  CLAUDE("claude", "Claude (Anthropic)", "claude-3-5-sonnet-latest", "https://api.anthropic.com/v1"),
  DEEPSEEK("deepseek", "DeepSeek", "deepseek-chat", "https://api.deepseek.com/v1"),
  CUSTOM_OPENAI("custom", "OpenAI-Compatible", "gpt-4o-mini", "https://api.openai.com/v1"),
  LOCAL("local", "Local / Ollama", "llama3.2", "http://127.0.0.1:11434/v1");

  companion object {
    fun fromId(id: String): AiProvider = entries.firstOrNull { it.id == id } ?: FIREBASE_AI
  }
}

enum class AiMode(val labelVi: String, val labelEn: String) {
  CHAT("Trò chuyện", "Chat"),
  TERMINAL("Terminal", "Terminal"),
  AGENT("Agent", "Agent"),
}

enum class NoteCategory(val code: String, val labelVi: String, val labelEn: String) {
  GENERAL("GENERAL", "Chung", "General"),
  WORK("WORK", "Công việc", "Work"),
  STUDY("STUDY", "Học tập", "Study"),
  IDEA("IDEA", "Ý tưởng", "Ideas"),
  VAULT("VAULT", "Bảo mật", "Vault");

  companion object {
    fun fromCode(raw: String): NoteCategory = entries.firstOrNull { it.code == raw } ?: GENERAL
  }
}

enum class TodoPriority(val code: String, val labelVi: String, val labelEn: String) {
  LOW("LOW", "Thấp", "Low"),
  MEDIUM("MEDIUM", "Trung bình", "Medium"),
  HIGH("HIGH", "Cao", "High");

  companion object {
    fun fromCode(raw: String): TodoPriority = entries.firstOrNull { it.code == raw } ?: MEDIUM
  }
}

enum class ExpenseEntryType(val code: String, val labelVi: String, val labelEn: String) {
  EXPENSE("EXPENSE", "Chi tiêu", "Expense"),
  INCOME("INCOME", "Thu nhập", "Income");

  companion object {
    fun fromCode(raw: String): ExpenseEntryType = entries.firstOrNull { it.code == raw } ?: EXPENSE
  }
}

enum class ExpenseCategory(val code: String, val labelVi: String, val labelEn: String) {
  FOOD("FOOD", "Ăn uống", "Food"),
  TRANSPORT("TRANSPORT", "Di chuyển", "Transport"),
  BILLS("BILLS", "Hóa đơn", "Bills"),
  SHOPPING("SHOPPING", "Mua sắm", "Shopping"),
  HEALTH("HEALTH", "Sức khỏe", "Health"),
  SALARY("SALARY", "Lương / Thưởng", "Salary"),
  OTHER("OTHER", "Khác", "Other");

  companion object {
    fun fromCode(raw: String): ExpenseCategory = entries.firstOrNull { it.code == raw } ?: OTHER
  }
}

enum class SyncStatus(val code: String) {
  LOCAL_ONLY("LOCAL_ONLY"),
  PENDING_UPSERT("PENDING_UPSERT"),
  PENDING_DELETE("PENDING_DELETE"),
  SYNCED("SYNCED"),
  CONFLICT("CONFLICT");

  companion object {
    fun fromCode(raw: String): SyncStatus = entries.firstOrNull { it.code == raw } ?: LOCAL_ONLY
  }
}

data class ToolParamSpec(
  val key: String,
  val labelVi: String,
  val labelEn: String,
  val defaultValue: String = "",
  val placeholder: String = "",
  val required: Boolean = true,
  val options: List<String> = emptyList(),
  val isSecret: Boolean = false,
)

data class ToolDefinition(
  val id: String,
  val category: ToolCategory,
  val nameVi: String,
  val nameEn: String,
  val descriptionVi: String,
  val descriptionEn: String,
  val risk: RiskLevel = RiskLevel.SAFE,
  val minTier: PlanType = PlanType.FREE,
  val aiCallable: Boolean = true,
  val requiresNetwork: Boolean = false,
  val params: List<ToolParamSpec> = emptyList(),
)

data class ToolExecutionResult(
  val toolId: String,
  val success: Boolean,
  val summary: String,
  val rows: List<Pair<String, String>> = emptyList(),
  val rawOutput: String = "",
  val durationMs: Long = 0L,
)

data class AuthSessionState(
  val userId: Long,
  val username: String,
  val role: UserRole,
  val permissions: Set<AdminPermission>,
  val sessionToken: String,
  val deviceId: String,
)

data class LicenseStatusSummary(
  val planCode: String,
  val planNameVi: String,
  val planNameEn: String,
  val isActive: Boolean,
  val isOfflineGraceValid: Boolean,
  val deviceBound: Boolean,
  val deviceId: String,
  val expiresAt: Long?,
  val offlineGraceUntil: Long,
  val transferCount: Int,
  val maxTransfers: Int,
  val anomalyDetected: Boolean,
  val allowedCategories: Set<ToolCategory>,
  val boundDeviceHashes: List<String> = emptyList(),
  val maxDevices: Int = 2,
  val verificationDigest: String = "",
)
