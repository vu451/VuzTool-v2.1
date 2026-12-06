package com.example

import com.example.security.CryptoVault
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoVaultStage0Test {

  @Test
  fun hashPassword_usesScryptAndVerifiesCorrectly() {
    val hash = CryptoVault.hashPassword("Vuz@2026Strong!")
    assertTrue(hash.startsWith("scrypt\$16384\$8\$1\$"))
    assertFalse(CryptoVault.needsPasswordRehash(hash))
    assertTrue(CryptoVault.verifyPassword("Vuz@2026Strong!", hash))
    assertFalse(CryptoVault.verifyPassword("WrongPassword1!", hash))
  }

  @Test
  fun legacyPbkdf2Hash_isFlaggedForRehashOnLogin() {
    // Known PBKDF2-SHA256 format from v2.0
    val legacyPrefix = "pbkdf2_sha256\$120000\$AAAAAAAAAAAAAAAAAAAAAA==\$BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB="
    assertTrue(CryptoVault.needsPasswordRehash(legacyPrefix))
  }

  @Test
  fun recoveryCode_supportsSaltedScryptAndLegacySha256() {
    val code = "RCV-AB12-CD34"
    val scryptHash = CryptoVault.hashRecoveryCode(code)
    assertTrue(scryptHash.startsWith("scrypt\$"))
    assertTrue(CryptoVault.verifyRecoveryCode("rcv-ab12-cd34", scryptHash))
    assertFalse(CryptoVault.verifyRecoveryCode("RCV-0000-0000", scryptHash))

    val legacySha = CryptoVault.sha256Hex(code)
    assertTrue(CryptoVault.verifyRecoveryCode(code, legacySha))
  }
}
