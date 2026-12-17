package dev.rs4.capturetest

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.ParcelFileDescriptor
import java.io.FileOutputStream
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's process as the shell user. Copies playback (including
 * voice chat, if the system allows) while it keeps playing on the phone.
 * Uses hidden system APIs by reflection, the same technique scrcpy uses.
 */
@SuppressLint("PrivateApi")
class ShellCapture(context: Context) : IShellCapture.Stub() {

    private val shell: Context = object : ContextWrapper(context) {
        override fun getPackageName() = "com.android.shell"
        override fun getOpPackageName() = "com.android.shell"
        override fun getApplicationContext(): Context = this
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(2000).setPackageName("com.android.shell").build()
    }

    override fun destroy() {
        exitProcess(0)
    }

    override fun record(out: ParcelFileDescriptor, seconds: Int): String {
        val notes = StringBuilder()
        var policy: Any? = null
        var record: AudioRecord? = null
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        try {
            val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
            val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
            val rules = ruleBuilderClass.getConstructor().newInstance()
            val addRule = ruleBuilderClass.getMethod(
                "addRule", AudioAttributes::class.java, Int::class.javaPrimitiveType)
            for (usage in intArrayOf(
                AudioAttributes.USAGE_UNKNOWN,
                AudioAttributes.USAGE_MEDIA,
                AudioAttributes.USAGE_GAME,
                AudioAttributes.USAGE_VOICE_COMMUNICATION,
            )) {
                val attrs = AudioAttributes.Builder().setUsage(usage).build()
                addRule.invoke(rules, attrs, 1) // match usage
            }
            for (name in listOf("voiceCommunicationCaptureAllowed", "allowPrivilegedPlaybackCapture")) {
                val ok = runCatching {
                    ruleBuilderClass.getMethod(name, Boolean::class.javaPrimitiveType).invoke(rules, true)
                }.isSuccess
                notes.append("$name=$ok ")
            }
            val rule = ruleBuilderClass.getMethod("build").invoke(rules)

            // 16 kHz mono is the most Android allows for privileged capture.
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(16000)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
            val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val mb = mixBuilderClass.getConstructor(ruleClass).newInstance(rule)
            mixBuilderClass.getMethod("setFormat", AudioFormat::class.java).invoke(mb, format)
            // 3 = render on the phone AND loop back to us
            mixBuilderClass.getMethod("setRouteFlags", Int::class.javaPrimitiveType).invoke(mb, 3)
            val mix = mixBuilderClass.getMethod("build").invoke(mb)

            val pbClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val pb = pbClass.getConstructor(Context::class.java).newInstance(shell)
            pbClass.getMethod("addMix", mixClass).invoke(pb, mix)
            val p = pbClass.getMethod("build").invoke(pb)

            val register = AudioManager::class.java
                .getDeclaredMethod("registerAudioPolicyStatic", policyClass)
            register.isAccessible = true
            val result = register.invoke(null, p) as Int
            if (result != 0) return "FAILED: policy rejected ($result) $notes"
            policy = p

            record = policyClass.getMethod("createAudioRecordSink", mixClass).invoke(p, mix) as AudioRecord
            record.startRecording()
            val buf = ByteArray(3200)
            var left = seconds * 32000
            val end = System.currentTimeMillis() + seconds * 1000L
            FileOutputStream(out.fileDescriptor).use { stream ->
                while (left > 0 && System.currentTimeMillis() < end) {
                    val n = record.read(buf, 0, minOf(buf.size, left), AudioRecord.READ_NON_BLOCKING)
                    if (n < 0) return "FAILED: read error $n $notes"
                    if (n == 0) Thread.sleep(10) else {
                        stream.write(buf, 0, n)
                        left -= n
                    }
                }
            }
            return "OK $notes"
        } catch (e: Throwable) {
            val cause = e.cause ?: e
            return "FAILED: ${cause.javaClass.simpleName}: ${cause.message} $notes"
        } finally {
            runCatching { record?.release() }
            policy?.let {
                runCatching {
                    val m = AudioManager::class.java
                        .getDeclaredMethod("unregisterAudioPolicyAsyncStatic", policyClass)
                    m.isAccessible = true
                    m.invoke(null, it)
                }
            }
            runCatching { out.close() }
        }
    }
}
