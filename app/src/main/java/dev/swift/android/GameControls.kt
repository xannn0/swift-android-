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
 * On-screen controls drawn over the game: a floating move stick on the left, action buttons on the right, a hotbar,
 * and the rest of the screen as the mouse. In the world, dragging looks around, a tap attacks and a long press holds
 * attack (break blocks). In menus the touch is the cursor, so tapping clicks. Every key sent is a real GLFW key.
 */
class GameControls(ctx: Context, private val editMode: Boolean = false) : View(ctx) {
    val layout = ControlLayout.load(ctx)
    /** Called in the editor when the selected button changes (null = none). */
    var onSelect: ((String?, Boolean) -> Unit)? = null
    private var selected: String? = null
    private class Btn(val label: String, val key: Int = -1, val mouse: Int = -1, val hold: Boolean = true) {
        var cx = 0f; var cy = 0f; var r = 0f; var pressed = false; var pointer = -1; var visible = true
        val square get() = key in 49..57
        /** Buttons that move and resize together. */
        val group get() = if (square) "HOTBAR" else label
    }

    private val d = resources.displayMetrics.density
    private val buttons = ArrayList<Btn>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF }
    private val fillOn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA3D7BFF.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = 0x99FFFFFF.toInt() }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEEFFFFFF.toInt(); textAlign = Paint.Align.CENTER; isFakeBoldText = true }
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
    private var curX = -1f; private var curY = -1f
    private val ptr = android.graphics.Path()
    private val ptrFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val ptrLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = 0xFF000000.toInt() }
    private var grabbedAtDown = false
    private val longPress = Runnable { if (lookPointer >= 0 && !moved && grabbedAtDown) { holdingAttack = true; GameBridge.button(0, true) } }

    /** Mouse speed in game pixels per touch pixel. */
    var sensitivity = layout.sensitivity.toDouble()

    init {
        fun b(l: String, key: Int = -1, mouse: Int = -1, hold: Boolean = true) = Btn(l, key, mouse, hold).also { buttons.add(it) }
        b("JUMP", key = 32); b("SNEAK", key = 340); b("USE", mouse = 1); b("HIT", mouse = 0)
        b("II", key = 256, hold = false); b("INV", key = 69, hold = false); b("CHAT", key = 84, hold = false)
        b("DROP", key = 81, hold = false); b("VIEW", key = 294, hold = false)
        for (i in 1..9) b("$i", key = 48 + i, hold = false)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { layoutButtons(); resetStick() }

    private fun resetStick() {
        val m = 14f * d
        if (stickPointer < 0) { stickX = m + stickR + 28 * d; stickY = height - m - stickR - 20 * d; thumbX = stickX; thumbY = stickY }
    }

    private fun defaults(): Map<String, Triple<Float, Float, Float>> {
        val w = width.toFloat(); val h = height.toFloat(); val m = 14f * d; val big = 38f * d
        val map = HashMap<String, Triple<Float, Float, Float>>()
        map["JUMP"] = Triple(w - m - big - 8 * d, h - m - big - 8 * d, big)
        map["SNEAK"] = Triple(w - m - big * 3 - 22 * d, h - m - big * 0.8f, big * 0.8f)
        map["USE"] = Triple(w - m - big - 8 * d, h - m - big * 3 - 22 * d, big * 0.9f)
        map["HIT"] = Triple(w - m - big * 3 - 30 * d, h - m - big * 2.2f - 20 * d, big * 0.95f)
        var x = w - m - 22 * d
        for (l in listOf("II", "INV", "CHAT", "DROP", "VIEW")) { map[l] = Triple(x, m + 22 * d, 22 * d); x -= 52 * d }
        map["HOTBAR"] = Triple(w / 2f, h - m - 21 * d, 21 * d)
        return map
    }

    private fun step(b: Btn) = b.r * 2 + 4 * d

    private fun layoutButtons() {
        if (width == 0) return
        val w = width.toFloat(); val h = height.toFloat(); val def = defaults()
        for (b in buttons) {
            val (dx, dy, dr) = def[b.group]!!
            val it = layout.items[b.group]
            val cx = if (it != null) it.x * w else dx
            val cy = if (it != null) it.y * h else dy
            b.r = dr * (it?.scale ?: 1f) * layout.scale
            b.visible = it?.visible ?: true
            if (b.group == "HOTBAR") { b.cx = cx + (b.label.toInt() - 5) * step(b); b.cy = cy } else { b.cx = cx; b.cy = cy }
        }
    }

    /** Centre of a button's group, in pixels. */
    private fun groupCentre(b: Btn): Pair<Float, Float> =
        if (b.group == "HOTBAR") Pair(b.cx - (b.label.toInt() - 5) * step(b), b.cy) else Pair(b.cx, b.cy)

    private fun snapshot(group: String) {
        val b = buttons.first { it.group == group }
        val (cx, cy) = groupCentre(b)
        val cur = layout.items[group]
        val base = defaults()[group]!!.third * layout.scale
        layout.items[group] = ControlLayout.Item(cx / width, cy / height, cur?.scale ?: (b.r / base), cur?.visible ?: true)
    }

    private fun item(group: String): ControlLayout.Item {
        snapshot(group)
        return layout.items[group]!!
    }

    // ---- Editor API ----
    fun selectedName(): String? = selected
    fun resizeSelected(factor: Float) { val g = selected ?: return; item(g).let { it.scale = (it.scale * factor).coerceIn(0.5f, 2.5f) }; layoutButtons(); invalidate() }
    fun toggleSelected() { val g = selected ?: return; item(g).let { it.visible = !it.visible }; layoutButtons(); notifySelect(); invalidate() }
    fun resetLayout() { layout.items.clear(); layoutButtons(); notifySelect(); invalidate() }
    fun saveLayout() = layout.save()
    private fun notifySelect() { onSelect?.invoke(selected, selected?.let { layout.items[it]?.visible ?: true } ?: true) }

    private var dragLast = Pair(0f, 0f)
    private var dragging = false

    private fun editTouch(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val b = buttons.lastOrNull { hypot(x - it.cx, y - it.cy) <= it.r + 8 * d }
                selected = b?.group; dragging = b != null; dragLast = Pair(x, y); notifySelect()
            }
            MotionEvent.ACTION_MOVE -> if (dragging) {
                val g = selected ?: return true
                val dx = x - dragLast.first; val dy = y - dragLast.second; dragLast = Pair(x, y)
                for (b in buttons) if (b.group == g) { b.cx += dx; b.cy += dy }
                val b = buttons.first { it.group == g }; val (cx, cy) = groupCentre(b)
                val it = item(g); it.x = (cx / width).coerceIn(0.02f, 0.98f); it.y = (cy / height).coerceIn(0.03f, 0.97f)
                layoutButtons()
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

    private fun hit(x: Float, y: Float): Btn? = buttons.lastOrNull { it.visible && hypot(x - it.cx, y - it.cy) <= it.r + 6 * d }

    private fun press(b: Btn, down: Boolean) {
        b.pressed = down
        if (b.mouse >= 0) GameBridge.button(b.mouse, down) else GameBridge.key(b.key, down)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editMode) return editTouch(e)
        val idx = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val id = e.getPointerId(idx); val x = e.getX(idx); val y = e.getY(idx)
                val b = hit(x, y)
                if (b != null) { b.pointer = id; press(b, true) }
                else if (x < width * 0.38f && y > height * 0.3f && stickPointer < 0) {
                    stickPointer = id; stickX = x; stickY = y; thumbX = x; thumbY = y
                } else if (lookPointer < 0) {
                    lookPointer = id; lastX = x; lastY = y; downX = x; downY = y; downTime = SystemClock.uptimeMillis(); moved = false
                    grabbedAtDown = GameBridge.grabbing
                    if (grabbedAtDown) ui.postDelayed(longPress, 380)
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
                buttons.firstOrNull { it.pointer == id }?.let { b ->
                    b.pointer = -1
                    if (b.hold) press(b, false) else { press(b, true); press(b, false) }
                    b.pressed = false
                }
                if (id == stickPointer) releaseStick()
                if (id == lookPointer) {
                    ui.removeCallbacks(longPress)
                    if (!grabbedAtDown) { GameBridge.cursor(e.getX(idx).toDouble(), e.getY(idx).toDouble()); GameBridge.button(0, false) }
                    else if (holdingAttack) { holdingAttack = false; GameBridge.button(0, false) }
                    else if (!moved && SystemClock.uptimeMillis() - downTime < 300) { GameBridge.button(0, true); GameBridge.button(0, false) }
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
        // Stick
        c.drawCircle(stickX, stickY, stickR, fill.also { it.alpha = ((if (inWorld) 70 else 40) * op).toInt() })
        line.alpha = (0x99 * op).toInt(); fillOn.alpha = (0xAA * op).toInt()
        c.drawCircle(stickX, stickY, stickR, line)
        c.drawCircle(thumbX, thumbY, stickR * 0.45f, fillOn)
        fill.alpha = (0x55 * op).toInt()
        label.alpha = (0xEE * op).toInt()
        for (b in buttons) {
            if (!b.visible && !editMode) continue
            val faded = !b.visible
            if (faded) { fill.alpha = 18; line.alpha = 40; label.alpha = 70 } else { fill.alpha = (0x55 * op).toInt(); line.alpha = (0x99 * op).toInt(); label.alpha = (0xEE * op).toInt() }
            val on = b.pressed
            if (b.square) {
                rect.set(b.cx - b.r, b.cy - b.r, b.cx + b.r, b.cy + b.r)
                c.drawRoundRect(rect, 6 * d, 6 * d, if (on) fillOn else fill); c.drawRoundRect(rect, 6 * d, 6 * d, line)
            } else { c.drawCircle(b.cx, b.cy, b.r, if (on) fillOn else fill); c.drawCircle(b.cx, b.cy, b.r, line) }
            label.textSize = (if (b.label.length > 3) 9f else if (b.square) 13f else 11f) * d
            c.drawText(b.label, b.cx, b.cy + label.textSize * 0.35f, label)
            if (editMode && b.group == selected) { val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = 0xFF2D7DFF.toInt() }; c.drawCircle(b.cx, b.cy, b.r + 5 * d, ring) }
        }
    }

    override fun onDetachedFromWindow() { ui.removeCallbacks(longPress); super.onDetachedFromWindow() }
}
