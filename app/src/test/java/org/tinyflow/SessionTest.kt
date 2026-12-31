// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.text.InputType.*
import org.junit.Assert.*
import org.junit.Test

class SessionTest {
    private val initial = Target(3L, 2, "test.editor")

    @Test fun ordinaryEditorsAllowFlags() {
        assertTrue(isEligible(TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_MULTI_LINE))
        assertTrue(isEligible(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_WEB_EDIT_TEXT))
        assertTrue(isEligible(TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
    }

    @Test fun restrictedEditorsStayHidden() {
        for (variation in listOf(TYPE_TEXT_VARIATION_PASSWORD,
            TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            assertFalse(isEligible(TYPE_CLASS_TEXT or variation or TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        }
        for (type in listOf(TYPE_NULL, TYPE_CLASS_PHONE, TYPE_CLASS_NUMBER,
            TYPE_CLASS_NUMBER or TYPE_NUMBER_VARIATION_PASSWORD, TYPE_CLASS_DATETIME)) {
            assertFalse(isEligible(type))
        }
    }

    @Test fun confirmationIsSingleUse() {
        val test = Session()
        assertFalse(test.confirm(null))
        test.start(initial)
        test.refresh(initial)
        assertTrue(test.confirm(initial))
        assertFalse(test.confirm(initial))
    }

    @Test fun changingEditorAppOrWindowInvalidatesTest() {
        for (other in listOf(null, initial.copy(generation = 4L),
            initial.copy(windowId = 1), initial.copy(app = "other"))) {
            val test = Session()
            test.start(initial)
            assertFalse(test.confirm(other))
            test.start(initial)
            test.refresh(other)
            assertFalse(test.confirm(initial))
        }
    }

    @Test fun cancellingDoesNotInsert() {
        val test = Session()
        test.start(initial)
        test.cancel()
        assertFalse(test.confirm(initial))
    }

    @Test fun retargetKeepsActiveDictationOnSameEditor() {
        val test = Session()
        val moved = initial.copy(generation = 9L, windowId = 7, inputType = 1, fieldId = 42, imeAction = 4)
        test.start(initial.copy(inputType = 1, fieldId = 42, imeAction = 4))
        assertTrue(test.target!!.sameEditor(moved))
        assertFalse(test.target!!.sameEditor(moved.copy(fieldId = 43)))
        assertFalse(test.target!!.sameEditor(moved.copy(imeAction = 6)))
        assertFalse(test.target!!.sameEditor(moved.copy(app = "other")))
        test.retarget(moved)
        assertTrue(test.confirm(moved))
        assertFalse(test.confirm(initial))
    }

    @Test fun arbitraryDropPointSurvivesSavedFractionRoundTrip() {
        for (left in listOf(0, 79, 143, 257, 321, 348)) {
            for (top in listOf(0, 81, 410, 681, 748)) {
                val saved = BubblePosition.fromDrag(left, top, 400, 800, 52, 52)
                val restored = BubblePosition(saved.horizontal, saved.vertical)
                assertEquals(left, restored.left(400, 52))
                assertEquals(top, restored.top(800, 52))
            }
        }
    }

    @Test fun canStayOverKeysAndScaleAcrossRotation() {
        val position = BubblePosition.fromDrag(87, 700, 400, 800, 52, 52)
        assertEquals(700, position.top(800, 52))
        assertEquals(187, position.left(800, 52))
        assertEquals(326, position.top(400, 52))
        assertEquals(700, position.top(800, 52))
    }

    @Test fun openingAndClosingControlsPreservesAnchorNearBothEdges() {
        for (x in listOf(8, 167, 332)) {
            val pos = BubblePosition.fromDrag(x, 145, 400, 800, 52, 52)
            assertEquals((x - 68).coerceIn(0, 212), pos.left(400, 52, 188))
            assertEquals(x, pos.left(400, 52))
        }
    }

    @Test fun recordingPanelDragPreservesItsCenter() {
        val pos = BubblePosition.fromDrag(75, 612, 400, 800, 52, 188)
        assertEquals(75, pos.left(400, 52, 188))
        assertEquals(143, pos.left(400, 52))
        assertEquals(612, pos.top(800, 52))
    }

    @Test fun outOfRangeCoordinatesStayOnscreen() {
        val pos = BubblePosition.fromDrag(-2, 777, 400, 800, 52, 52)
        assertEquals(0, pos.left(400, 52))
        assertEquals(748, pos.top(800, 52))
        assertEquals(0, pos.left(90, 52, 188))
        assertEquals(0, pos.top(30, 52))
    }
}
