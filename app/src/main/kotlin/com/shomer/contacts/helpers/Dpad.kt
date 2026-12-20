package com.shomer.contacts.helpers

import org.fossify.commons.extensions.getProperTextColor
import android.widget.TextView
import android.view.Gravity
import android.util.TypedValue
import android.graphics.drawable.InsetDrawable
import android.graphics.Paint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.ContextThemeWrapper
import androidx.appcompat.widget.PopupMenu
import androidx.core.widget.NestedScrollView
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.getColoredMaterialStatusBarColor
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.views.MyAppBarLayout
import org.fossify.commons.extensions.getProperBackgroundColor
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.normalizeString
import com.shomer.contacts.R

/**
 * Helpers for keypad / D-pad phones (Qin F21, Dumber Mini, Doov R77 Pro…).
 */

/** Clearly visible highlight for the focused item, used as a View foreground. */
fun Context.dpadFocusForeground(): Drawable {
    val primary = getProperPrimaryColor()
    val strokeWidth = (2 * resources.displayMetrics.density).toInt().coerceAtLeast(2)
    val focused = GradientDrawable().apply {
        // Shomer modern focus: a lighter blue-tinted fill, a 2dp accent outline, rounded corners
        setColor(ColorUtils.setAlphaComponent(primary, 0x30))
        setStroke(strokeWidth, primary)
        cornerRadius = 10 * resources.displayMetrics.density
    }

    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), focused)
        addState(intArrayOf(), ColorDrawable(0))
    }
}

fun View.applyDpadFocusHighlight() {
    foreground = context.dpadFocusForeground()
}

private val T9_KEYS = mapOf(
    'a' to '2', 'b' to '2', 'c' to '2',
    'd' to '3', 'e' to '3', 'f' to '3',
    'g' to '4', 'h' to '4', 'i' to '4',
    'j' to '5', 'k' to '5', 'l' to '5',
    'm' to '6', 'n' to '6', 'o' to '6',
    'p' to '7', 'q' to '7', 'r' to '7', 's' to '7',
    't' to '8', 'u' to '8', 'v' to '8',
    'w' to '9', 'x' to '9', 'y' to '9', 'z' to '9',
    // Hebrew, the usual Israeli keypad layout (final forms on the same key as the letter)
    'ד' to '2', 'ה' to '2', 'ו' to '2',
    'א' to '3', 'ב' to '3', 'ג' to '3',
    'מ' to '4', 'ם' to '4', 'נ' to '4', 'ן' to '4',
    'י' to '5', 'כ' to '5', 'ך' to '5', 'ל' to '5',
    'ז' to '6', 'ח' to '6', 'ט' to '6',
    'ר' to '7', 'ש' to '7', 'ת' to '7',
    'צ' to '8', 'ץ' to '8', 'ק' to '8',
    'ס' to '9', 'ע' to '9', 'פ' to '9', 'ף' to '9',
    ' ' to '0'
)

/** "Ján Novák" -> "526066825" so digit queries can match names like on old phones. */
fun String.toT9(): String = normalizeString().lowercase().map { T9_KEYS[it] ?: it }.joinToString("")

/** True if the full name or any of its words starts with the T9 digit sequence, like smart dial on old phones. */
fun String.matchesT9(digits: String): Boolean {
    if (digits.isEmpty() || !digits.all { it in '0'..'9' }) {
        return false
    }

    val t9 = toT9()
    return t9.startsWith(digits) || t9.split('0').any { it.startsWith(digits) }
}

fun RecyclerView.focusedAdapterPosition(): Int {
    val focused = findFocus() ?: return RecyclerView.NO_POSITION
    val item = findContainingItemView(focused) ?: return RecyclerView.NO_POSITION
    return getChildAdapterPosition(item)
}

/**
 * Focuses the given row. If it needs layout first, the request is bound to the
 * original list/adapter, data, focus and window rather than a bare row number.
 */
fun RecyclerView.focusItem(
    position: Int = RecyclerView.NO_POSITION,
    waitForLayout: Boolean = false,
    scroll: RecyclerView.(Int) -> Unit = { scrollToPosition(it) },
    onFinished: () -> Unit = {}
): Boolean {
    rootView.cancelDpadFocusRetry()
    val originalAdapter = adapter ?: return false
    val count = originalAdapter.itemCount
    if (count == 0 || visibility != View.VISIBLE) return false

    val target = if (position in 0 until count) position else {
        (layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition()?.takeIf { it in 0 until count } ?: 0
    }

    val alreadyLaidOut = findViewHolderForAdapterPosition(target)
    if (!waitForLayout && hasWindowFocus() && alreadyLaidOut != null && canUseDpadList(visibleBounds = true) &&
        alreadyLaidOut.itemView.requestFocusFromTouch()) {
        onFinished()
        return true
    }

    val retry = DpadFocusRetry(this, originalAdapter, target, onFinished)
    rootView.setTag(R.id.dpad_focus_retry, retry)
    retry.start(scroll)
    return true
}

internal fun View.cancelDpadFocusRetry() {
    (rootView.getTag(R.id.dpad_focus_retry) as? DpadFocusRetry)?.finish()
}

private fun RecyclerView.canUseDpadList(visibleBounds: Boolean = false): Boolean {
    if (!isAttachedToWindow || !isShown || (visibleBounds && !getGlobalVisibleRect(Rect()))) return false
    var ancestor = parent
    while (ancestor is ViewGroup) {
        if (ancestor.descendantFocusability == ViewGroup.FOCUS_BLOCK_DESCENDANTS) return false
        ancestor = ancestor.parent
    }
    return true
}

private class DpadFocusRetry(
    private val list: RecyclerView,
    private val originalAdapter: RecyclerView.Adapter<*>,
    private val position: Int,
    private val onFinished: () -> Unit
) {
    private val root = list.rootView
    private val tree = root.viewTreeObserver
    private val state = FocusRetryState(originalAdapter, currentItemId())
    private var remaining = 20
    private var finished = false
    private var applyingFocus = false
    private val attempt = Runnable { tryFocus() }

    private fun currentItemId(): Long? = if (originalAdapter.hasStableIds() && position in 0 until originalAdapter.itemCount) {
        originalAdapter.getItemId(position)
    } else null

    private val adapterObserver = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() = finish()
        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = finish()
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = finish()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = finish()
        override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = finish()
    }
    private val attachObserver = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = finish()
    }
    private val focusObserver = ViewTreeObserver.OnGlobalFocusChangeListener { old, new ->
        val restoredByLayout = new != null && (new === list || list.findContainingItemView(new) != null) &&
            (list.isComputingLayout || list.isLayoutRequested)
        // Ignore a recycled/restored child during our own layout, not focus entering another surface.
        if (!applyingFocus && new != null && old !== new && !restoredByLayout) finish()
    }
    private val touchObserver = object : RecyclerView.SimpleOnItemTouchListener() {
        override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) list.post { finish() }
            return false
        }
    }
    private val windowObserver = ViewTreeObserver.OnWindowFocusChangeListener {
        state.windowFocusChanged(it)
        if (!state.canContinue(list.adapter, currentItemId(), true)) finish()
    }

    fun start(scroll: RecyclerView.(Int) -> Unit) {
        state.windowFocusChanged(list.hasWindowFocus())
        originalAdapter.registerAdapterDataObserver(adapterObserver)
        list.addOnAttachStateChangeListener(attachObserver)
        list.addOnItemTouchListener(touchObserver)
        tree.addOnGlobalFocusChangeListener(focusObserver)
        tree.addOnWindowFocusChangeListener(windowObserver)
        list.scroll(position)
        if (!finished) list.post(attempt)
    }

    private fun tryFocus() {
        if (!state.canContinue(list.adapter, currentItemId(), list.canUseDpadList() &&
                position in 0 until originalAdapter.itemCount)) {
            finish()
            return
        }
        val holder = list.findViewHolderForAdapterPosition(position)
        if (holder != null && list.canUseDpadList(visibleBounds = true) && state.mayRequestFocus(list.hasWindowFocus())) {
            applyingFocus = true
            val accepted = try { holder.itemView.requestFocusFromTouch() } finally { applyingFocus = false }
            if (accepted) {
                finish(restore = false)
                onFinished()
                return
            }
        }
        if (remaining-- > 0) {
            list.postDelayed(attempt, 50L)
        } else {
            finish()
        }
    }

    fun finish(restore: Boolean = true) {
        if (finished) return
        finished = true
        state.invalidate()
        list.removeCallbacks(attempt)
        originalAdapter.unregisterAdapterDataObserver(adapterObserver)
        list.removeOnAttachStateChangeListener(attachObserver)
        list.removeOnItemTouchListener(touchObserver)
        if (tree.isAlive) {
            tree.removeOnGlobalFocusChangeListener(focusObserver)
            tree.removeOnWindowFocusChangeListener(windowObserver)
        }
        if (root.getTag(R.id.dpad_focus_retry) === this) root.setTag(R.id.dpad_focus_retry, null)
        if (restore) onFinished()
    }
}

/** Light or dark theme for popups/dialogs, following the app's background color (or Material You). */
fun Context.isDpadDarkTheme(): Boolean = getProperBackgroundColor().getContrastColor() == Color.WHITE

fun Context.dpadPopupTheme(): Int = if (isDpadDarkTheme()) R.style.DpadPopupOverlay_Dark else R.style.DpadPopupOverlay_Light

/** A popup menu matching the app's light/dark colors (the plain one is always dark). */
fun Context.dpadPopupMenu(anchor: View) = PopupMenu(ContextThemeWrapper(this, dpadPopupTheme()), anchor)

/**
 * Top bar for keypad phones: always filled with the colored top bar color (instead of turning colored only when
 * scrolled), 40dp high with a smaller title, and no back arrow (the phone has a Back key).
 */
fun BaseSimpleActivity.dpadCompactTopBar(appBar: MyAppBarLayout, scrollingView: NestedScrollView?) {
    scrollingView?.setOnScrollChangeListener(null as NestedScrollView.OnScrollChangeListener?)
    appBar.toolbar?.apply {
        navigationIcon = null
        layoutParams = layoutParams.apply { height = resources.getDimensionPixelSize(R.dimen.dpad_toolbar_height) }
        minimumHeight = 0
        setTitleTextAppearance(context, R.style.DpadTopBarTitle)
    }
    updateTopBarColors(appBar, getColoredMaterialStatusBarColor())
}

/**
 * One-line text fields in dialogs keep the up/down arrows for the text cursor, so the focus never got to the rows or
 * buttons below them: move the focus with up/down instead (left/right still move the cursor).
 */
fun View.moveFocusOnUpDown() {
    setOnKeyListener { view, keyCode, event ->
        val direction = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            else -> return@setOnKeyListener false
        }
        val next = view.focusSearch(direction) ?: if (direction == View.FOCUS_DOWN) {
            (view.rootView as? android.view.ViewGroup)?.let { root ->
                android.view.FocusFinder.getInstance().findNextFocus(root, view, View.FOCUS_FORWARD)
            }
        } else null
        if (next == null || next == view) {
            return@setOnKeyListener false
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            next.requestFocus()
        }
        true
    }
}

/**
 * The "add" action of an empty tab or group as a round "+" button instead of an underlined text link; [label] is read
 * out by accessibility. Focused, it gets a round frame.
 */
fun TextView.makeRoundAddButton(label: String) {
    val density = resources.displayMetrics.density
    val primary = context.getProperPrimaryColor()
    contentDescription = label
    text = "+"
    paintFlags = paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv()
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
    includeFontPadding = false
    gravity = Gravity.CENTER
    setPadding(0, 0, 0, (2 * density).toInt())
    setTextColor(primary.getContrastColor())
    isFocusable = true

    val size = resources.getDimensionPixelSize(R.dimen.dpad_round_add_button_size)
    layoutParams = layoutParams?.apply {
        width = size
        height = size
    }

    val circle = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(primary)
    }
    background = InsetDrawable(circle, (6 * density).toInt())
    foreground = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setStroke((3 * density).toInt(), context.getProperTextColor())
        })
    }
}
