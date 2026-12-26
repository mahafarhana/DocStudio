package com.docstudio.app.data

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import com.docstudio.app.engine.PageSize
import com.docstudio.app.engine.ScanFilter

enum class SaveLocation { DEVICE, ASK }

enum class ImageFormat(val ext: String, val mime: String, val compress: Bitmap.CompressFormat) {
    JPG("jpg", Mime.JPG, Bitmap.CompressFormat.JPEG),
    PNG("png", Mime.PNG, Bitmap.CompressFormat.PNG)
}

object AppPrefs {
    private const val FILE = "docstudio_prefs"
    private const val K_NIGHT = "night_mode"
    private const val K_DYNAMIC = "dynamic_color"
    private const val K_SAVE_LOCATION = "save_location"
    private const val K_SHARE_AFTER = "share_after_save"
    private const val K_IMAGE_FORMAT = "image_format"
    private const val K_JPEG_QUALITY = "jpeg_quality"
    private const val K_PAGE_SIZE = "page_size"
    private const val K_OCR = "ocr_fallback"
    private const val K_SCAN_FILTER = "scan_filter"
    private const val K_ONBOARDING = "onboarding_done"
    private const val K_DRAFT_TITLE = "draft_title"
    private const val K_DRAFT_BODY = "draft_body"

    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    var nightMode: Int
        get() = sp.getInt(K_NIGHT, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        set(value) = sp.edit { putInt(K_NIGHT, value) }

    var dynamicColor: Boolean
        get() = sp.getBoolean(K_DYNAMIC, false)
        set(value) = sp.edit { putBoolean(K_DYNAMIC, value) }

    var saveLocation: SaveLocation
        get() = enumOrDefault(sp.getString(K_SAVE_LOCATION, null), SaveLocation.DEVICE)
        set(value) = sp.edit { putString(K_SAVE_LOCATION, value.name) }

    var shareAfterSave: Boolean
        get() = sp.getBoolean(K_SHARE_AFTER, false)
        set(value) = sp.edit { putBoolean(K_SHARE_AFTER, value) }

    var imageFormat: ImageFormat
        get() = enumOrDefault(sp.getString(K_IMAGE_FORMAT, null), ImageFormat.JPG)
        set(value) = sp.edit { putString(K_IMAGE_FORMAT, value.name) }

    var jpegQuality: Int
        get() = sp.getInt(K_JPEG_QUALITY, 90)
        set(value) = sp.edit { putInt(K_JPEG_QUALITY, value.coerceIn(50, 100)) }

    var pageSize: PageSize
        get() = enumOrDefault(sp.getString(K_PAGE_SIZE, null), PageSize.A4)
        set(value) = sp.edit { putString(K_PAGE_SIZE, value.name) }

    var scanFilter: ScanFilter
        get() = enumOrDefault(sp.getString(K_SCAN_FILTER, null), ScanFilter.MAGIC)
        set(value) = sp.edit { putString(K_SCAN_FILTER, value.name) }

    var ocrFallback: Boolean
        get() = sp.getBoolean(K_OCR, true)
        set(value) = sp.edit { putBoolean(K_OCR, value) }

    var onboardingDone: Boolean
        get() = sp.getBoolean(K_ONBOARDING, false)
        set(value) = sp.edit { putBoolean(K_ONBOARDING, value) }

    var draftTitle: String
        get() = sp.getString(K_DRAFT_TITLE, "").orEmpty()
        set(value) = sp.edit { putString(K_DRAFT_TITLE, value) }

    var draftBody: String
        get() = sp.getString(K_DRAFT_BODY, "").orEmpty()
        set(value) = sp.edit { putString(K_DRAFT_BODY, value) }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T =
        name?.let { value -> enumValues<T>().firstOrNull { it.name == value } } ?: default
}
