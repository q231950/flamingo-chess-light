package dev.neoneon.flamingo

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.thelightphone.sdk.audio.LightAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * The chess clock's sounds (port). Whether a sound plays at all — the Clock sound and Low-time
 * warning settings — is decided before calling, in [ChessClockController], so adapters stay dumb.
 */
interface ClockSounds {
    /** An accepted tap. */
    fun tap()

    /** A side first reached 10 s. */
    fun lowTime()

    /** A side ran out of time. */
    fun flag()

    /** Frees whatever the sounds hold. */
    fun release() {}
}

/**
 * [ClockSounds] on the ring stream, so the **ringer volume** governs every clock sound: silent at
 * ringer volume 0 and whenever the ringer is set to silent or vibrate (Clock vibration still
 * applies then). All three sounds are synthesized and loaded into their own static `AudioTrack`s
 * once, up front, so a tap costs a rewind and a `play()`.
 *
 * Not the SDK's `LightAudioVoice`: its usages are media, speech, alarm and voice call — none follows
 * the ringer — and every `play()` takes transient audio focus, which pauses music in another tool.
 * These tracks ask for no focus, so a click mixes over music instead of interrupting it. The SDK's
 * [LightAudio] is still asked for the output sample rate.
 *
 * Everything runs on one background thread, in order: building the tracks first, then each sound,
 * so a tap that comes in while they're still being built waits for them rather than being lost.
 */
class LightClockSounds(audio: LightAudio, private val scope: CoroutineScope) : ClockSounds {
    private val thread = Dispatchers.Default.limitedParallelism(1)
    private val lock = Any()
    private var sounds: RotatingClockSounds? = null
    private var released = false

    init {
        val sampleRate = audio.capabilities.sampleRate.takeIf { it > 0 } ?: FALLBACK_SAMPLE_RATE
        scope.launch(thread) {
            val click = synthesizeClick(sampleRate)
            val built = RotatingClockSounds(
                tapTones = List(TAP_TONES) { RingStreamTone(click, sampleRate) },
                warning = RingStreamTone(synthesizeWarning(sampleRate), sampleRate),
                flag = RingStreamTone(synthesizeFlag(sampleRate), sampleRate),
            )
            synchronized(lock) {
                if (released) built.release() else sounds = built
            }
        }
    }

    override fun tap() = onThread { it.tap() }

    override fun lowTime() = onThread { it.lowTime() }

    override fun flag() = onThread { it.flag() }

    override fun release() {
        synchronized(lock) {
            released = true
            sounds?.release()
            sounds = null
        }
    }

    private fun onThread(action: (ClockSounds) -> Unit) {
        scope.launch(thread) { synchronized(lock) { sounds?.let(action) } }
    }

    private companion object {
        const val TAP_TONES = 2
        const val FALLBACK_SAMPLE_RATE = 48_000
    }
}

/** One sound, loaded once and replayed from its start on every [play]. */
interface ClockTone {
    fun play()
    fun release()
}

/**
 * Which [ClockTone] each sound plays on. Two tones take turns with the click, so a quick second tap
 * doesn't cut the first one short; the warning and the flag have a tone each, so nothing is ever
 * reloaded between sounds. After [release] nothing plays.
 */
class RotatingClockSounds(
    private val tapTones: List<ClockTone>,
    private val warning: ClockTone,
    private val flag: ClockTone,
) : ClockSounds {
    private var nextTapTone = 0
    private var released = false

    init {
        require(tapTones.isNotEmpty()) { "The click needs at least one tone" }
    }

    override fun tap() {
        if (released) return
        val tone = tapTones[nextTapTone]
        nextTapTone = (nextTapTone + 1) % tapTones.size
        tone.play()
    }

    override fun lowTime() {
        if (!released) warning.play()
    }

    override fun flag() {
        if (!released) flag.play()
    }

    override fun release() {
        if (released) return
        released = true
        (tapTones + warning + flag).forEach(ClockTone::release)
    }
}

/**
 * The attributes every clock sound plays with. `USAGE_NOTIFICATION_RINGTONE` is the usage Android
 * maps to `STREAM_RING`, so the ringer volume and the ringer mode govern it. (`USAGE_NOTIFICATION`
 * would follow the notification volume, which Android may set apart from the ringer.)
 */
internal const val CLOCK_SOUND_USAGE = AudioAttributes.USAGE_NOTIFICATION_RINGTONE
internal const val CLOCK_SOUND_CONTENT_TYPE = AudioAttributes.CONTENT_TYPE_SONIFICATION

/**
 * A [ClockTone] as a static `AudioTrack` on the ring stream, the PCM written once. No audio focus.
 * If the track can't be built the tone stays silent; the clock works without it.
 */
private class RingStreamTone(pcm: ShortArray, sampleRate: Int) : ClockTone {
    private val track: AudioTrack? = build(pcm, sampleRate)

    override fun play() {
        val track = track ?: return
        try {
            if (track.playState != AudioTrack.PLAYSTATE_STOPPED) track.stop()
            // A static track's head sits at the end after playing; rewind it to replay.
            track.reloadStaticData()
            track.play()
        } catch (exception: IllegalStateException) {
            Log.e(TAG, "Clock sound failed to play", exception)
        }
    }

    override fun release() {
        track?.release()
    }

    private companion object {
        const val TAG = "ClockSounds"

        fun build(pcm: ShortArray, sampleRate: Int): AudioTrack? {
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(CLOCK_SOUND_USAGE)
                            .setContentType(CLOCK_SOUND_CONTENT_TYPE)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build(),
                    )
                    .setBufferSizeInBytes(pcm.size * Short.SIZE_BYTES)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            } catch (exception: Exception) {
                Log.e(TAG, "Clock sound track build failed", exception)
                return null
            }
            val written = track.write(pcm, 0, pcm.size)
            if (written != pcm.size || track.state != AudioTrack.STATE_INITIALIZED) {
                Log.e(TAG, "Clock sound track not ready: wrote $written, state ${track.state}")
                track.release()
                return null
            }
            return track
        }
    }
}

// The sounds, as mono 16-bit PCM. Pure, so their shape is tested on the JVM.

private const val PEAK = 0.8 * Short.MAX_VALUE

/** The tap: about 35 ms at 1.6 kHz, a 3 ms attack and an exponential decay to silence. */
fun synthesizeClick(sampleRate: Int): ShortArray {
    val frames = framesFor(sampleRate, CLICK_MS)
    val attack = framesFor(sampleRate, CLICK_ATTACK_MS).coerceAtLeast(1)
    // Decays to e^-6 (0.25%) by the end; the last millisecond ramps the rest down to 0.
    val decayFrames = (frames - attack).coerceAtLeast(1).toDouble()
    val release = framesFor(sampleRate, 1).coerceAtLeast(1)
    return ShortArray(frames) { frame ->
        val envelope = when {
            frame < attack -> frame.toDouble() / attack
            else -> exp(-6.0 * (frame - attack) / decayFrames)
        } * min(1.0, (frames - 1 - frame).toDouble() / release)
        sample(sampleRate, CLICK_HZ, frame, envelope)
    }
}

/** The low-time warning: one tone of 200 ms at 1 kHz, longer and lower than the click. */
fun synthesizeWarning(sampleRate: Int): ShortArray = tone(sampleRate, WARNING_HZ, WARNING_MS)

/** The flag: three 150 ms beeps at 880 Hz, 100 ms apart. */
fun synthesizeFlag(sampleRate: Int): ShortArray {
    val beep = tone(sampleRate, FLAG_HZ, FLAG_BEEP_MS)
    val gap = ShortArray(framesFor(sampleRate, FLAG_GAP_MS))
    return beep + gap + beep + gap + beep
}

// A sine with a 5 ms linear attack and release, so it starts and ends at 0 and doesn't pop.
private fun tone(sampleRate: Int, hz: Double, durationMs: Int): ShortArray {
    val frames = framesFor(sampleRate, durationMs)
    val edge = min(frames / 2, framesFor(sampleRate, TONE_EDGE_MS)).coerceAtLeast(1)
    return ShortArray(frames) { frame ->
        val envelope = min(1.0, min(frame.toDouble(), (frames - 1 - frame).toDouble()) / edge)
        sample(sampleRate, hz, frame, envelope)
    }
}

private fun sample(sampleRate: Int, hz: Double, frame: Int, envelope: Double): Short =
    (sin(2.0 * PI * hz * frame / sampleRate) * envelope * PEAK).toInt().toShort()

private fun framesFor(sampleRate: Int, millis: Int): Int = (sampleRate.toLong() * millis / 1_000L).toInt()

private const val CLICK_MS = 35
private const val CLICK_ATTACK_MS = 3
private const val CLICK_HZ = 1_600.0
private const val WARNING_MS = 200
private const val WARNING_HZ = 1_000.0
private const val FLAG_BEEP_MS = 150
private const val FLAG_GAP_MS = 100
private const val FLAG_HZ = 880.0
private const val TONE_EDGE_MS = 5
