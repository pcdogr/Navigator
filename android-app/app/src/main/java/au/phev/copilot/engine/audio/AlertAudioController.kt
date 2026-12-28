package au.phev.copilot.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import au.phev.copilot.R
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.engine.alert.AlertCueType
import au.phev.copilot.engine.alert.AlertEvent
import au.phev.copilot.engine.alert.AlertPriority
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import java.util.PriorityQueue
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 强中断双语音频播报引擎：
 * 1. P0_FINE 优先级无条件打断正在播报的低优先级 TTS（并发安全取消旧播放协程，杜绝竞态）
 * 2. AudioFocus 自动压低车载音乐 (AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)，成对释放焦点
 * 3. SoundPool 先发预加载 WAV 提示音唤醒车载蓝牙音频通道，等待可调延迟后再接 TTS 语音
 * 4. 支持中英双语 (Locale.SIMPLIFIED_CHINESE / Locale("en", "AU")) 实时切换
 */
@Singleton
class AlertAudioController @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

    private val queue = PriorityQueue<AlertEvent>(compareByDescending { it.priority.weight })
    private var currentPriority: AlertPriority? = null
    private var activePlayJob: Job? = null

    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    @Volatile private var initialized = false

    @Volatile var language: AppLanguage = AppLanguage.ZH
        set(value) {
            field = value
            applyTtsLocale(value)
        }

    @Volatile var cueToSpeechDelayMs: Long = 380L
    @Volatile var isMuted: Boolean = false

    private val navAudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(navAudioAttributes)
        .build()

    private val soundIds = HashMap<AlertCueType, Int>()
    private var focusRequest: AudioFocusRequest? = null

    fun init() {
        synchronized(lock) {
            if (initialized) return
            initialized = true
        }
        soundIds[AlertCueType.P0_URGENT_TRIPLE] = soundPool.load(context, R.raw.p0_urgent_triple, 1)
        soundIds[AlertCueType.P0_NORMAL_DOUBLE] = soundPool.load(context, R.raw.p0_normal_double, 1)
        soundIds[AlertCueType.P1_HAZARD_LOW] = soundPool.load(context, R.raw.p1_hazard_low, 1)
        soundIds[AlertCueType.P3_SAVE_DING] = soundPool.load(context, R.raw.p3_save_ding, 1)

        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.setAudioAttributes(navAudioAttributes)
                ttsReady = true
                applyTtsLocale(language)
            }
        }
    }

    private fun applyTtsLocale(lang: AppLanguage) {
        if (!ttsReady) return
        runCatching {
            val res = tts?.setLanguage(lang.ttsLocale)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                if (!lang.isZh) tts?.setLanguage(java.util.Locale.US)
            }
        }
    }

    fun enqueue(event: AlertEvent) {
        if (isMuted) return
        init()

        synchronized(lock) {
            // P0 无条件抢占正在播放的低优先级语音，并安全取消旧协程防止竞态
            val activePrio = currentPriority
            if (activePlayJob?.isActive == true && activePrio != null && event.priority.weight > activePrio.weight) {
                activePlayJob?.cancel()
                activePlayJob = null
                currentPriority = null
                tts?.stop()
            }

            // 防止队列堆积重复的超速语音（最多保留 3 条最高优先级待播事件）
            if (queue.size >= 4) {
                queue.clear()
            }
            queue.offer(event)

            if (activePlayJob?.isActive != true) {
                startNextLocked()
            }
        }
    }

    fun playTestAlert(lang: AppLanguage = language) {
        language = lang
        val sampleText = if (lang.isZh) {
            "双倍扣分日注意！前方 300 米 固定测速，限速 80，蓝牙音频通道正常。"
        } else {
            "Double demerits active! Fixed speed camera in 300 meters, limit 80. Bluetooth audio check complete."
        }
        enqueue(
            AlertEvent(
                id = "settings_audio_test",
                priority = AlertPriority.P0_FINE,
                cueType = AlertCueType.P0_URGENT_TRIPLE,
                spokenText = sampleText,
                speedLimitKmh = 80,
                distanceMeters = 300,
                isOverspeed = true
            )
        )
    }

    private fun startNextLocked() {
        val next = queue.poll() ?: run {
            currentPriority = null
            activePlayJob = null
            abandonAudioFocus()
            return
        }
        currentPriority = next.priority
        activePlayJob = scope.launch {
            try {
                requestDuckFocus()
                playCueSound(next.cueType)
                delay(cueToSpeechDelayMs.coerceIn(150L, 1000L))
                if (isActive && !isMuted) {
                    applyTtsLocale(language)
                    speakAndAwait(next.spokenText)
                }
            } finally {
                synchronized(lock) {
                    if (activePlayJob === coroutineContext[Job]) {
                        startNextLocked()
                    }
                }
            }
        }
    }

    private fun playCueSound(cueType: AlertCueType) {
        val soundId = soundIds[cueType] ?: return
        soundPool.play(soundId, 1.0f, 1.0f, 1, 0, 1.0f)
    }

    private suspend fun speakAndAwait(text: String) {
        if (!ttsReady) return
        val deferred = CompletableDeferred<Unit>()
        val utteranceId = UUID.randomUUID().toString()
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                if (id == utteranceId) deferred.complete(Unit)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId) deferred.complete(Unit)
            }
        })
        val res = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (res == TextToSpeech.SUCCESS) {
            withTimeoutOrNull(7_000L) { deferred.await() }
        }
    }

    private fun requestDuckFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(navAudioAttributes)
                    .build()
            }
            focusRequest?.let { audioManager.requestAudioFocus(it) }
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            focusRequest = null
        }
    }

    fun stopCurrentAndClear() {
        synchronized(lock) {
            queue.clear()
            activePlayJob?.cancel()
            activePlayJob = null
            currentPriority = null
            tts?.stop()
            abandonAudioFocus()
        }
    }

    fun release() {
        stopCurrentAndClear()
        tts?.shutdown()
        tts = null
        ttsReady = false
        initialized = false
    }
}
