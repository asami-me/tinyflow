// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ManifestPrivacyTest {
    private fun manifest(): File = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        .map(::File).firstOrNull { it.isFile } ?: error("Manifest not found")

    @Test fun noInternetPermissionAndMinimalComponents() {
        val file = manifest()
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val permissions = doc.getElementsByTagName("uses-permission").let { nodes ->
            (0 until nodes.length).mapNotNull { nodes.item(it).attributes.getNamedItem("android:name")?.nodeValue }.toSet()
        }
        assertFalse("INTERNET must not be declared: packs are imported from files", "android.permission.INTERNET" in permissions)
        assertEquals(setOf(
            "android.permission.RECORD_AUDIO",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_MICROPHONE"
        ), permissions)
        val raw = file.readText()
        assertTrue(raw.contains("android.permission.BIND_ACCESSIBILITY_SERVICE"))
        assertTrue(raw.contains("android:exported=\"false\""))
    }

    @Test fun bundledRuntimeModelsMatchPinnedHashes() {
        for (part in listOf(Models.vad, Models.para, Models.lid)) {
            val asset = listOf(File("src/main/assets/models/${part.name}"),
                File("app/src/main/assets/models/${part.name}")).firstOrNull { it.isFile }
                ?: error("Missing bundled ${part.name}")
            val bytes = asset.readBytes()
            assertEquals(part.name, part.bytes, bytes.size.toLong())
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            assertEquals(part.name, part.sha256, digest.joinToString("") { "%02x".format(it) })
        }
    }
}
