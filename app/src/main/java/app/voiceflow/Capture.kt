package app.voiceflow

import android.Manifest
import android.content.*
import android.media.*
import android.os.SystemClock
import android.view.*
import android.widget.*
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

object Session {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var expire: Job? = null
    private var router: Router? = null
    private var held: ByteArray? = null
    private var insert: ((String) -> Boolean)? = null
    var refresh: (() -> Unit)? = null
    var dismiss: (() -> Unit)? = null
    var id = ""
    var active = false
    @Volatile var recording = false

    fun clear() {
        id = ""
        recording = false
        active = false
        job?.cancel()
        router?.close()
        router = null
        expire?.cancel()
        held = null
        insert = null
        Status.partial.value = ""
        Status.result.value = ""
        Status.retry.value = false
        Status.message.value = "Ready"
        dismiss?.invoke()
        refresh?.invoke()
    }

    fun start(c: Context, target: ((String) -> Boolean)? = null) {
        if (active) return
        val prefs = Settings(c)
        val error =
            when {
                held != null -> "Retry or discard your previous recording in VoiceFlow"
                !prefs.p.getBoolean("enabled", true) -> "Enable VoiceFlow first"
                c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED ->
                    "Allow microphone in VoiceFlow"
                prefs.get().free.isBlank() -> "Save your free key in VoiceFlow"
                else -> null
            }
        if (error != null) {
            Toast.makeText(c, error, Toast.LENGTH_LONG).show()
            return
        }
        clear()
        active = true
        insert = target
        id = UUID.randomUUID().toString()
        refresh?.invoke()
        val token = id
        try {
            c.startActivity(
                Intent(c, MainActivity::class.java)
                    .putExtra("token", id)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
            )
            scope.launch {
                delay(4500)
                if (id == token && job?.isActive != true && active) clear()
            }
        } catch (_: Exception) {
            clear()
            Status.message.value = "Recording window unavailable"
        }
    }

    fun begin(c: Context, retry: Boolean = false) {
        val token = id
        if (retry && (held == null || active)) return
        val prefs = Settings(c)
        val v = prefs.get()
        active = true
        Status.retry.value = false
        val engine =
            Router(prefs, v) {
                c.getSystemService(android.net.ConnectivityManager::class.java).let {
                    it.getNetworkCapabilities(it.activeNetwork)
                        ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) ==
                        true
                }
            }
        router = engine
        val chunks = Channel<ByteArray>(1201)
        job =
            scope.launch {
                try {
                    var streamed = ""
                    if (!retry) {
                        prefs.count("Sessions")
                        recording = true
                        Status.message.value = "Listening"
                        val live =
                            async(Dispatchers.IO) {
                                runCatching {
                                        val socket = engine.live() ?: return@async ""
                                        if (id == token)
                                            Status.message.value = "Listening · " + engine.route
                                        val captions =
                                            launch(Dispatchers.Main) {
                                                socket.partial.collect {
                                                    if (id == token) Status.partial.value = it
                                                }
                                            }
                                        try {
                                            socket.stream(chunks)
                                        } finally {
                                            captions.cancel()
                                        }
                                    }
                                    .getOrDefault("")
                            }
                        held = withContext(Dispatchers.IO) { record(c, v.seconds, chunks) }
                        chunks.close()
                        recording = false
                        prefs.count("Audio seconds", held!!.size / 32000)
                        if (!voiced(held!!)) {
                            live.cancel()
                            engine.close()
                            held = null
                            throw Failure(Fault.EMPTY)
                        }
                        dismiss?.invoke()
                        Status.message.value = "Processing"
                        streamed = withTimeoutOrNull(7500) { live.await() } ?: ""
                        live.cancel()
                        if (streamed.isBlank() && engine.route.isNotEmpty())
                            Health.until[engine.route] = System.currentTimeMillis() + 60000
                    }
                    Status.partial.value = ""
                    val start = SystemClock.elapsedRealtime()
                    val result =
                        withTimeout(90000) {
                            withContext(Dispatchers.IO) { engine.finish(held!!, streamed) }
                        }
                    if (id != token) return@launch
                    held = null
                    val sent = runCatching { insert?.invoke(result) == true }.getOrDefault(false)
                    prefs.count("Successes")
                    prefs.count("Processing ms", (SystemClock.elapsedRealtime() - start).toInt())
                    prefs.p.edit().putString("route", engine.route).apply()
                    Status.result.value = result
                    Status.message.value =
                        if (sent) "Insertion requested" else "Ready to copy in VoiceFlow"
                    if (insert != null)
                        Toast.makeText(c, Status.message.value, Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    if (id != token) return@launch
                    prefs.count("Failures")
                    Status.result.value = engine.raw
                    val message =
                        when ((e as? Failure)?.reason) {
                            Fault.OFFLINE -> "Offline · reconnect and retry"
                            Fault.EMPTY -> "No speech detected"
                            Fault.AUTH -> "Check API credentials"
                            Fault.LIMIT -> "Quota reached · try later"
                            Fault.MODEL -> "Check model ID"
                            Fault.BUDGET -> "Paid allowance unavailable"
                            Fault.INVALID -> "Check model and request settings"
                            else -> "Recording or connection interrupted"
                        }
                    Status.message.value = message
                    Status.retry.value = held != null
                    Toast.makeText(c, "$message · Open VoiceFlow", Toast.LENGTH_LONG).show()
                } finally {
                    engine.close()
                    chunks.cancel()
                    if (id == token) {
                        recording = false
                        active = false
                        insert = null
                        dismiss?.invoke()
                        refresh?.invoke()
                        if (!retry)
                            expire =
                                scope.launch {
                                    delay(300000)
                                    if (id == token) clear()
                                }
                    }
                }
            }
    }

    private suspend fun record(context: Context, seconds: Int, out: Channel<ByteArray>): ByteArray {
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) throw SecurityException()
        val recorder =
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                16000,
                mono,
                pcm,
                maxOf(12800, AudioRecord.getMinBufferSize(16000, mono, pcm)),
            )
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED)
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val buffer = ByteArrayOutputStream()
            while (recording && buffer.size() < seconds * 32000) {
                currentCoroutineContext().ensureActive()
                val b = ByteArray(3200)
                val n = recorder.read(b, 0, b.size)
                if (n <= 0) {
                    check(buffer.size() > 0)
                    break
                }
                buffer.write(b, 0, n)
                out.trySend(if (n == b.size) b else b.copyOf(n))
            }
            return buffer.toByteArray()
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }
}
