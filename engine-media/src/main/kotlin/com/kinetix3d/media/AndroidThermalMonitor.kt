/*
 * Kinetix3D Studio — :engine-media
 * Thin API 29+ bridge from PowerManager thermal status to
 * [ThermalThrottlePolicy] (TASK-007H). Stores only the application context
 * (zero Activity context leak) and requires zero new permissions.
 */

package com.kinetix3d.media

import android.content.Context
import android.os.Build
import android.os.PowerManager

class AndroidThermalMonitor(
    context: Context,
) {
    private val appContext: Context = context.applicationContext

    fun currentLevel(): ThermalLevel {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalLevel.NONE
        val pm = appContext.getSystemService(PowerManager::class.java) ?: return ThermalLevel.NONE
        return ThermalThrottlePolicy.fromAndroidStatus(pm.currentThermalStatus)
    }

    fun currentExportProfile(): ExportThermalProfile = ThermalThrottlePolicy.profileFor(currentLevel())
}
