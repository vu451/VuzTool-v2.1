package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AiKeyConfigEntity
import com.example.data.local.AiPromptPresetEntity
import com.example.data.local.PersonalNoteEntity
import com.example.data.local.PersonalTodoEntity
import com.example.data.local.VaultEntryEntity
import com.example.data.local.VuzDatabase
import com.example.data.repo.E2EBackupManager
import com.example.security.Argon2ParamsSpec
import com.example.security.CryptoVault
import com.example.security.E2EBackupCrypto
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.AEADBadTagException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class E2EBackupTest {

  private lateinit var sourceDb: VuzDatabase
  private lateinit var targetDb: VuzDatabase

  private val fastArgon2ForTest = Argon2ParamsSpec(memoryKiB = 2048, iterations = 1, parallelism = 1)

  @Before
  fun setUp() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    sourceDb = Room.inMemoryDatabaseBuilder(ctx, VuzDatabase::class.java).allowMainThreadQueries().build()
    targetDb = Room.inMemoryDatabaseBuilder(ctx, VuzDatabase::class.java).allowMainThreadQueries().build()
  }

  @After
  fun tearDown() {
    sourceDb.close()
    targetDb.close()
  }

  @Test
  fun roundTripExportImport_restoresDataAndExcludesApiKeysByDefault() = runBlocking {
    sourceDb.vaultDao().upsert(
      VaultEntryEntity(
        id = "v1",
        ownerKey = "alice",
        title = "GitHub",
        username = "alice@dev",
        encryptedSecret = CryptoVault.encryptSecret("ghp_super_secret_123"),
        category = "APP",
      )
    )
    sourceDb.personalDao().upsertNote(
      PersonalNoteEntity(id = "n1", ownerKey = "alice", title = "Key Note", content = "Hello World")
    )
    sourceDb.personalDao().upsertTodo(
      PersonalTodoEntity(id = "t1", ownerKey = "alice", title = "Ship Batch 1")
    )
    sourceDb.aiDao().upsertPromptPreset(
      AiPromptPresetEntity(id = 10L, nameVi = "Custom", nameEn = "Custom", systemPrompt = "Be concise", isCustom = true)
    )
    sourceDb.aiDao().upsertConfig(
      AiKeyConfigEntity(
        providerId = "openai",
        encryptedApiKey = CryptoVault.encryptSecret("sk-live-secret-999"),
        keyMask = "sk-l••••999",
        baseUrl = "https://api.openai.com/v1",
        selectedModel = "gpt-4o-mini",
      )
    )
    targetDb.aiDao().upsertConfig(
      AiKeyConfigEntity(
        providerId = "openai",
        encryptedApiKey = "",
        keyMask = "",
        baseUrl = "https://api.openai.com/v1",
        selectedModel = "gpt-4o-mini",
      )
    )

    val exportMgr = E2EBackupManager(sourceDb)
    val importMgr = E2EBackupManager(targetDb)

    // 1. Default export (includeApiKeys = false)
    val archiveNoKeys = exportMgr.exportArchive(
      ownerKey = "alice",
      actor = "alice",
      password = "StrongPassword!123",
      includeApiKeys = false,
      argon2Params = fastArgon2ForTest,
    ).getOrThrow()

    val summaryNoKeys = importMgr.importArchive("alice", "alice", archiveNoKeys, "StrongPassword!123").getOrThrow()
    assertEquals(1, summaryNoKeys.vaultCount)
    assertEquals(1, summaryNoKeys.notesCount)
    assertEquals(1, summaryNoKeys.todosCount)
    assertEquals(1, summaryNoKeys.presetsCount)
    assertEquals(0, summaryNoKeys.apiKeysCount)

    val restoredVault = targetDb.vaultDao().find("v1")!!
    assertEquals("ghp_super_secret_123", CryptoVault.decryptSecret(restoredVault.encryptedSecret))
    assertEquals("Hello World", targetDb.personalDao().findNote("n1")!!.content)
    assertEquals("Ship Batch 1", targetDb.personalDao().findTodo("t1")!!.title)
    assertEquals("", targetDb.aiDao().findConfig("openai")!!.encryptedApiKey)

    // 2. Opt-in export (includeApiKeys = true)
    val archiveWithKeys = exportMgr.exportArchive(
      ownerKey = "alice",
      actor = "alice",
      password = "StrongPassword!123",
      includeApiKeys = true,
      argon2Params = fastArgon2ForTest,
    ).getOrThrow()

    val summaryWithKeys = importMgr.importArchive("alice", "alice", archiveWithKeys, "StrongPassword!123").getOrThrow()
    assertEquals(1, summaryWithKeys.apiKeysCount)
    assertEquals("sk-live-secret-999", CryptoVault.decryptSecret(targetDb.aiDao().findConfig("openai")!!.encryptedApiKey))
  }

  @Test
  fun wrongPasswordOrTamperedCiphertextOrAad_strictlyFails() {
    val envelope = E2EBackupCrypto.encrypt("""{"hello":"world"}""", "CorrectPass#123", fastArgon2ForTest)

    // Wrong password -> AEADBadTagException
    try {
      E2EBackupCrypto.decrypt(envelope, "WrongPass#123")
      fail("Expected AEADBadTagException for wrong password")
    } catch (_: AEADBadTagException) {
      // expected
    }

    // Tampered ciphertext -> AEADBadTagException
    val tamperedCt = JSONObject(envelope).apply {
      val ct = getString("ciphertext")
      val flipped = (if (ct.first() == 'A') 'B' else 'A') + ct.drop(1)
      put("ciphertext", flipped)
    }.toString()
    try {
      E2EBackupCrypto.decrypt(tamperedCt, "CorrectPass#123")
      fail("Expected AEADBadTagException for tampered ciphertext")
    } catch (_: AEADBadTagException) {
      // expected
    }

    // Tampered AAD header param (iterations) -> AEADBadTagException
    val tamperedAad = JSONObject(envelope).apply {
      put("iterations", 2)
    }.toString()
    try {
      E2EBackupCrypto.decrypt(tamperedAad, "CorrectPass#123")
      fail("Expected AEADBadTagException for tampered AAD header")
    } catch (_: AEADBadTagException) {
      // expected
    }
  }
}
