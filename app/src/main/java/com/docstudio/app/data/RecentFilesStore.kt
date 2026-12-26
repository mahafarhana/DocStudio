package com.docstudio.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class RecentFile(
    val uri: String,
    val name: String,
    val mime: String,
    val size: Long,
    val savedAt: Long,
    val location: String
) {
    val kind: FileKind get() = FileKind.of(mime)
}

object RecentFilesStore {
    private const val FILE = "docstudio_recents"
    private const val KEY = "recent_files"
    private const val MAX_ITEMS = 300

    private lateinit var sp: SharedPreferences
    private val _files = MutableStateFlow<List<RecentFile>>(emptyList())
    val files: StateFlow<List<RecentFile>> = _files.asStateFlow()

    fun init(context: Context) {
        sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        _files.value = load()
    }

    @Synchronized
    fun add(items: List<RecentFile>) {
        val incoming = items.map { it.uri }.toSet()
        persist((items + _files.value.filterNot { it.uri in incoming }).take(MAX_ITEMS))
    }

    @Synchronized
    fun remove(uri: String) {
        persist(_files.value.filterNot { it.uri == uri })
    }

    @Synchronized
    fun clear() {
        persist(emptyList())
    }

    private fun persist(list: List<RecentFile>) {
        _files.value = list
        val array = JSONArray()
        list.forEach { file ->
            array.put(
                JSONObject()
                    .put("uri", file.uri)
                    .put("name", file.name)
                    .put("mime", file.mime)
                    .put("size", file.size)
                    .put("savedAt", file.savedAt)
                    .put("location", file.location)
            )
        }
        sp.edit { putString(KEY, array.toString()) }
    }

    private fun load(): List<RecentFile> {
        val raw = sp.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { index ->
                val o = array.getJSONObject(index)
                RecentFile(
                    uri = o.getString("uri"),
                    name = o.getString("name"),
                    mime = o.getString("mime"),
                    size = o.optLong("size"),
                    savedAt = o.optLong("savedAt"),
                    location = o.optString("location")
                )
            }
        }.getOrDefault(emptyList())
    }
}
