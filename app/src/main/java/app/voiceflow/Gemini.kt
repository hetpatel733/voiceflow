package app.voiceflow

import android.net.*
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString
import org.json.*

const val api = "https://generativelanguage.googleapis.com/v1beta"

fun json(vararg fields: Pair<String, Any>) =
    JSONObject().apply { fields.forEach { put(it.first, it.second) } }

fun array(vararg parts: Any) = JSONArray(parts.toList())

fun encode(b: ByteArray) = Base64.getEncoder().encodeToString(b)

class Failure(val reason: Fault) : Exception()

object Health {
    val until = ConcurrentHashMap<String, Long>()

    fun blocked(id: String) = (until[id] ?: 0) > System.currentTimeMillis()
}

class Live(private val client: OkHttpClient, private val model: String, key: String) :
    WebSocketListener() {
    private val ready = CompletableDeferred<Unit>()
    private val done = CompletableDeferred<String>()
    private val final = StringBuilder()
    val partial = kotlinx.coroutines.flow.MutableStateFlow("")
    private val socket =
        client.newWebSocket(
            Request.Builder()
                .url(
                    "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=" +
                        android.net.Uri.encode(key)
                )
                .build(),
            this,
        )

    override fun onOpen(webSocket: WebSocket, response: Response) {
        webSocket.send(
            json(
                    "setup" to
                        json(
                            "model" to "models/$model",
                            "generationConfig" to json("responseModalities" to array("TEXT")),
                            "inputAudioTranscription" to json("languageCodes" to array()),
                            "realtimeInputConfig" to
                                json("automaticActivityDetection" to json("disabled" to true)),
                        )
                )
                .toString()
        )
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) =
        onMessage(webSocket, bytes.utf8())

    override fun onMessage(webSocket: WebSocket, text: String) {
        try {
            val o = JSONObject(text)
            if (o.has("setupComplete")) ready.complete(Unit)
            val content = o.optJSONObject("serverContent") ?: return
            content.optJSONObject("inputTranscription")?.let { final.append(it.optString("text")) }
            partial.value =
                final.toString() +
                    (content.optJSONObject("interimInputTranscription")?.optString("text") ?: "")
            if (content.optBoolean("turnComplete") || content.optBoolean("generationComplete"))
                done.complete(final.toString().trim())
        } catch (_: Exception) {
            fail()
        }
    }

    private fun fail() {
        ready.completeExceptionally(Failure(Fault.TEMPORARY))
        done.complete("")
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = fail()

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = fail()

    private fun send(k: String, v: JSONObject) {
        if (!socket.send(json("realtimeInput" to json(k to v)).toString()))
            throw Failure(Fault.TEMPORARY)
    }

    suspend fun stream(chunks: kotlinx.coroutines.channels.ReceiveChannel<ByteArray>): String {
        try {
            withTimeout(9000) { ready.await() }
            send("activityStart", json())
            for (b in chunks) send(
                "audio",
                json("data" to encode(b), "mimeType" to "audio/pcm;rate=16000"),
            )
            send("activityEnd", json())
            return withTimeout(6000) { done.await() }
        } finally {
            socket.cancel()
        }
    }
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
    var raw = ""
    var route = ""

    fun close() {
        cancelled = true
        client.dispatcher.cancelAll()
    }

    fun live(): Live? {
        if (cancelled || !online() || v.live.isBlank()) return null
        val paid = Health.blocked("Free Batch") && Health.blocked("Free Live")
        if (
            !paid && Health.blocked("Free Live") ||
                paid && (Health.blocked("Paid Live") || !settings.reserve(v))
        )
            return null
        route = if (paid) "Paid Live" else "Free Live"
        settings.count(route)
        return Live(client, v.live, if (paid) v.paid else v.free)
    }

    suspend fun request(format: Boolean, input: JSONObject): String {
        val model = if (format) v.format else v.batch
        val body =
            json("model" to model, "store" to false, "input" to array(input))
                .toString()
                .toRequestBody("application/json".toMediaType())
        var last = Fault.AUTH
        for (paid in listOf(false, true)) {
            val key = if (paid) v.paid else v.free
            val id = (if (paid) "Paid " else "Free ") + (if (format) "Format" else "Batch")
            if (key.isBlank() || (paid && !v.allow)) continue
            if (Health.blocked(id)) {
                last = Fault.LIMIT
                continue
            }
            for (attempt in 0..v.retries) {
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
                var pause = 60L
                try {
                    client.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) {
                            pause =
                                r.header("Retry-After")?.toLongOrNull()?.coerceIn(1, 86400) ?: 60
                            throw Failure(classify(r.code))
                        }
                        val response = JSONObject(r.body!!.string())
                        if (response.optString("status", "completed") != "completed")
                            throw Failure(Fault.TEMPORARY)
                        val result = extract(response)
                        if (result.isBlank()) throw Failure(Fault.EMPTY)
                        settings.succeeded(paid)
                        if (!format) route = id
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
                    if (last != Fault.TEMPORARY || attempt == v.retries) {
                        Health.until[id] = System.currentTimeMillis() + pause * 1000
                        break
                    }
                    delay((300L shl attempt) + Random.nextLong(180))
                }
            }
        }
        throw Failure(last)
    }

    suspend fun finish(audio: ByteArray, live: String): String {
        raw =
            live.ifBlank {
                if (!v.recover && v.live.isNotBlank()) throw Failure(Fault.TEMPORARY)
                settings.count("Batch recoveries")
                request(
                    false,
                    json(
                        "type" to "audio",
                        "mime_type" to "audio/wav",
                        "data" to encode(wav(audio)),
                    ),
                )
            }
        if (v.mode == "NATIVE_SCRIPT") return raw
        val needsClean =
            v.clean ||
                !v.punctuate ||
                (v.punctuate && raw.last().isLetterOrDigit() && raw.contains(' '))
        if (!needsFormat(raw, v.mode) && !needsClean) return raw
        val rules =
            (if (v.clean) " Remove filler words." else " Preserve filler words.") +
                (if (v.punctuate) " Use sentence punctuation." else " Do not add punctuation.")
        val formatted =
            request(
                true,
                json(
                    "type" to "text",
                    "text" to
                        (v.instructions +
                            rules +
                            "\nMode " +
                            v.mode +
                            " (ENGLISH means translate into English). Transcript JSON: " +
                            JSONObject.quote(raw)),
                ),
            )
        if (needsFormat(formatted, "AUTO_ROMAN")) throw Failure(Fault.INVALID)
        return formatted
    }
}
