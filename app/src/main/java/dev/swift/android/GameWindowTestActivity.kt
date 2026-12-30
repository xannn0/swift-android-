package dev.swift.android

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File

/**
 * Settings > Renderer > Game window test. Runs in the `:jvm` process. Starts Java with the patched LWJGL and a
 * tiny test program that opens a window through libpojavexec, draws for about 5 seconds and reports its FPS.
 * The log is shown live. This is not Minecraft. Tap to close.
 */
class GameWindowTestActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var text: TextView
    private lateinit var log: File
    private var started = false
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val root = FrameLayout(this)
        root.addView(SurfaceView(this).also { it.holder.addCallback(this) }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        text = TextView(this).apply {
            setTextColor(Color.WHITE); setBackgroundColor(0xAA000000.toInt()); textSize = 12f; typeface = Typeface.MONOSPACE
            setPadding(32, 24, 32, 24); text = "Starting game window test…"
        }
        root.addView(text, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.TOP))
        root.setOnClickListener { finish() }
        setContentView(root)
        log = File(filesDir, "logs/game-window-test.log")
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (started) return
        started = true
        GameBridge.loadError?.let { text.text = "Game window library didn't load: $it\n\nTap to close."; return }
        val java = intent.getStringExtra(JAVA_HOME) ?: return
        val components = File(filesDir, "components")
        val renderer = Renderer.choose(Prefs(this).renderer, "1.21.4", components, Renderer.lowEnd(this, Prefs(this).profile))
        if (renderer == null) { text.text = "No graphics layer installed.\n\nTap to close."; return }
        val gl4es = renderer.file(components).path
        val lwjglJars = File(components, "lwjgl-3.3.3/jars")
        val natives = File(components, "lwjgl-3.3.3/natives").path
        val nativeLibs = applicationInfo.nativeLibraryDir
        val testJar = File(cacheDir, "swift-gltest.jar").also { f -> assets.open("swift-gltest.jar").use { i -> f.outputStream().use { o -> i.copyTo(o) } } }
        val cp = listOf(File(lwjglJars, "lwjgl.jar"), File(lwjglJars, "lwjgl-3.3.3-merged-modules.jar"), testJar).joinToString(":") { it.path }
        val tmp = File(cacheDir, "jvm-tmp").also { it.mkdirs() }
        log.parentFile?.mkdirs(); log.delete()
        val crashFile = File(filesDir, "logs/game-window-test-crash.log").also { it.delete() }

        GameBridge.setGl4es(gl4es)
        GameBridge.setSurface(holder.surface)
        val args = listOf(
            "-Xmx768M", "-Xss1M", "-XX:ErrorFile=${crashFile.path}",
            "-Djava.library.path=$nativeLibs:$natives",
            "-Djava.io.tmpdir=${tmp.path}",
            "-Dorg.lwjgl.librarypath=$natives",
        ) + renderer.env(filesDir).map { (k, v) -> "-Dswift.env.$k=$v" } + listOf(
            "-Dorg.lwjgl.glfw.libname=$nativeLibs/libpojavexec.so",
            "-Dorg.lwjgl.opengl.libname=$gl4es",
            "-Dorg.lwjgl.system.allocator=system",
            "-Dglfwstub.windowWidth=$width", "-Dglfwstub.windowHeight=$height", "-Dglfwstub.initEgl=false",
            "-cp", cp, "GlTest",
        )
        // Written first, so if the process dies the log still says what was being started.
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        log.writeText("[swift] Swift Android $ver\n[swift] renderer: ${renderer.label}\n[swift] java: $java\n[swift] size: ${width}x$height\n[swift] classpath: $cp\n[swift] starting…\n")
        Thread {
            val result = NativeBridge.runJava(java, args, log.path)
            finished = true
            ui.post { show("\n[runner] $result") }
        }.start()
        poll(width, height)
    }

    private fun show(extra: String = "") {
        val body = runCatching { log.readText() }.getOrDefault("").takeLast(1800)
        text.text = "Game window test\n\n$body$extra\n\nTap to close."
    }

    private fun poll(w: Int, h: Int) {
        if (isFinishing) return
        show()
        if (!finished) ui.postDelayed({ poll(w, h) }, 500)
    }

    override fun onDestroy() {
        super.onDestroy()
        // A JVM can't be restarted inside a process, so this process always ends with the screen.
        Process.killProcess(Process.myPid())
    }

    companion object { const val JAVA_HOME = "java_home" }
}
