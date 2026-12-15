package app.voiceflow

import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*

const val api = "https://generativelanguage.googleapis.com/v1beta"

fun json(vararg fields: Pair<String, Any>) =
    JSONObject().apply { fields.forEach { put(it.first, it.second) } }

fun array(vararg parts: Any) = JSONArray(parts.toList())

fun encode(b: ByteArray) = Base64.getEncoder().encodeToString(b)

class Failure(val reason: Fault) : Exception()

object Health {
    private data class Cooldown(val reason: Fault, val endsAt: Long)
    private val routes = ConcurrentHashMap<String, Cooldown>()

    fun blocked(id: String) = failure(id) != null

    fun failure(id: String): Fault? =
        routes[id]?.takeIf { it.endsAt > System.currentTimeMillis() }?.reason

    fun backOff(id: String, reason: Fault, seconds: Long) {
        routes[id] = Cooldown(reason, System.currentTimeMillis() + seconds * 1000)
    }

    fun blockedUntil(): Map<String, Long> = routes.mapValues { it.value.endsAt }

    fun clear() = routes.clear()
}

fun extract(o: JSONObject): String {
    val parts = mutableListOf<String>()
    fun walk(x: Any?) {
        when (x) {
            is JSONArray -> for (i in 0 until x.length()) walk(x.opt(i))
            is JSONObject -> {
                if (x.optString("type") in listOf("user_input", "thought", "thought_summary"))
                    return
                if (x.has("text")) parts += x.getString("text")
                else
                    for (name in listOf("content", "parts", "outputs", "steps", "output")) if (
                        x.has(name)
                    )
                        walk(x.opt(name))
            }
        }
    }
    walk(o)
    return parts.joinToString("").trim()
}

interface Ledger {
    fun count(name: String, n: Int = 1): Boolean

    fun reserve(v: Config): Boolean

    fun succeeded(paid: Boolean)
}

class Router(
    val settings: Ledger,
    val v: Config,
    private val endpoint: String = api,
    val online: () -> Boolean,
) {
    @Volatile var cancelled = false
    val client =
        OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .callTimeout(v.timeout.toLong(), TimeUnit.SECONDS)
            .build()
    var route = ""

    fun close() {
        cancelled = true
        client.dispatcher.cancelAll()
    }

    private suspend fun transcribe(input: JSONObject): String {
        val body =
            json(
                "model" to BATCH_TRANSCRIBE_MODEL,
                "store" to false,
                "input" to array(input),
                "generation_config" to json(
                    "transcription_config" to json("language_codes" to array(v.language.code))
                ),
            )
                .toString()
                .toRequestBody("application/json".toMediaType())
        var last = Fault.AUTH
        for (paid in listOf(false, true)) {
            val key = if (paid) v.paid else v.free
            val id = if (paid) "Paid Batch" else "Free Batch"
            if (key.isBlank() || (paid && !v.allow)) continue
            val cooldown = Health.failure(id)
            if (cooldown != null) {
                last = cooldown
                continue
            }
            val retries = if (paid) 0 else v.retries.coerceIn(0, 1)
            for (attempt in 0..retries) {
                currentCoroutineContext().ensureActive()
                if (!online()) throw Failure(Fault.OFFLINE)
                if (paid && !settings.reserve(v)) throw Failure(Fault.BUDGET)
                settings.count(id)
                Status.message.value = id
                if (cancelled) throw CancellationException()
                val req =
                    Request.Builder()
                        .url("$endpoint/interactions")
                        .header("Api-Revision", "2026-05-20")
                        .header("x-goog-api-key", key)
                        .post(body)
                        .build()
                var retryAfter: Long? = null
                try {
                    client.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) {
                            retryAfter = r.header("Retry-After")?.toLongOrNull()?.coerceIn(0, 86400)
                            throw Failure(classify(r.code))
                        }
                        val response = JSONObject(r.body!!.string())
                        if (response.optString("status", "completed") != "completed")
                            throw Failure(Fault.TEMPORARY)
                        val result = extract(response)
                        if (result.isBlank()) throw Failure(Fault.EMPTY)
                        settings.succeeded(paid)
                        route = id
                        return result
                    }
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    last =
                        when (e) {
                            is Failure -> e.reason
                            is java.io.IOException ->
                                if (online()) Fault.TEMPORARY else Fault.OFFLINE
                            else -> Fault.INVALID
                        }
                    if (!eligible(last)) throw Failure(last)
                    if (last != Fault.TEMPORARY || attempt == retries || (retryAfter ?: 0) > 5) {
                        Health.backOff(id, last, retryAfter ?: 10)
                        break
                    }
                    delay(maxOf(650L, (retryAfter ?: 0) * 1000) + Random.nextLong(200))
                }
            }
        }
        throw Failure(last)
    }

    suspend fun finish(audio: ByteArray): String {
        val transcript = transcribe(json("type" to "audio", "mime_type" to "audio/wav", "data" to encode(wav(audio))))
        return localTranscript(transcript, v.language, clean = v.clean, punctuate = v.punctuate)
    }
}
