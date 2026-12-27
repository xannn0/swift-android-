package dev.swift.android

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Settings > Renderer > Render test. Shows a surface, runs the native render probe on it and lists
 * the result of every step. Tap anywhere to close. This draws a colour, not Minecraft.
 */
class RenderTestActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var text: TextView
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val root = FrameLayout(this)
        val surface = SurfaceView(this).also { it.holder.addCallback(this) }
        text = TextView(this).apply {
            setTextColor(Color.WHITE); setBackgroundColor(0xAA000000.toInt()); textSize = 13f; typeface = Typeface.MONOSPACE
            setPadding(32, 24, 32, 24); text = "Starting render test…"
        }
        root.addView(surface, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(text, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.TOP))
        root.setOnClickListener { finish() }
        setContentView(root)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (started) return
        started = true
        val gl4es = intent.getStringExtra(GL4ES) ?: ""
        Thread {
            val report = NativeProbe.renderProbe(holder.surface, gl4es)
            runOnUiThread { text.text = "Render test (${width}x$height)\n\n$report\nTap to close." }
        }.start()
    }

    companion object { const val GL4ES = "gl4es" }
}
