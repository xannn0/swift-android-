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
class GameControls(ctx: Context) : View(ctx) {
    private class Btn(val label: String, val key: Int = -1, val mouse: Int = -1, val hold: Boolean = true) {
        var cx = 0f; var cy = 0f; var r = 0f; var pressed = false; var pointer = -1
        val square get() = key in 49..57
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
    private var grabbedAtDown = false
    private val longPress = Runnable { if (lookPointer >= 0 && !moved && grabbedAtDown) { holdingAttack = true; GameBridge.button(0, true) } }

    /** Mouse speed in game pixels per touch pixel. */
    var sensitivity = 1.4

    init {
        fun b(l: String, key: Int = -1, mouse: Int = -1, hold: Boolean = true) = Btn(l, key, mouse, hold).also { buttons.add(it) }
        b("JUMP", key = 32); b("SNEAK", key = 340); b("USE", mouse = 1); b("HIT", mouse = 0)
        b("II", key = 256, hold = false); b("INV", key = 69, hold = false); b("CHAT", key = 84, hold = false)
        b("DROP", key = 81, hold = false); b("VIEW", key = 294, hold = false)
        for (i in 1..9) b("$i", key = 48 + i, hold = false)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val m = 14f * d
        fun place(l: String, cx: Float, cy: Float, r: Float) { buttons.first { it.label == l }.apply { this.cx = cx; this.cy = cy; this.r = r } }
        val big = 38f * d
        place("JUMP", w - m - big - 8 * d, h - m - big - 8 * d, big)
        place("SNEAK", w - m - big * 3 - 22 * d, h - m - big * 0.8f, big * 0.8f)
        place("USE", w - m - big - 8 * d, h - m - big * 3 - 22 * d, big * 0.9f)
        place("HIT", w - m - big * 3 - 30 * d, h - m - big * 2.2f - 20 * d, big * 0.95f)
        var x = w - m - 22 * d
        for (l in listOf("II", "INV", "CHAT", "DROP", "VIEW")) { place(l, x, m + 22 * d, 22 * d); x -= 52 * d }
        val sq = 21f * d; val total = 9 * (sq * 2 + 4 * d)
        var hx = (w - total) / 2f + sq
        for (i in 1..9) { place("$i", hx, h - m - sq, sq); hx += sq * 2 + 4 * d }
        if (stickPointer < 0) { stickX = m + stickR + 28 * d; stickY = h - m - stickR - 20 * d; thumbX = stickX; thumbY = stickY }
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
        onSizeChanged(width, height, width, height)
    }

    private fun hit(x: Float, y: Float): Btn? = buttons.lastOrNull { hypot(x - it.cx, y - it.cy) <= it.r + 6 * d }

    private fun press(b: Btn, down: Boolean) {
        b.pressed = down
        if (b.mouse >= 0) GameBridge.button(b.mouse, down) else GameBridge.key(b.key, down)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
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
                    else { GameBridge.cursor(x.toDouble(), y.toDouble()); GameBridge.button(0, true) }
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
                    } else GameBridge.cursor(x.toDouble(), y.toDouble())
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
        val inWorld = GameBridge.grabbing
        // Stick
        c.drawCircle(stickX, stickY, stickR, fill.also { it.alpha = if (inWorld) 70 else 40 })
        c.drawCircle(stickX, stickY, stickR, line)
        c.drawCircle(thumbX, thumbY, stickR * 0.45f, fillOn)
        fill.alpha = 0x55
        for (b in buttons) {
            val on = b.pressed
            if (b.square) {
                rect.set(b.cx - b.r, b.cy - b.r, b.cx + b.r, b.cy + b.r)
                c.drawRoundRect(rect, 6 * d, 6 * d, if (on) fillOn else fill); c.drawRoundRect(rect, 6 * d, 6 * d, line)
            } else { c.drawCircle(b.cx, b.cy, b.r, if (on) fillOn else fill); c.drawCircle(b.cx, b.cy, b.r, line) }
            label.textSize = (if (b.label.length > 3) 9f else if (b.square) 13f else 11f) * d
            c.drawText(b.label, b.cx, b.cy + label.textSize * 0.35f, label)
        }
    }

    override fun onDetachedFromWindow() { ui.removeCallbacks(longPress); super.onDetachedFromWindow() }
}
