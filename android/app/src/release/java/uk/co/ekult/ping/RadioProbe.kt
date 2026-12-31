package uk.co.ekult.ping

import android.content.Context
import java.io.File

/** The trial of src/debug is not in the release. It only deletes what a debug build may have left. */
class RadioProbe(private val context: Context) {
    fun start() {
        File(context.filesDir, "radio").deleteRecursively()
    }

    fun stop() = Unit
    fun sample(seen: Seen, newSteps: Long?, fix: Fix?) = Unit
}
