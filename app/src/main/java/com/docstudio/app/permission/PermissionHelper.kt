package com.docstudio.app.permission

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Picking files uses the system photo picker and Storage Access Framework, which grant access per
 * file without any runtime permission. The only permission left is legacy write access, needed to
 * save into public Documents/Pictures folders on Android 9 and older.
 */
object PermissionHelper {

    fun needsLegacyWrite(): Boolean = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P

    fun hasLegacyWrite(context: Context): Boolean =
        !needsLegacyWrite() ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED

    fun appSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun allEssentialGranted(context: Context): Boolean = hasLegacyWrite(context)
}
