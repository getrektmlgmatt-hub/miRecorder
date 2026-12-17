package dev.rs4.capturetest

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var column: LinearLayout
    private var player: MediaPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 64, 32, 64)
        }
        setContentView(ScrollView(this).apply { addView(column) })
        requestPermissions(
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 0)
    }

    override fun onResume() {
        super.onResume()
        draw()
    }

    private fun button(label: String, action: () -> Unit) =
        column.addView(Button(this).apply { text = label; setOnClickListener { action() } })

    private fun text(value: String) =
        column.addView(TextView(this).apply { text = value; textSize = 16f })

    private fun draw() {
        column.removeAllViews()
        text("Each test waits 15 s, then records 30 s. Tell your mates you are recording.")
        button("0. Enable accessibility (for mic)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("1. Normal capture (earphones)") {
            val manager = getSystemService(MediaProjectionManager::class.java)
            if (allowed()) startActivityForResult(manager.createScreenCaptureIntent(), 1)
        }
        button("2. Speaker pickup (no earphones)") { if (allowed()) begin("speaker", null) }
        button("3. Shizuku capture (earphones)") { shizuku() }
        button("Refresh results") { draw() }
        text(CaptureService.log)
        for ((name, uri) in CaptureService.files) {
            button("Play $name") {
                player?.release()
                player = MediaPlayer.create(this, uri)?.apply { start() }
            }
        }
    }

    private fun allowed(): Boolean {
        val ok = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!ok) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 0)
        return ok
    }

    private fun shizuku() {
        if (!allowed()) return
        if (!Shizuku.pingBinder()) {
            CaptureService.log = "Shizuku is not running. Start it first."
            draw()
        } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(2)
            CaptureService.log = "Allow the Shizuku prompt, then tap 3 again."
            draw()
        } else begin("shizuku", null)
    }

    private fun begin(route: String, data: Intent?) {
        CaptureService.log = "Running $route test..."
        startForegroundService(
            Intent(this, CaptureService::class.java).putExtra("route", route).putExtra("data", data))
        draw()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 1 && resultCode == RESULT_OK && data != null) begin("normal", data)
    }

    override fun onDestroy() {
        player?.release()
        super.onDestroy()
    }
}
