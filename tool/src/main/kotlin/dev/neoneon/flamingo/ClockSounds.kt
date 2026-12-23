package dev.neoneon.flamingo

import com.thelightphone.sdk.audio.LightAudio
import com.thelightphone.sdk.audio.LightAudioUsage
import com.thelightphone.sdk.audio.LightAudioVoice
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
 * [ClockSounds] through the SDK's PCM voices, all synthesized once, up front, so a tap costs one
 * `play()`. Every voice uses [LightAudioUsage.Music], so media volume governs every clock sound.
 *
 * Two voices take turns with the click, so a quick second tap doesn't cut the first one short. The
 * warning and the flag have a third voice of their own: a voice rebuilds its `AudioTrack` whenever
 * the buffer length changes, and that rebuild shouldn't land on the next tap.
 *
 * `LightAudioVoice.play` writes blocking and asks for audio focus, so it runs off the main thread on
 * [scope]. Each `play()` takes transient audio focus — music in another tool pauses briefly per tap.
 * That's the SDK's behaviour and can't be changed from the tool.
 */
class LightClockSounds(audio: LightAudio, private val scope: CoroutineScope) : ClockSounds {
    private val sampleRate = audio.capabilities.sampleRate.takeIf { it > 0 } ?: FALLBACK_SAMPLE_RATE
    private val click = synthesizeClick(sampleRate)
    private val warning = synthesizeWarning(sampleRate)
    private val flagSound = synthesizeFlag(sampleRate)
    private val tapVoices = List(TAP_VOICES) { audio.newVoice(LightAudioUsage.Music, sampleRate) }
    private val alertVoice = audio.newVoice(LightAudioUsage.Music, sampleRate)
    private var nextTapVoice = 0

    override fun tap() {
        val voice = tapVoices[nextTapVoice]
        nextTapVoice = (nextTapVoice + 1) % tapVoices.size
        play(voice, click)
    }

    override fun lowTime() = play(alertVoice, warning)

    override fun flag() = play(alertVoice, flagSound)

    override fun release() {
        (tapVoices + alertVoice).forEach(LightAudioVoice::release)
    }

    private fun play(voice: LightAudioVoice, pcm: ShortArray) {
        scope.launch(Dispatchers.Default) { voice.play(pcm) }
    }

    private companion object {
        const val TAP_VOICES = 2
        const val FALLBACK_SAMPLE_RATE = 48_000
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
