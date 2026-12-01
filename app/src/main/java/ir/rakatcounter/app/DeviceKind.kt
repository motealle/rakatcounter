package ir.rakatcounter.app

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

internal fun Context.isWearable(): Boolean =
    packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH) ||
        getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_WATCH

internal fun Context.hasPrayerCamera(): Boolean =
    packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)
