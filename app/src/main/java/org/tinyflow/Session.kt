// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.text.InputType
import kotlin.math.roundToInt

/** A new editor session invalidates the previous one, even within the same app. */
data class Target(val generation: Long, val windowId: Int, val app: String,
                  val inputType: Int = 0, val fieldId: Int = 0, val displayId: Int = 0,
                  val imeAction: Int = 0) {
    /** Same logical field across a fold/rotation/IME restart (window and generation may change). */
    fun sameEditor(other: Target): Boolean =
        app == other.app && inputType == other.inputType &&
            fieldId == other.fieldId && imeAction == other.imeAction
}

/** Fields that ask the IME for raw input (terminals, code editors) get command-friendly text. */
internal fun isTerminalLike(type: Int): Boolean =
    type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
        type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0

internal fun isEligible(type: Int): Boolean {
    if (type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
    return when (type and InputType.TYPE_MASK_VARIATION) {
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> false
        else -> true
    }
}

/** Fail closed on focus changes. A matching target can only be consumed once. */
internal class Session {
    private var original: Target? = null
    val active get() = original != null
    val target: Target? get() = original

    fun start(target: Target) {
        check(!active)
        original = target
    }

    /** Keeps the active dictation alive when the same field moves to a new display/IME connection. */
    fun retarget(target: Target) {
        if (active) original = target
    }

    fun refresh(target: Target?) {
        if (target != original) cancel()
    }

    fun confirm(target: Target?): Boolean {
        val matches = active && target == original
        cancel()
        return matches
    }

    fun cancel() { original = null }
}

/** Fractions of the full display's usable travel. Keyboard height never enters this calculation. */
internal data class BubblePosition(val horizontal: Float, val vertical: Float) {
    fun docked(snap: Boolean) = if (snap) copy(horizontal = if (horizontal < .5f) 0f else 1f) else this

    fun left(screenWidth: Int, button: Int, panel: Int = button): Int {
        val idle = (horizontal * (screenWidth - button).coerceAtLeast(0)).roundToInt()
        return (idle - (panel - button) / 2).coerceIn(0, (screenWidth - panel).coerceAtLeast(0))
    }

    fun top(screenHeight: Int, button: Int) =
        (vertical * (screenHeight - button).coerceAtLeast(0)).roundToInt()
            .coerceIn(0, (screenHeight - button).coerceAtLeast(0))

    companion object {
        fun fromDrag(left: Int, top: Int, width: Int, height: Int, button: Int, panel: Int): BubblePosition {
            // The recording bar's center is the anchor when the bar itself is dragged.
            val x = left + (panel - button) / 2
            return BubblePosition(
                (x / (width - button).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f),
                (top / (height - button).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
            )
        }
    }
}
