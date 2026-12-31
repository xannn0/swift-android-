package dev.swift.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

/**
 * On-screen controls drawn over the game: a floating move stick on the left, the player's buttons, and the rest of the
 * screen as the mouse. In the world, dragging looks around, a tap attacks and a long press holds attack (break blocks).
 * In menus the touch is the cursor, so tapping clicks. Every key sent is a real GLFW key.
 * The buttons come from [ControlLayout]: the defaults, or whatever the player built in the editor.
 */
class GameControls(ctx: Context, private val editMode: Boolean = false) : View(ctx) {
    val layout = ControlLayout.load(ctx)
    /** Called in the editor when the selection changes (null = none). */
    var onSelect: ((ControlLayout.Spec?) -> Unit)? = null
    private var selectedId: String? = null

    private class Btn(val spec: ControlLayout.Spec) {
        var cx = 0f; var cy = 0f; var r = 0f; var pressed = false; var latched = false; var pointer = -1
    }

    private val d = resources.displayMetrics.density
    private val btns = ArrayList<Btn>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF }
    private val fillOn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA3D7BFF.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = 0x99FFFFFF.toInt() }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEEFFFFFF.toInt(); textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = 0xFF2D7DFF.toInt() }
    private val ui = Handler(Looper.getMainLooper())

    // Move stick
    private var stickPointer = -1
    private var stickX = 0f; private var stickY = 0f   // origin
    private var thumbX = 0f; private var thumbY = 0f
    private val stickR get() = 62f * d
    private val moveKeys = intArrayOf(87, 65, 83, 68)  // W A S D
    private val moveDown = BooleanArray(4)
    private var sprint = false

    // Look / cursor pointer
    private var lookPointer = -1
    private var lastX = 0f; private var lastY = 0f; private var downX = 0f; private var downY = 0f
    private var downTime = 0L
    private var moved = false
    private var holdingAttack = false
    private var guiHidden = false
    private var curX = -1f; private var curY = -1f
    private val ptr = android.graphics.Path()
    private val ptrFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val ptrLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = 0xFF000000.toInt() }
    private var grabbedAtDown = false
    private val longPress = Runnable { if (lookPointer >= 0 && !moved && grabbedAtDown) { holdingAttack = true; GameBridge.button(0, true) } }

    /** Mouse speed in game pixels per touch pixel. */
    var sensitivity = layout.sensitivity.toDouble()

    private val baseR get() = 26f * d

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { ensureButtons(); layoutButtons(); resetStick() }

    private fun resetStick() {
        val m = 14f * d
        if (stickPointer < 0) { stickX = m + stickR + 28 * d; stickY = height - m - stickR - 20 * d; thumbX = stickX; thumbY = stickY }
    }

    /** The default buttons, laid out like Pojav: D-pad on the left, jump/hit/use on the right, key row along the top. */
    private fun defaultButtons(): MutableList<ControlLayout.Spec> {
        val w = width.toFloat(); val h = height.toFloat(); val m = 14f * d
        val out = ArrayList<ControlLayout.Spec>()
        fun add(id: String, label: String, key: Int, mouse: Int, mode: Int, x: Float, y: Float, r: Float, shape: Int = ControlLayout.ROUND, menu: Boolean = false, game: Boolean = true) =
            out.add(ControlLayout.Spec(id, label, key, mouse, mode, shape, (x / w).coerceIn(0.02f, 0.98f), (y / h).coerceIn(0.03f, 0.97f), r / baseR, true, 1f, game, menu))
        // Left: movement D-pad with sprint in the middle (hidden if the move stick is on).
        val cx = m + 84 * d; val cy = h - m - 84 * d
        if (!layout.joystick) {
            add("W", "W", 87, -1, ControlLayout.HOLD, cx, cy - 54 * d, 24 * d)
            add("S", "S", 83, -1, ControlLayout.HOLD, cx, cy + 54 * d, 24 * d)
            add("A", "A", 65, -1, ControlLayout.HOLD, cx - 54 * d, cy, 24 * d)
            add("D", "D", 68, -1, ControlLayout.HOLD, cx + 54 * d, cy, 24 * d)
            add("SPRINT", "RUN", 341, -1, ControlLayout.TOGGLE, cx, cy, 20 * d)
        }
        // Right: jump, hit, use, sneak.
        add("JUMP", "JUMP", 32, -1, ControlLayout.HOLD, w - m - 48 * d, h - m - 48 * d, 40 * d)
        add("SNEAK", "SNEAK", 340, -1, ControlLayout.HOLD, w - m - 144 * d, h - m - 40 * d, 30 * d)
        add("HIT", "HIT", -1, 0, ControlLayout.HOLD, w - m - 50 * d, h - m - 158 * d, 34 * d)
        add("USE", "USE", -1, 1, ControlLayout.HOLD, w - m - 134 * d, h - m - 138 * d, 30 * d)
        // Top left: the keys Pojav puts there.
        var x = m + 24 * d
        for ((l, k) in listOf("ESC" to 256, "F3" to 292, "F5" to 294, "TAB" to 258, "CHAT" to 84)) {
            add(l, l, k, -1, ControlLayout.TAP, x, m + 22 * d, 20 * d, ControlLayout.SQUARE, menu = (l == "ESC")); x += 50 * d
        }
        add("GUI", "GUI", ControlLayout.HIDE_GUI, -1, ControlLayout.TAP, x, m + 22 * d, 20 * d, ControlLayout.SQUARE, menu = false)
        // Top right.
        var rx = w - m - 24 * d
        for ((l, k) in listOf("INV" to 69, "DROP" to 81, "SWAP" to 70)) { add(l, l, k, -1, ControlLayout.TAP, rx, m + 22 * d, 20 * d, ControlLayout.SQUARE); rx -= 50 * d }
        // Hotbar slots, just above Minecraft's own hotbar.
        val step = 2 * 16f * d + 4 * d
        for (i in 1..9) add("H$i", "$i", 48 + i, -1, ControlLayout.TAP, w / 2f + (i - 5) * step, h - 86 * d, 16 * d, ControlLayout.SQUARE)
        return out
    }

    private fun ensureButtons() {
        if (width == 0 || layout.buttons != null) return
        layout.buttons = defaultButtons()
    }

    private fun layoutButtons() {
        if (width == 0) return
        ensureButtons()
        val old = btns.associateBy { it.spec.id }
        btns.clear()
        for (s in layout.buttons!!) {
            val b = old[s.id] ?: Btn(s)
            val nb = if (b.spec === s) b else Btn(s)
            nb.cx = s.x * width; nb.cy = s.y * height; nb.r = baseR * s.scale * layout.scale
            if (b === nb) { nb.pressed = b.pressed } else { nb.pointer = -1 }
            btns.add(nb)
        }
    }

    // ---- Editor API ----
    fun selected(): ControlLayout.Spec? = layout.buttons?.firstOrNull { it.id == selectedId }
    fun resizeSelected(factor: Float) { selected()?.let { it.scale = (it.scale * factor).coerceIn(0.4f, 3f) }; layoutButtons(); invalidate() }
    fun toggleSelected() { selected()?.let { it.visible = !it.visible }; notifySelect(); invalidate() }
    fun resetLayout() { layout.buttons = null; layout.legacy.clear(); selectedId = null; ensureButtons(); layoutButtons(); notifySelect(); invalidate() }
    fun saveLayout() = layout.save()
    /** Called after the editor changed the selected button's key, label or behaviour. */
    fun refresh() { layoutButtons(); invalidate() }
    fun addButton(): ControlLayout.Spec {
        ensureButtons()
        val s = ControlLayout.Spec("c" + System.currentTimeMillis(), "F", key = 70, mode = ControlLayout.TAP, x = 0.5f, y = 0.45f)
        layout.buttons!!.add(s); selectedId = s.id; layoutButtons(); notifySelect(); invalidate()
        return s
    }
    fun cloneSelected(): ControlLayout.Spec? {
        val s = selected() ?: return null
        val c = s.copySpec("c" + System.currentTimeMillis()); layout.buttons!!.add(c); selectedId = c.id; layoutButtons(); notifySelect(); invalidate(); return c
    }
    fun deleteSelected() { val s = selected() ?: return; layout.buttons!!.remove(s); selectedId = null; layoutButtons(); notifySelect(); invalidate() }
    private fun notifySelect() { onSelect?.invoke(selected()) }

    private var dragLast = Pair(0f, 0f)
    private var dragging = false

    private fun editTouch(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val b = btns.lastOrNull { hypot(x - it.cx, y - it.cy) <= it.r + 8 * d }
                selectedId = b?.spec?.id; dragging = b != null; dragLast = Pair(x, y); notifySelect()
            }
            MotionEvent.ACTION_MOVE -> if (dragging) {
                val s = selected() ?: return true
                s.x = (s.x + (x - dragLast.first) / width).coerceIn(0.02f, 0.98f)
                s.y = (s.y + (y - dragLast.second) / height).coerceIn(0.03f, 0.97f)
                dragLast = Pair(x, y); layoutButtons()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        invalidate()
        return true
    }

    private fun setKey(key: Int, down: Boolean) = GameBridge.key(key, down)

    private fun applyStick() {
        val dx = thumbX - stickX; val dy = thumbY - stickY
        val t = stickR * 0.32f
        val want = booleanArrayOf(dy < -t, dx < -t, dy > t, dx > t)
        for (i in 0..3) if (want[i] != moveDown[i]) { moveDown[i] = want[i]; setKey(moveKeys[i], want[i]) }
        val s = dy < -stickR * 0.95f
        if (s != sprint) { sprint = s; setKey(341, s) }
    }

    private fun releaseStick() {
        stickPointer = -1
        for (i in 0..3) if (moveDown[i]) { moveDown[i] = false; setKey(moveKeys[i], false) }
        if (sprint) { sprint = false; setKey(341, false) }
        resetStick()
    }

    /** A button shows in the game, in menus, or both, as the player chose. */
    private fun shown(s: ControlLayout.Spec) = s.visible && (if (GameBridge.grabbing) s.inGame else s.inMenu) && (!guiHidden || s.key == ControlLayout.HIDE_GUI)

    private fun hit(x: Float, y: Float): Btn? = btns.lastOrNull { shown(it.spec) && hypot(x - it.cx, y - it.cy) <= it.r + 6 * d }

    private fun send(s: ControlLayout.Spec, down: Boolean) { if (s.mouse >= 0) GameBridge.button(s.mouse, down) else if (s.key >= 0) GameBridge.key(s.key, down) }

    private fun touchDown(b: Btn) {
        b.pressed = true
        if (b.spec.key == ControlLayout.HIDE_GUI) { guiHidden = !guiHidden; return }
        when (b.spec.mode) {
            ControlLayout.HOLD -> send(b.spec, true)
            ControlLayout.TOGGLE -> { b.latched = !b.latched; send(b.spec, b.latched) }
        }
    }

    private fun touchUp(b: Btn) {
        b.pressed = false
        if (b.spec.key == ControlLayout.HIDE_GUI) return
        when (b.spec.mode) {
            ControlLayout.HOLD -> send(b.spec, false)
            ControlLayout.TAP -> { send(b.spec, true); send(b.spec, false) }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editMode) return editTouch(e)
        val idx = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val id = e.getPointerId(idx); val x = e.getX(idx); val y = e.getY(idx)
                val b = hit(x, y)
                if (b != null) { b.pointer = id; touchDown(b) }
                else if (layout.joystick && !guiHidden && GameBridge.grabbing && x < width * 0.38f && y > height * 0.3f && stickPointer < 0) {
                    stickPointer = id; stickX = x; stickY = y; thumbX = x; thumbY = y
                } else if (lookPointer < 0) {
                    lookPointer = id; lastX = x; lastY = y; downX = x; downY = y; downTime = SystemClock.uptimeMillis(); moved = false
                    grabbedAtDown = GameBridge.grabbing
                    if (grabbedAtDown && layout.gestures) ui.postDelayed(longPress, layout.longPressMs.toLong())
                    else { curX = x; curY = y; GameBridge.cursor(x.toDouble(), y.toDouble()); GameBridge.button(0, true) }
                }
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i); val x = e.getX(i); val y = e.getY(i)
                if (id == stickPointer) {
                    val dx = x - stickX; val dy = y - stickY; val len = hypot(dx, dy)
                    val k = if (len > stickR) stickR / len else 1f
                    thumbX = stickX + dx * k; thumbY = stickY + dy * k; applyStick()
                } else if (id == lookPointer) {
                    if (grabbedAtDown) {
                        if (abs(x - downX) > 10 * d || abs(y - downY) > 10 * d) moved = true
                        if (moved && !holdingAttack) ui.removeCallbacks(longPress)
                        GameBridge.moveCursor((x - lastX) * sensitivity, (y - lastY) * sensitivity)
                    } else { curX = x; curY = y; GameBridge.cursor(x.toDouble(), y.toDouble()) }
                    lastX = x; lastY = y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val id = e.getPointerId(idx)
                btns.firstOrNull { it.pointer == id }?.let { b -> b.pointer = -1; touchUp(b) }
                if (id == stickPointer) releaseStick()
                if (id == lookPointer) {
                    ui.removeCallbacks(longPress)
                    if (!grabbedAtDown) { GameBridge.cursor(e.getX(idx).toDouble(), e.getY(idx).toDouble()); GameBridge.button(0, false) }
                    else if (holdingAttack) { holdingAttack = false; GameBridge.button(0, false) }
                    else if (layout.gestures && !moved && SystemClock.uptimeMillis() - downTime < 300) { GameBridge.button(0, true); GameBridge.button(0, false) }
                    lookPointer = -1
                }
            }
        }
        invalidate()
        return true
    }

    private val rect = RectF()
    override fun onDraw(c: Canvas) {
        val inWorld = !editMode && GameBridge.grabbing
        // In menus, show the pointer where the game thinks the mouse is, so it's clear what a tap will press.
        if (!editMode && !inWorld && curX >= 0) {
            val s = 14f * d
            ptr.rewind(); ptr.moveTo(curX, curY); ptr.lineTo(curX, curY + s * 1.5f); ptr.lineTo(curX + s * 0.42f, curY + s * 1.15f)
            ptr.lineTo(curX + s * 0.85f, curY + s * 1.3f); ptr.close()
            c.drawPath(ptr, ptrFill); c.drawPath(ptr, ptrLine)
        }
        if (editMode) { c.drawColor(0xFF0B1220.toInt()); val gp = Paint().apply { color = 0x14FFFFFF }; var gx = 0f; while (gx < width) { c.drawRect(gx, 0f, gx + 1, height.toFloat(), gp); gx += 40 * d }; var gy = 0f; while (gy < height) { c.drawRect(0f, gy, width.toFloat(), gy + 1, gp); gy += 40 * d } }
        val op = layout.opacity
        // Quiet by design: thin outlines and light text over the game, so you can see what you're playing.
        if (layout.joystick && !guiHidden && (inWorld || editMode)) {
            fill.alpha = (0x1C * op).toInt(); line.alpha = (0x66 * op).toInt(); fillOn.alpha = (0x88 * op).toInt()
            c.drawCircle(stickX, stickY, stickR, fill); c.drawCircle(stickX, stickY, stickR, line)
            c.drawCircle(thumbX, thumbY, stickR * 0.4f, fillOn)
        }
        for (b in btns) {
            val s = b.spec
            if (!editMode && !shown(s)) continue
            val dim = editMode && !(s.visible && s.inGame || s.visible && s.inMenu)
            val k = if (dim) 0.3f else op * s.opacity
            val on = b.pressed || b.latched
            fill.alpha = ((if (on) 0x00 else 0x1C) * k).toInt(); line.alpha = (0x66 * k).toInt(); fillOn.alpha = (0xA0 * k).toInt()
            label.alpha = (0xE6 * k).toInt()
            when (s.shape) {
                ControlLayout.TEXT -> if (on) { rect.set(b.cx - b.r, b.cy - b.r * 0.6f, b.cx + b.r, b.cy + b.r * 0.6f); c.drawRoundRect(rect, 8 * d, 8 * d, fillOn) }
                ControlLayout.SQUARE -> {
                    rect.set(b.cx - b.r, b.cy - b.r, b.cx + b.r, b.cy + b.r)
                    c.drawRoundRect(rect, 10 * d, 10 * d, if (on) fillOn else fill); c.drawRoundRect(rect, 10 * d, 10 * d, line)
                }
                else -> { c.drawCircle(b.cx, b.cy, b.r, if (on) fillOn else fill); c.drawCircle(b.cx, b.cy, b.r, line) }
            }
            label.textSize = 11f * d * (b.r / (26f * d)).coerceIn(0.7f, 1.7f)
            while (label.measureText(s.label) > b.r * 1.7f && label.textSize > 6f * d) label.textSize -= 0.5f * d
            c.drawText(s.label, b.cx, b.cy + label.textSize * 0.35f, label)
            if (editMode && s.id == selectedId) c.drawCircle(b.cx, b.cy, b.r + 5 * d, ring)
        }
    }

    override fun onDetachedFromWindow() { ui.removeCallbacks(longPress); super.onDetachedFromWindow() }
}
