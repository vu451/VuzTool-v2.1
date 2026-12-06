package com.example

import com.example.security.Ed25519Verifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LicenseHardeningStage0Test {

  @Test
  fun verifySignedEnvelope_rejectsTamperedSignature() {
    val pubHex = "a521e13af21f609623aff034d6d6e57bb06de29be27484b8646beaad0130a696"
    val fakePayloadB64 = "eyJwbGFuX2NvZGUiOiJNT05USExZIn0"
    val fakeSigB64 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    val res = Ed25519Verifier.verifySignedEnvelope(
      payloadB64 = fakePayloadB64,
      signatureB64 = fakeSigB64,
      publicKeyHex = pubHex,
      maxSeenClockMs = 0L,
      currentDeviceHash = "abc",
      nowMs = 1_700_000_000_000L,
    )
    assertFalse(res.valid)
    assertEquals("FREE", res.planCode)
  }

  @Test
  fun verifySignedEnvelope_rejectsInvalidPublicKeyLength() {
    val res = Ed25519Verifier.verifySignedEnvelope(
      payloadB64 = "e30",
      signatureB64 = "AA",
      publicKeyHex = "1234",
      maxSeenClockMs = 0L,
    )
    assertFalse(res.valid)
  }
}
