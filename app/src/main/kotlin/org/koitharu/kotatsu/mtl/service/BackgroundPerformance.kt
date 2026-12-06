package org.koitharu.kotatsu.mtl.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * The one switch Android gives an app for a long background job.
 *
 * A foreground service keeps the process alive, but Doze and an OEM's own
 * freezer can still stop its network and park its threads. The battery
 * optimisation allow-list is the documented way out, and only the user can
 * grant it. The direct dialog is offered first; a ROM without it falls back to
 * the list of apps.
 */
object BackgroundPerformance {

    fun isUnrestricted(context: Context): Boolean {
        val power = context.getSystemService(PowerManager::class.java) ?: return true
        return runCatching { power.isIgnoringBatteryOptimizations(context.packageName) }
            .getOrDefault(false)
    }

    /** Opens the system dialog; returns false when no settings screen opened. */
    fun requestUnrestricted(context: Context): Boolean {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${context.packageName}"))
        if (context !is Activity) direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(direct) }.isSuccess) return true

        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        if (context !is Activity) fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(fallback) }.isSuccess
    }
}
