package com.example

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.VuzDatabase
import com.example.data.model.NoteCategory
import com.example.data.model.TodoPriority
import com.example.data.repo.VuzRepository
import com.example.security.ClipboardSafetyHelper
import com.example.security.DistributionChannel
import com.example.security.DistributionPolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage2SecurityComplianceTest {

  @Test
  fun distributionPolicy_separatesStoreAndDirectCapabilities() {
    assertEquals(DistributionChannel.STORE, DistributionPolicy.resolveChannel("store"))
    assertEquals(DistributionChannel.DIRECT, DistributionPolicy.resolveChannel("direct"))
    assertEquals(DistributionChannel.DIRECT, DistributionPolicy.resolveChannel("unknown"))
    assertFalse(DistributionPolicy.allowSelfOtaUpdatesFor(DistributionChannel.STORE))
    assertTrue(DistributionPolicy.allowSelfOtaUpdatesFor(DistributionChannel.DIRECT))
    assertFalse(DistributionPolicy.allowThirdPartyApkInstallersFor(DistributionChannel.STORE))
    assertTrue(DistributionPolicy.allowThirdPartyApkInstallersFor(DistributionChannel.DIRECT))
  }

  @Test
  fun clipboardSafetyHelper_marksSensitiveAndClearsImmediately() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    ClipboardSafetyHelper.copySensitive(context, "secret", "MySuperSecret!123", clearAfterMs = 30_000L)
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = cm.primaryClip
    assertNotNull(clip)
    assertEquals("MySuperSecret!123", clip!!.getItemAt(0).text.toString())
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      assertEquals(true, clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
    }

    ClipboardSafetyHelper.clearNow(context)
    val cleared = cm.primaryClip
    val textAfter = cleared?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
    assertTrue(textAfter.isEmpty())
  }

  @Test
  fun repository_deleteAccountAndAllData_wipesRoomByokBotAndPrefs() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = VuzRepository(context)
    repo.initialize()

    val reg = repo.registerFreeUser("compliance_tester", "StrongPass#2026").getOrThrow()
    val session = reg.first
    val ownerKey = "local:${session.username}"

    repo.prefs.setAiConsentAccepted(true)
    assertTrue(repo.prefs.settingsFlow.first().aiConsentAccepted)

    repo.byokStore.saveSecret("gemini", "AIzaTestKeyForDeletion123456")
    repo.botConnectorStore.saveTelegramConfig("123456:ABC-DEF", "-100123")
    repo.personalRepo.saveNote(ownerKey, null, "Secret Note", "Top secret body", NoteCategory.GENERAL, true, true)
    repo.personalRepo.saveTodo(ownerKey, null, "Todo item", "", TodoPriority.HIGH, 0L, 0L, "PERSONAL")
    repo.savePomodoroSession(ownerKey, "Deep work", 25, 5)
    repo.saveVaultEntry(ownerKey, null, "Bank", "user", "VaultSecret#99", "BANK", "", true)

    assertTrue(repo.byokStore.hasSecret("gemini"))
    assertEquals(1, repo.db.vaultDao().countForOwner(ownerKey))

    val res = repo.deleteAccountAndAllData(ownerKey, session, firebaseUser = null)
    assertTrue(res.isSuccess)

    assertFalse(repo.byokStore.hasSecret("gemini"))
    assertFalse(repo.botConnectorStore.getSummary().hasTelegramToken)
    assertFalse(repo.prefs.settingsFlow.first().aiConsentAccepted)
    assertEquals(0, repo.db.vaultDao().countForOwner(ownerKey))
    assertTrue(repo.db.personalDao().getAllNotesOnce(ownerKey).isEmpty())
    assertTrue(repo.db.personalDao().getAllTodosOnce(ownerKey).isEmpty())
    assertNull(repo.db.userDao().findById(session.userId))
  }
}
