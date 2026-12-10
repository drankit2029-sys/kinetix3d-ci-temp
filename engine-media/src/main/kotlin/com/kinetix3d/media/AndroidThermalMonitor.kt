/*
 * Kinetix3D Studio — :engine-media
 * Thin API 29+ bridge from PowerManager thermal status to
 * ThermalThrottlePolicy (TASK-007H; live listener added TASK-P0D §3.5).
 */

package com.kinetix3d.media

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.RequiresApi
import java.util.concurrent.CopyOnWriteArrayList

class AndroidThermalMonitor(
    context: Context,
) {
    private val appContext: Context = context.applicationContext

    @Volatile
    private var liveLevel: ThermalLevel? = null

    private val listeners = CopyOnWriteArrayList<(ThermalLevel) -> Unit>()

    @RequiresApi(Build.VERSION_CODES.Q)
    private val thermalListener =
        object : PowerManager.OnThermalStatusChangedListener {
            override fun onThermalStatusChanged(status: Int) {
                val level = ThermalThrottlePolicy.fromAndroidStatus(status)
                liveLevel = level
                listeners.forEach { it(level) }
            }
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private var listenerRegistered = false

    fun currentLevel(): ThermalLevel {
        liveLevel?.let { return it }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalLevel.NONE
        val pm = appContext.getSystemService(PowerManager::class.java) ?: return ThermalLevel.NONE
        return ThermalThrottlePolicy.fromAndroidStatus(pm.currentThermalStatus)
    }

    fun currentExportProfile(): ExportThermalProfile = ThermalThrottlePolicy.profileFor(currentLevel())

    /** Register a live thermal listener (API 29+); returns a handle to unregister in finally. */
    fun registerLiveListener(onLevel: (ThermalLevel) -> Unit): AutoCloseable {
        listeners.add(onLevel)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !listenerRegistered) {
            val pm = appContext.getSystemService(PowerManager::class.java)
            if (pm != null) {
                runCatching {
                    pm.addThermalStatusListener(
                        java.util.concurrent.Executor { command -> Handler(Looper.getMainLooper()).post(command) },
                        thermalListener,
                    )
                    listenerRegistered = true
                }
            }
        }
        liveLevel?.let(onLevel)
        return AutoCloseable {
            listeners.remove(onLevel)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                unregisterIfIdle()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun unregisterIfIdle() {
        if (listeners.isEmpty() && listenerRegistered) {
            val pm = appContext.getSystemService(PowerManager::class.java)
            runCatching { pm?.removeThermalStatusListener(thermalListener) }
            listenerRegistered = false
        }
    }
}
