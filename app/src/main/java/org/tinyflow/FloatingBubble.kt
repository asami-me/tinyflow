// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Log
import android.view.*
import android.view.WindowManager.LayoutParams
import android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.edit
import kotlin.math.abs
import kotlin.math.roundToInt

/** Keep the window under the original pointer through the entire press, including expansion. */
internal class FloatingBubble(
    private val context: Context,
    start: () -> Unit,
    private val finish: () -> Unit,
    private val prime: () -> Unit = {},
    private val discardPrime: () -> Unit = {},
    private val snooze: () -> Unit = {},
    private val switchLanguage: () -> Unit = {},
    private val cancel: () -> Unit
) {
    companion object {
        const val SIZE = "bubbleSize"
        const val OPACITY = "bubbleOpacity"
        const val KEYBOARD_GAP = 8
        const val SIDE_GAP = "sideGapDp"
        const val DEFAULT_GAP = 18
        const val MAX_GAP = 64
        const val SNAP = "snapToSide"
        fun preferences(context: Context) = context.getSharedPreferences("dock", Context.MODE_PRIVATE)
    }

    private val wm = context.getSystemService(WindowManager::class.java)
    private val prefs = preferences(context)
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (attached && !gesture.dragging) when (key) {
            SIDE_GAP -> {
                updateHorizontalBounds()
                place()
            }
            SNAP -> place(slide = visible)
            SIZE, OPACITY, BubbleStyle.BUBBLE, BubbleStyle.ALPHA,
            BubbleStyle.CONTROLS, BubbleStyle.CONTROL_ALPHA -> if (!gesture.holding) applyStyle()
        }
    }
    private var position = BubblePosition(
        prefs.getFloat("screenX", if (prefs.getBoolean("right", true)) .97f else .03f),
        prefs.getFloat("screenY", .52f)
    )
    private val density = context.resources.displayMetrics.density
    private fun dp(n: Int) = (n * density).roundToInt()
    private val size = dp(52)
    private var diameter = size
    private val gap = dp(6)
    private val meterWidth = dp(98)
    private val wide = size * 2 + meterWidth + gap * 2
    private var ink = Color.WHITE
    private fun capsule(fill: Int) = GradientDrawable().apply {
        cornerRadius = size.toFloat()
        setColor(fill)
    }
    private val safeArea = Rect()
    private val screen = Rect()
    private val params = LayoutParams(
        size, size, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.getAbsoluteGravity(Gravity.START, View.LAYOUT_DIRECTION_LTR)
        fitInsetsTypes = 0
        softInputMode = SOFT_INPUT_ADJUST_NOTHING
        if (android.os.Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
        windowAnimations = 0
        title = "TinyFlow"
    }
    private val caption = TextView(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        textSize = 13f
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        isSoundEffectsEnabled = false
        setPadding(dp(14), dp(8), dp(14), dp(8))
        setOnClickListener {
            if (active && captionSwitchable && !inProcessing && !gesture.holding) {
                BubbleStyle.tick(this, prefs)
                switchLanguage()
            }
        }
    }
    private val captionBaseFlags = LayoutParams.FLAG_NOT_FOCUSABLE or
        LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        LayoutParams.FLAG_HARDWARE_ACCELERATED
    private val captionParams = LayoutParams(
        wide, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        captionBaseFlags or LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        fitInsetsTypes = 0
        softInputMode = SOFT_INPUT_ADJUST_NOTHING
        windowAnimations = 0
        title = "TinyFlow caption"
    }
    private var captionAttached = false
    private var captionValue = ""
    private var captionCommitted = 0
    private var captionLanguage = ""
    private var captionSwitchable = false
    private var inProcessing = false
    private val captionGap = dp(6)
    private fun addOverlay(view: View, params: LayoutParams): Boolean =
        runCatching { wm.addView(view, params) }.onFailure {
            Log.w("TinyFlow", "add overlay failed", it)
        }.isSuccess

    private fun updateOverlay(view: View, params: LayoutParams) {
        runCatching { wm.updateViewLayout(view, params) }.onFailure {
            Log.w("TinyFlow", "update overlay failed", it)
        }
    }

    private fun removeOverlay(view: View) {
        runCatching { wm.removeViewImmediate(view) }.onFailure {
            Log.w("TinyFlow", "remove overlay failed", it)
        }
    }
    private var attached = false
    private var visible = false
    private var active = false
    private val gesture = BubbleGesture(ViewConfiguration.get(context).scaledTouchSlop)
    /** True while a finger is holding the bubble for push-to-talk; auto-finish waits for release. */
    val holding: Boolean get() = gesture.holding
    private var slideAnimator: ValueAnimator? = null
    private var downX = 0f
    private var downY = 0f
    private var originX = 0
    private var originY = 0
    private val main = Handler(Looper.getMainLooper())
    private val hold = Runnable {
        if (visible && !active && gesture.startHold()) idle.performClick()
    }

    private val row = object : FrameLayout(context) {
        // The idle child disappears when recording starts. The persistent parent must
        // still receive UP/CANCEL even when the finger ends up outside the new pill.
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (!active || gesture.holding) return handleTouch(event, onButton = true)
            return super.dispatchTouchEvent(event)
        }
    }.apply {
        visibility = View.GONE
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        background = GradientDrawable()
        elevation = dp(6).toFloat()
        clipToOutline = true
    }

    private fun button(label: String, icon: Int, action: () -> Unit) = ImageButton(context).apply {
        contentDescription = label
        setImageResource(icon)
        setBackgroundColor(Color.TRANSPARENT)
        isSoundEffectsEnabled = false
        setOnClickListener {
            BubbleStyle.tick(this, prefs)
            action()
        }
    }
    private val idle = button("Start dictation", R.drawable.ic_bubble, start)
    private val discard = button("Cancel dictation", R.drawable.ic_cancel, cancel)
    private val confirm = button("Finish and insert dictation", R.drawable.ic_done, finish)
    private var locking = false
    private var swipe = 0f
    private val meter = object : View(context) {
        override fun dispatchTouchEvent(event: MotionEvent) = handleTouch(event, onButton = false)

        val samples = FloatArray(27)
        val displayed = FloatArray(samples.size)
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            strokeWidth = density * 3f
            strokeCap = Paint.Cap.ROUND
        }
        override fun onDraw(canvas: Canvas) {
            pen.color = ink
            val cy = height / 2f
            var moving = false
            val motion = ValueAnimator.areAnimatorsEnabled()
            val hint = gesture.holding && width > size
            val count = when {
                width <= size -> 5
                hint -> 18
                else -> 10
            }
            val inset = if (width <= size) dp(9) else if (hint) dp(30) else dp(14)
            val right = pressX >= screen.centerX()
            val reserved = if (hint) dp(38) else 0
            if (hint) {
                val cx = if (right) width - size / 2f else size / 2f
                pen.style = Paint.Style.STROKE
                pen.strokeWidth = density * 1.8f
                canvas.drawCircle(cx, cy, density * 11, pen)
                val direction = if (right) -1 else 1
                val end = if (right) dp(15).toFloat() else width - dp(15).toFloat()
                for (i in 0..1) {
                    val tip = end - direction * i * dp(6)
                    canvas.drawLine(tip, cy, tip - direction * dp(5), cy - dp(5), pen)
                    canvas.drawLine(tip, cy, tip - direction * dp(5), cy + dp(5), pen)
                }
                pen.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, density * (5 + swipe * 4), pen)
                pen.strokeWidth = density * 3f
            }
            for (i in 0 until count) {
                val target = samples[i + samples.size - count]
                val delta = target - displayed[i]
                if (motion && abs(delta) > .015f) {
                    displayed[i] += delta * .46f
                    moving = true
                } else displayed[i] = target
                val x = inset + (if (right) 0 else reserved) + (i + 1) * (width - 2 * inset - reserved) / (count + 1f)
                val h = density * (.15f + displayed[i] * 14)
                canvas.drawLine(x, cy - h, x, cy + h, pen)
            }
            if (moving) postInvalidateOnAnimation()
        }
    }
    private val finishing = object : LinearLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent) = handleTouch(event, onButton = false)
    }.apply {
        gravity = Gravity.CENTER
        addView(ProgressBar(context).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(ink)
            contentDescription = "Transcribing on this device"
        }, dp(22), dp(22))
        visibility = View.GONE
    }
    private val controls = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(discard, size, size)
        addView(meter)
        addView(confirm, LinearLayout.LayoutParams(size, size).apply { leftMargin = gap })
        addView(finishing, LinearLayout.LayoutParams(wide - size - gap, size).apply { leftMargin = gap })
        visibility = View.INVISIBLE
    }

    init {
        row.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.systemGestureExclusionRects = listOf(Rect(0, 0, view.width, view.height))
        }
        row.addView(controls, LayoutParams.MATCH_PARENT, size)
        row.addView(idle, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        meter.contentDescription = "Microphone level"
    }

    fun level(value: Float) {
        val values = meter.samples
        values.copyInto(values, 0, 1)
        values[values.lastIndex] = value
        meter.postInvalidateOnAnimation()
    }

    private fun hasCaptionContent(): Boolean =
        captionValue.isNotEmpty() || captionLanguage.isNotEmpty()

    private fun captionCanSwitch(): Boolean =
        captionSwitchable && !inProcessing && !gesture.holding

    /** Live caption while listening: committed words in normal ink, in-progress guesses in accent. */
    fun caption(text: String, committed: Int) {
        if (text == captionValue && committed == captionCommitted) return
        captionValue = text
        captionCommitted = committed
        if (!hasCaptionContent() || !active || !visible || !attached) {
            hideCaption()
            return
        }
        renderCaption()
        showCaption()
    }

    /** Detected language badge in Auto-detect mode; tapping switches to the next language. */
    fun language(badge: String, switchable: Boolean) {
        if (badge == captionLanguage && switchable == captionSwitchable) return
        captionLanguage = badge
        captionSwitchable = switchable
        if (!hasCaptionContent() || !active || !visible || !attached) {
            hideCaption()
            return
        }
        renderCaption()
        showCaption()
    }

    private fun captionMaxWidth(): Int =
        if (safeArea.width() >= dp(520)) dp(320).coerceAtMost(screen.width().coerceAtLeast(wide))
        else wide

    private fun renderCaption() {
        val source = captionValue
        val badgeText = when {
            captionLanguage.isEmpty() -> ""
            captionCanSwitch() -> "$captionLanguage ⇄"
            else -> captionLanguage
        }
        if (source.isEmpty()) {
            if (badgeText.isEmpty()) return
            val span = SpannableStringBuilder(badgeText)
            span.setSpan(StyleSpan(Typeface.BOLD), 0, badgeText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            caption.setTextColor(ink)
            caption.text = span
            return
        }
        val badgePrefix = if (badgeText.isEmpty()) "" else "$badgeText · "
        val width = (captionMaxWidth() - dp(28)).coerceAtLeast(1)
        var start = 0
        if (source.length > 320) {
            start = source.length - 320
            val space = source.indexOf(' ', start)
            if (space in start until minOf(source.length, start + 32)) start = space + 1
        }
        while (start < source.length && source[start].isWhitespace()) start++
        var base = start
        var ellipsis = if (start > 0) "…" else ""
        var header = badgePrefix + ellipsis
        var display = header + source.substring(start)
        fun layoutOf(text: CharSequence) = StaticLayout.Builder
            .obtain(text, 0, text.length, caption.paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, 1f)
            .build()
        var layout = layoutOf(display)
        var guard = 0
        while (layout.lineCount > 2 && guard++ < 3) {
            val lineStart = layout.getLineStart(layout.lineCount - 2)
            val from = (base + lineStart - header.length).coerceIn(base, source.length)
            base = from
            ellipsis = "…"
            header = badgePrefix + ellipsis
            display = header + source.substring(base)
            layout = layoutOf(display)
        }
        val span = SpannableStringBuilder(display)
        if (badgeText.isNotEmpty()) {
            span.setSpan(StyleSpan(Typeface.BOLD), 0, badgeText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val split = (header.length + captionCommitted - base).coerceIn(badgePrefix.length, display.length)
        caption.setTextColor(ink)
        if (split < display.length) {
            val accent = Color.argb(150, Color.red(ink), Color.green(ink), Color.blue(ink))
            span.setSpan(ForegroundColorSpan(accent), split, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        caption.text = span
    }

    private fun captionStyle() {
        val control = prefs.getInt(BubbleStyle.CONTROLS, android.graphics.Color.BLACK)
        caption.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(BubbleStyle.fill(control, BubbleStyle.opacity(prefs, true)))
        }
    }

    private fun showCaption() {
        if (!attached || !visible || !active || !hasCaptionContent()) {
            hideCaption()
            return
        }
        val touchable = captionCanSwitch()
        val flags = if (touchable) captionBaseFlags else (captionBaseFlags or LayoutParams.FLAG_NOT_TOUCHABLE)
        caption.isClickable = touchable
        caption.importantForAccessibility =
            if (touchable) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        caption.contentDescription =
            if (touchable) "Detected language $captionLanguage. Tap to switch." else null
        val maxWidth = captionMaxWidth()
        // Bypass View.mMeasureCache: captionParams uses fixed pixel dimensions once attached,
        // so TextView.setText() skips requestLayout() when text grows from 1 line to 2 lines.
        caption.forceLayout()
        val targetWidth = if (captionValue.isEmpty()) {
            caption.measure(
                View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            caption.measuredWidth.coerceIn(dp(64), maxWidth)
        } else {
            caption.measure(
                View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            maxWidth
        }
        val height = caption.measuredHeight.coerceAtLeast(dp(36))
        val centered = params.x + (params.width - targetWidth) / 2
        val x = centered.coerceIn(screen.left, (screen.right - targetWidth).coerceAtLeast(screen.left))
        val above = params.y - captionGap - height
        val y = if (above >= safeArea.top) above
            else (params.y + params.height + captionGap).coerceAtMost((screen.bottom - height).coerceAtLeast(safeArea.top))
        if (captionAttached) {
            val changed = captionParams.width != targetWidth || captionParams.height != height ||
                captionParams.x != x || captionParams.y != y || captionParams.flags != flags
            captionParams.width = targetWidth
            captionParams.height = height
            captionParams.x = x
            captionParams.y = y
            captionParams.flags = flags
            if (changed) updateOverlay(caption, captionParams)
        } else {
            captionParams.width = targetWidth
            captionParams.height = height
            captionParams.x = x
            captionParams.y = y
            captionParams.flags = flags
            if (!addOverlay(caption, captionParams)) return
            captionAttached = true
        }
        if (caption.visibility != View.VISIBLE) caption.visibility = View.VISIBLE
    }

    private fun positionCaption() {
        if (!captionAttached) return
        val width = captionParams.width
        val centered = params.x + (params.width - width) / 2
        val x = centered.coerceIn(screen.left, (screen.right - width).coerceAtLeast(screen.left))
        val above = params.y - captionGap - captionParams.height
        val y = if (above >= safeArea.top) above
            else (params.y + params.height + captionGap).coerceAtMost((screen.bottom - captionParams.height).coerceAtLeast(safeArea.top))
        if (x == captionParams.x && y == captionParams.y) return
        captionParams.x = x
        captionParams.y = y
        updateOverlay(caption, captionParams)
    }

    private fun hideCaption() {
        if (!captionAttached) return
        caption.visibility = View.GONE
        removeOverlay(caption)
        captionAttached = false
    }

    fun processing() {
        if (!active) return
        inProcessing = true
        resetTouch()
        controls.layoutDirection = View.LAYOUT_DIRECTION_LTR
        discard.visibility = View.VISIBLE
        meter.visibility = View.GONE
        confirm.visibility = View.GONE
        finishing.visibility = View.VISIBLE
        if (captionAttached) {
            renderCaption()
            showCaption()
        }
    }

    fun listening(value: Boolean) {
        if (value == active) return
        active = value
        inProcessing = false
        if (!active) {
            resetTouch()
            captionValue = ""
            captionCommitted = 0
            captionLanguage = ""
            captionSwitchable = false
            hideCaption()
        }
        if (active) {
            layoutRecording()
            meter.samples.fill(0f)
            meter.displayed.fill(0f)
            finishing.visibility = View.GONE
            meter.visibility = View.VISIBLE
        }
        idle.visibility = if (active) View.GONE else View.VISIBLE
        controls.visibility = if (active) View.VISIBLE else View.GONE
        applyStyle()
    }

    private fun layoutRecording() {
        val held = gesture.holding
        meter.layoutParams = LinearLayout.LayoutParams(
            if (held) LayoutParams.MATCH_PARENT else meterWidth, size
        ).apply { leftMargin = if (held) 0 else gap }
        discard.visibility = if (held) View.GONE else View.VISIBLE
        confirm.visibility = if (held) View.GONE else View.VISIBLE
        if (active && visible && attached && hasCaptionContent()) {
            renderCaption()
            showCaption()
        }
    }

    private fun applyStyle() {
        row.animate().cancel()
        row.scaleX = 1f
        row.scaleY = 1f
        diameter = dp(prefs.getInt(SIZE, 52).coerceIn(40, 72))
        idle.layoutParams = FrameLayout.LayoutParams(diameter, diameter, Gravity.CENTER)
        idle.scaleType = ImageView.ScaleType.FIT_CENTER
        idle.setPaddingRelative(diameter / 4, diameter / 4, diameter / 4, diameter / 4)
        params.width = if (active) wide else diameter
        params.height = if (active) size else diameter
        updateHorizontalBounds()
        val surface = prefs.getInt(BubbleStyle.BUBBLE, Color.BLACK)
        val opacity = BubbleStyle.opacity(prefs, false)
        row.elevation = if (active) 0f else dp(6).toFloat()
        row.clipToOutline = !active
        if (active) {
            val control = prefs.getInt(BubbleStyle.CONTROLS, Color.BLACK)
            val glass = BubbleStyle.fill(control, BubbleStyle.opacity(prefs, true))
            ink = BubbleStyle.ink(control)
            discard.setColorFilter(ink)
            confirm.setColorFilter(ink)
            confirm.background = capsule(glass)
            (finishing.getChildAt(0) as ProgressBar).indeterminateTintList =
                android.content.res.ColorStateList.valueOf(ink)
            discard.background = capsule(glass)
            meter.background = capsule(glass)
            finishing.background = capsule(glass)
            captionStyle()
            if (hasCaptionContent()) renderCaption()
        }
        (row.background as GradientDrawable).apply {
            cornerRadius = diameter * .28f
            setColor(if (active) Color.TRANSPARENT else
                BubbleStyle.fill(surface, opacity))
            setStroke(if (active) 0 else dp(1), context.getColor(R.color.bubble_edge))
        }
        if (BubbleStyle.ink(surface) == Color.BLACK) idle.setColorFilter(Color.BLACK) else idle.clearColorFilter()
        place()
    }

    // Keep one non-focusable view while enabled. GONE removes its input region when hidden.
    fun prepare() {
        if (attached) return
        measureScreen()
        applyStyle()
        if (!addOverlay(row, params)) return
        attached = true
        prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
    }

    private fun measureScreen() {
        val metrics = wm.currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        safeArea.set(bars.left, bars.top, metrics.bounds.width() - bars.right,
            metrics.bounds.height() - bars.bottom)
    }

    private fun updateHorizontalBounds() {
        val requested = dp(prefs.getInt(SIDE_GAP, DEFAULT_GAP).coerceIn(0, MAX_GAP))
        val margin = requested.coerceAtMost(((safeArea.width() - params.width) / 2).coerceAtLeast(0))
        screen.set(safeArea)
        screen.inset(margin, 0)
    }

    private var manuallyPlaced = false
    private var lifted = false

    fun show(imeTop: Int = Int.MAX_VALUE) {
        if (!attached) prepare()
        if (!attached) return
        if (screen.isEmpty) {
            measureScreen()
            applyStyle()
        }
        if (visible && (manuallyPlaced || active || gesture.dragging)) return
        val metrics = wm.currentWindowMetrics
        val inset = metrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom
        val insetTop = if (inset > 0) metrics.bounds.height() - inset else Int.MAX_VALUE
        val top = minOf(if (imeTop > screen.top) imeTop else Int.MAX_VALUE, insetTop)
        val travel = screen.height() - diameter
        val gap = dp(KEYBOARD_GAP)
        val bottom = screen.top + position.top(screen.height(), diameter) + diameter
        // Preserve clearance if the keyboard rises a few more pixels after an initial lift.
        if (travel > 0 && bottom + (if (lifted) gap else 0) > top) {
            lifted = true
            val y = (top - screen.top - diameter - gap).coerceIn(0, travel)
            position = position.copy(vertical = y.toFloat() / travel)
            prefs.edit { putFloat("screenY", position.vertical) }
            place()
        }
        if (visible) return
        visible = true
        row.visibility = View.VISIBLE
        if (hasCaptionContent()) {
            renderCaption()
            showCaption()
        }
        if (ValueAnimator.areAnimatorsEnabled()) {
            row.scaleX = .94f
            row.scaleY = .94f
            row.animate().scaleX(1f).scaleY(1f).setDuration(125)
                .setInterpolator(PathInterpolator(.2f, .85f, .35f, 1f)).start()
        }
    }

    fun hide() {
        if (!visible) return
        visible = false
        manuallyPlaced = false
        lifted = false
        row.animate().cancel()
        row.scaleX = 1f
        row.scaleY = 1f
        row.visibility = View.GONE
        hideCaption()
        resetTouch()
        if (slideAnimator != null) place()
    }

    fun resetBounds() {
        screen.setEmpty()
        safeArea.setEmpty()
    }

    fun detach() {
        hide()
        captionValue = ""
        captionCommitted = 0
        captionLanguage = ""
        captionSwitchable = false
        inProcessing = false
        hideCaption()
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        if (attached) removeOverlay(row)
        attached = false
        resetBounds()
    }

    private fun place(slide: Boolean = false) {
        stopSlide()
        val destination = position.docked(prefs.getBoolean(SNAP, true))
        val targetX = screen.left + destination.left(screen.width(), diameter, params.width)
        params.y = screen.top + position.top(screen.height(), params.height)
        if (!slide || !visible || targetX == params.x || !ValueAnimator.areAnimatorsEnabled()) {
            params.x = targetX
            if (attached) updateOverlay(row, params)
            positionCaption()
            return
        }
        slideAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 185
            interpolator = PathInterpolator(.23f, 1f, .32f, 1f)
            addUpdateListener { frame ->
                val left = frame.animatedValue as Int
                if (left != params.x && attached) {
                    params.x = left
                    updateOverlay(row, params)
                    positionCaption()
                }
            }
            start()
        }
    }

    private fun stopSlide() {
        slideAnimator?.cancel()
        slideAnimator = null
    }

    // A visual target only. The original overlay keeps the pointer even outside its bounds.
    private val cross = ImageView(context).apply {
        setImageResource(R.drawable.ic_cancel)
        scaleType = ImageView.ScaleType.CENTER
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(1), 0x99FFFFFF.toInt())
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val target = LayoutParams().apply {
        copyFrom(params)
        flags = flags or LayoutParams.FLAG_NOT_TOUCHABLE
        width = dp(60)
        height = width
        title = "TinyFlow cancel"
    }
    private var pressX = 0f
    private var pressY = 0f
    private var revealed = false
    private var armed = false

    private fun clearTarget() {
        if (!revealed) return
        dismissTarget()
        if (active) params.width = wide
        place()
    }

    private fun dismissTarget() {
        if (!revealed) return
        cross.animate().cancel()
        removeOverlay(cross)
        revealed = false
        armed = false
    }

    private fun updateTarget(dx: Float, dy: Float, sleep: Boolean = false) {
        val fingerX = pressX + dx
        val fingerY = pressY + dy
        val centerX = screen.centerX()
        val centerY = screen.bottom - dp(12) - target.height / 2
        // Allow sideways travel when the saved position is already at the bottom.
        val nearBottom = pressY >= centerY - dp(34)
        val threshold = dp(if (revealed) 8 else 14)
        if (!sleep && (dy < threshold || (dy < dp(32) && abs(dx) > dy * 3)) &&
            !(nearBottom && abs(dx) >= threshold && dy >= -dp(40))) {
            clearTarget()
            val inward = if (pressX >= centerX) -dx else dx
            swipe = if (abs(dy) <= dp(36)) (inward / dp(96)).coerceIn(0f, 1f) else 0f
            val ready = swipe >= if (locking) .75f else 1f
            if (ready && !locking) BubbleStyle.tick(row, prefs)
            locking = ready
            meter.invalidate()
            return
        }
        locking = false
        swipe = 0f

        // The wider exit radius avoids repeated haptics from slight finger movement.
        val radius = dp(if (armed) 80 else 56).toFloat()
        val distanceX = fingerX - centerX
        val distanceY = fingerY.coerceAtMost(screen.bottom.toFloat()) - centerY
        val inside = distanceX * distanceX + distanceY * distanceY <= radius * radius
        if (!revealed || armed != inside) {
            armed = inside
            (cross.background as GradientDrawable).setColor(
                when {
                    !armed -> 0xB8000000.toInt()
                    sleep -> 0xF0454850.toInt()
                    else -> 0xFFF04459.toInt()
                })
            if (armed) BubbleStyle.tick(row, prefs)
        }
        if (!revealed) {
            cross.setImageResource(if (sleep) R.drawable.ic_sleep else R.drawable.ic_cancel)
            target.title = if (sleep) "TinyFlow snooze" else "TinyFlow cancel"
            target.x = centerX - target.width / 2
            target.y = centerY - target.height / 2
            revealed = addOverlay(cross, target)
        }

        // Move the existing recording window without updating the saved dock position.
        val bubbleSize = if (sleep) diameter else size
        val left = ((if (armed) centerX else fingerX.roundToInt()) - bubbleSize / 2)
            .coerceIn(screen.left, maxOf(screen.left, screen.right - bubbleSize))
        val top = ((if (armed) centerY else fingerY.roundToInt()) - bubbleSize / 2)
            .coerceIn(screen.top, maxOf(screen.top, screen.bottom - bubbleSize))
        if (params.width != bubbleSize || params.x != left || params.y != top) {
            params.width = bubbleSize
            params.x = left
            params.y = top
            updateOverlay(row, params)
            positionCaption()
        }
    }

    fun resetTouch() {
        locking = false
        swipe = 0f
        clearTarget()
        main.removeCallbacks(hold)
        discardPrime()
        val wasHolding = gesture.holding
        val restore = gesture.dragging
        gesture.reset()
        if (wasHolding && active && !inProcessing) layoutRecording()
        if (restore) place()
    }

    private fun handleTouch(event: MotionEvent, onButton: Boolean): Boolean {
        if (!visible) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                manuallyPlaced = true
                stopSlide()
                gesture.down(onButton)
                downX = event.rawX
                downY = event.rawY
                originX = params.x
                originY = params.y
                pressX = originX + event.x
                pressY = originY + event.y
                if (onButton) {
                    prime()
                    main.postAtTime(hold, event.downTime + BubbleGesture.HOLD_MS)
                }
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                val wasDragging = gesture.dragging
                gesture.move(dx, dy)
                if (gesture.holding) updateTarget(dx, dy)
                if (gesture.dragging) {
                    main.removeCallbacks(hold)
                    if (onButton && !wasDragging) discardPrime()
                    if (onButton) updateTarget(dx, dy, sleep = true)
                    else movePanel(dx, dy)
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    main.removeCallbacks(hold)
                    val shouldCancel = armed
                    val handsFree = locking
                    locking = false
                    swipe = 0f
                    if (armed || gesture.holding) clearTarget() else dismissTarget()
                    when (gesture.release()) {
                        BubbleGesture.Release.TAP -> idle.performClick()
                        BubbleGesture.Release.FINISH -> when {
                            shouldCancel -> cancel()
                            handsFree -> layoutRecording()
                            else -> { BubbleStyle.tick(row, prefs); finish() }
                        }
                        BubbleGesture.Release.DROP -> if (shouldCancel) snooze() else saveAndDock()
                        BubbleGesture.Release.NONE -> Unit
                    }
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                val held = gesture.holding
                resetTouch()
                if (held) cancel() else place(slide = true)
            }
        }
        return true
    }

    private fun movePanel(dx: Float, dy: Float) {
        val left = (originX + dx).roundToInt().coerceIn(screen.left,
            maxOf(screen.left, screen.right - params.width))
        val top = (originY + dy).roundToInt().coerceIn(screen.top,
            maxOf(screen.top, screen.bottom - params.height))
        if (left != params.x || top != params.y) {
            params.x = left
            params.y = top
            updateOverlay(row, params)
            positionCaption()
        }
    }

    private fun saveAndDock() {
        BubbleStyle.tick(row, prefs)
        // Save the free position too, so turning off snapping restores the original drop.
        position = BubblePosition.fromDrag(params.x - screen.left, params.y - screen.top,
            screen.width(), screen.height(), params.height, params.width)
        prefs.edit {
            putFloat("screenX", position.horizontal)
            putFloat("screenY", position.vertical)
        }
        place(slide = true)
    }
}
