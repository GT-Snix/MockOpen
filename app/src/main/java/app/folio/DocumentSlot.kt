package app.folio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The one open [Document]. Putting a new one in, or clearing it, closes the one it replaces. */
class DocumentSlot {
    var doc by mutableStateOf<Document?>(null); private set

    fun put(new: Document) {
        val old = doc
        doc = new
        if (old !== new) old?.close()
    }

    fun clear() {
        val old = doc
        doc = null
        old?.close()
    }
}
