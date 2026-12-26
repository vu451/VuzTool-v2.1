package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AppLanguage
import com.example.tools.ModBackupRecord
import com.example.tools.ModHubManager
import com.example.ui.theme.*

import com.example.tools.GameModCategory

data class ModPresetTemplate(
  val id: String,
  val nameVi: String,
  val nameEn: String,
  val license: String,
  val sourceUrl: String,
  val configBody: String,
  val category: GameModCategory = GameModCategory.THEME,
)

private val SAFE_MOD_TEMPLATES = listOf(
  ModPresetTemplate(
    id = "mod_obsidian_hud_cfg",
    nameVi = "Preset Giao diện Terminal Tối giản",
    nameEn = "Minimal Dark Terminal Theme Preset",
    license = "MIT",
    sourceUrl = "https://github.com/vu451/VuzTool-v2.1",
    configBody = "# Vz Tool Minimal Theme Preset (MIT)\nfont_size=14\nbell_character=ignore\nhide_soft_keyboard_on_startup=true\ncolor_scheme=minimal_slate\n",
    category = GameModCategory.THEME,
  ),
  ModPresetTemplate(
    id = "mod_fps_ping_hud",
    nameVi = "Game HUD — Cấu hình FPS / Ping / RAM",
    nameEn = "Game HUD — FPS / Ping / RAM Config",
    license = "MIT",
    sourceUrl = "https://github.com/vu451/VuzTool-v2.1",
    configBody = """{"type":"device_hud_overlay","show_fps_estimate":true,"show_ping_ms":true,"show_ram_mb":true,"opacity":0.82,"position":"top_left","license":"MIT"}""",
    category = GameModCategory.HUD,
  ),
  ModPresetTemplate(
    id = "mod_json_keymap_cfg",
    nameVi = "Keymap / Macro Phím tắt Tự định nghĩa (JSON)",
    nameEn = "User-Defined Keymap / Macro Preset (JSON)",
    license = "Apache-2.0",
    sourceUrl = "https://github.com/vu451/VuzTool-v2.1",
    configBody = """{"profile":"custom_keymap","extra_keys":[["ESC","/","-","HOME","UP","END","PGUP"],["TAB","CTRL","ALT","LEFT","DOWN","RIGHT","PGDN"]],"note":"User-defined keys only; no auto-aim/memory patch","license":"Apache-2.0"}""",
    category = GameModCategory.MACRO,
  ),
  ModPresetTemplate(
    id = "mod_save_backup_manifest",
    nameVi = "Mẫu Sao lưu Save-file Cá nhân (SAF)",
    nameEn = "Personal Save-file Backup Manifest (SAF)",
    license = "CC-BY-4.0",
    sourceUrl = "https://github.com/vu451/VuzTool-v2.1",
    configBody = """{"type":"saf_save_manifest","backup_before_apply":true,"verify_sha256":true,"scope":"user_selected_saf_only"}""",
    category = GameModCategory.SAVE_TOOL,
  ),
)

@Composable
fun ModHubSection(
  language: AppLanguage,
  modBackups: Map<String, ModBackupRecord>,
  onBackupAndApply: (modId: String, displayName: String, targetUri: Uri, configContent: String, license: String, sourceUrl: String) -> Unit,
  onRestoreOriginal: (modId: String, overrideUri: Uri?) -> Unit,
  onShowBanner: (String) -> Unit,
) {
  var modId by remember { mutableStateOf("mod_obsidian_hud_cfg") }
  var modName by remember { mutableStateOf(SAFE_MOD_TEMPLATES.first().nameVi) }
  var license by remember { mutableStateOf("MIT") }
  var sourceUrl by remember { mutableStateOf("https://github.com/vu451/VuzTool-v2.1") }
  var configBody by remember { mutableStateOf(SAFE_MOD_TEMPLATES.first().configBody) }
  var pendingShareText by remember { mutableStateOf<String?>(null) }

  val licenses = remember { ModHubManager.ALLOWED_REDISTRIBUTION_LICENSES.toList() + "PERSONAL_ONLY" }

  val safTargetPicker = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) {
      onBackupAndApply(modId, modName, uri, configBody, license, sourceUrl)
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // 1. Policy & TOS Banner
    CyberCard(accentColor = AmberWarning) {
      Text(
        VuzStrings.t(language, "Mod Hub An Toàn & Bản Quyền (SAF)", "Policy-Safe Mod Hub (SAF Backup)"),
        style = MaterialTheme.typography.titleMedium,
        color = AmberWarning,
        fontWeight = FontWeight.SemiBold,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        VuzStrings.t(
          language,
          "Chỉ áp dụng file cấu hình, giao diện & resource pack hợp pháp do bạn chọn qua Storage Access Framework (SAF). Từ chối APK/binary/anti-cheat bypass. Luôn tự động sao lưu SHA-256 trước khi ghi đè.",
          "Supports user-owned config, theme, and resource packs via SAF only. Rejects binary patches or anti-cheat bypasses. Automatically creates a SHA-256 backup before applying.",
        ),
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    }

    // 2. Safe Game Mods & Config Templates
    var selectedCategory by remember { mutableStateOf<GameModCategory?>(null) }
    val filteredTemplates = remember(selectedCategory) {
      if (selectedCategory == null) SAFE_MOD_TEMPLATES
      else SAFE_MOD_TEMPLATES.filter { it.category == selectedCategory }
    }
    CyberCard(accentColor = NeonCyan) {
      Text(
        VuzStrings.t(language, "Game Mods & Preset An Toàn (Cosmetic/QoL)", "Safe Game Mods & Presets (Cosmetic/QoL)"),
        style = MaterialTheme.typography.titleSmall,
        color = NeonCyan,
      )
      Spacer(Modifier.height(6.dp))
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
          FilterChip(
            selected = selectedCategory == null,
            onClick = { selectedCategory = null },
            label = { Text(VuzStrings.t(language, "Tất cả", "All")) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("modhub_cat_all"),
          )
        }
        items(GameModCategory.entries) { cat ->
          FilterChip(
            selected = selectedCategory == cat,
            onClick = { selectedCategory = cat },
            label = { Text(VuzStrings.t(language, cat.labelVi, cat.labelEn)) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("modhub_cat_${cat.code}"),
          )
        }
      }
      Spacer(Modifier.height(8.dp))
      filteredTemplates.forEach { tpl ->
        Row(
          modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(Modifier.weight(1f)) {
            Text(if (language == AppLanguage.VI) tpl.nameVi else tpl.nameEn, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text("${VuzStrings.t(language, tpl.category.labelVi, tpl.category.labelEn)} · ${tpl.license}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          }
          OutlinedButton(
            onClick = {
              modId = tpl.id
              modName = if (language == AppLanguage.VI) tpl.nameVi else tpl.nameEn
              license = tpl.license
              sourceUrl = tpl.sourceUrl
              configBody = tpl.configBody
            },
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(VuzStrings.t(language, "Nạp mẫu", "Load"))
          }
        }
      }
    }

    // 3. Editor + SAF Backup & Apply
    CyberCard(accentColor = ElectricPurple) {
      Text(
        VuzStrings.t(language, "Áp dụng gói cấu hình (Sao lưu trước)", "Apply Config Mod (Backup First)"),
        style = MaterialTheme.typography.titleSmall,
        color = TextPrimary,
      )
      Spacer(Modifier.height(8.dp))
      OutlinedTextField(value = modId, onValueChange = { modId = it }, label = { Text("Mod ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(value = modName, onValueChange = { modName = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
      Spacer(Modifier.height(6.dp))
      Text(VuzStrings.t(language, "Giấy phép (License):", "License:"), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(licenses) { lic ->
          FilterChip(
            selected = license == lic,
            onClick = { license = lic },
            label = { Text(lic, style = MaterialTheme.typography.labelSmall) },
          )
        }
      }
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(value = sourceUrl, onValueChange = { sourceUrl = it }, label = { Text("Source URL (HTTPS)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
      Spacer(Modifier.height(6.dp))
      OutlinedTextField(value = configBody, onValueChange = { configBody = it }, label = { Text("Config / JSON Content") }, minLines = 3, modifier = Modifier.fillMaxWidth())
      Spacer(Modifier.height(10.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = {
            val check = ModHubManager.validateModSubmission(modName, license, sourceUrl, configBody, modId)
            if (!check.valid) {
              onShowBanner(if (language == AppLanguage.VI) check.reasonVi else check.reasonEn)
            } else {
              safTargetPicker.launch(arrayOf("text/*", "application/json", "*/*"))
            }
          },
          modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("modhub_pick_apply_button"),
        ) {
          Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(VuzStrings.t(language, "Chọn file SAF & Áp dụng", "Pick SAF File & Apply"), maxLines = 1)
        }
        OutlinedButton(
          onClick = {
            ModHubManager.buildSharePayload(modId, modName, "1.0.0", "Local", license, sourceUrl).fold(
              onSuccess = { pendingShareText = it },
              onFailure = { onShowBanner(it.message.orEmpty()) },
            )
          },
          enabled = ModHubManager.canRedistribute(license),
          modifier = Modifier.heightIn(min = 48.dp).testTag("modhub_share_button"),
        ) {
          Icon(Icons.Filled.Share, contentDescription = "Share Mod", modifier = Modifier.size(18.dp))
        }
      }
      if (!ModHubManager.canRedistribute(license)) {
        Spacer(Modifier.height(4.dp))
        Text(
          VuzStrings.t(language, "Chia sẻ bị khóa vì chọn PERSONAL_ONLY (chỉ chia sẻ với MIT/Apache-2.0/GPL/BSD/CC-BY).", "Sharing locked for PERSONAL_ONLY license."),
          style = MaterialTheme.typography.labelSmall,
          color = AmberWarning,
        )
      }
    }

    // 4. Backup & 1-Tap Restore Original List
    CyberCard(accentColor = EmeraldSuccess) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Filled.Backup, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
        Text(
          VuzStrings.t(language, "Bản sao lưu gốc (${modBackups.size})", "Original Backups (${modBackups.size})"),
          style = MaterialTheme.typography.titleSmall,
          color = EmeraldSuccess,
        )
      }
      Spacer(Modifier.height(8.dp))
      if (modBackups.isEmpty()) {
        Text(
          VuzStrings.t(language, "Chưa có bản sao lưu SAF nào.", "No SAF backups created yet."),
          style = MaterialTheme.typography.bodySmall,
          color = TextMuted,
        )
      } else {
        modBackups.values.forEach { rec ->
          Surface(color = ObsidianBg, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Row(
              modifier = Modifier.padding(10.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(Modifier.weight(1f)) {
                Text(rec.displayName, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Text("SHA-256: ${rec.originalSha256.take(18)}… (${rec.sizeBytes} B)", style = MaterialTheme.typography.labelSmall, color = TextMuted)
              }
              Button(
                onClick = { onRestoreOriginal(rec.modId, null) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("modhub_restore_${rec.modId}"),
              ) {
                Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(VuzStrings.t(language, "Khôi phục gốc", "Restore"), maxLines = 1)
              }
            }
          }
        }
      }
    }
  }

  pendingShareText?.let { json ->
    AlertDialog(
      onDismissRequest = { pendingShareText = null },
      containerColor = SurfaceDark,
      title = { Text(VuzStrings.t(language, "Thông tin chia sẻ Mod", "Mod Share Payload"), color = NeonCyan) },
      text = {
        Surface(color = ObsidianBg, shape = MaterialTheme.shapes.small) {
          Text(json, style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess, modifier = Modifier.padding(10.dp))
        }
      },
      confirmButton = {
        Button(onClick = { pendingShareText = null }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(VuzStrings.t(language, "Đóng", "Close"))
        }
      },
    )
  }
}
