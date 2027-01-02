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
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/**
 * On-screen controls drawn over the game, laid out like Zalith Launcher 2's default: a key grid at the top left,
 * a fixed move stick at the bottom left, primary/secondary and sneak/jump on the right, and the real Minecraft
 * hotbar tappable through an invisible box. The rest of the screen is the mouse: in the world dragging looks around,
 * a tap attacks and a long press holds attack; in menus the touch is the cursor, so tapping clicks.
 * The buttons come from [ControlLayout]: the defaults, or whatever the player built in the editor.
 */
class GameControls(ctx: Context, private val editMode: Boolean = false) : View(ctx) {
    val layout = ControlLayout.load(ctx)
    /** Called in the editor when the selection changes (null = none). */
    var onSelect: ((ControlLayout.Spec?) -> Unit)? = null
    /** The game's options.txt, read to find the GUI scale so the hotbar box lines up with Minecraft's. */
    var optionsFile: File? = null
    private var selectedId: String? = null

    private class Btn(val spec: ControlLayout.Spec) {
        var cx = 0f; var cy = 0f; var r = 0f; var hw = 0f; var pressed = false; var latched = false; var pointer = -1
    }

    private val d = resources.displayMetrics.density
    private val btns = ArrayList<Btn>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillOn = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * d; color = 0x33FFFFFF }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = 0xFF2D7DFF.toInt() }
    private val ui = Handler(Looper.getMainLooper())

    // Move stick: fixed at the bottom left, like Zalith's.
    private var stickPointer = -1
    private var stickX = 0f; private var stickY = 0f
    private var thumbX = 0f; private var thumbY = 0f
    private var stickR = 60f * d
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
    private var pointerHeld = false     // a long press is holding the left button down
    private var wasGrabbing = false
    private val clickUp = Runnable { GameBridge.button(0, false) }
    // When the game lets go of the mouse (a menu opens), the pointer returns to the middle, as in Zalith.
    private val grabWatch = object : Runnable {
        override fun run() {
            val g = GameBridge.grabbing
            if (wasGrabbing && !g && width > 0) { curX = width / 2f; curY = height / 2f; GameBridge.cursor(curX.toDouble(), curY.toDouble()); invalidate() }
            wasGrabbing = g
            ui.postDelayed(this, 100)
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); ui.post(grabWatch) }
    private fun sendPointer() { GameBridge.cursor(curX.toDouble(), curY.toDouble()) }
    private val ptr = android.graphics.Path()
    private val ptrFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val ptrLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = 0xFF000000.toInt() }
    private var grabbedAtDown = false
    private val longPress = Runnable {
        if (lookPointer >= 0 && !moved && grabbedAtDown) { holdingAttack = true; GameBridge.button(0, true) }
        else if (lookPointer >= 0 && !moved && !grabbedAtDown && layout.mouseSlide) { pointerHeld = true; GameBridge.button(0, true) }
    }

    // Minecraft's hotbar: an invisible box over the real one. Tap a slot to select it, hold to drop, double tap to swap hands.
    private var hotbarPointer = -1
    private var hotbarDownSlot = -1
    private var hotbarLongFired = false
    private var lastHotbarTap = 0L
    private val hotbarLong = Runnable {
        if (hotbarPointer >= 0) { hotbarLongFired = true; GameBridge.key(81, true); GameBridge.key(81, false) }  // Q
    }

    /** Mouse speed in game pixels per touch pixel. */
    var sensitivity = layout.sensitivity.toDouble()

    private val baseR get() = 26f * d

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { ensureButtons(); layoutButtons(); resetStick(); if (curX < 0 && !editMode) { curX = w / 2f; curY = h / 2f } }

    private fun resetStick() {
        val sz = 0.3417f * height
        stickR = sz / 2
        stickX = 0.1121f * (width - sz) + sz / 2; stickY = 0.7953f * (height - sz) + sz / 2
        if (stickPointer < 0) { thumbX = stickX; thumbY = stickY }
    }

    /**
     * Zalith's default layout. Positions and sizes are the same fractions it uses: 0..10000 across the free space of the
     * screen, sizes as a percentage of the screen height.
     */
    private fun defaultButtons(): MutableList<ControlLayout.Spec> {
        val w = width.toFloat(); val h = height.toFloat()
        val out = ArrayList<ControlLayout.Spec>()
        fun z(id: String, label: String, key: Int, mouse: Int, mode: Int, px: Int, py: Int, pw: Int, ph: Int, menu: Boolean = true) {
            val bw = pw / 10000f * h; val bh = ph / 10000f * h
            val cx = px / 10000f * (w - bw) + bw / 2; val cy = py / 10000f * (h - bh) + bh / 2
            out.add(ControlLayout.Spec(id, label, key, mouse, mode, ControlLayout.RECT, cx / w, cy / h, (bh / 2) / baseR, true, 1f, true, menu, bw / bh))
        }
        z("GUI", "GUI", ControlLayout.HIDE_GUI, -1, ControlLayout.TAP, 10000, 0, 2289, 1100)
        z("MOUSE", "Mouse", ControlLayout.TOGGLE_MOUSE, -1, ControlLayout.TAP, 10000, 1239, 2289, 1100)
        z("ESC", "Esc", 256, -1, ControlLayout.TAP, 0, 0, 2289, 1100)
        z("F3", "F3", 292, -1, ControlLayout.TAP, 1154, 0, 2289, 1100)
        z("F5", "F5", 294, -1, ControlLayout.TAP, 2308, 0, 2289, 1100)
        z("TAB", "Tab", 258, -1, ControlLayout.TAP, 0, 1239, 2289, 1100)
        z("CHAT", "T", 84, -1, ControlLayout.TAP, 1154, 1239, 2289, 1100)
        z("INV", "E", 69, -1, ControlLayout.TAP, 7330, 10000, 1200, 1200)
        z("CTRL", "Ctrl", 341, -1, ControlLayout.HOLD, 846, 3105, 2621, 1100, menu = false)
        z("ALT", "Alt", 342, -1, ControlLayout.HOLD, 2190, 3105, 2621, 1100, menu = false)
        z("HIT", "PRI", -1, 0, ControlLayout.HOLD, 7614, 5480, 2150, 1380)
        z("USE", "SEC", -1, 1, ControlLayout.HOLD, 8690, 5480, 2150, 1380)
        z("SNEAK", "SNEAK", 340, -1, ControlLayout.HOLD, 7614, 7080, 2150, 1380)
        z("JUMP", "JUMP", 32, -1, ControlLayout.HOLD, 8690, 7080, 2150, 1380)
        // Number buttons for the hotbar, only used when "Minecraft hotbar" is off in Settings > Controls.
        val step = 2 * 16f * d + 4 * d
        for (i in 1..9) out.add(ControlLayout.Spec("H$i", "$i", 48 + i, -1, ControlLayout.TAP, ControlLayout.SQUARE, (w / 2f + (i - 5) * step) / w, (h - 86 * d) / h, 16f * d / baseR, true, 1f, true, false))
        return out
    }

    private fun ensureButtons() {
        if (width == 0 || layout.buttons != null) return
        layout.buttons = defaultButtons()
    }

    private fun isHotbarButton(s: ControlLayout.Spec) = s.id.length == 2 && s.id[0] == 'H' && s.id[1] in '1'..'9'

    private fun layoutButtons() {
        if (width == 0) return
        ensureButtons()
        val old = btns.associateBy { it.spec.id }
        btns.clear()
        for (s in layout.buttons!!) {
            val b = old[s.id]?.takeIf { it.spec === s } ?: Btn(s)
            b.cx = s.x * width; b.cy = s.y * height; b.r = baseR * s.scale * layout.scale
            b.hw = if (s.shape == ControlLayout.RECT) b.r * s.aspect else b.r * s.aspect.coerceAtLeast(0.3f)
            btns.add(b)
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
        val s = ControlLayout.Spec("c" + System.currentTimeMillis(), "F", key = 70, mode = ControlLayout.TAP, shape = ControlLayout.RECT, x = 0.5f, y = 0.45f, scale = 1.2f, aspect = 1.6f, inMenu = true)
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

    private fun inside(b: Btn, x: Float, y: Float, slop: Float) = abs(x - b.cx) <= b.hw + slop && abs(y - b.cy) <= b.r + slop &&
        (b.spec.shape == ControlLayout.RECT || b.spec.shape == ControlLayout.SQUARE || hypot((x - b.cx) / b.spec.aspect.coerceAtLeast(0.3f), y - b.cy) <= b.r + slop)

    private fun editTouch(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val b = btns.lastOrNull { !(layout.hotbarNative && isHotbarButton(it.spec)) && inside(it, x, y, 8 * d) }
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

    private fun applyStick() {
        val dx = thumbX - stickX; val dy = thumbY - stickY
        val t = stickR * 0.32f
        val want = booleanArrayOf(dy < -t, dx < -t, dy > t, dx > t)
        for (i in 0..3) if (want[i] != moveDown[i]) { moveDown[i] = want[i]; GameBridge.key(moveKeys[i], want[i]) }
        val s = dy < -stickR * 0.95f   // pushed to the top edge: sprint, like Zalith's stick lock
        if (s != sprint) { sprint = s; GameBridge.key(341, s) }
    }

    private fun releaseStick() {
        stickPointer = -1
        for (i in 0..3) if (moveDown[i]) { moveDown[i] = false; GameBridge.key(moveKeys[i], false) }
        if (sprint) { sprint = false; GameBridge.key(341, false) }
        resetStick()
    }

    /** A button shows in the game, in menus, or both, as the player chose. */
    private fun shown(s: ControlLayout.Spec) = s.visible && !(layout.hotbarNative && isHotbarButton(s)) &&
        (if (GameBridge.grabbing) s.inGame else s.inMenu) && (!guiHidden || s.key == ControlLayout.HIDE_GUI)

    private fun hit(x: Float, y: Float): Btn? = btns.lastOrNull { shown(it.spec) && inside(it, x, y, 4 * d) }

    private fun send(s: ControlLayout.Spec, down: Boolean) { if (s.mouse >= 0) GameBridge.button(s.mouse, down) else if (s.key >= 0) GameBridge.key(s.key, down) }

    private fun touchDown(b: Btn) {
        b.pressed = true
        if (b.spec.key == ControlLayout.HIDE_GUI) { guiHidden = !guiHidden; return }
        if (b.spec.key == ControlLayout.TOGGLE_MOUSE) { layout.mouseSlide = !layout.mouseSlide; layout.save(); invalidate(); return }
        when (b.spec.mode) {
            ControlLayout.HOLD -> send(b.spec, true)
            ControlLayout.TOGGLE -> { b.latched = !b.latched; send(b.spec, b.latched) }
        }
    }

    private fun touchUp(b: Btn) {
        b.pressed = false
        if (b.spec.key == ControlLayout.HIDE_GUI || b.spec.key == ControlLayout.TOGGLE_MOUSE) return
        when (b.spec.mode) {
            ControlLayout.HOLD -> send(b.spec, false)
            ControlLayout.TAP -> { send(b.spec, true); send(b.spec, false) }
        }
    }

    /** Minecraft's GUI scale as the game will have picked it: the options.txt value, capped by what the screen allows. */
    private fun guiScale(): Int {
        val wanted = runCatching {
            optionsFile?.takeIf { it.isFile }?.readLines()?.firstOrNull { it.startsWith("guiScale:") }?.substringAfter(':')?.trim()?.toInt()
        }.getOrNull() ?: 4
        val max = minOf(width / 320, height / 240).coerceAtLeast(1)
        return if (wanted == 0 || max < wanted) max else wanted
    }

    /** The hotbar box: as wide as nine slots, one slot tall, at the bottom centre. */
    private fun hotbarRect(r: RectF) {
        val slot = guiScale() * 20f
        r.set(width / 2f - slot * 4.5f, height - slot, width / 2f + slot * 4.5f, height.toFloat())
    }

    private val hb = RectF()
    private fun hotbarSlot(x: Float): Int { hotbarRect(hb); return ((x - hb.left) / ((hb.right - hb.left) / 9f)).toInt().coerceIn(0, 8) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editMode) return editTouch(e)
        val idx = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val id = e.getPointerId(idx); val x = e.getX(idx); val y = e.getY(idx)
                val b = hit(x, y)
                hotbarRect(hb)
                if (b != null) { b.pointer = id; touchDown(b) }
                else if (layout.joystick && !guiHidden && GameBridge.grabbing && stickPointer < 0 && hypot(x - stickX, y - stickY) <= stickR * 1.15f) {
                    stickPointer = id
                    val dx = x - stickX; val dy = y - stickY; val len = hypot(dx, dy); val k = if (len > stickR) stickR / len else 1f
                    thumbX = stickX + dx * k; thumbY = stickY + dy * k; applyStick()
                } else if (layout.hotbarNative && GameBridge.grabbing && hotbarPointer < 0 && hb.contains(x, y)) {
                    hotbarPointer = id; hotbarLongFired = false
                    hotbarDownSlot = hotbarSlot(x)
                    val now = SystemClock.uptimeMillis()
                    GameBridge.key(49 + hotbarDownSlot, true); GameBridge.key(49 + hotbarDownSlot, false)
                    if (now - lastHotbarTap < 300) { lastHotbarTap = 0; GameBridge.key(70, true); GameBridge.key(70, false) }  // double tap: swap hands (F)
                    else lastHotbarTap = now
                    ui.postDelayed(hotbarLong, 350)
                } else if (lookPointer < 0) {
                    lookPointer = id; lastX = x; lastY = y; downX = x; downY = y; downTime = SystemClock.uptimeMillis(); moved = false
                    grabbedAtDown = GameBridge.grabbing
                    if (grabbedAtDown && layout.gestures) ui.postDelayed(longPress, layout.longPressMs.toLong())
                    else if (!grabbedAtDown) {
                        if (layout.mouseSlide) {
                            if (curX < 0) { curX = width / 2f; curY = height / 2f }
                            sendPointer()
                            // Holding still presses and holds the button, so items and sliders can be dragged.
                            ui.postDelayed(longPress, layout.longPressMs.toLong())
                        } else { curX = x; curY = y; GameBridge.cursor(x.toDouble(), y.toDouble()); GameBridge.button(0, true) }
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i); val x = e.getX(i); val y = e.getY(i)
                if (id == stickPointer) {
                    val dx = x - stickX; val dy = y - stickY; val len = hypot(dx, dy)
                    val k = if (len > stickR) stickR / len else 1f
                    thumbX = stickX + dx * k; thumbY = stickY + dy * k; applyStick()
                } else if (id == hotbarPointer) {
                    // Sliding along the hotbar changes slot.
                    val s = hotbarSlot(x)
                    if (s != hotbarDownSlot) { hotbarDownSlot = s; ui.removeCallbacks(hotbarLong); GameBridge.key(49 + s, true); GameBridge.key(49 + s, false) }
                } else if (id == lookPointer) {
                    if (grabbedAtDown) {
                        if (abs(x - downX) > 10 * d || abs(y - downY) > 10 * d) moved = true
                        if (moved && !holdingAttack) ui.removeCallbacks(longPress)
                        GameBridge.moveCursor((x - lastX) * sensitivity, (y - lastY) * sensitivity)
                    } else if (layout.mouseSlide) {
                        if (abs(x - downX) > 10 * d || abs(y - downY) > 10 * d) moved = true
                        if (moved && !pointerHeld) ui.removeCallbacks(longPress)
                        if (moved || pointerHeld) {
                            curX = (curX + (x - lastX) * layout.pointerSpeed).coerceIn(0f, width.toFloat())
                            curY = (curY + (y - lastY) * layout.pointerSpeed).coerceIn(0f, height.toFloat())
                            sendPointer()
                        }
                    } else { curX = x; curY = y; GameBridge.cursor(x.toDouble(), y.toDouble()) }
                    lastX = x; lastY = y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val id = e.getPointerId(idx)
                btns.firstOrNull { it.pointer == id }?.let { b -> b.pointer = -1; touchUp(b) }
                if (id == stickPointer) releaseStick()
                if (id == hotbarPointer) { ui.removeCallbacks(hotbarLong); hotbarPointer = -1 }
                if (id == lookPointer) {
                    ui.removeCallbacks(longPress)
                    if (!grabbedAtDown && layout.mouseSlide) {
                        if (pointerHeld) { pointerHeld = false; GameBridge.button(0, false) }
                        else if (!moved && SystemClock.uptimeMillis() - downTime < 400) { sendPointer(); GameBridge.button(0, true); ui.postDelayed(clickUp, 40) }  // a tap clicks where the pointer is
                    }
                    else if (!grabbedAtDown) { GameBridge.cursor(e.getX(idx).toDouble(), e.getY(idx).toDouble()); GameBridge.button(0, false) }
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
        if (layout.joystick && !guiHidden && (inWorld || editMode)) {
            fill.color = 0x80000000.toInt(); fill.alpha = (0x60 * op).toInt(); fillOn.color = 0xB3888888.toInt(); fillOn.alpha = (0xB3 * op).toInt(); line.alpha = (0x40 * op).toInt()
            c.drawCircle(stickX, stickY, stickR, fill); c.drawCircle(stickX, stickY, stickR, line)
            c.drawCircle(thumbX, thumbY, stickR * 0.36f, fillOn)
        }
        if (editMode && layout.hotbarNative) {
            hotbarRect(hb); fill.color = 0x80000000.toInt(); fill.alpha = (0x40).toInt()
            c.drawRect(hb, fill); label.alpha = 0x90; label.textSize = 11f * d; c.drawText("Minecraft hotbar", hb.centerX(), hb.centerY() + 4 * d, label)
        }
        for (b in btns) {
            val s = b.spec
            if (editMode && layout.hotbarNative && isHotbarButton(s)) continue
            if (!editMode && !shown(s)) continue
            val dim = editMode && !(s.visible && (s.inGame || s.inMenu))
            val k = if (dim) 0.3f else op * s.opacity
            val on = b.pressed || b.latched || (s.key == ControlLayout.TOGGLE_MOUSE && layout.mouseSlide)
            // Zalith's look: flat half-transparent black, grey when pressed, white text.
            fill.color = 0x80000000.toInt(); fill.alpha = (0x80 * k).toInt(); fillOn.color = 0xB3888888.toInt(); fillOn.alpha = (0xB3 * k).toInt()
            line.alpha = (0x33 * k).toInt(); label.alpha = (0xFF * k).toInt()
            rect.set(b.cx - b.hw, b.cy - b.r, b.cx + b.hw, b.cy + b.r)
            when (s.shape) {
                ControlLayout.TEXT -> if (on) c.drawRoundRect(rect, 8 * d, 8 * d, fillOn)
                ControlLayout.RECT -> { c.drawRoundRect(rect, 5 * d, 5 * d, if (on) fillOn else fill); c.drawRoundRect(rect, 5 * d, 5 * d, line) }
                ControlLayout.SQUARE -> { c.drawRoundRect(rect, 10 * d, 10 * d, if (on) fillOn else fill); c.drawRoundRect(rect, 10 * d, 10 * d, line) }
                else -> { c.drawOval(rect, if (on) fillOn else fill); c.drawOval(rect, line) }
            }
            label.textSize = 13f * d * (b.r / (26f * d)).coerceIn(0.6f, 1.6f)
            while (label.measureText(s.label) > b.hw * 1.8f && label.textSize > 6f * d) label.textSize -= 0.5f * d
            c.drawText(s.label, b.cx, b.cy + label.textSize * 0.35f, label)
            if (editMode && s.id == selectedId) { rect.inset(-5 * d, -5 * d); c.drawRoundRect(rect, 8 * d, 8 * d, ring) }
        }
    }

    override fun onDetachedFromWindow() { ui.removeCallbacks(grabWatch); ui.removeCallbacks(clickUp); ui.removeCallbacks(longPress); ui.removeCallbacks(hotbarLong); super.onDetachedFromWindow() }
}
