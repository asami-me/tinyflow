// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import java.io.File

/** Marker around native engine load and decode so a crash does not become a restart loop. */
internal object EngineGuard {
    private const val MARKER = "engine_loading"
    const val MESSAGE = "Speech engine paused after a crash. Open Change → Packs → Reset speech engine."

    private fun marker(context: Context) = File(context.noBackupFilesDir, MARKER)

    fun loading(context: Context, model: ModelFile) {
        runCatching {
            val file = marker(context)
            file.parentFile?.mkdirs()
            file.writeText(model.name)
        }
    }

    fun success(context: Context) {
        runCatching { marker(context).delete() }
    }

    fun reset(context: Context) = success(context)

    fun blocked(context: Context, model: ModelFile): Boolean =
        blockedName(context) == model.name

    fun blockedName(context: Context): String? = runCatching {
        marker(context).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
