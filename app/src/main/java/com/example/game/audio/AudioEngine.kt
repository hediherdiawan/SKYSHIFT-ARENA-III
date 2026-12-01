package com.example.game.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

enum class SfxType {
    MACHINE_GUN,
    LASER,
    PLASMA,
    MISSILE,
    EXPLOSION,
    DAMAGE,
    TRANSFORM,
    DIVINE,
    EVIL,
    VICTORY,
    DEFEAT,
    ENGINE_BOOST,
}

enum class MusicTrack {
    NONE,
    MENU,
    BATTLE,
}

/**
 * Procedural low-latency offline PCM audio synthesizer using Android AudioTrack.
 * Requires zero external MP3/WAV downloads and supports independent SFX and Music volumes.
 */
class AudioEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var musicJob: Job? = null
    private var currentTrack: MusicTrack = MusicTrack.NONE

    @Volatile
    var sfxVolume: Float = 0.80f

    @Volatile
    var musicVolume: Float = 0.45f

    private val sampleRate = 22050
    private val lastSfxMs = mutableMapOf<SfxType, Long>()

    fun playSfx(type: SfxType) {
        val vol = sfxVolume.coerceIn(0f, 1f)
        if (vol <= 0.01f) return

        val now = System.currentTimeMillis()
        val minGap = when (type) {
            SfxType.MACHINE_GUN -> 55L
            SfxType.LASER, SfxType.PLASMA -> 80L
            SfxType.EXPLOSION -> 110L
            else -> 140L
        }
        val prev = lastSfxMs[type] ?: 0L
        if (now - prev < minGap) return
        lastSfxMs[type] = now

        scope.launch {
            try {
                val samples = synthesizeSfx(type, vol)
                playPcmBuffer(samples)
            } catch (e: Throwable) {
                Log.d("AudioEngine", "SFX skipped: ${e.message}")
            }
        }
    }

    fun startMusic(track: MusicTrack) {
        if (currentTrack == track && musicJob?.isActive == true) return
        currentTrack = track
        musicJob?.cancel()
        if (track == MusicTrack.NONE) return

        musicJob = scope.launch {
            val stepMs = if (track == MusicTrack.MENU) 360L else 190L
            val scale = if (track == MusicTrack.MENU) {
                floatArrayOf(110f, 130.81f, 164.81f, 196f, 220f, 196f, 164.81f, 146.83f)
            } else {
                floatArrayOf(98f, 116.54f, 130.81f, 146.83f, 174.61f, 196f, 146.83f, 116.54f)
            }
            var step = 0
            while (isActive && currentTrack == track) {
                val vol = musicVolume.coerceIn(0f, 1f)
                if (vol > 0.02f) {
                    try {
                        val freq = scale[step % scale.size]
                        val durSec = if (track == MusicTrack.MENU) 0.34f else 0.17f
                        val buf = synthesizeMusicPulse(freq, durSec, vol * 0.28f, track == MusicTrack.BATTLE)
                        playPcmBuffer(buf)
                    } catch (_: Throwable) {
                    }
                }
                step++
                delay(stepMs)
            }
        }
    }

    private fun synthesizeSfx(type: SfxType, vol: Float): ShortArray {
        val durSec = when (type) {
            SfxType.MACHINE_GUN -> 0.07f
            SfxType.LASER -> 0.14f
            SfxType.PLASMA -> 0.18f
            SfxType.MISSILE -> 0.26f
            SfxType.EXPLOSION -> 0.42f
            SfxType.DAMAGE -> 0.16f
            SfxType.TRANSFORM -> 0.36f
            SfxType.DIVINE -> 0.55f
            SfxType.EVIL -> 0.60f
            SfxType.VICTORY -> 0.65f
            SfxType.DEFEAT -> 0.60f
            SfxType.ENGINE_BOOST -> 0.22f
        }
        val count = (sampleRate * durSec).toInt().coerceAtLeast(256)
        val out = ShortArray(count)
        var phase = 0.0

        for (i in 0 until count) {
            val t = i.toFloat() / count
            val env = (1f - t) * (1f - t)
            val sample = when (type) {
                SfxType.MACHINE_GUN -> {
                    val noise = (Random.nextFloat() * 2f - 1f) * 0.65f
                    val punch = sin(2.0 * PI * (180.0 - 110.0 * t) * i / sampleRate).toFloat() * 0.5f
                    (noise + punch) * env
                }
                SfxType.LASER -> {
                    val f = 1480.0 - 1080.0 * t
                    phase += 2.0 * PI * f / sampleRate
                    (sin(phase).toFloat() * 0.7f + sin(phase * 2.0).toFloat() * 0.25f) * env
                }
                SfxType.PLASMA -> {
                    val f = 640.0 - 380.0 * t
                    phase += 2.0 * PI * f / sampleRate
                    val wave = if (sin(phase) >= 0) 0.65f else -0.65f
                    wave * env
                }
                SfxType.MISSILE -> {
                    val noise = (Random.nextFloat() * 2f - 1f) * 0.45f
                    val whoosh = sin(2.0 * PI * (240.0 + 360.0 * t) * i / sampleRate).toFloat() * 0.45f
                    (noise + whoosh) * (1f - t * 0.6f)
                }
                SfxType.EXPLOSION -> {
                    val noise = (Random.nextFloat() * 2f - 1f) * 0.75f
                    val sub = sin(2.0 * PI * (95.0 - 65.0 * t) * i / sampleRate).toFloat() * 0.65f
                    (noise + sub) * env
                }
                SfxType.DAMAGE -> {
                    val alarm = sin(2.0 * PI * (if ((i / 900) % 2 == 0) 760.0 else 520.0) * i / sampleRate).toFloat()
                    alarm * 0.55f * (1f - t * 0.5f)
                }
                SfxType.TRANSFORM -> {
                    val f = 280.0 + 920.0 * t
                    phase += 2.0 * PI * f / sampleRate
                    sin(phase).toFloat() * 0.65f * (1f - t * 0.3f)
                }
                SfxType.DIVINE -> {
                    val c1 = sin(2.0 * PI * 523.25 * i / sampleRate).toFloat()
                    val c2 = sin(2.0 * PI * 659.25 * i / sampleRate).toFloat()
                    val c3 = sin(2.0 * PI * 783.99 * i / sampleRate).toFloat()
                    val c4 = sin(2.0 * PI * 1046.50 * i / sampleRate).toFloat()
                    ((c1 + c2 + c3 + c4) * 0.24f) * (1f - t * 0.4f)
                }
                SfxType.EVIL -> {
                    val d1 = sin(2.0 * PI * (110.0 - 45.0 * t) * i / sampleRate).toFloat()
                    val d2 = sin(2.0 * PI * (116.5 - 45.0 * t) * i / sampleRate).toFloat()
                    val grit = (Random.nextFloat() * 2f - 1f) * 0.22f
                    ((d1 + d2) * 0.45f + grit) * (1f - t * 0.35f)
                }
                SfxType.VICTORY -> {
                    val note = when {
                        t < 0.25f -> 523.25
                        t < 0.50f -> 659.25
                        t < 0.75f -> 783.99
                        else -> 1046.50
                    }
                    phase += 2.0 * PI * note / sampleRate
                    sin(phase).toFloat() * 0.65f * (1f - t * 0.25f)
                }
                SfxType.DEFEAT -> {
                    val note = when {
                        t < 0.33f -> 349.23
                        t < 0.66f -> 293.66
                        else -> 220.00
                    }
                    phase += 2.0 * PI * note / sampleRate
                    sin(phase).toFloat() * 0.6f * (1f - t * 0.3f)
                }
                SfxType.ENGINE_BOOST -> {
                    val noise = (Random.nextFloat() * 2f - 1f) * 0.35f
                    val turbine = sin(2.0 * PI * (140.0 + 220.0 * t) * i / sampleRate).toFloat() * 0.45f
                    (noise + turbine) * (1f - t * 0.5f)
                }
            }
            out[i] = (sample * vol * Short.MAX_VALUE * 0.65f).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun synthesizeMusicPulse(freq: Float, durSec: Float, vol: Float, aggressive: Boolean): ShortArray {
        val count = (sampleRate * durSec).toInt().coerceAtLeast(256)
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toFloat() / count
            val env = (1f - t).coerceIn(0f, 1f)
            val fund = sin(2.0 * PI * freq * i / sampleRate).toFloat()
            val harm = sin(2.0 * PI * freq * (if (aggressive) 2.0 else 1.5) * i / sampleRate).toFloat() * 0.35f
            val v = (fund + harm) * env * vol * Short.MAX_VALUE * 0.45f
            out[i] = v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun playPcmBuffer(samples: ShortArray) {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return
        val track = AudioTrack(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
            AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build(),
            maxOf(minBuf, samples.size * 2),
            AudioTrack.MODE_STATIC,
            AudioManager.AUDIO_SESSION_ID_GENERATE
        )
        track.write(samples, 0, samples.size)
        track.play()
        val sleepMs = ((samples.size * 1000L) / sampleRate) + 40L
        scope.launch {
            delay(sleepMs)
            try {
                track.stop()
                track.release()
            } catch (_: Throwable) {
            }
        }
    }

    fun release() {
        musicJob?.cancel()
        scope.cancel()
    }
}
