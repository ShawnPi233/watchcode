package io.ocwatch.app.ui

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.core.widget.doAfterTextChanged

internal class DraftEditor(context: Context) : EditText(context) {
    var changed: ((TextFieldValue) -> Unit)? = null
    var imeShown: ((Boolean) -> Unit)? = null
    /** Reading mode lasts until a separate tap. */
    var browsing: ((Boolean) -> Unit)? = null
    private var rendering = false
    private val ime get() = context.getSystemService(InputMethodManager::class.java)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var touchX = 0f
    private var touchY = 0f
    private var dragged = false
    var reading = false
    var progress: ((Float, Float) -> Unit)? = null
    private val viewport get() = (height - totalPaddingTop - totalPaddingBottom).coerceAtLeast(1)
    private val travel get() = ((layout?.height ?: 0) - viewport).coerceAtLeast(0)
    private var remainder = 0f
    fun turnBy(delta: Float): Float {
        if (!isEnabled || layout == null) return 0f
        val limit = travel
        if (limit == 0) return 0f
        if (!reading) {
            reading = true
            browsing?.invoke(true)
            reportScroll()
        }
        val start = scrollY.coerceIn(0, limit) + remainder
        val target = (start + delta).coerceIn(0f, limit.toFloat())
        remainder = target - target.toInt()
        scrollTo(scrollX, target.toInt())
        return target - start
    }

    private fun reportScroll() {
        val extent = viewport
        val range = extent + travel
        val span = range - extent
        val pos = if (span > 0) (scrollY.toFloat() / span).coerceIn(0f, 1f) else 0f
        progress?.invoke(pos, if (span > 0) extent.toFloat() / range else 1f)

    }

    init {
        background = null
        setPadding(0, 0, 0, 0)
        gravity = Gravity.TOP or Gravity.START
        textSize = 15f
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        setHorizontallyScrolling(false)
        maxLines = Int.MAX_VALUE
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        showSoftInputOnFocus = false
        setOnEditorActionListener { _, action, event ->
            if (action in listOf(EditorInfo.IME_ACTION_DONE, EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_SEND) ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER || action == EditorInfo.IME_NULL) {
                finishInput()
                true
            } else false
        }
        doAfterTextChanged { removeCallbacks(syncCaret); publish() }
        setOnApplyWindowInsetsListener { v, insets ->
            imeShown?.invoke(insets.isVisible(WindowInsets.Type.ime()))
            v.onApplyWindowInsets(insets)
            insets
        }
    }

    override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(info) ?: return null
        info.imeOptions = imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION.inv()
        info.inputType = info.inputType and (InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE).inv()
        return object : InputConnectionWrapper(base, false) {
            private fun done(): Boolean {
                super.finishComposingText()
                finishInput()
                return true
            }
            override fun performEditorAction(actionCode: Int): Boolean = done()
            override fun sendKeyEvent(event: KeyEvent): Boolean {
                val before = text?.toString()
                val handled = if (event.keyCode != KeyEvent.KEYCODE_ENTER && event.keyCode != KeyEvent.KEYCODE_NUMPAD_ENTER)
                    super.sendKeyEvent(event) else event.action != KeyEvent.ACTION_DOWN || done()
                if (text?.toString() != before) { removeCallbacks(syncCaret); publish() }
                return handled
            }
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
                when (text?.toString()) {
                    "\n", "\r", "\r\n" -> done()
                    else -> super.commitText(text, newCursorPosition)
                }
        }
    }

    private var tapped = -1
    private val syncCaret = Runnable {
        if (hasFocus() && isEnabled && tapped in 0..length() && !hasSelection()) {
            setSelection(tapped)
            // Wear Gboard initializes its own editor after the initial connection.
            ime?.updateSelection(this, -1, -1, -1, -1)
            ime?.updateSelection(this, tapped, tapped, -1, -1)
        }
    }
    private val releaseFocus = Runnable { if (hasFocus()) clearFocus() }
    private fun finishInput() {
        removeCallbacks(syncCaret)
        windowInsetsController?.hide(WindowInsets.Type.ime())
        ime?.hideSoftInputFromWindow(windowToken, 0)
        removeCallbacks(releaseFocus)
        postDelayed(releaseFocus, 300)
    }

    private fun publish() {
        if (rendering || changed == null || selectionStart < 0 || selectionEnd < 0) return
        changed?.invoke(TextFieldValue(text.toString(), TextRange(selectionStart, selectionEnd)))
    }

    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        if (start >= 0 && start != end && reading && !rendering) {
            reading = false
            browsing?.invoke(false)
        }
        publish()
    }

    fun render(value: TextFieldValue) {
        if (text.toString() == value.text && selectionStart == value.selection.start && selectionEnd == value.selection.end) return
        rendering = true
        try {
            if (text.toString() != value.text) setText(value.text)
            setSelection(value.selection.start, value.selection.end)
            bringPointIntoView(value.selection.end)
        } finally { rendering = false }
    }

    private var moving = 0
    private val knob = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val unit get() = resources.displayMetrics.density
    private fun handle(start: Boolean): android.graphics.PointF {
        val at = if (start) minOf(selectionStart, selectionEnd) else maxOf(selectionStart, selectionEnd)
        val line = layout.getLineForOffset(at)
        val x = layout.getPrimaryHorizontal(at) + totalPaddingLeft + (if (start) -6 else 6) * unit
        val y = layout.getLineBottom(line) + totalPaddingTop + 3 * unit
        return android.graphics.PointF(x.coerceIn(6 * unit, width - 6 * unit), y.coerceIn(scrollY + 6 * unit, scrollY + height - 6 * unit))
    }
    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        if (!hasSelection() || layout == null || width < 12 * unit || height < 12 * unit) return
        knob.color = 0xffffad70.toInt()
        for (start in listOf(true, false)) {
            val p = handle(start)
            canvas.drawCircle(p.x, p.y, 5 * unit, knob)
        }
    }
    private var dxHandle = 0f
    private var dyHandle = 0f
    private fun handleTouch(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            moving = 0
            if (!hasSelection() || layout == null) return false
            fun distance(p: android.graphics.PointF) = kotlin.math.hypot(p.x - e.x, p.y - scrollY - e.y)
            val a = distance(handle(true))
            val b = distance(handle(false))
            if (minOf(a,b) > 17 * unit) return false
            moving = if (a <= b) 1 else 2
            val offset = if (moving == 1) minOf(selectionStart, selectionEnd) else maxOf(selectionStart, selectionEnd)
            dxHandle = layout.getPrimaryHorizontal(offset) - e.x
            dyHandle = layout.getLineTop(layout.getLineForOffset(offset)) + lineHeight / 2f - scrollY - e.y
            parent?.requestDisallowInterceptTouchEvent(true)
            Haptics.scroll(this)
        }
        if (moving == 0) return false
        if (e.actionMasked == MotionEvent.ACTION_MOVE && hasSelection()) {
            if (e.y < 0 || e.y > height) scrollTo(0, (scrollY + (if (e.y < 0) -4 else 4)).coerceIn(0, travel))
            val at = getOffsetForPosition(e.x + dxHandle, e.y + dyHandle).coerceIn(0, length())
            val lo = minOf(selectionStart, selectionEnd)
            val hi = maxOf(selectionStart, selectionEnd)
            if (moving == 1) setSelection(minOf(at, hi - 1), hi) else setSelection(lo, maxOf(at, lo + 1))
            invalidate()
        }
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
            moving = 0
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        if (handleTouch(event)) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragged = false
                touchX = event.x
                touchY = event.y
            }
            MotionEvent.ACTION_MOVE -> if (!dragged && !hasSelection()) {
                val dx = event.x - touchX
                val dy = event.y - touchY
                if (dx * dx + dy * dy > touchSlop * touchSlop) {
                    dragged = true
                    reading = true
                    browsing?.invoke(true)
                    reportScroll()
                }
            }
            MotionEvent.ACTION_UP -> if (!dragged && length() > 0 && event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) {
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.onTouchEvent(cancel)
                cancel.recycle()
                if (!hasSelection()) {
                    val i = getOffsetForPosition(touchX, touchY).coerceIn(0, length() - 1)
                    val words = java.text.BreakIterator.getWordInstance(textLocale)
                    words.setText(text.toString())
                    val end = words.following(i)
                    val start = words.previous()
                    requestFocus()
                    if (start >= 0 && end > start) setSelection(start, end)
                }
                publish()
                return true
            } else if (reading && !dragged && !hasSelection()) {
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.onTouchEvent(cancel)
                cancel.recycle()
                reading = false
                browsing?.invoke(false)
                return true
            }
        }
        // Wear keyboards can cache the selection from the very first input connection.
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            removeCallbacks(releaseFocus)
            removeCallbacks(syncCaret)
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !hasFocus() && selectionStart == selectionEnd) {
            val offset = getOffsetForPosition(event.x, event.y)
            if (offset >= 0) setSelection(offset)
        }
        val consumed = super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && consumed && hasFocus() && !hasSelection() && !dragged) {
            tapped = selectionEnd
            post {
                if (isEnabled && hasFocus() && !hasSelection()) {
                    ime?.updateSelection(this, selectionStart, selectionEnd, -1, -1)
                    ime?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                    postDelayed(syncCaret, 300)
                }
            }
        }
        return consumed
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (reading) reportScroll()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (reading) reportScroll()
    }

    fun typeOver(range: TextRange) {
        removeCallbacks(releaseFocus)
        removeCallbacks(syncCaret)
        requestFocus()
        setSelection(range.min, range.max)
        ime?.restartInput(this)
        ime?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun dismissIme() {
        removeCallbacks(syncCaret)
        removeCallbacks(releaseFocus)
        ime?.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val before = text.toString()
        val handled = super.dispatchKeyEvent(event)
        if (text.toString() != before) {
            removeCallbacks(syncCaret)
            publish()
        }
        return handled
    }

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        // Once the keyboard is already hidden, let Back leave the screen rather than only dropping focus.
        if (keyCode == KeyEvent.KEYCODE_BACK && hasFocus() &&
            rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) dismissIme()
            return true
        }
        return super.onKeyPreIme(keyCode, event)
    }
}
