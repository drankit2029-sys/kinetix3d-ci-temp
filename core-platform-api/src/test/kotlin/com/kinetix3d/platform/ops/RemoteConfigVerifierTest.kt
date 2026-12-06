package com.kinetix3d.platform.ops

import com.kinetix3d.model.RemoteKillSwitchConfig
import java.io.File
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteConfigVerifierTest {
    private val primary = newP256KeyPair()
    private val backup = newP256KeyPair()
    private val verifier =
        RemoteConfigVerifier(
            publicKeys =
                mapOf(
                    PRIMARY_KEY_ID to spkiB64(primary),
                    BACKUP_KEY_ID to spkiB64(backup),
                ),
        )

    // ---- helpers ---------------------------------------------------------

    private fun newP256KeyPair(): KeyPair =
        KeyPairGenerator
            .getInstance("EC")
            .apply { initialize(ECGenParameterSpec("secp256r1")) }
            .generateKeyPair()

    private fun spkiB64(keyPair: KeyPair): String = Base64.getEncoder().encodeToString(keyPair.public.encoded)

    private fun payloadJson(
        configVersion: Int = 1,
        expiresAtEpochSec: Long = Long.MAX_VALUE,
        disableFilament3d: Boolean = false,
        disableHdrToneMap: Boolean = false,
        maxHwDecodersOverride: Int? = null,
    ): String =
        buildString {
            append("{")
            append("\"configVersion\":$configVersion,")
            append("\"expiresAtEpochSec\":$expiresAtEpochSec,")
            append("\"disableFilament3d\":$disableFilament3d,")
            append("\"disableHdrToneMap\":$disableHdrToneMap")
            if (maxHwDecodersOverride != null) {
                append(",\"maxHwDecodersOverride\":$maxHwDecodersOverride")
            }
            append("}")
        }

    private fun envelope(
        keyId: String,
        payload: String,
        signingKey: PrivateKey,
    ): ByteArray {
        val payloadB64 = Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8))
        val signature =
            Signature
                .getInstance("SHA256withECDSA")
                .run {
                    initSign(signingKey)
                    update(payloadB64.toByteArray(Charsets.UTF_8))
                    sign()
                }
        val signatureB64 = Base64.getEncoder().encodeToString(signature)
        return """{"keyId":"$keyId","signatureB64":"$signatureB64","payloadB64":"$payloadB64"}"""
            .toByteArray(Charsets.UTF_8)
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("kinetix-remote-config").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- verifier --------------------------------------------------------

    @Test
    fun acceptsValidPrimaryAndBackupSignatures() {
        val primaryResult =
            verifier.verify(envelope(PRIMARY_KEY_ID, payloadJson(), primary.private), nowEpochSec = 100)
        val primaryValid = assertIs<VerifyResult.Valid>(primaryResult)
        assertEquals(PRIMARY_KEY_ID, primaryValid.keyId)

        val backupResult =
            verifier.verify(envelope(BACKUP_KEY_ID, payloadJson(configVersion = 2), backup.private), 100)
        val backupValid = assertIs<VerifyResult.Valid>(backupResult)
        assertEquals(BACKUP_KEY_ID, backupValid.keyId)
        assertEquals(2, backupValid.config.configVersion)
    }

    @Test
    fun decodesAllConfigFields() {
        val payload =
            """
            {"configVersion":7,"expiresAtEpochSec":9999,"disableFilament3d":true,
             "disableGlslSandbox":true,"disableProxyWorker":true,"disableHdrToneMap":true,
             "disableEgl15Sync":true,"maxHwDecodersOverride":3,"minSupportedVersionCode":4}
            """.trimIndent()
        val result = verifier.verify(envelope(PRIMARY_KEY_ID, payload, primary.private), nowEpochSec = 100)
        val valid = assertIs<VerifyResult.Valid>(result)
        assertEquals(
            RemoteKillSwitchConfig(
                configVersion = 7,
                expiresAtEpochSec = 9999L,
                disableFilament3d = true,
                disableGlslSandbox = true,
                disableProxyWorker = true,
                disableHdrToneMap = true,
                disableEgl15Sync = true,
                maxHwDecodersOverride = 3,
                minSupportedVersionCode = 4,
            ),
            valid.config,
        )
    }

    @Test
    fun rejectsTamperedPayload() {
        val signed = envelope(PRIMARY_KEY_ID, payloadJson(configVersion = 1), primary.private)
        val tampered =
            String(signed)
                .replaceFirst(
                    Regex("\"payloadB64\":\"[^\"]+\""),
                    "\"payloadB64\":\"" +
                        Base64.getEncoder().encodeToString(payloadJson(configVersion = 2).toByteArray()) +
                        "\"",
                ).toByteArray()
        val result = verifier.verify(tampered, nowEpochSec = 100)
        assertIs<VerifyResult.Rejected>(result)
    }

    @Test
    fun rejectsUnknownKeyId() {
        val result = verifier.verify(envelope("k9", payloadJson(), primary.private), nowEpochSec = 100)
        val rejected = assertIs<VerifyResult.Rejected>(result)
        assertTrue(rejected.reason.contains("keyId"))
    }

    @Test
    fun rejectsOversizedEnvelope() {
        val result = verifier.verify(ByteArray(MAX_CONFIG_BYTES + 1) { ' '.code.toByte() }, nowEpochSec = 100)
        val rejected = assertIs<VerifyResult.Rejected>(result)
        assertTrue(rejected.reason.contains("8192"))
    }

    @Test
    fun rejectsMalformedJson() {
        assertIs<VerifyResult.Rejected>(verifier.verify("{not json".toByteArray(), nowEpochSec = 100))
    }

    @Test
    fun rejectsRollbackBelowCurrentAppliedVersion() {
        val result =
            verifier.verify(
                envelope(PRIMARY_KEY_ID, payloadJson(configVersion = 4), primary.private),
                nowEpochSec = 100,
                currentAppliedVersion = 5,
            )
        val rejected = assertIs<VerifyResult.Rejected>(result)
        assertTrue(rejected.reason.contains("rollback"))
    }

    @Test
    fun acceptsEqualConfigVersion() {
        val result =
            verifier.verify(
                envelope(PRIMARY_KEY_ID, payloadJson(configVersion = 5), primary.private),
                nowEpochSec = 100,
                currentAppliedVersion = 5,
            )
        assertIs<VerifyResult.Valid>(result)
    }

    @Test
    fun returnsExpiredWhenTtlPassed() {
        val result =
            verifier.verify(
                envelope(PRIMARY_KEY_ID, payloadJson(configVersion = 3, expiresAtEpochSec = 1000), primary.private),
                nowEpochSec = 1001,
            )
        val expired = assertIs<VerifyResult.Expired>(result)
        assertEquals(3, expired.configVersion)
        assertEquals(1000L, expired.expiresAtEpochSec)
    }

    // ---- store -----------------------------------------------------------

    @Test
    fun storePersistsVerifiedPayloadAndLoadsItBack() {
        withTempDir { dir ->
            val file = File(dir, "nested/remote_config.json")
            val store = RemoteConfigStore(file, verifier)
            val result =
                store.ingestSignedJson(
                    envelope(
                        PRIMARY_KEY_ID,
                        payloadJson(configVersion = 5, maxHwDecodersOverride = 2),
                        primary.private,
                    ),
                    nowEpochSec = 100,
                )
            assertIs<VerifyResult.Valid>(result)
            assertTrue(file.isFile)
            assertFalse(File(dir, "nested/remote_config.json.tmp").exists())
            assertEquals(5, store.config.value.configVersion)

            val reloaded = RemoteConfigStore(file, verifier)
            val loaded = reloaded.loadCached(nowEpochSec = 200)
            assertEquals(5, loaded.configVersion)
            assertEquals(2, loaded.maxHwDecodersOverride)
            assertEquals(5, reloaded.config.value.configVersion)
        }
    }

    @Test
    fun storeFailsOpenOnMissingCorruptAndExpiredCache() {
        withTempDir { dir ->
            val file = File(dir, "remote_config.json")
            val store = RemoteConfigStore(file, verifier)
            assertEquals(RemoteKillSwitchConfig.DEFAULT, store.loadCached(nowEpochSec = 100))

            file.writeText("corrupt")
            assertEquals(RemoteKillSwitchConfig.DEFAULT, store.loadCached(nowEpochSec = 100))

            val expired =
                envelope(PRIMARY_KEY_ID, payloadJson(configVersion = 2, expiresAtEpochSec = 50), primary.private)
            file.writeBytes(expired)
            assertEquals(RemoteKillSwitchConfig.DEFAULT, store.loadCached(nowEpochSec = 100))
            assertEquals(RemoteKillSwitchConfig.DEFAULT, store.config.value)
        }
    }

    @Test
    fun storeRejectsRollbackIngest() {
        withTempDir { dir ->
            val file = File(dir, "remote_config.json")
            val store = RemoteConfigStore(file, verifier)
            store.ingestSignedJson(envelope(PRIMARY_KEY_ID, payloadJson(configVersion = 6), primary.private), 100)
            val result =
                store.ingestSignedJson(
                    envelope(PRIMARY_KEY_ID, payloadJson(configVersion = 5), primary.private),
                    100,
                )
            assertIs<VerifyResult.Rejected>(result)
            assertEquals(6, store.config.value.configVersion)
        }
    }

    @Test
    fun fetcherSeamHasNoNetworkImplementation() =
        kotlinx.coroutines.runBlocking {
            val fetcher = RemoteConfigFetcher { null }
            assertNull(fetcher.fetchLatest())
        }
}
