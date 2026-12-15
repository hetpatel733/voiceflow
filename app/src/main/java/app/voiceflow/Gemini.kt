package app.voiceflow

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.TimeUnit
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

private const val KEY_COOLDOWN_MILLIS = 5 * 60 * 1000L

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

    fun cooldown(id: String): Long

    fun coolDown(id: String, until: Long)
}

class Router(
    val settings: Ledger,
    val v: Config,
    private val endpoint: String = api,
    private val now: () -> Long = System::currentTimeMillis,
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
                    "generation_config" to
                        json(
                            "transcription_config" to
                                json("language_codes" to array(v.language.code))
                        ),
                )
                .toString()
                .toRequestBody("application/json".toMediaType())
        var last: Fault? = null
        var cooling = false
        for (credential in v.routes()) {
            currentCoroutineContext().ensureActive()
            if (cancelled) throw CancellationException()
            if (!online()) throw Failure(Fault.OFFLINE)
            if (settings.cooldown(credential.id) > now()) {
                cooling = true
                continue
            }
            if (credential.paid && !settings.reserve(v)) throw Failure(Fault.BUDGET)
            val routeName = if (credential.paid) "Paid Batch" else "Free Batch"
            settings.count(routeName)
            Status.message.value = routeName
            val request =
                Request.Builder()
                    .url("$endpoint/interactions")
                    .header("Api-Revision", "2026-05-20")
                    .header("x-goog-api-key", credential.secret)
                    .post(body)
                    .build()
            var retryAfter: String? = null
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        retryAfter = response.header("Retry-After")
                        val reason =
                            if (response.code == 400 && invalidKey(response.body?.string())) {
                                Fault.AUTH
                            } else classify(response.code)
                        throw Failure(reason)
                    }
                    val result = JSONObject(checkNotNull(response.body).string())
                    if (result.optString("status", "completed") != "completed")
                        throw Failure(Fault.TEMPORARY)
                    val transcript = extract(result)
                    if (transcript.isBlank()) throw Failure(Fault.EMPTY)
                    route = routeName
                    return transcript
                }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (cancelled || error is CancellationException) throw CancellationException()
                val failure =
                    when (error) {
                        is Failure -> error.reason
                        is java.io.IOException -> if (online()) Fault.TEMPORARY else Fault.OFFLINE
                        else -> Fault.INVALID
                    }
                // An offline device, malformed recording or empty transcript won't improve with
                // another key.
                if (!eligible(failure)) throw Failure(failure)
                last = failure
                val time = now()
                settings.coolDown(
                    credential.id,
                    maxOf(time + KEY_COOLDOWN_MILLIS, retryAt(retryAfter, time)),
                )
            }
        }
        throw Failure(last ?: if (cooling) Fault.COOLDOWN else Fault.AUTH)
    }

    private fun retryAt(value: String?, time: Long): Long {
        if (value == null) return time
        value.toLongOrNull()?.let {
            return time + it.coerceIn(0, 86400) * 1000
        }
        return runCatching {
                ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant()
                    .toEpochMilli()
            }
            .getOrDefault(time)
    }

    private fun invalidKey(payload: String?): Boolean =
        runCatching {
                val details =
                    JSONObject(payload.orEmpty()).optJSONObject("error")?.optJSONArray("details")
                details != null &&
                    (0 until details.length()).any {
                        details.optJSONObject(it)?.optString("reason") == "API_KEY_INVALID"
                    }
            }
            .getOrDefault(false)

    suspend fun finish(audio: ByteArray): String {
        val transcript =
            transcribe(
                json("type" to "audio", "mime_type" to "audio/wav", "data" to encode(wav(audio)))
            )
        return localTranscript(transcript, v.language, clean = v.clean, punctuate = v.punctuate)
    }
}
