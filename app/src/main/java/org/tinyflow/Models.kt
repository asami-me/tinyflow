// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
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

internal data class InstalledPack(val name: String, val size: Long, val languages: List<Language>)

internal object Models {
    // Pinned Hugging Face revision. Language packs are never bundled or fetched by the app: TinyFlow has no
    // INTERNET permission. Packs are downloaded in a browser and imported through the system file picker.
    const val REV = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
    // Small runtime models bundled in the APK (raw assets, verified against these pinned SHA-256 values).
    val vad = ModelFile("silero_vad.onnx", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31")
    val para = ModelFile("tinypar.tpar", 809036, "0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9")
    val lid = ModelFile("tinylid.bin", 4443098, "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc")
    private val bundled = listOf(vad, para, lid)
    val current = MutableStateFlow<Language?>(null)
    val currentAuto = MutableStateFlow(false)
    val changes = MutableStateFlow(0)
    val importing = MutableStateFlow<ImportState?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun packFile(language: Language): String = language.model.name + ".gz"

    fun downloadUrl(language: Language): String =
        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/$REV/models/${packFile(language)}"

    private fun prefs(context: Context) = context.getSharedPreferences("models", Context.MODE_PRIVATE)

    fun selected(context: Context): Language {
        val code = prefs(context).getString("language", "en")
        return Language.entries.firstOrNull { it.code == code } ?: Language.EN
    }

    fun refresh(context: Context) {
        current.value = selected(context)
        currentAuto.value = prefs(context).getBoolean("auto", false)
    }

    fun isAuto(context: Context): Boolean = prefs(context).getBoolean("auto", false)

    /** True when the bubble has a usable language path, in fixed mode or with at least one ready auto pack. */
    fun isReady(context: Context): Boolean =
        if (isAuto(context)) autoLanguages(context).isNotEmpty() else pack(context).ready

    fun select(context: Context, language: Language) {
        val previous = selected(context)
        val prefs = prefs(context)
        val readyNew = pack(context, language).ready
        prefs.edit {
            putString("language", language.code)
            putBoolean("auto", false)
            val set = (prefs.getStringSet("auto_languages", emptySet()) ?: emptySet()).toMutableSet()
            if (pack(context, previous).ready) set.add(previous.code)
            if (readyNew) set.add(language.code)
            putStringSet("auto_languages", set)
        }
        current.value = language
        currentAuto.value = false
        importing.value = null
        changes.value++
    }

    /** Explicitly added auto-detect languages whose packs are installed. */
    fun autoSet(context: Context): List<Language> {
        val set = prefs(context).getStringSet("auto_languages", emptySet()) ?: emptySet()
        return Language.entries.filter { it.code in set && pack(context, it).ready }
    }

    /** Languages available to automatic detection, falling back to the selected ready pack. */
    fun autoLanguages(context: Context): List<Language> {
        val ready = autoSet(context)
        if (ready.isNotEmpty()) return ready
        val fallback = selected(context)
        return if (pack(context, fallback).ready) listOf(fallback) else emptyList()
    }

    /** True when at least two acoustically distinct ready languages are configured for TinyLID. */
    fun canAuto(context: Context): Boolean =
        autoSet(context).map { it.lidKey }.distinct().size >= 2

    fun setAuto(context: Context, on: Boolean) {
        val prefs = prefs(context)
        val readyAuto = autoSet(context)
        val effective = on && readyAuto.map { it.lidKey }.distinct().size >= 2
        if (effective) {
            val currentLanguage = selected(context)
            if (!pack(context, currentLanguage).ready) {
                val replacement = readyAuto.first()
                prefs.edit { putString("language", replacement.code) }
                current.value = replacement
            }
            importing.value = null
        }
        prefs.edit { putBoolean("auto", effective) }
        currentAuto.value = effective
        changes.value++
    }

    fun setAutoLanguage(context: Context, language: Language, on: Boolean) {
        val prefs = prefs(context)
        val set = (prefs.getStringSet("auto_languages", emptySet()) ?: emptySet()).toMutableSet()
        if (on) set.add(language.code) else set.remove(language.code)
        val distinct = Language.entries.filter { it.code in set && pack(context, it).ready }
            .map { it.lidKey }.distinct().size
        prefs.edit {
            putStringSet("auto_languages", set)
            if (distinct < 2 && isAuto(context)) putBoolean("auto", false)
        }
        if (distinct < 2) currentAuto.value = false
        changes.value++
    }

    fun installedPacks(context: Context): List<InstalledPack> {
        val root = pack(context).root
        return Language.entries.groupBy { it.model.name }.mapNotNull { (name, langs) ->
            val file = File(root, name)
            if (file.isFile && file.length() > 0) InstalledPack(name, file.length(), langs) else null
        }.sortedBy { it.name }
    }

    // SHA-256 of unpacked model files for packs that may have been installed before checksum sidecars existed.
    private val extractedHashes = mapOf(
        "ar.tzf" to "9d7104277ee5cb5e6e2b66ad135ea1eea841ea43b1eb4108227e1ad47bcfaf41",
        "en-ru-uk.tzf" to "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69",
    )

    private fun sha256(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                hash.update(buf, 0, n)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    /** True if the unpacked pack matches its recorded checksum, false on mismatch, null if none is known. */
    fun verifyPack(context: Context, name: String): Boolean? {
        if (Language.entries.none { it.model.name == name }) return false
        val file = File(pack(context).root, name)
        if (!file.isFile || file.length() == 0L) return false
        val sidecar = File(file.parentFile, "$name.sha256")
        val recorded = if (sidecar.isFile) sidecar.readText().trim().takeIf { it.isNotEmpty() } else null
        val expected = recorded ?: extractedHashes[name] ?: return null
        return sha256(file) == expected.lowercase()
    }

    @Synchronized
    fun deletePack(context: Context, name: String) {
        val app = context.applicationContext
        File(pack(app).root, name).delete()
        File(pack(app).root, "$name.sha256").delete()
        val prefs = prefs(app)
        val set = (prefs.getStringSet("auto_languages", emptySet()) ?: emptySet())
            .filter { code -> Language.entries.firstOrNull { it.code == code }?.let { pack(app, it).ready } == true }
            .toSet()
        val readyLangs = set.mapNotNull { code ->
            Language.entries.firstOrNull { it.code == code && pack(app, it).ready }
        }
        val canStayAuto = readyLangs.map { it.lidKey }.distinct().size >= 2
        var selected = selected(app)
        if (!pack(app, selected).ready) {
            selected = readyLangs.firstOrNull()
                ?: Language.entries.firstOrNull { pack(app, it).ready }
                ?: selected
        }
        prefs.edit {
            putStringSet("auto_languages", set)
            putString("language", selected.code)
            if (!canStayAuto) putBoolean("auto", false)
        }
        EngineGuard.reset(app)
        current.value = selected
        currentAuto.value = prefs.getBoolean("auto", false)
        changes.value++
    }

    /** Copies any missing bundled runtime files (VAD, TinyPar, TinyLID) into the shared pack folder. */
    @Synchronized
    fun ensureRuntime(context: Context, root: File) {
        val app = context.applicationContext
        root.mkdirs()
        for (part in bundled) {
            val dest = File(root, part.name)
            if (dest.length() == part.bytes) continue
            copyVerified(part, app.assets.open("models/${part.name}"), dest, 0, part.bytes) {}
        }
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
        val runtimeParts = bundled.filter { File(pack.root, it.name).length() != it.bytes }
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
            val extracted = unpack(archive, output, destination, hash.digest(), part.sha256)
            val sidecar = File(destination.parentFile, destination.name + ".sha256")
            val sidecarPart = File(destination.parentFile, destination.name + ".sha256.part")
            sidecarPart.writeText(extracted)
            if (!sidecarPart.renameTo(sidecar)) {
                sidecarPart.delete()
                sidecar.writeText(extracted)
            }
            return done + part.bytes
        } finally {
            archive.delete()
            output.delete()
        }
    }

    internal fun unpack(archive: File, output: File, destination: File, digest: ByteArray, expected: String): String {
        if (digest.joinToString("") { "%02x".format(it) } != expected) throw IOException("Model checksum mismatch")
        val extracted = MessageDigest.getInstance("SHA-256")
        archive.inputStream().buffered().use { compressed ->
            GZIPInputStream(compressed).use { gzip ->
                DigestOutputStream(output.outputStream().buffered(), extracted).use { out ->
                    gzip.copyTo(out, 65536)
                }
            }
        }
        if (output.length() == 0L || !output.renameTo(destination)) throw IOException("Cannot install model")
        return extracted.digest().joinToString("") { "%02x".format(it) }
    }
}
