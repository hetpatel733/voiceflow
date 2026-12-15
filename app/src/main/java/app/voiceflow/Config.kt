package app.voiceflow

import android.content.Context
import android.security.keystore.*
import android.util.Base64
import java.security.KeyStore
import java.time.LocalDate
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray

const val BATCH_TRANSCRIBE_MODEL = "gemini-transcribe-1"

enum class DictationLanguage(val label: String, val code: String, val output: String) {
    GUJARATI("Gujarati", "gu-IN", "Gujinglish"),
    HINDI("Hindi", "hi-IN", "Hinglish");

    companion object {
        fun fromSettings(value: String?): DictationLanguage =
            if (value == HINDI.name || value == "HINGLISH") HINDI else GUJARATI
    }
}

data class ApiCredential(
    val id: String,
    val name: String,
    val secret: String,
    val paid: Boolean,
    val enabled: Boolean = true,
) {
    override fun toString() = "ApiCredential(id=$id, paid=$paid, enabled=$enabled)"
}

data class Config(
    val credentials: List<ApiCredential>,
    val language: DictationLanguage,
    val allow: Boolean,
    val seconds: Int,
    val price: Int,
    val cap: Int,
    val timeout: Int,
    val clean: Boolean = false,
    val punctuate: Boolean = true,
) {
    fun routes() =
        credentials
            .asSequence()
            .filter { it.enabled && it.secret.isNotBlank() && (!it.paid || allow) }
            .sortedBy { it.paid }
            .distinctBy { it.secret }

    fun hasCredential() = routes().any()
}

object Status {
    val service = MutableStateFlow(false)
    val message = MutableStateFlow("Ready")
    val result = MutableStateFlow("")
    val retry = MutableStateFlow(false)
    var disable: (() -> Unit)? = null
}

class Settings(c: Context) : Ledger {
    val p = c.getSharedPreferences("settings", 0)

    private fun key(): SecretKey =
        synchronized(keyLock) {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            ks.getKey("voice", null) as? SecretKey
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

    fun credentials(): List<ApiCredential> {
        if (!p.contains("api_credentials")) {
            // Before the first edit, retain the two existing keys and their stable identities.
            return listOf(
                    ApiCredential("legacy-free", "Free key", read("free", defaultFreeKey()), false),
                    ApiCredential(
                        "legacy-paid",
                        "Paid key",
                        read("paid", BuildConfig.PAID_API_KEY),
                        true,
                    ),
                )
                .filter { it.secret.isNotBlank() }
        }
        val decrypted = read("api_credentials", "")
        return runCatching {
                val keys = JSONArray(decrypted)
                List(keys.length()) { index ->
                    val item = keys.getJSONObject(index)
                    ApiCredential(
                        item.getString("id"),
                        item.getString("name"),
                        item.getString("secret"),
                        item.getBoolean("paid"),
                        item.getBoolean("enabled"),
                    )
                }
            }
            .getOrDefault(emptyList())
    }

    fun saveCredentials(keys: List<ApiCredential>): Boolean {
        require(keys.map { it.id }.distinct().size == keys.size)
        require(
            keys.all { it.secret.isNotBlank() } &&
                keys.map { it.secret }.distinct().size == keys.size
        )
        val list =
            JSONArray(
                keys.map {
                    json(
                        "id" to it.id,
                        "name" to it.name,
                        "secret" to it.secret,
                        "paid" to it.paid,
                        "enabled" to it.enabled,
                    )
                }
            )
        val edit =
            p.edit()
                .putString("api_credentials", encrypt(list.toString()))
                .remove("free")
                .remove("paid")
        val keep = keys.mapTo(mutableSetOf()) { "cooldown-" + it.id }
        p.all.keys.filter { it.startsWith("cooldown-") && it !in keep }.forEach { edit.remove(it) }
        return edit.commit()
    }

    override fun cooldown(id: String): Long = p.getLong("cooldown-" + id, 0L)

    override fun coolDown(id: String, until: Long) {
        p.edit().putLong("cooldown-" + id, until).commit()
    }

    fun get() =
        Config(
            credentials(),
            DictationLanguage.fromSettings(p.getString("language", p.getString("mode", null))),
            p.getBoolean("allow", false),
            p.getInt("seconds", 120),
            p.getInt("price", 0),
            p.getInt("cap", 10000),
            p.getInt("timeout", 25),
            p.getBoolean("clean", false),
            p.getBoolean("punctuate", true),
        )

    fun selectLanguage(language: DictationLanguage) =
        p.edit().putString("language", language.name).apply()

    fun save(v: Config) =
        p.edit()
            .putBoolean("allow", v.allow)
            .putInt("seconds", v.seconds)
            .putInt("price", v.price)
            .putInt("cap", v.cap)
            .putInt("timeout", v.timeout)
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
            if (!v.allow) return@synchronized false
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

    private companion object {
        val keyLock = Any()
    }
}
