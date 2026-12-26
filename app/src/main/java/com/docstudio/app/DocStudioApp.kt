package com.docstudio.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.data.RecentFilesStore
import com.docstudio.app.storage.FileUtils
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class DocStudioApp : Application() {

    override fun onCreate() {
        super.onCreate()
        AppPrefs.init(this)
        RecentFilesStore.init(this)
        AppCompatDelegate.setDefaultNightMode(AppPrefs.nightMode)
        DynamicColors.applyToActivitiesIfAvailable(
            this,
            DynamicColorsOptions.Builder()
                .setPrecondition { _, _ -> AppPrefs.dynamicColor }
                .build()
        )
        PDFBoxResourceLoader.init(applicationContext)
        Thread { FileUtils.deleteStaleWorkFiles(this) }.start()
    }
}
