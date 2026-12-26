package com.paperzo.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.paperzo.app.data.AppPrefs
import com.paperzo.app.data.RecentFilesStore
import com.paperzo.app.storage.FileUtils
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class PaperzoApp : Application() {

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
