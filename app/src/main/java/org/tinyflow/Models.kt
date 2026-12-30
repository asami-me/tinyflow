// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal data class ModelFile(val name: String, val bytes: Long, val sha256: String)

internal data class Pack(val root: File, val language: Language) {
    val asr = File(root, language.model.name)
    val vad = File(root, Models.vad.name)
    val para = File(root, Models.para.name)
    val ready get() = listOf(asr, vad, para).all { it.isFile && it.length() > 0 }
}

internal data class ImportState(val language: Language, val percent: Int, val error: String? = null)

internal object Models {
    // Pinned Hugging Face revision. Language packs are never bundled or fetched by the app: TinyFlow has no
    // INTERNET permission. Packs are downloaded in a browser and imported through the system file picker.
    const val REV = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
    // Small runtime models bundled in the APK (raw assets, verified against these pinned SHA-256 values).
    val vad = ModelFile("silero_vad.onnx", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31")
    val para = ModelFile("tinypar.tpar", 809036, "0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9")
    val current = MutableStateFlow<Language?>(null)
    val importing = MutableStateFlow<ImportState?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun packFile(language: Language): String = language.model.name + ".gz"

    fun downloadUrl(language: Language): String =
        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/$REV/models/${packFile(language)}"

    fun selected(context: Context): Language {
        val code = context.getSharedPreferences("models", Context.MODE_PRIVATE).getString("language", "en")
        return Language.entries.firstOrNull { it.code == code } ?: Language.EN
    }

    fun select(context: Context, language: Language) {
        context.getSharedPreferences("models", Context.MODE_PRIVATE).edit { putString("language", language.code) }
        current.value = language
        importing.value = null
    }

    fun pack(context: Context, language: Language = selected(context)) =
        Pack(File(context.noBackupFilesDir, "models/$REV"), language)

    fun import(context: Context, language: Language, uri: Uri) {
        val app = context.applicationContext
        if (importing.value?.let { it.error == null } == true) return
        val pack = pack(app, language)
        if (pack.ready) {
            select(app, language)
            return
        }
        val initial = ImportState(language, 0)
        importing.value = initial
        scope.launch {
            try {
                install(pack, runtime = { part -> app.assets.open("models/${part.name}") },
                    packInput = { app.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file") }
                ) { importing.value = initial.copy(percent = it) }
                withContext(Dispatchers.Main) { select(app, language) }
            } catch (e: IOException) {
                importing.value = initial.copy(error = "Import failed. Pick the downloaded ${packFile(language)} file and try again.")
            } catch (e: SecurityException) {
                importing.value = initial.copy(error = "Could not read that file. Choose ${packFile(language)} from Downloads and try again.")
            }
        }
    }

    /** Verifies the small runtime models bundled in the APK and unpacks one imported language pack. */
    @Synchronized
    internal fun install(pack: Pack, runtime: (ModelFile) -> InputStream, packInput: () -> InputStream,
                         progress: (Int) -> Unit = {}) {
        pack.root.mkdirs()
        val runtimeParts = listOf(vad, para).filter { File(pack.root, it.name).length() == 0L }
        val asrParts = if (pack.asr.length() == 0L) listOf(pack.language.model) else emptyList()
        val total = runtimeParts.sumOf { it.bytes } + asrParts.sumOf { it.bytes }
        if (total == 0L) {
            progress(100)
            return
        }
        var done = 0L
        for (part in runtimeParts) {
            done = copyVerified(part, runtime(part), File(pack.root, part.name), done, total, progress)
        }
        for (part in asrParts) {
            done = fetch(part, packInput(), pack.asr, done, total, progress)
        }
        progress(100)
    }

    /** Copies a bundled asset straight to private storage after checking its size and SHA-256. */
    private fun copyVerified(part: ModelFile, input: InputStream, destination: File, done: Long, total: Long,
                             progress: (Int) -> Unit): Long {
        val partial = File(destination.parentFile, part.name + ".part")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            var read = 0L
            DigestInputStream(input.buffered(), hash).use { source ->
                partial.outputStream().buffered().use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = source.read(buf)
                        if (n < 0) break
                        read += n
                        if (read > part.bytes) throw IOException("Unexpected file size")
                        out.write(buf, 0, n)
                        progress((((done + read) * 99) / total).toInt())
                    }
                }
            }
            if (read != part.bytes) throw IOException("Incomplete file")
            if (hash.digest().joinToString("") { "%02x".format(it) } != part.sha256)
                throw IOException("Model checksum mismatch")
            if (!partial.renameTo(destination)) throw IOException("Cannot install model")
            return done + part.bytes
        } finally {
            partial.delete()
        }
    }

    private fun fetch(part: ModelFile, input: InputStream, destination: File, done: Long, total: Long,
                      progress: (Int) -> Unit): Long {
        val archive = File(destination.parentFile, part.name + ".gz.part")
        val output = File(destination.parentFile, part.name + ".part")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            var read = 0L
            DigestInputStream(input.buffered(), hash).use { source ->
                archive.outputStream().buffered().use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = source.read(buf)
                        if (n < 0) break
                        read += n
                        if (read > part.bytes) throw IOException("Unexpected download size")
                        out.write(buf, 0, n)
                        progress((((done + read) * 99) / total).toInt())
                    }
                }
            }
            if (read != part.bytes) throw IOException("Incomplete file")
            unpack(archive, output, destination, hash.digest(), part.sha256)
            return done + part.bytes
        } finally {
            archive.delete()
            output.delete()
        }
    }

    internal fun unpack(archive: File, output: File, destination: File, digest: ByteArray, expected: String) {
        if (digest.joinToString("") { "%02x".format(it) } != expected) throw IOException("Model checksum mismatch")
        archive.inputStream().buffered().use { compressed ->
            GZIPInputStream(compressed).use { gzip ->
                output.outputStream().buffered().use { gzip.copyTo(it, 65536) }
            }
        }
        if (output.length() == 0L || !output.renameTo(destination)) throw IOException("Cannot install model")
    }
}
