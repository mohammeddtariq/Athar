package com.athar.app.data

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A small, self-contained loop player for the nature sounds.
 *
 * It is deliberately separate from [AlAmanahAudioController]: these are
 * textures, not recitations, so they have no reciter, no queue, no download and
 * no verse timing. Keeping them apart also lets a rain loop run underneath a
 * surah if the listener wants that, and it keeps the recitation state machine
 * free of a fourth audio kind.
 *
 * Every clip is already folded into a seamless loop, so a single [MediaPlayer]
 * can repeat it without a gap. The only thing the player adds is a short volume
 * ramp, because starting a recording at full level pops, and a fade makes the
 * layer arrive and leave the way weather does.
 */
object AmanahAmbienceController {

    private const val FADE_IN_MS = 1_200L
    private const val FADE_OUT_MS = 600L
    private const val STEP_MS = 16L

    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var ramp: Runnable? = null

    /** The clip that is actually loaded in [player], which can lag behind a tap. */
    private var loadedSoundId: String? = null

    /** The level currently applied to the player, used as the ramp's origin. */
    private var appliedVolume = 0f

    /** Guards a fade-out that is still running when the listener taps again. */
    private var generation = 0

    var currentSound by mutableStateOf<AmanahNatureSound?>(null)
        private set

    var isPlaying by mutableStateOf(false)
        private set

    var volume by mutableFloatStateOf(0.75f)
        private set

    fun isActive(sound: AmanahNatureSound): Boolean = currentSound?.id == sound.id

    /** Starts [sound], or resumes it if it is already the loaded loop. */
    fun play(context: Context, sound: AmanahNatureSound) {
        val existing = player
        if (existing != null && loadedSoundId == sound.id) {
            if (!isPlaying) {
                isPlaying = true
                rampTo(volume, FADE_IN_MS)
            }
            return
        }

        val token = ++generation
        val start = {
            if (token == generation) startLoop(context, sound)
        }
        currentSound = sound
        isPlaying = true
        if (existing != null) {
            // Let the old texture dissolve before the new one arrives.
            rampTo(0f, FADE_OUT_MS, start)
        } else {
            start()
        }
    }

    fun pause() {
        if (!isPlaying) return
        val token = ++generation
        isPlaying = false
        rampTo(0f, FADE_OUT_MS) {
            if (token == generation) runCatching { player?.pause() }
        }
    }

    fun toggle(context: Context) {
        val sound = currentSound
        if (sound == null) {
            AmanahNatureSounds.firstOrNull()?.let { play(context, it) }
            return
        }
        if (isPlaying) pause() else play(context, sound)
    }

    fun stop() {
        val token = ++generation
        currentSound = null
        isPlaying = false
        rampTo(0f, FADE_OUT_MS) {
            if (token == generation) release()
        }
    }

    fun updateVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        if (isPlaying) rampTo(volume, 160L)
    }

    private fun startLoop(context: Context, sound: AmanahNatureSound) {
        release()
        val created = runCatching {
            MediaPlayer.create(context.applicationContext, sound.resId)?.also { mp ->
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                mp.isLooping = true
                mp.setVolume(0f, 0f)
                mp.setOnErrorListener { _, _, _ ->
                    isPlaying = false
                    true
                }
            }
        }.getOrNull()
        if (created == null) {
            currentSound = null
            isPlaying = false
            return
        }
        player = created
        loadedSoundId = sound.id
        appliedVolume = 0f
        runCatching { created.start() }
        isPlaying = true
        rampTo(volume, FADE_IN_MS)
    }

    /**
     * Moves the player to [target] with a smoothstep curve, cancelling any ramp
     * that is still in flight.
     */
    private fun rampTo(target: Float, durationMs: Long, then: (() -> Unit)? = null) {
        ramp?.let(handler::removeCallbacks)
        val from = appliedVolume
        val startedAt = SystemClock.uptimeMillis()
        val step = object : Runnable {
            override fun run() {
                val t = ((SystemClock.uptimeMillis() - startedAt).toFloat() / durationMs)
                    .coerceIn(0f, 1f)
                val eased = t * t * (3f - 2f * t)
                appliedVolume = from + (target - from) * eased
                runCatching { player?.setVolume(appliedVolume, appliedVolume) }
                if (t < 1f) {
                    handler.postDelayed(this, STEP_MS)
                } else {
                    ramp = null
                    then?.invoke()
                }
            }
        }
        ramp = step
        handler.post(step)
    }

    private fun release() {
        ramp?.let(handler::removeCallbacks)
        ramp = null
        runCatching {
            player?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        }
        player = null
        loadedSoundId = null
        appliedVolume = 0f
    }
}
