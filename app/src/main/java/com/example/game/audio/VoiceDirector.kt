package com.example.game.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.Log
import com.example.game.model.AircraftCatalog
import com.example.game.model.AircraftId
import java.util.Locale

data class VoiceCue(
    val id: String,
    val text: String,
    val languageTag: String, // "en-US" or "id-ID"
    val priority: Int,
)

/**
 * Dual-locale offline Voice Announcement Director.
 * Strictly separates English (en-US / en-GB) and Indonesian (id-ID) synthesis
 * so English phrases always use native English pronunciation and Indonesian phrases
 * always use native Indonesian pronunciation without fake phonetic spellings.
 */
class VoiceDirector(context: Context) {

    private val appContext = context.applicationContext
    private var enTts: TextToSpeech? = null
    private var idTts: TextToSpeech? = null
    private var enReady = false
    private var idReady = false

    @Volatile
    var volume: Float = 0.85f

    private var currentAircraftId: AircraftId = AircraftId.GUNDAM_STRIKER
    private val lastPlayedMs = mutableMapOf<String, Long>()
    private var lastAnySpeechMs = 0L
    private var currentPriority = -1

    init {
        try {
            enTts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val res = enTts?.setLanguage(Locale.US)
                    enReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                    if (!enReady) {
                        val uk = enTts?.setLanguage(Locale.UK)
                        enReady = uk != TextToSpeech.LANG_MISSING_DATA && uk != TextToSpeech.LANG_NOT_SUPPORTED
                    }
                }
            }
            idTts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val res = idTts?.setLanguage(Locale.forLanguageTag("id-ID"))
                    idReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                }
            }
        } catch (e: Exception) {
            Log.w("VoiceDirector", "TTS initialization skipped: ${e.message}")
        }
    }

    fun setAircraftProfile(aircraftId: AircraftId) {
        currentAircraftId = aircraftId
    }

    fun speak(cue: VoiceCue, cooldownMs: Long = 2200L) {
        if (volume <= 0.02f) return
        val now = System.currentTimeMillis()
        val prev = lastPlayedMs[cue.id] ?: 0L
        if (now - prev < cooldownMs) return
        if (now - lastAnySpeechMs < 750L && cue.priority <= currentPriority) return

        val spec = AircraftCatalog.get(currentAircraftId)
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f))
        }

        val isIndonesian = cue.languageTag.startsWith("id", ignoreCase = true)
        val engine = if (isIndonesian) {
            if (idReady) idTts else null
        } else {
            if (enReady) enTts else null
        }

        if (engine == null) return

        lastPlayedMs[cue.id] = now
        lastAnySpeechMs = now
        currentPriority = cue.priority

        try {
            engine.setPitch(spec.voicePitch)
            engine.setSpeechRate(spec.voiceRate)
            val queueMode = if (cue.priority >= 8) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(cue.text, queueMode, params, "${cue.id}_$now")
        } catch (e: Exception) {
            Log.w("VoiceDirector", "Speak failed: ${e.message}")
        }
    }

    fun announceKillStreak(streak: Int) {
        val cue = when (streak) {
            2 -> VoiceCue("double_kill", "DOUBLE KILL!", "en-US", 7)
            3 -> VoiceCue("triple_kill", "TRIPLE KILL!", "en-US", 7)
            4 -> VoiceCue("multi_kill", "MULTI KILL!", "en-US", 8)
            5 -> VoiceCue("rampage", "RAMPAGE!", "en-US", 8)
            6 -> VoiceCue("dominating", "DOMINATING!", "en-US", 8)
            7 -> VoiceCue("unstoppable", "UNSTOPPABLE!", "en-US", 9)
            else -> if (streak >= 8) VoiceCue("godlike", "GODLIKE!", "en-US", 9) else null
        }
        if (cue != null) speak(cue, cooldownMs = 1500L)
    }

    fun announceTargetLocked() {
        speak(VoiceCue("target_locked", "TARGET LOCKED!", "en-US", 4), cooldownMs = 4500L)
    }

    fun announceMissileIncoming() {
        speak(VoiceCue("missile_incoming", "MISSILE INCOMING!", "en-US", 7), cooldownMs = 3500L)
    }

    fun announceCriticalDamage() {
        speak(VoiceCue("critical_dmg_en", "CRITICAL DAMAGE!", "en-US", 8), cooldownMs = 6000L)
        speak(VoiceCue("critical_dmg_id", "Mesin rusak! Saya belum menyerah!", "id-ID", 8), cooldownMs = 9000L)
    }

    fun announceDivineActivated() {
        speak(VoiceCue("divine_en", "DIVINE POWER ACQUIRED! GOD MODE ACTIVATED!", "en-US", 10), cooldownMs = 2800L)
        speak(VoiceCue("divine_id", "Kekuatan Dewa aktif!", "id-ID", 10), cooldownMs = 2800L)
    }

    fun announceEvilBossSpawned() {
        speak(VoiceCue("evil_en", "WARNING! COSMIC ENEMY DETECTED! ALL UNITS! ATTACK THE BOSS!", "en-US", 10), cooldownMs = 2800L)
        speak(VoiceCue("evil_id", "MUSUH SEMESTA TELAH MUNCUL! SEMUA UNIT, SERANG BOSS!", "id-ID", 10), cooldownMs = 2800L)
    }

    fun announceAircraftBattleCry(aircraftId: AircraftId) {
        val spec = AircraftCatalog.get(aircraftId)
        speak(VoiceCue("cry_en_${aircraftId.name}", spec.enTagline, "en-US", 5), cooldownMs = 8000L)
        speak(VoiceCue("cry_id_${aircraftId.name}", spec.idTagline, "id-ID", 5), cooldownMs = 10000L)
    }

    fun announcePlayerDeathDefiance(deathCount: Int): String? {
        val phrase = pickDeathDefiancePhrase(deathCount) ?: return null
        speak(VoiceCue("death_defiance_id", phrase, "id-ID", 10), cooldownMs = 800L)
        return phrase
    }

    fun release() {
        try {
            enTts?.stop()
            enTts?.shutdown()
            idTts?.stop()
            idTts?.shutdown()
        } catch (_: Exception) {
        }
    }

    companion object {
        val DEATH_DEFIANCE_PHRASES = listOf("SAYA AKAN LAWAN", "Nyawiiiiiiiiiiit")

        fun pickDeathDefiancePhrase(
            deathCount: Int,
            random: kotlin.random.Random = kotlin.random.Random,
        ): String? {
            if (deathCount < 2) return null
            // Trigger reliably after multiple deaths (2+), choosing randomly between the 2 Indonesian lines
            return DEATH_DEFIANCE_PHRASES[random.nextInt(DEATH_DEFIANCE_PHRASES.size)]
        }
    }
}
