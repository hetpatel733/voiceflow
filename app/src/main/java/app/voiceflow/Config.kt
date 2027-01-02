package app.voiceflow

import android.content.Context
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow

/** Every spoken language has a bundled speech pack. AUTO picks one of them for each recording. */
enum class DictationLanguage(
    val label: String,
    val output: String,
    val offlineCode: String,
    val pack: String,
) {
    AUTO("Auto", "Gujarati or English", "", ""),
    GUJARATI("Gujarati", "Gujinglish", "gu", "gu-bn-pa-si-or-as.tzf"),
    ENGLISH("English", "English", "en", "en-ru-uk.tzf");

    companion object {
        val spoken = entries - AUTO

        fun fromSettings(value: String?): DictationLanguage =
            entries.find { it.name == value } ?: AUTO
    }
}

data class Config(
    val language: DictationLanguage,
    val seconds: Int = 120,
    val clean: Boolean = false,
    val punctuate: Boolean = true,
)

object Status {
    val service = MutableStateFlow(false)
    val message = MutableStateFlow("Ready")
    val result = MutableStateFlow("")
    val retry = MutableStateFlow(false)
    var disable: (() -> Unit)? = null
    var turnOff: (() -> Unit)? = null
}

class Settings(c: Context) {
    val p = c.getSharedPreferences("settings", 0)

    fun get() =
        Config(
            DictationLanguage.fromSettings(p.getString("offline_language", null)),
            p.getInt("seconds", 120),
            p.getBoolean("clean", false),
            p.getBoolean("punctuate", true),
        )

    fun selectLanguage(language: DictationLanguage) {
        p.edit().putString("offline_language", language.name).apply()
        if (language != DictationLanguage.AUTO) lastSpoken = language
    }

    /** Auto expects this language until it has heard the recording. */
    var lastSpoken: DictationLanguage
        get() =
            DictationLanguage.spoken.find { it.name == p.getString("last_spoken", null) }
                ?: DictationLanguage.GUJARATI
        set(value) = p.edit().putString("last_spoken", value.name).apply()

    fun save(v: Config) =
        p.edit()
            .putInt("seconds", v.seconds)
            .putBoolean("clean", v.clean)
            .putBoolean("punctuate", v.punctuate)
            .commit()

    /** Deletes what older versions stored for Gemini, including the encrypted API keys. */
    fun forgetGemini() {
        val old = setOf("api_credentials", "free", "paid", "allow", "price", "cap", "timeout")
        val stale = p.all.keys.filter { it in old || it.startsWith("cooldown-") }
        if (stale.isNotEmpty()) p.edit().apply { stale.forEach(::remove) }.apply()
    }

    fun periods() = LocalDate.now().toString().let { listOf(it, it.take(7)) }

    fun count(name: String, n: Int = 1) =
        synchronized(Status) {
            val edit = p.edit()
            for (period in periods()) edit.putInt(period + name, p.getInt(period + name, 0) + n)
            edit.apply()
        }
}
