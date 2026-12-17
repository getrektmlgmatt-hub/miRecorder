package dev.rs4.capturetest

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val WAIT = 15
private const val LENGTH = 30

class CaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || busy) return START_NOT_STICKY
        busy = true
        val route = intent.getStringExtra("route") ?: "normal"
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (route == "normal") type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        startForeground(1, note("Switch to your match. Recording in $WAIT s"), type)

        thread {
            var projection: MediaProjection? = null
            try {
                if (route == "normal") {
                    val data = intent.getParcelableExtra("data", Intent::class.java)!!
                    projection = getSystemService(MediaProjectionManager::class.java)
                        .getMediaProjection(Activity.RESULT_OK, data)
                }
                Thread.sleep(WAIT * 1000L)
                notify("RECORDING $LENGTH s - get your mate talking")
                log = when (route) {
                    "normal" -> normal(projection!!)
                    "speaker" -> speaker()
                    else -> shizuku()
                }
                notify("Done. Open Capture Test for results")
            } catch (e: Throwable) {
                log = "$route failed: ${e.message}"
                notify("Failed. Open Capture Test")
            } finally {
                projection?.stop()
                busy = false
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun mic(source: Int, rate: Int) = AudioRecord.Builder()
        .setAudioSource(source)
        .setAudioFormat(format(rate))
        .setBufferSizeInBytes(rate * 2)
        .build()

    private fun format(rate: Int) = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(rate)
        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
        .build()

    private fun read(record: AudioRecord, rate: Int): ByteArray {
        val out = ByteArrayOutputStream(rate * 2 * LENGTH)
        val buf = ByteArray(4096)
        record.startRecording()
        val end = System.currentTimeMillis() + LENGTH * 1000L
        while (System.currentTimeMillis() < end) {
            val n = record.read(buf, 0, buf.size)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        record.release()
        return out.toByteArray()
    }

    private fun normal(projection: MediaProjection): String {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val game = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(config)
            .setAudioFormat(format(48000))
            .setBufferSizeInBytes(96000)
            .build()
        val voice = mic(MediaRecorder.AudioSource.MIC, 48000)
        var voicePcm = ByteArray(0)
        val t = thread { voicePcm = read(voice, 48000) }
        val gamePcm = read(game, 48000)
        t.join()
        return "NORMAL\n" + save("normal_game", gamePcm, 48000) + save("normal_mic", voicePcm, 48000)
    }

    private fun speaker(): String {
        // Voice-recognition source usually skips echo cancellation.
        val pcm = read(mic(MediaRecorder.AudioSource.VOICE_RECOGNITION, 48000), 48000)
        return "SPEAKER PICKUP\n" + save("speaker_mic", pcm, 48000)
    }

    private fun shizuku(): String {
        val args = Shizuku.UserServiceArgs(ComponentName(packageName, ShellCapture::class.java.name))
            .daemon(false).processNameSuffix("shell").version(1)
        var remote: IShellCapture? = null
        val ready = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                remote = IShellCapture.Stub.asInterface(binder)
                ready.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        Shizuku.bindUserService(args, connection)
        try {
            check(ready.await(10, TimeUnit.SECONDS)) { "Shizuku service did not start" }
            val tmp = File(cacheDir, "shell.pcm")
            var status = "no reply"
            var voicePcm = ByteArray(0)
            val voice = mic(MediaRecorder.AudioSource.MIC, 48000)
            val t = thread { voicePcm = read(voice, 48000) }
            val mode = ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            ParcelFileDescriptor.open(tmp, mode).use { status = remote!!.record(it, LENGTH) }
            t.join()
            return "SHIZUKU: $status\n" +
                save("shizuku_phone", tmp.readBytes(), 16000) + save("shizuku_mic", voicePcm, 48000)
        } finally {
            Shizuku.unbindUserService(args, connection, true)
        }
    }

    /** Saves to Music/CaptureTest so any player can open it. */
    private fun save(name: String, pcm: ByteArray, rate: Int): String {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "${name}_${System.currentTimeMillis()}.wav")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/x-wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/CaptureTest")
        }
        val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)!!
        contentResolver.openOutputStream(uri)!!.use { Wav.write(it, pcm, rate) }
        files.add(name to uri)
        return "$name: ${Wav.describe(pcm)}\n"
    }

    private fun note(text: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("t", "Test", NotificationManager.IMPORTANCE_DEFAULT))
        return Notification.Builder(this, "t")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(text)
            .build()
    }

    private fun notify(text: String) =
        getSystemService(NotificationManager::class.java).notify(1, note(text))

    companion object {
        @Volatile var busy = false
        @Volatile var log = ""
        val files = java.util.concurrent.CopyOnWriteArrayList<Pair<String, android.net.Uri>>()
    }
}
