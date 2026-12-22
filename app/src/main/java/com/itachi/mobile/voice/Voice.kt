package com.itachi.mobile.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

sealed interface VoiceState {
    data object Idle : VoiceState
    data class Listening(val partial: String = "", val level: Float = 0f, val onDevice: Boolean = false) : VoiceState
    data object Speaking : VoiceState
    data class Problem(val message: String) : VoiceState
}

/** Push-to-talk recognition and speech. All calls on the main thread. The recorder is open only while Listening. */
class Voice(private val context: Context, private val scope: CoroutineScope) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val state: StateFlow<VoiceState> = _state

    private var recognizer: SpeechRecognizer? = null
    private var onText: ((String) -> Unit)? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var queued: (() -> Unit)? = null
    private var onSpoken: (() -> Unit)? = null
    private var focus: AudioFocusRequest? = null

    fun hasMicrophone() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun onDeviceAvailable() = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    /** Starting to talk always silences ITACHI first. */
    fun listen(preferOnDevice: Boolean, onResult: (String) -> Unit) {
        stopSpeaking(); stopListening()
        if (!hasMicrophone()) { _state.value = VoiceState.Problem("마이크 권한이 필요합니다."); return }
        onText = onResult
        val local = preferOnDevice && onDeviceAvailable()
        if (!local && !SpeechRecognizer.isRecognitionAvailable(context)) { _state.value = VoiceState.Problem("이 기기에 음성 인식 서비스가 없습니다. 글자로 입력해 주세요."); return }
        start(local)
    }

    private fun start(local: Boolean) {
        requestFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE, AudioAttributes.USAGE_ASSISTANT)
        val r = if (local) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        _state.value = VoiceState.Listening(onDevice = local)
        r.setRecognitionListener(object : RecognitionListener {
            private fun text(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            override fun onReadyForSpeech(p: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onBufferReceived(b: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(t: Int, p: Bundle?) = Unit
            override fun onRmsChanged(db: Float) { (_state.value as? VoiceState.Listening)?.let { _state.value = it.copy(level = ((db + 2) / 12f).coerceIn(0f, 1f)) } }
            override fun onPartialResults(b: Bundle?) { (_state.value as? VoiceState.Listening)?.let { s -> text(b).takeIf { it.isNotEmpty() }?.let { _state.value = s.copy(partial = it) } } }
            override fun onResults(b: Bundle?) {
                if (recognizer !== r) return
                val t = text(b); val cb = onText
                stopListening()
                if (t.isBlank()) _state.value = VoiceState.Problem("말씀을 듣지 못했습니다. 다시 눌러 말해 주세요.") else cb?.invoke(t)
            }
            override fun onError(code: Int) {
                if (recognizer !== r) return
                val cb = onText
                stopListening()
                _state.value = VoiceState.Problem(
                    when (code) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "말씀을 듣지 못했습니다. 다시 눌러 말해 주세요."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "음성 인식 서버에 연결할 수 없습니다. 글자로 입력하거나 오프라인 한국어 음성팩을 설치해 주세요."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요합니다."
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                            // Not switched silently: the other recognizer may send audio to its provider.
                            if (local) "기기 내 한국어 음성팩이 없습니다. 음성팩을 설치하거나 제어 탭에서 '기기 내 인식 우선'을 꺼 주세요." else "한국어 음성 인식을 사용할 수 없습니다."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "다른 앱이 음성 인식을 쓰고 있습니다. 잠시 뒤 다시 눌러 주세요."
                        else -> "음성 인식 오류입니다 ($code)."
                    }
                )
                onText = cb
            }
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        )
    }

    fun finishListening() { recognizer?.stopListening() }

    fun stopListening() {
        recognizer?.let { recognizer = null; it.cancel(); it.destroy() }
        onText = null
        releaseFocus()
        if (_state.value is VoiceState.Listening) _state.value = VoiceState.Idle
    }

    fun speak(text: String, volume: Float, onDone: () -> Unit = {}) {
        val say = {
            onSpoken = onDone
            requestFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, AudioAttributes.USAGE_ASSISTANT)
            val clean = text.replace(Regex("[·•*_#→]"), " ").take(600)
            val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }
            if (tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, params, "reply") == TextToSpeech.SUCCESS) _state.value = VoiceState.Speaking
            else ended()
        }
        if (ttsReady) return say()
        queued = say
        if (tts == null) tts = TextToSpeech(context) { status -> scope.launch(Dispatchers.Main) { ttsInit(status) } }
    }

    private fun ttsInit(status: Int) {
        val t = tts ?: return
        val lang = if (status == TextToSpeech.SUCCESS) t.setLanguage(Locale.KOREAN) else TextToSpeech.ERROR
        if (lang < TextToSpeech.LANG_AVAILABLE) {
            t.shutdown(); tts = null; queued = null
            _state.value = VoiceState.Problem("한국어 음성 출력이 설치되어 있지 않아 글자로만 답합니다.")
            return
        }
        t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { scope.launch(Dispatchers.Main) { val cb = onSpoken; ended(); cb?.invoke() } }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { scope.launch(Dispatchers.Main) { ended() } }
            override fun onStop(id: String?, interrupted: Boolean) = Unit
        })
        ttsReady = true
        queued?.also { queued = null }?.invoke()
    }

    private fun ended() { onSpoken = null; releaseFocus(); if (_state.value is VoiceState.Speaking) _state.value = VoiceState.Idle }

    fun stopSpeaking() { queued = null; onSpoken = null; tts?.stop(); ended() }
    fun stopAll() { stopListening(); stopSpeaking() }
    fun clearProblem() { if (_state.value is VoiceState.Problem) _state.value = VoiceState.Idle }

    private fun requestFocus(gain: Int, usage: Int) {
        releaseFocus()
        val r = AudioFocusRequest.Builder(gain).setAudioAttributes(AudioAttributes.Builder().setUsage(usage).build())
            .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS) scope.launch(Dispatchers.Main) { stopAll() } }.build()
        focus = r; audio.requestAudioFocus(r)
    }
    private fun releaseFocus() { focus?.let(audio::abandonAudioFocusRequest); focus = null }
}

enum class Cue(val notes: List<Pair<Double, Int>>) {
    LISTEN(listOf(523.25 to 70, 783.99 to 110)),
    ACT(listOf(392.0 to 60)),
    DONE(listOf(659.25 to 70, 987.77 to 150)),
    ERROR(listOf(311.13 to 110, 233.08 to 160)),
}

/** Short original tones, synthesized at run time. */
object Tones {
    private const val RATE = 22_050

    fun render(cue: Cue): ShortArray = cue.notes.flatMap { (f, ms) ->
        val n = RATE * ms / 1000
        List(n) { i ->
            val t = i.toDouble() / RATE
            val env = minOf(1.0, i / (RATE * 0.006)) * exp(-3.2 * i / n) * minOf(1.0, (n - i) / (RATE * 0.004))
            ((sin(2 * PI * f * t) + 0.25 * sin(4 * PI * f * t)) * env * 0.16 * Short.MAX_VALUE).toInt().toShort()
        }
    }.toShortArray()

    fun play(cue: Cue) {
        val pcm = render(cue)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
        track.write(pcm, 0, pcm.size)
        track.notificationMarkerPosition = pcm.size
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(t: AudioTrack) = t.release()
            override fun onPeriodicNotification(t: AudioTrack) = Unit
        }, android.os.Handler(android.os.Looper.getMainLooper()))
        track.play()
    }
}
