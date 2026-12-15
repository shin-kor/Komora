package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object AtoonDiagnostics {
    private val mutable = MutableStateFlow("")
    val log = mutable.asStateFlow()

    @Synchronized
    fun add(message: String) {
        if (message.startsWith("Image cache hit:") || message.startsWith("Cover displayed:")) return
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        mutable.value = (mutable.value + "[$time] $message\n").takeLast(40000)
    }

    @Synchronized
    fun clear() { mutable.value = "" }
}
