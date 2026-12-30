package dev.swift.android

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Build your own touch layout. Drag a button to move it, tap it to select it, then resize, hide, delete or edit it
 * (what it sends, its label, whether it holds, taps or toggles, and its shape). "Add" makes a new button.
 * Changes are saved when you press Done or leave.
 */
class ControlsEditorActivity : Activity() {
    private lateinit var controls: GameControls

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val d = resources.displayMetrics.density
        val root = FrameLayout(this)
        controls = GameControls(this, editMode = true)
        root.addView(controls, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        val hint = TextView(this).apply {
            setTextColor(0xFFB9C4D8.toInt()); textSize = 12.5f; gravity = Gravity.CENTER
            text = "Drag to move. Tap a button to select it, then edit it. Add makes a new one."
        }
        root.addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = (74 * d).toInt() })

        fun pill(label: String, accent: Boolean = false, danger: Boolean = false, onClick: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; setTextColor(Color.WHITE); textSize = 12.5f
            val fillC = if (accent) 0xFF2D7DFF.toInt() else if (danger) 0xFF6A2230.toInt() else 0xFF1B263D.toInt()
            background = GradientDrawable().apply { cornerRadius = 40 * d; setColor(fillC); setStroke((1 * d).toInt(), if (accent) 0xFF2D7DFF.toInt() else 0xFF223049.toInt()) }
            minWidth = 0; minimumWidth = 0; setPadding((13 * d).toInt(), 0, (13 * d).toInt(), 0)
            setOnClickListener { onClick() }
        }
        val name = TextView(this).apply { setTextColor(0xFF9AA7BD.toInt()); textSize = 12f; text = "Nothing selected"; setPadding((6 * d).toInt(), 0, (10 * d).toInt(), 0) }
        val toggle = pill("Hide") { controls.toggleSelected() }
        val sel = ArrayList<View>()   // only usable with a button selected
        fun selPill(label: String, danger: Boolean = false, on: () -> Unit) = pill(label, danger = danger, onClick = on).also { sel.add(it) }
        val edit = selPill("Edit") { controls.selected()?.let { editDialog(it) } }
        val bigger = selPill("Bigger") { controls.resizeSelected(1.1f) }
        val smaller = selPill("Smaller") { controls.resizeSelected(0.9f) }
        val delete = selPill("Delete", danger = true) { controls.deleteSelected() }
        sel.add(toggle)
        fun enable(on: Boolean) { for (v in sel) { v.isEnabled = on; v.alpha = if (on) 1f else 0.4f } }
        enable(false)
        controls.onSelect = { s ->
            name.text = s?.let { "${it.label}  ·  ${keyName(it)}" } ?: "Nothing selected"
            toggle.text = if (s?.visible == false) "Show" else "Hide"; enable(s != null)
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { cornerRadius = 30 * d; setColor(0xE6131C2E.toInt()); setStroke((1 * d).toInt(), 0xFF223049.toInt()) }
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
        }
        val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (38 * d).toInt()).apply { marginEnd = (6 * d).toInt() } }
        bar.addView(name, lp())
        bar.addView(pill("Add", accent = true) { controls.addButton().let { editDialog(it) } }, lp())
        for (v in listOf(edit, smaller, bigger, toggle, delete)) bar.addView(v, lp())
        bar.addView(pill("Reset all") { controls.resetLayout() }, lp())
        bar.addView(pill("Done", accent = true) { finish() }, lp())
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = (14 * d).toInt() })
        setContentView(root)
    }

    private fun keyName(s: ControlLayout.Spec): String =
        if (s.mouse >= 0) ControlLayout.MOUSE.firstOrNull { it.second == s.mouse }?.first ?: "Mouse"
        else ControlLayout.KEYS.firstOrNull { it.second == s.key }?.first ?: "No key"

    private fun editDialog(s: ControlLayout.Spec) {
        val d = resources.displayMetrics.density
        fun pad(v: Int) = (v * d).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad(20), pad(8), pad(20), 0) }
        val labelEdit = EditText(this).apply { setText(s.label); hint = "Label"; inputType = InputType.TYPE_CLASS_TEXT; filters = arrayOf(android.text.InputFilter.LengthFilter(6)); setSingleLine() }
        box.addView(TextView(this).apply { text = "Label on the button"; textSize = 12f; setTextColor(0xFF666666.toInt()) })
        box.addView(labelEdit)
        fun choice(title: String, current: () -> String, pick: (Button) -> Unit): Button {
            box.addView(TextView(this).apply { text = title; textSize = 12f; setTextColor(0xFF666666.toInt()); setPadding(0, pad(12), 0, 0) })
            return Button(this).apply { isAllCaps = false; text = current(); gravity = Gravity.START or Gravity.CENTER_VERTICAL; setOnClickListener { pick(this) } }.also { box.addView(it) }
        }
        choice("Sends", { keyName(s) }) { btn ->
            val items = ControlLayout.KEYS.map { it.first } + ControlLayout.MOUSE.map { it.first }
            AlertDialog.Builder(this).setTitle("Pick a key or mouse button").setItems(items.toTypedArray()) { _, i ->
                val oldAuto = s.label == keyName(s)
                if (i < ControlLayout.KEYS.size) { s.key = ControlLayout.KEYS[i].second; s.mouse = -1 } else { s.mouse = ControlLayout.MOUSE[i - ControlLayout.KEYS.size].second; s.key = -1 }
                if (oldAuto || labelEdit.text.isNullOrBlank()) labelEdit.setText(shortLabel(keyName(s)))
                btn.text = keyName(s)
            }.show()
        }
        choice("Behaviour", { ControlLayout.MODES.first { it.second == s.mode }.first }) { btn ->
            AlertDialog.Builder(this).setTitle("Behaviour").setItems(arrayOf("Hold: pressed while you touch it", "Tap: a quick press", "Toggle: tap to hold, tap again to release")) { _, i ->
                s.mode = ControlLayout.MODES[i].second; btn.text = ControlLayout.MODES[i].first
            }.show()
        }
        choice("Shape", { if (s.square) "Square" else "Round" }) { btn ->
            AlertDialog.Builder(this).setTitle("Shape").setItems(arrayOf("Round", "Square")) { _, i -> s.square = i == 1; btn.text = if (s.square) "Square" else "Round" }.show()
        }
        AlertDialog.Builder(this).setTitle("Edit button").setView(box)
            .setPositiveButton("Save") { _, _ ->
                s.label = labelEdit.text.toString().trim().ifEmpty { shortLabel(keyName(s)) }
                controls.refresh(); controls.layout.save()
                controls.onSelect?.invoke(s)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun shortLabel(n: String) = when (n) {
        "Left Shift" -> "SHIFT"; "Left Ctrl" -> "CTRL"; "Left Alt" -> "ALT"; "Escape" -> "ESC"; "Backspace" -> "BKSP"
        "Mouse left" -> "HIT"; "Mouse right" -> "USE"; "Mouse middle" -> "PICK"; "Enter" -> "ENTER"; else -> n.take(6).uppercase()
    }

    override fun onPause() { controls.saveLayout(); super.onPause() }
}
