// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test

class LanguageTest {
    @Test fun catalogHasDistinctCodesAndPinnedPacks() {
        assertEquals(94, Language.entries.size)
        assertEquals(94, Language.entries.map { it.code }.distinct().size)
        assertEquals(37, Language.entries.map { it.model }.distinct().size)
        Language.entries.forEach {
            assertTrue(it.model.sha256.matches(Regex("[a-f0-9]{64}")))
            assertTrue(it.model.bytes > 0)
            assertTrue(it.matches(it.code))
        }
        assertEquals(Language.EN.model, Language.RU.model)
        assertEquals(Language.HI.model, Language.MR.model)
    }

    @Test fun searchIncludesNativeNamesAndVariants() {
        assertTrue(Language.HI.matches("हिन्दी"))
        assertTrue(Language.BN.matches("বাংলা"))
        assertTrue(Language.EN.matches("  ENgl  "))
        assertEquals(12, Language.entries.count { it.matches("Arabic") })
        assertFalse(Language.EN.matches("Hindi"))
    }

    @Test fun lidKeysCollapseDialectsExceptKurdishAndScopeFillersToEnAr() {
        assertEquals(Language.AR.lidKey, Language.AR_EG.lidKey)
        assertNotEquals(Language.EN.lidKey, Language.AR_EG.lidKey)
        assertNotEquals(Language.KU_KURMANJI.lidKey, Language.KU_SORANI.lidKey)
        assertEquals("EN", Language.EN.badge)
        assertEquals("AR", Language.AR_EG.badge)
        assertEquals("KU-K", Language.KU_KURMANJI.badge)
        assertEquals("KU-S", Language.KU_SORANI.badge)
        assertTrue(Language.EN.supportsFillerRemoval)
        assertTrue(Language.AR.supportsFillerRemoval)
        assertTrue(Language.AR_EG.supportsFillerRemoval)
        assertFalse(Language.DE.supportsFillerRemoval)
        assertFalse(Language.PT.supportsFillerRemoval)
        assertFalse(Language.FR.supportsFillerRemoval)
    }
}
