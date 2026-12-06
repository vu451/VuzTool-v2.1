package com.example.ui.components

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.R
import com.example.data.model.AppLanguage
import com.example.tools.AgentPlan
import com.example.tools.AgentPlanStep
import com.example.tools.AgentStepStatus
import com.example.tools.PolicyTier
import com.example.ui.theme.*

@Composable
fun AgentPlanTimelineCard(
  language: AppLanguage,
  plan: AgentPlan,
  isExecuting: Boolean,
  onExecuteStep: (stepId: String, userConfirmed: Boolean, strongConfirmed: Boolean) -> Unit,
  onAbortPlan: () -> Unit,
  onExportEvidence: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  var pendingT2Step by remember { mutableStateOf<AgentPlanStep?>(null) }
  var pendingT3Step by remember { mutableStateOf<AgentPlanStep?>(null) }

  val hasRemainingSteps = plan.steps.any {
    it.status == AgentStepStatus.PENDING ||
      it.status == AgentStepStatus.AWAITING_APPROVAL ||
      it.status == AgentStepStatus.AWAITING_STRONG_CONFIRM ||
      it.status == AgentStepStatus.RUNNING
  }

  Surface(
    color = ObsidianBg,
    shape = RoundedCornerShape(12.dp),
    border = BorderStroke(
      1.dp,
      when {
        plan.aborted -> RoseDanger.copy(alpha = 0.6f)
        plan.sessionTainted -> AmberWarning.copy(alpha = 0.7f)
        else -> NeonCyan.copy(alpha = 0.55f)
      },
    ),
    modifier = modifier.fillMaxWidth().testTag("agent_plan_timeline_card"),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(18.dp))
          Text(
            text = stringResource(R.string.agent_plan_timeline),
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
          )
        }
        NeonBadge(text = "#${plan.planId}", color = ElectricPurple)
      }

      if (plan.sessionTainted) {
        Surface(
          color = AmberWarning.copy(alpha = 0.14f),
          shape = RoundedCornerShape(8.dp),
          border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth().testTag("agent_tainted_banner"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(16.dp))
            Text(
              text = stringResource(R.string.agent_session_tainted),
              style = MaterialTheme.typography.labelSmall,
              color = AmberWarning,
            )
          }
        }
      }

      if (plan.aborted) {
        NeonBadge(text = VuzStrings.t(language, "ĐÃ DỪNG KHẨN CẤP", "ABORTED"), color = RoseDanger)
      }

      plan.steps.forEachIndexed { index, step ->
        AgentPlanStepItem(
          index = index,
          language = language,
          step = step,
          planAborted = plan.aborted,
          isExecuting = isExecuting,
          onRunT0 = { onExecuteStep(step.id, false, false) },
          onRequestT2Approve = { pendingT2Step = step },
          onRequestT3StrongConfirm = { pendingT3Step = step },
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (!plan.aborted && (hasRemainingSteps || isExecuting)) {
          Button(
            onClick = onAbortPlan,
            colors = ButtonDefaults.buttonColors(containerColor = RoseDanger, contentColor = Color.White),
            modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("agent_stop_now_button"),
          ) {
            Icon(Icons.Filled.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.agent_stop_now), maxLines = 1)
          }
        }
        OutlinedButton(
          onClick = onExportEvidence,
          modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("agent_export_evidence_button"),
        ) {
          Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(stringResource(R.string.agent_export_evidence), color = NeonCyan, maxLines = 1)
        }
      }
    }
  }

  pendingT2Step?.let { step ->
    AgentT2ApprovalDialog(
      language = language,
      step = step,
      sessionTainted = plan.sessionTainted,
      onConfirm = {
        pendingT2Step = null
        onExecuteStep(step.id, true, false)
      },
      onDismiss = { pendingT2Step = null },
    )
  }

  pendingT3Step?.let { step ->
    AgentT3StrongConfirmDialog(
      context = context,
      language = language,
      step = step,
      onConfirm = {
        pendingT3Step = null
        onExecuteStep(step.id, true, true)
      },
      onDismiss = { pendingT3Step = null },
    )
  }
}

@Composable
private fun AgentPlanStepItem(
  index: Int,
  language: AppLanguage,
  step: AgentPlanStep,
  planAborted: Boolean,
  isExecuting: Boolean,
  onRunT0: () -> Unit,
  onRequestT2Approve: () -> Unit,
  onRequestT3StrongConfirm: () -> Unit,
) {
  val (tierLabel, tierColor) = when (step.effectiveTier) {
    PolicyTier.T0_READ_ONLY -> "T0" to EmeraldSuccess
    PolicyTier.T1_WORKSPACE_WRITE -> "T1" to NeonCyan
    PolicyTier.T2_APPROVAL_REQUIRED -> "T2" to AmberWarning
    PolicyTier.T3_BLOCKED -> "T3" to RoseDanger
  }
  val statusColor = when (step.status) {
    AgentStepStatus.VERIFIED -> EmeraldSuccess
    AgentStepStatus.FAILED, AgentStepStatus.BLOCKED -> RoseDanger
    AgentStepStatus.AWAITING_APPROVAL, AgentStepStatus.AWAITING_STRONG_CONFIRM -> AmberWarning
    AgentStepStatus.RUNNING -> NeonCyan
    AgentStepStatus.PENDING, AgentStepStatus.SKIPPED -> TextMuted
  }

  Surface(
    color = SurfaceDark,
    shape = RoundedCornerShape(10.dp),
    border = BorderStroke(1.dp, tierColor.copy(alpha = 0.4f)),
    modifier = Modifier.fillMaxWidth().testTag("agent_step_${step.id}"),
  ) {
    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          NeonBadge(text = tierLabel, color = tierColor)
          NeonBadge(text = step.tool, color = ElectricPurple)
        }
        NeonBadge(text = step.status.name, color = statusColor)
      }

      Text(
        text = "${index + 1}. ${step.description}",
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
        color = TextPrimary,
      )

      val reason = if (language == AppLanguage.VI) step.policyReasonVi else step.policyReasonEn
      if (reason.isNotBlank()) {
        Text(text = reason, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      }

      val previewText = when {
        !step.diffPreview.isNullOrBlank() -> step.diffPreview
        (step.requiresPreview || step.effectiveTier == PolicyTier.T1_WORKSPACE_WRITE) && step.tool == "workspace_file_write" -> {
          val path = step.params["path"].orEmpty()
          val content = step.params["content"].orEmpty().take(400)
          "--- a/$path\n+++ b/$path\n+$content"
        }
        else -> null
      }
      if (!previewText.isNullOrBlank()) {
        Surface(
          color = ObsidianBg,
          shape = RoundedCornerShape(8.dp),
          border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f)),
          modifier = Modifier.fillMaxWidth().testTag("agent_diff_preview_${step.id}"),
        ) {
          Text(
            text = previewText.take(600),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = NeonCyan,
            modifier = Modifier.padding(8.dp),
          )
        }
      }

      if (step.stdout.isNotBlank()) {
        Surface(
          color = ObsidianBg,
          shape = RoundedCornerShape(8.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = step.stdout.take(500),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = TextSecondary,
            modifier = Modifier.padding(8.dp),
          )
        }
      }

      if (step.verificationNote.isNotBlank()) {
        Text(
          text = buildString {
            append(if (step.verified) "✓ " else "• ")
            append(step.verificationNote)
            if (step.exitCode != null) append(" (exit=${step.exitCode}, ${step.durationMs}ms)")
          },
          style = MaterialTheme.typography.labelSmall,
          color = if (step.verified) EmeraldSuccess else TextMuted,
        )
      }

      val canAct = !planAborted && !isExecuting && step.status != AgentStepStatus.VERIFIED &&
        step.status != AgentStepStatus.FAILED && step.status != AgentStepStatus.SKIPPED
      if (canAct) {
        when {
          step.effectiveTier == PolicyTier.T3_BLOCKED ||
            step.requiresStrongConfirm ||
            step.status == AgentStepStatus.AWAITING_STRONG_CONFIRM ||
            step.status == AgentStepStatus.BLOCKED -> {
            Button(
              onClick = onRequestT3StrongConfirm,
              colors = ButtonDefaults.buttonColors(containerColor = RoseDanger, contentColor = Color.White),
              modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).testTag("agent_strong_confirm_${step.id}"),
            ) {
              Icon(Icons.Filled.Fingerprint, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.agent_step_strong_confirm))
            }
          }
          step.requiresApproval ||
            step.status == AgentStepStatus.AWAITING_APPROVAL ||
            step.effectiveTier == PolicyTier.T2_APPROVAL_REQUIRED -> {
            Button(
              onClick = onRequestT2Approve,
              colors = ButtonDefaults.buttonColors(containerColor = AmberWarning, contentColor = ObsidianBg),
              modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).testTag("agent_approve_${step.id}"),
            ) {
              Icon(Icons.Filled.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.agent_step_approve))
            }
          }
          else -> {
            Button(
              onClick = onRunT0,
              colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = ObsidianBg),
              modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).testTag("agent_run_${step.id}"),
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.agent_step_run))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AgentT2ApprovalDialog(
  language: AppLanguage,
  step: AgentPlanStep,
  sessionTainted: Boolean,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    icon = { Icon(Icons.Filled.Security, contentDescription = null, tint = AmberWarning) },
    title = {
      Text(
        text = VuzStrings.t(language, "Duyệt bước thực thi (${step.effectiveTier.name})", "Approve Execution Step (${step.effectiveTier.name})"),
        color = TextPrimary,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(step.description, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
        Text(
          text = "Tool: ${step.tool}\nParams: ${step.params}",
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
          color = NeonCyan,
        )
        if (sessionTainted) {
          Text(
            text = stringResource(R.string.agent_session_tainted),
            style = MaterialTheme.typography.labelSmall,
            color = AmberWarning,
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        colors = ButtonDefaults.buttonColors(containerColor = AmberWarning, contentColor = ObsidianBg),
        modifier = Modifier.testTag("agent_t2_confirm_button"),
      ) {
        Text(stringResource(R.string.agent_step_approve))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(VuzStrings.t(language, "Hủy", "Cancel"))
      }
    },
  )
}

@Composable
private fun AgentT3StrongConfirmDialog(
  context: Context,
  language: AppLanguage,
  step: AgentPlanStep,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  val expectedCommand = remember(step) {
    step.params["command"]?.takeIf { it.isNotBlank() }
      ?: step.params["target"]?.takeIf { it.isNotBlank() }
      ?: "${step.tool}:${step.id}"
  }
  var typedInput by remember { mutableStateOf("") }
  var biometricVerified by remember { mutableStateOf(false) }
  var biometricStatus by remember { mutableStateOf<String?>(null) }

  val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
    BiometricManager.Authenticators.DEVICE_CREDENTIAL
  val canAuth = remember(context) {
    BiometricManager.from(context).canAuthenticate(authenticators)
  }
  val biometricRequired = canAuth == BiometricManager.BIOMETRIC_SUCCESS && context is FragmentActivity
  val commandMatches = typedInput.trim() == expectedCommand.trim()
  val canConfirm = commandMatches && (!biometricRequired || biometricVerified)

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = SurfaceDark,
    icon = { Icon(Icons.Filled.GppMaybe, contentDescription = null, tint = RoseDanger) },
    title = {
      Text(
        text = stringResource(R.string.agent_step_strong_confirm),
        color = RoseDanger,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = stringResource(R.string.agent_strong_confirm_hint),
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
        Surface(
          color = ObsidianBg,
          shape = RoundedCornerShape(8.dp),
          border = BorderStroke(1.dp, RoseDanger.copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = expectedCommand,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = RoseDanger,
            modifier = Modifier.padding(8.dp),
          )
        }
        OutlinedTextField(
          value = typedInput,
          onValueChange = { typedInput = it },
          singleLine = true,
          label = { Text(VuzStrings.t(language, "Nhập lại chính xác lệnh", "Re-enter exact command")) },
          modifier = Modifier.fillMaxWidth().testTag("agent_t3_reentry_input"),
        )
        if (biometricRequired) {
          OutlinedButton(
            onClick = {
              val activity = context as? FragmentActivity ?: return@OutlinedButton
              val executor = ContextCompat.getMainExecutor(activity)
              val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                  override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    biometricVerified = true
                    biometricStatus = VuzStrings.t(language, "Đã xác thực sinh trắc học.", "Biometric verified.")
                  }

                  override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    biometricVerified = false
                    biometricStatus = errString.toString()
                  }

                  override fun onAuthenticationFailed() {
                    biometricStatus = VuzStrings.t(language, "Xác thực sinh trắc học thất bại.", "Biometric verification failed.")
                  }
                },
              )
              val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(VuzStrings.t(language, "Xác nhận sinh trắc học mức T3", "Tier T3 Biometric Confirmation"))
                .setSubtitle(expectedCommand)
                .setAllowedAuthenticators(authenticators)
                .build()
              prompt.authenticate(info)
            },
            modifier = Modifier.fillMaxWidth().testTag("agent_t3_biometric_button"),
          ) {
            Icon(
              imageVector = if (biometricVerified) Icons.Filled.VerifiedUser else Icons.Filled.Fingerprint,
              contentDescription = null,
              tint = if (biometricVerified) EmeraldSuccess else NeonCyan,
              modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
              text = if (biometricVerified) {
                VuzStrings.t(language, "Đã xác thực sinh trắc học", "Biometric Verified")
              } else {
                VuzStrings.t(language, "Xác thực sinh trắc học", "Authenticate Biometric")
              },
              color = if (biometricVerified) EmeraldSuccess else NeonCyan,
            )
          }
          biometricStatus?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = if (biometricVerified) EmeraldSuccess else AmberWarning)
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        enabled = canConfirm,
        colors = ButtonDefaults.buttonColors(containerColor = RoseDanger, contentColor = Color.White),
        modifier = Modifier.testTag("agent_t3_confirm_button"),
      ) {
        Text(stringResource(R.string.agent_step_strong_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(VuzStrings.t(language, "Hủy", "Cancel"))
      }
    },
  )
}
