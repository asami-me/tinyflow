// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.os.SystemClock
import android.view.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Deliver Android pointer events directly to an isolated bubble. No editor, system touches or mic. */
class GestureWindowTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private lateinit var root: View
    private lateinit var bubble: FloatingBubble
    private val actions = mutableListOf<String>()
    private var buffering = false
    private var downTime = 0L
    private val gap get() = Math.round(18 * root.resources.displayMetrics.density)
    private var x = 0
    private var y = 0
    private val target = Rect()

    private var cross: View? = null
    private fun create(height: Float = .5f) {
        val app = inst.targetContext
        val wm = object : WindowManager by app.getSystemService(WindowManager::class.java) {
            override fun getCurrentWindowMetrics() = WindowMetrics(Rect(0, 0, 1440, 3100), WindowInsets.CONSUMED)
            override fun addView(view: View, params: ViewGroup.LayoutParams) {
                assertEquals(0, (params as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_SECURE)
                if (params.title != "TinyFlow") {
                    assertNull(cross)
                    val layout = params
                    target.set(layout.x, layout.y, layout.x + layout.width, layout.y + layout.height)
                    cross = view
                    return
                }
                root = view
                updateViewLayout(view, params)
            }
            override fun updateViewLayout(view: View, params: ViewGroup.LayoutParams) {
                x = (params as WindowManager.LayoutParams).x
                y = params.y
                val exact = View.MeasureSpec.EXACTLY
                view.measure(View.MeasureSpec.makeMeasureSpec(params.width, exact),
                    View.MeasureSpec.makeMeasureSpec(params.height, exact))
                view.layout(0, 0, params.width, params.height)
            }
            override fun removeViewImmediate(view: View) { if (view === cross) cross = null }
        }
        val fixture = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? =
                if (name == WINDOW_SERVICE) wm else super.getSystemService(name)
            override fun getSharedPreferences(name: String, mode: Int) =
                inst.context.getSharedPreferences("gesture-test", MODE_PRIVATE)
        }
        FloatingBubble.preferences(fixture).edit()
            .clear().putFloat("screenX", 0f).putFloat("screenY", height).putBoolean(FloatingBubble.SNAP, true).apply()
        bubble = FloatingBubble(fixture,
            snooze = { actions.add("sleep"); bubble.hide() },
            prime = { buffering = true },
            discardPrime = { buffering = false },
            start = {
                assertTrue("Audio must prime before tapping or holding", buffering)
                buffering = false
                actions.add("start")
                bubble.listening(true)
            },
            finish = { actions.add("finish"); bubble.processing() },
            cancel = { actions.add("cancel"); bubble.listening(false) })
        bubble.show()
        root.requestLayout()
        wm.updateViewLayout(root, WindowManager.LayoutParams(root.width, root.height, x, y, 0, 0, 0))
    }

    private fun touch(action: Int, localX: Float = root.height / 2f, dy: Float = 0f) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val event = MotionEvent.obtain(downTime, now, action, localX, root.height / 2f + dy, 0)
        try { root.dispatchTouchEvent(event) } finally { event.recycle() }
    }

    @Test fun holdAndTapAcrossWindowResizes() {
        try {
            inst.runOnMainSync {
                create()
                touch(MotionEvent.ACTION_DOWN)
                assertTrue(buffering)
                assertTrue(actions.isEmpty())
            }
            SystemClock.sleep(BubbleGesture.HOLD_MS + 200)
            inst.runOnMainSync {
                assertEquals(listOf("start"), actions)
                assertTrue(root.width > root.height)
                touch(MotionEvent.ACTION_MOVE, -60f)
                touch(MotionEvent.ACTION_UP, -60f)
                assertEquals(listOf("start", "finish"), actions)
                bubble.listening(false)
                actions.clear()
                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_UP)
                assertEquals(listOf("start"), actions)
                val buttons = arrayListOf<View>()
                root.findViewsWithText(buttons, "Finish and insert dictation",
                    View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                val confirm = buttons.single()
                touch(MotionEvent.ACTION_DOWN, root.width - root.height / 2f)
                assertTrue("Tap reached the checkmark", confirm.isPressed)
                touch(MotionEvent.ACTION_UP, root.width - root.height / 2f)
                // Android queues ImageButton's click until attachment. Our isolated
                // WindowManager lays out the views but never attaches them to the screen.
                if (!confirm.isAttachedToWindow) assertTrue(confirm.performClick())
            }
            SystemClock.sleep(BubbleGesture.HOLD_MS + 100)
            inst.runOnMainSync { assertEquals(listOf("start", "finish"), actions) }
        } finally {
            inst.runOnMainSync { if (::bubble.isInitialized) bubble.detach() }
        }
    }

    @Test fun sizeAndOpacitySurviveReopening() {
        try {
            inst.runOnMainSync {
                create()
                val settings = FloatingBubble.preferences(root.context)
                fun fillAlpha() = android.graphics.Color.alpha(
                    (root.background as android.graphics.drawable.GradientDrawable).color!!.defaultColor)
                val originalFill = fillAlpha()
                val original = root.width
                settings.edit().putInt(FloatingBubble.SIZE, 68).putInt(FloatingBubble.OPACITY, 55).apply()
                assertTrue(root.width > original)
                val updated = root.width
                bubble.hide()
                bubble.show()
                assertEquals(updated, root.width)
                assertEquals(1f, root.alpha, .001f)
                assertEquals(99, fillAlpha())
                assertTrue(originalFill > fillAlpha())
                settings.edit().remove(FloatingBubble.SIZE).remove(FloatingBubble.OPACITY).apply()
                assertEquals(original, root.width)
                assertEquals(1f, root.alpha, .001f)
            }
        } finally {
            inst.runOnMainSync { if (::bubble.isInitialized) bubble.detach() }
        }
    }

    @Test fun sideGapChangesLiveAndSurvivesReopen() {
        inst.runOnMainSync {
            create()
            try {
                val settings = FloatingBubble.preferences(root.context)
                val originalY = y
                settings.edit().putInt(FloatingBubble.SIDE_GAP, 0).apply()
                assertEquals(0, x)
                settings.edit().putInt(FloatingBubble.SIDE_GAP, 48).apply()
                val expected = Math.round(48 * root.resources.displayMetrics.density)
                assertEquals(expected, x)
                bubble.hide()
                bubble.show()
                assertEquals(expected, x)
                assertEquals(originalY, y)
                settings.edit().remove(FloatingBubble.SIDE_GAP).apply()
                assertEquals(gap, x)
            } finally { bubble.detach() }
        }
    }

    @Test fun keyboardLiftsOnlyOnReopenAndKeepsNewHeight() {
        inst.runOnMainSync {
            create(.3f)
            try {
                val settings = FloatingBubble.preferences(root.context)
                val saved = y
                val density = root.resources.displayMetrics.density
                bubble.hide()
                bubble.show(saved + root.height + 1)
                assertEquals(saved, y)
                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_MOVE, dy = 1000f)
                touch(MotionEvent.ACTION_UP, dy = 1000f)
                val dropped = y
                assertTrue(dropped > 1480)
                bubble.show(1480)
                assertEquals(dropped, y)
                bubble.hide()
                // Place the keyboard top just above the bubble's bottom so the lift triggers at any density.
                val keyboardTop = dropped + root.height - 1
                bubble.show(keyboardTop)
                assertEquals(keyboardTop - Math.round(8 * density), y + root.height)
                bubble.show(1480)
                bubble.show(1476)
                val lifted = y
                assertEquals(1476 - Math.round(8 * density), lifted + root.height)
                assertEquals(gap, x)
                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_UP)
                assertEquals(lifted, y)
                bubble.listening(false)
                bubble.hide()
                bubble.show(2900)
                assertEquals(lifted, y)
                assertEquals(lifted, Math.round(settings.getFloat("screenY", 0f) * (3100 - root.height)))
                bubble.hide()
                bubble.show(1100)
                assertEquals(1100 - Math.round(8 * density), y + root.height)
            } finally { bubble.detach() }
        }
    }

    @Test fun colorsAndOpacityAreIndependent() {
        inst.runOnMainSync {
            create()
            try {
                assertEquals(gap, x)
                val settings = FloatingBubble.preferences(root.context)
                fun fill(view: View) = (view.background as android.graphics.drawable.GradientDrawable).color!!.defaultColor
                assertEquals(0xB8000000.toInt(), fill(root))
                settings.edit().putInt(BubbleStyle.BUBBLE, 0xFF123456.toInt())
                    .putInt(BubbleStyle.CONTROLS, 0xFFDDDDDD.toInt())
                    .putInt(BubbleStyle.ALPHA, 40).putInt(BubbleStyle.CONTROL_ALPHA, 80).apply()
                assertEquals(0x66123456, fill(root))
                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_UP)
                val controls = (root as ViewGroup).getChildAt(0) as ViewGroup
                for (i in 0..2) assertEquals(0xCCDDDDDD.toInt(), fill(controls.getChildAt(i)))
                bubble.listening(false)
                assertEquals(0x66123456, fill(root))
            } finally { bubble.detach() }
        }
    }

    @Test fun idleDropSnoozesAndPreservesPosition() {
        inst.runOnMainSync {
            create()
            try {
                val originalY = y
                val cy = y + root.height / 2
                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_MOVE, 480f)
                assertNotNull(cross)
                assertFalse(buffering)
                touch(MotionEvent.ACTION_UP, (target.centerX() - gap).toFloat(), (target.centerY() - cy).toFloat())
                assertEquals(listOf("sleep"), actions)
                assertNull(cross)
                assertEquals(View.GONE, root.visibility)
                bubble.show()
                assertEquals(originalY, y)
                assertEquals(gap, x)
            } finally { bubble.detach() }
        }
    }

    @Test fun swipeToHandsFreeKeepsRecording() {
        try {
            inst.runOnMainSync { create(); touch(MotionEvent.ACTION_DOWN) }
            SystemClock.sleep(BubbleGesture.HOLD_MS + 150)
            inst.runOnMainSync {
                val finger = root.height / 2f + 110 * root.resources.displayMetrics.density
                touch(MotionEvent.ACTION_MOVE, finger)
                touch(MotionEvent.ACTION_UP, finger)
                assertNull(cross)
                assertEquals(listOf("start"), actions)
                val buttons = arrayListOf<View>()
                root.findViewsWithText(buttons, "Finish and insert dictation", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                assertEquals(View.VISIBLE, buttons.single().visibility)
                buttons.single().performClick()
                assertEquals(listOf("start", "finish"), actions)
            }
        } finally { inst.runOnMainSync { if (::bubble.isInitialized) bubble.detach() } }
    }

    @Test fun downwardReleaseCancels() = slide(false, false)
    @Test fun slideBackRestoresFinish() = slide(true, false)
    @Test fun bottomEdgeInwardReleaseCancels() = slide(false, true)

    private fun slide(reverse: Boolean, bottom: Boolean) {
        try {
            inst.runOnMainSync {
                create(if (bottom) 1f else .5f)
                touch(MotionEvent.ACTION_DOWN)
            }
            SystemClock.sleep(BubbleGesture.HOLD_MS + 150)
            inst.runOnMainSync {
                assertEquals(listOf("start"), actions)
                assertNull(cross)
                val d = root.resources.displayMetrics.density
                val startY = y + root.height / 2
                var finger = root.height / 2f + 68 * d
                var dy = if (bottom) 0f else 92 * d
                touch(MotionEvent.ACTION_MOVE, dy = 6 * d)
                assertNull(cross)
                touch(MotionEvent.ACTION_MOVE, finger, dy)
                assertNotNull(cross)
                assertEquals(720, target.centerX())
                assertEquals(3100f - 12 * d, target.bottom.toFloat(), 1f)
                assertEquals(root.height, root.width)
                assertEquals(finger + gap, x + root.width / 2f, 2f)
                assertEquals(startY + dy, y + root.height / 2f, 2f)
                finger = target.centerX() - gap - 42 * d
                dy = (target.centerY() - startY).toFloat()
                touch(MotionEvent.ACTION_MOVE, finger, dy)
                assertEquals(target.centerX(), x + root.width / 2)
                assertEquals(target.centerY(), y + root.height / 2)
                finger -= 20 * d
                touch(MotionEvent.ACTION_MOVE, finger, dy)
                assertEquals(target.centerX(), x + root.width / 2)
                if (reverse) {
                    finger = root.height / 2f
                    dy = 0f
                    touch(MotionEvent.ACTION_MOVE, finger, dy)
                    assertNull(cross)
                    assertTrue(root.width > root.height)
                }
                touch(MotionEvent.ACTION_UP, finger, dy)
                assertEquals(gap, x)
                assertNull(cross)
                assertEquals(listOf("start", if (reverse) "finish" else "cancel"), actions)
            }
        } finally {
            inst.runOnMainSync { if (::bubble.isInitialized) bubble.detach() }
        }
    }

    @Test fun dragAndInterruptionDoNotSubmit() {
        try {
            inst.runOnMainSync {
                create()
                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_MOVE, 1050f)
                assertFalse(buffering)
            }
            SystemClock.sleep(BubbleGesture.HOLD_MS + 100)
            inst.runOnMainSync { touch(MotionEvent.ACTION_UP, 1050f) }
            SystemClock.sleep(400)
            inst.runOnMainSync {
                assertTrue(actions.isEmpty())
                assertEquals(1440 - root.width - gap, x)
                touch(MotionEvent.ACTION_DOWN)
                bubble.hide()
                assertFalse(buffering)
                bubble.show()
            }
            SystemClock.sleep(BubbleGesture.HOLD_MS + 100)
            inst.runOnMainSync {
                assertTrue(actions.isEmpty())
                touch(MotionEvent.ACTION_DOWN)
            }
            SystemClock.sleep(BubbleGesture.HOLD_MS + 100)
            inst.runOnMainSync {
                touch(MotionEvent.ACTION_CANCEL)
                assertEquals(listOf("start", "cancel"), actions)
            }
        } finally {
            inst.runOnMainSync { if (::bubble.isInitialized) bubble.detach() }
        }
    }
}
