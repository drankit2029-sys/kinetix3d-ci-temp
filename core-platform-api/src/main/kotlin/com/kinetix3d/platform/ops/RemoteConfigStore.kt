/*
 * Kinetix3D Studio — core-platform-api
 * Persistence for the verified signed kill switch (Phase 7A ops).
 *
 * Deliberately takes a [File] instead of an Android Context so the whole
 * store is exercisable from pure-JVM tests; KinetixApplication passes
 * `File(noBackupFilesDir, "remote_config.json")`.
 */

package com.kinetix3d.platform.ops

import com.kinetix3d.model.RemoteKillSwitchConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Future network seam: no network call or permission is wired in Phase 7A. */
fun interface RemoteConfigFetcher {
    suspend fun fetchLatest(): ByteArray?
}

/**
 * Atomically persists verified remote_config.json payloads and exposes the
 * currently applied kill switch as a [StateFlow].
 *
 * Every failure is fail-open: a missing, corrupt or expired cache resolves to
 * [RemoteKillSwitchConfig.DEFAULT] and never throws into the caller.
 */
class RemoteConfigStore(
    private val file: File,
    private val verifier: RemoteConfigVerifier = RemoteConfigVerifier(),
) {
    private val mutableConfig = MutableStateFlow(RemoteKillSwitchConfig.DEFAULT)

    /** Currently applied config; starts at the fail-open default. */
    val config: StateFlow<RemoteKillSwitchConfig> = mutableConfig.asStateFlow()

    /**
     * Loads and verifies the cached payload at [nowEpochSec]. Returns DEFAULT
     * (and leaves the applied flow untouched) on missing/corrupt/expired cache.
     */
    fun loadCached(nowEpochSec: Long): RemoteKillSwitchConfig {
        val bytes =
            runCatching { file.takeIf { it.isFile }?.readBytes() }.getOrNull()
                ?: return RemoteKillSwitchConfig.DEFAULT
        return when (val result = verifier.verify(bytes, nowEpochSec, mutableConfig.value.configVersion)) {
            is VerifyResult.Valid -> {
                mutableConfig.value = result.config
                result.config
            }

            else -> {
                RemoteKillSwitchConfig.DEFAULT
            }
        }
    }

    /**
     * Verifies [rawBytes] against the currently applied config version and
     * persists them atomically on success.
     */
    fun ingestSignedJson(
        rawBytes: ByteArray,
        nowEpochSec: Long,
    ): VerifyResult {
        val result = verifier.verify(rawBytes, nowEpochSec, mutableConfig.value.configVersion)
        if (result is VerifyResult.Valid) {
            persistAtomically(rawBytes)
            mutableConfig.value = result.config
        }
        return result
    }

    private fun persistAtomically(bytes: ByteArray) {
        val parent = file.parentFile
        parent?.mkdirs()
        val tmp = File(parent, "${file.name}.tmp")
        try {
            FileOutputStream(tmp).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            try {
                if (!tmp.renameTo(file)) {
                    Files.move(
                        tmp.toPath(),
                        file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                }
            } catch (moveFailure: Throwable) {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (failure: Throwable) {
            tmp.delete()
        }
    }
}
