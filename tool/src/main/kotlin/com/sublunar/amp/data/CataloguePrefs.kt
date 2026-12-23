package com.sublunar.amp.data

import com.sublunar.amp.App
import com.sublunar.amp.log.Log
import com.sublunar.amp.log.logName
import com.sublunar.amp.source.serverJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

/** View and sort preferences for the catalogue lists, keyed by page. */
object CataloguePrefs {
    private var file: File? = null
    private val writing = Mutex()
    private val state = MutableStateFlow<Map<String, String>>(emptyMap())

    val values: StateFlow<Map<String, String>> = state

    /** Read once at start: a few lines, so the first page shows its choices. */
    fun attach(filesDir: File) {
        file = File(filesDir, "ebb-choices.json")
        state.value = runCatching {
            file?.takeIf { it.exists() }?.readText()?.let { serverJson.decodeFromString(SERIALIZER, it) }
        }.onFailure { Log.w("AmpLife", "Ebb choices unread: ${it.logName()}") }.getOrNull().orEmpty()
    }

    fun set(key: String, value: String) {
        state.update { it + (key to value) }
        App.scope.launch(Dispatchers.IO) {
            writing.withLock {
                runCatching { file?.writeText(serverJson.encodeToString(SERIALIZER, state.value)) }
                    .onFailure { Log.w("AmpLife", "Ebb choices not kept: ${it.logName()}") }
            }
        }
    }

    private val SERIALIZER = MapSerializer(String.serializer(), String.serializer())
}
