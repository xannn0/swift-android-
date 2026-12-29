package dev.swift.android

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Drag, resize and hide the on-screen game buttons. Changes are saved when you press Done or leave. */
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
            setTextColor(0xFFF2F5FA.toInt()); textSize = 13f; gravity = Gravity.CENTER
            text = "Drag a button to move it. Tap one to select it, then change its size or hide it."
        }
        root.addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = (70 * d).toInt() })

        fun pill(label: String, accent: Boolean = false, onClick: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; setTextColor(Color.WHITE); textSize = 13f
            background = GradientDrawable().apply { cornerRadius = 40 * d; setColor(if (accent) 0xFF2D7DFF.toInt() else 0xFF1B263D.toInt()); setStroke((1 * d).toInt(), if (accent) 0xFF2D7DFF.toInt() else 0xFF223049.toInt()) }
            minWidth = 0; minimumWidth = 0; setPadding((16 * d).toInt(), 0, (16 * d).toInt(), 0)
            setOnClickListener { onClick() }
        }
        val name = TextView(this).apply { setTextColor(0xFF9AA7BD.toInt()); textSize = 12f; text = "Nothing selected"; setPadding((8 * d).toInt(), 0, (8 * d).toInt(), 0) }
        val toggle = pill("Hide") { controls.toggleSelected() }
        controls.onSelect = { n, vis -> name.text = n?.let { "Selected: $it" } ?: "Nothing selected"; toggle.text = if (vis) "Hide" else "Show" }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { cornerRadius = 30 * d; setColor(0xE6131C2E.toInt()); setStroke((1 * d).toInt(), 0xFF223049.toInt()) }
            setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
        }
        val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (40 * d).toInt()).apply { marginEnd = (8 * d).toInt() } }
        bar.addView(name, lp())
        bar.addView(pill("Smaller") { controls.resizeSelected(0.9f) }, lp())
        bar.addView(pill("Bigger") { controls.resizeSelected(1.1f) }, lp())
        bar.addView(toggle, lp())
        bar.addView(pill("Reset all") { controls.resetLayout() }, lp())
        bar.addView(pill("Done", accent = true) { finish() }, lp())
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = (14 * d).toInt() })
        setContentView(root)
    }

    override fun onPause() { controls.saveLayout(); super.onPause() }
}
