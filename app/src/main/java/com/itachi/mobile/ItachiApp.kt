package com.itachi.mobile

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.provider.Settings.canDrawOverlays
import com.itachi.mobile.avie.OverlayService
import com.itachi.mobile.control.AppResolver
import com.itachi.mobile.control.DeviceTools
import com.itachi.mobile.control.ScreenService
import com.itachi.mobile.core.Capability
import com.itachi.mobile.core.Origin
import com.itachi.mobile.core.TaskStatus
import com.itachi.mobile.cortex.CommandParser
import com.itachi.mobile.cortex.Cortex
import com.itachi.mobile.cortex.Phase
import com.itachi.mobile.cortex.Reply
import com.itachi.mobile.data.ItachiDb
import com.itachi.mobile.data.SecretStore
import com.itachi.mobile.data.SettingsStore
import com.itachi.mobile.guardian.GuardianState
import com.itachi.mobile.memory.MemoryStore
import com.itachi.mobile.nexus.GeminiProvider
import com.itachi.mobile.predict.Notify
import com.itachi.mobile.predict.Reminders
import com.itachi.mobile.vision.CaptureService
import com.itachi.mobile.vision.ScreenCapture
import com.itachi.mobile.voice.Cue
import com.itachi.mobile.voice.Tones
import com.itachi.mobile.voice.Voice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ItachiApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        Notify.createChannels(this)
        graph = Graph(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(a: Activity) { graph.uiVisible.value = ++started > 0 }
            override fun onActivityStopped(a: Activity) { graph.uiVisible.value = --started > 0 }
            override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
            override fun onActivityResumed(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })
        graph.start()
    }
}

/** Everything the app is made of, wired by hand. */
class Graph(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val uiVisible = MutableStateFlow(false)
    val online = MutableStateFlow(true)
    /** False until storage is open and interrupted tasks are settled; the opening animation waits for it. */
    val ready = MutableStateFlow(false)

    /** Text received from the share sheet, waiting for the owner to save or discard it. */
    val draft = MutableStateFlow<String?>(null)

    /** Last answer that arrived while another app was in front. The floating core shows it. */
    val outside = MutableStateFlow<Reply?>(null)

    val db = ItachiDb.open(app)
    val settings = SettingsStore(app)
    val secrets = SecretStore(app)
    val memory = MemoryStore(db.memories(), db.agenda())
    val reminders = Reminders(app, db.agenda())
    val voice = Voice(app, scope)
    val apps = AppResolver(app)
    val gemini = GeminiProvider({ secrets.get(SecretStore.GEMINI) }, { settings.now().cloudModel }, settings::takeCloudRequest)
    val tools = DeviceTools(app, apps, memory, db.agenda(), reminders, gemini, ScreenCapture(app), uiVisible, ::guardianState)
    val cortex = Cortex(scope, db.tasks(), db.messages(), CommandParser(), tools, ::guardianState, gemini::takeProposal)

    suspend fun guardianState(): GuardianState {
        val s = settings.now()
        return GuardianState(
            emergencyStop = s.emergencyStop, privacyMode = s.privacy,
            cloudReady = s.cloudEnabled && s.cloudModel.isNotBlank() && secrets.has(SecretStore.GEMINI),
            granted = capabilities(app), excludedPackages = s.excluded,
        )
    }

    fun start() {
        scope.launch {
            cortex.recover()
            reminders.rearmAll()
            ready.value = true
        }
        app.getSystemService(ConnectivityManager::class.java).let { cm ->
            online.value = cm.activeNetwork != null
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(n: Network) { online.value = true }
                override fun onLost(n: Network) { online.value = false }
            })
        }
        scope.launch {
            cortex.replies.collect { r ->
                val s = settings.now()
                if (!uiVisible.value) {
                    if (OverlayService.visible.value) outside.value = r
                    else Notify.post(app, 900_002, Notify.BRIEFING, if (r.status == TaskStatus.WAITING_FOR_APPROVAL) "승인 필요" else "ITACHI", r.text)
                }
                // Only answer aloud when the owner spoke.
                if (r.origin == Origin.OWNER_VOICE && s.speak && !s.quiet) withContext(Dispatchers.Main) {
                    voice.speak(r.text, s.speechVolume) { if (s.continuous && uiVisible.value) talk() }
                }
            }
        }
        scope.launch {
            cortex.phase.collect { p ->
                val cue = when (p) { Phase.DONE -> Cue.DONE; Phase.ERROR -> Cue.ERROR; Phase.EXECUTING, Phase.ADVANCED -> Cue.ACT; else -> null }
                if (cue != null) play(cue)
            }
        }
    }

    private suspend fun play(cue: Cue) { val s = settings.now(); if (s.soundEffects && !s.quiet) runCatching { Tones.play(cue) } }

    /** Push-to-talk. A second press ends the sentence. */
    fun talk(onHeard: (String) -> Unit = { cortex.submit(it, Origin.OWNER_VOICE) }) {
        scope.launch {
            val s = settings.now()
            if (voice.hasMicrophone()) play(Cue.LISTEN)
            withContext(Dispatchers.Main) { voice.listen(s.onDeviceSpeech, onHeard) }
        }
    }

    /** Stops everything ITACHI is doing and refuses new actions until the owner releases it. */
    fun emergencyStop() {
        voice.stopAll()
        cortex.cancelAll()
        app.stopService(android.content.Intent(app, CaptureService::class.java))
        OverlayService.hide(app)
        scope.launch { settings.set(SettingsStore.K.emergencyStop, true) }
    }

    suspend fun deleteEverything() {
        cortex.cancelAll()
        reminders.cancelAll()
        withContext(Dispatchers.IO) { db.clearAllTables() }
        secrets.put(SecretStore.GEMINI, null)
        gemini.clearHistory()
        cortex.clearConversation()
        settings.reset()
    }

    companion object {
        fun capabilities(c: Context): Set<Capability> = buildSet {
            fun has(p: String) = c.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (ScreenService.instance.value != null) add(Capability.ACCESSIBILITY)
            if (Notify.allowed(c)) add(Capability.NOTIFICATIONS)
            if (has(android.Manifest.permission.RECORD_AUDIO)) add(Capability.MICROPHONE)
            if (canDrawOverlays(c)) add(Capability.OVERLAY)
            if (has(android.Manifest.permission.READ_CALENDAR)) add(Capability.CALENDAR)
        }
    }
}
