package app.voiceflow

import android.content.Context
import android.security.keystore.*
import android.util.Base64
import java.security.KeyStore
import java.time.LocalDate
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow

const val BATCH_TRANSCRIBE_MODEL = "gemini-transcribe-1"

enum class DictationLanguage(val label: String, val code: String, val output: String) {
    GUJARATI("Gujarati", "gu-IN", "Gujinglish"),
    HINDI("Hindi", "hi-IN", "Hinglish");

    companion object {
        fun fromSettings(value: String?): DictationLanguage =
            if (value == HINDI.name || value == "HINGLISH") HINDI else GUJARATI
    }
}

data class Config(
    val free: String,
    val paid: String,
    val language: DictationLanguage,
    val allow: Boolean,
    val seconds: Int,
    val price: Int,
    val cap: Int,
    val timeout: Int,
    val retries: Int,
    val clean: Boolean = false,
    val punctuate: Boolean = true,
)

object Status {
    val service = MutableStateFlow(false)
    val message = MutableStateFlow("Ready")
    val result = MutableStateFlow("")
    val retry = MutableStateFlow(false)
    var disable: (() -> Unit)? = null
}

class Settings(c: Context) : Ledger {
    override fun succeeded(paid: Boolean) {
        p.edit().putLong(if (paid) "Paid ok" else "Free ok", System.currentTimeMillis()).apply()
    }

    val p = c.getSharedPreferences("settings", 0)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey("voice", null) as? SecretKey
            ?: KeyGenerator.getInstance("AES", "AndroidKeyStore")
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                                "voice",
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes("GCM")
                            .setEncryptionPaddings("NoPadding")
                            .build()
                    )
                }
                .generateKey()
    }

    private fun encrypt(s: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }

    private fun read(name: String, default: String): String {
        val raw = p.getString(name, null) ?: return default
        return runCatching {
                val bytes = Base64.decode(raw, 0)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
                String(cipher.doFinal(bytes, 12, bytes.size - 12))
            }
            .getOrDefault("")
    }

    private fun defaultFreeKey(): String {
        if (BuildConfig.FREE_API_KEY.isNotBlank()) return BuildConfig.FREE_API_KEY
        val key = BuildConfig.GEMINI_API_KEY.trim()
        return if (key.isBlank() || key == "MY_GEMINI_API_KEY") "" else key
    }

    fun get() =
        Config(
            read("free", defaultFreeKey()),
            read("paid", BuildConfig.PAID_API_KEY),
            DictationLanguage.fromSettings(p.getString("language", p.getString("mode", null))),
            p.getBoolean("allow", false),
            p.getInt("seconds", 120),
            p.getInt("price", 0),
            p.getInt("cap", 10000),
            p.getInt("timeout", 25),
            p.getInt("retries", 1).coerceIn(0, 1),
            p.getBoolean("clean", false),
            p.getBoolean("punctuate", true),
        )

    fun selectLanguage(language: DictationLanguage) =
        p.edit().putString("language", language.name).apply()

    fun save(v: Config) =
        p.edit()
            .putString("free", encrypt(v.free))
            .putString("paid", encrypt(v.paid))
            .putBoolean("allow", v.allow)
            .putInt("seconds", v.seconds)
            .putInt("price", v.price)
            .putInt("cap", v.cap)
            .putInt("timeout", v.timeout)
            .putInt("retries", v.retries)
            .putBoolean("clean", v.clean)
            .putBoolean("punctuate", v.punctuate)
            .commit()

    fun periods() = LocalDate.now().toString().let { listOf(it, it.take(7)) }

    override fun count(name: String, n: Int): Boolean =
        synchronized(Status) {
            val edit = p.edit()
            for (period in periods()) edit.putInt(period + name, p.getInt(period + name, 0) + n)
            edit.apply()
            true
        }

    override fun reserve(v: Config) =
        synchronized(Status) {
            val periods = periods()
            if (!v.allow || v.paid.isBlank()) return@synchronized false
            val spent = p.getInt(periods.last() + "Paid paise", 0)
            if (!permits(spent, v.price, v.cap)) return@synchronized false

            val edit = p.edit()
            for (period in periods) {
                val key = period + "Paid paise"
                edit.putInt(key, p.getInt(key, 0) + v.price)
            }
            // Debit the allowance before sending a paid request.
            edit.commit()
        }
}
