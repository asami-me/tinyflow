// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import java.io.File

/**
 * Crash sentinel tightly scoped to native model loading. A process that dies while loading model A leaves an
 * active marker; the next load promotes it into the per-model blocked set, so loading a different pack B
 * cannot silently unblock A.
 */
internal object EngineGuard {
    private const val ACTIVE = "engine_loading"
    private const val BLOCKED = "engine_blocked"
    const val MESSAGE = "Speech engine paused after a crash. Open Change → Packs → Reset speech engine."

    private fun activeFile(context: Context) = File(context.noBackupFilesDir, ACTIVE)
    private fun blockedFile(context: Context) = File(context.noBackupFilesDir, BLOCKED)

    private fun readBlocked(context: Context): MutableSet<String> = runCatching {
        blockedFile(context).takeIf { it.isFile }?.readLines()
            ?.map { it.trim() }?.filter { it.isNotEmpty() }?.toMutableSet() ?: mutableSetOf()
    }.getOrDefault(mutableSetOf())

    private fun writeBlocked(context: Context, names: Set<String>) {
        runCatching {
            val file = blockedFile(context)
            if (names.isEmpty()) file.delete()
            else {
                file.parentFile?.mkdirs()
                file.writeText(names.joinToString("\n"))
            }
        }
    }

    private fun activeName(context: Context): String? = runCatching {
        activeFile(context).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun loading(context: Context, model: ModelFile) {
        runCatching {
            val file = activeFile(context)
            file.parentFile?.mkdirs()
            val previous = activeName(context)
            if (previous != null && previous != model.name) {
                val blocked = readBlocked(context)
                blocked.add(previous)
                writeBlocked(context, blocked)
            }
            file.writeText(model.name)
        }
    }

    /** Clears the active load marker only after the engine loaded successfully. */
    fun success(context: Context) {
        runCatching { activeFile(context).delete() }
    }

    fun reset(context: Context) {
        runCatching {
            activeFile(context).delete()
            blockedFile(context).delete()
        }
    }

    fun blocked(context: Context, model: ModelFile): Boolean =
        activeName(context) == model.name || model.name in readBlocked(context)

    fun blockedName(context: Context): String? = runCatching {
        val names = readBlocked(context).toMutableList()
        activeName(context)?.let { if (it !in names) names.add(0, it) }
        names.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }.getOrNull()
}
