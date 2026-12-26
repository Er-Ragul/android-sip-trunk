package com.tamilvoiceai.androidsip

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.OutcomeReceiver
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Shared coordinator bridging Android Telecom (`InCallService` + `IncomingCallReceiver`),
 * persistent Automatic Call Attending preferences, `CellularAudioBridge`, `AiWebRtcConnector`,
 * `SipTrunkEngine`, and React Native JS events.
 */
object CellularBridgeCoordinator {
    private const val TAG = "CellularBridgeCoord"
    private const val PREFS_NAME = "androidsip_prefs"
    private const val KEY_HANDLE_CALLS = "handle_calls_allowed"
    private const val KEY_AUTO_ANSWER_ENABLED = "auto_answer_enabled"
    private const val KEY_AUTO_ANSWER_DELAY_MS = "auto_answer_delay_ms"
    private const val KEY_REQUIRE_BACKEND_ONLINE = "require_backend_online"
    private const val KEY_BACKEND_URL = "backend_url"
    private const val KEY_USE_SPEAKERPHONE = "use_speakerphone_bridge"
    private const val KEY_USE_BLUETOOTH_HFP = "use_bluetooth_hfp_bridge"
    private const val KEY_ATTENDED_COUNT = "attended_calls_count"
    private const val KEY_LAST_ATTENDED_CALLER = "last_attended_caller"
    private const val KEY_LAST_ATTENDED_AT_MS = "last_attended_at_ms"

    private const val BACKEND_PROBE_TIMEOUT_MS = 2500L

    enum class BackendProbeResult {
        ENABLED,
        DISABLED,
        UNREACHABLE
    }

    @Volatile
    private var prefsLoaded: Boolean = false

    private val prefsLock = Any()

    @Volatile
    var handleCallsAllowed: Boolean = false

    @Volatile
    var autoAnswerEnabled: Boolean = true

    @Volatile
    var requireBackendOnline: Boolean = false

    @Volatile
    var backendUrl: String = "https://192.168.1.7:8443"

    @Volatile
    var autoAnswerDelayMs: Long = 1500L

    @Volatile
    var useSpeakerphoneBridge: Boolean = true

    @Volatile
    var useBluetoothHfpBridge: Boolean = true

    @Volatile
    var attendedCallsCount: Int = 0

    @Volatile
    var lastAttendedCaller: String = ""

    @Volatile
    var lastAttendedAtMs: Long = 0L

    @Volatile
    var currentCallState: String = "IDLE"

    @Volatile
    var currentCallerNumber: String = ""

    @Volatile
    var wasIncomingRing: Boolean = false

    @Volatile
    var activeBridgeIsCellular: Boolean = false

    @Volatile
    private var lastRingHandledAtMs: Long = 0L

    @Volatile
    private var lastBackendProbeResult: BackendProbeResult? = null

    @Volatile
    var activeInCall: Call? = null

    @Volatile
    var activeInCallService: CellularCallService? = null

    private var audioBridge: CellularAudioBridge? = null
    private var aiConnector: AiWebRtcConnector? = null
    private var sipTrunk: SipTrunkEngine? = null
    private var pendingAutoAnswerRunnable: Runnable? = null
    private var pendingHangupRunnable: Runnable? = null
    private var ringWakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var eventEmitter: ((eventName: String, params: Map<String, Any?>) -> Unit)? = null

    fun ensureLoaded(context: Context) {
        if (prefsLoaded) return
        synchronized(prefsLock) {
            if (prefsLoaded) return
            try {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                handleCallsAllowed = prefs.getBoolean(KEY_HANDLE_CALLS, false)
                autoAnswerEnabled = prefs.getBoolean(KEY_AUTO_ANSWER_ENABLED, true)
                autoAnswerDelayMs = prefs.getLong(KEY_AUTO_ANSWER_DELAY_MS, 1500L).coerceIn(0L, 15000L)
                requireBackendOnline = prefs.getBoolean(KEY_REQUIRE_BACKEND_ONLINE, false)
                backendUrl = prefs.getString(KEY_BACKEND_URL, "https://192.168.1.7:8443")
                    ?.trim()
                    ?.trimEnd('/')
                    ?.ifBlank { "https://192.168.1.7:8443" }
                    ?: "https://192.168.1.7:8443"
                useSpeakerphoneBridge = prefs.getBoolean(KEY_USE_SPEAKERPHONE, true)
                useBluetoothHfpBridge = prefs.getBoolean(KEY_USE_BLUETOOTH_HFP, true)
                attendedCallsCount = prefs.getInt(KEY_ATTENDED_COUNT, 0)
                lastAttendedCaller = prefs.getString(KEY_LAST_ATTENDED_CALLER, "") ?: ""
                lastAttendedAtMs = prefs.getLong(KEY_LAST_ATTENDED_AT_MS, 0L)
                prefsLoaded = true
                Log.i(
                    TAG,
                    "Loaded prefs: handleCalls=$handleCallsAllowed, autoAnswer=$autoAnswerEnabled, " +
                        "delayMs=$autoAnswerDelayMs, requireBackend=$requireBackendOnline, url=$backendUrl"
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load SharedPreferences: ${e.message}")
            }
        }
    }

    fun savePrefs(context: Context) {
        synchronized(prefsLock) {
            try {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit()
                    .putBoolean(KEY_HANDLE_CALLS, handleCallsAllowed)
                    .putBoolean(KEY_AUTO_ANSWER_ENABLED, autoAnswerEnabled)
                    .putLong(KEY_AUTO_ANSWER_DELAY_MS, autoAnswerDelayMs.coerceIn(0L, 15000L))
                    .putBoolean(KEY_REQUIRE_BACKEND_ONLINE, requireBackendOnline)
                    .putString(KEY_BACKEND_URL, backendUrl)
                    .putBoolean(KEY_USE_SPEAKERPHONE, useSpeakerphoneBridge)
                    .putBoolean(KEY_USE_BLUETOOTH_HFP, useBluetoothHfpBridge)
                    .putInt(KEY_ATTENDED_COUNT, attendedCallsCount)
                    .putString(KEY_LAST_ATTENDED_CALLER, lastAttendedCaller)
                    .putLong(KEY_LAST_ATTENDED_AT_MS, lastAttendedAtMs)
                    .apply()
                prefsLoaded = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to save SharedPreferences: ${e.message}")
            }
        }
    }

    fun cancelPendingAutoAnswer() {
        pendingAutoAnswerRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAutoAnswerRunnable = null
        releaseRingWakeLock()
    }

    private fun acquireRingWakeLock(context: Context) {
        try {
            releaseRingWakeLock()
            val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "androidsip:AutoAttendWakeLock")
            wl.setReferenceCounted(false)
            wl.acquire(15_000L)
            ringWakeLock = wl
        } catch (e: Exception) {
            Log.w(TAG, "WakeLock acquire warning: ${e.message}")
        }
    }

    private fun releaseRingWakeLock() {
        try {
            ringWakeLock?.let { wl ->
                if (wl.isHeld) wl.release()
            }
        } catch (_: Exception) {
        }
        ringWakeLock = null
    }

    fun emit(eventName: String, params: Map<String, Any?>) {
        eventEmitter?.invoke(eventName, params)
    }

    fun requestTelecomSpeakerRoute() {
        val svc = activeInCallService ?: return
        mainHandler.post {
            svc.switchToSpeakerphone()
        }
    }

    fun requestTelecomBluetoothRoute(context: Context? = null) {
        activeInCallService?.let { svc ->
            mainHandler.post { svc.switchToBluetooth() }
        }
        if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                val btDev = am.availableCommunicationDevices.firstOrNull {
                    it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
                if (btDev != null) {
                    val ok = am.setCommunicationDevice(btDev)
                    Log.i(TAG, "AudioManager.setCommunicationDevice(BLUETOOTH_SCO) -> $ok")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Bluetooth SCO route warning: ${e.message}")
            }
        }
    }

    fun onIncomingCellularRing(
        context: Context,
        callerNumber: String,
        callObj: Call? = null,
        onComplete: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)

        val now = System.currentTimeMillis()
        val cleanNum = callerNumber.ifBlank { "Unknown" }
        if (callObj != null) {
            activeInCall = callObj
        }
        if (cleanNum != "Unknown" && cleanNum != "SIM Caller") {
            currentCallerNumber = cleanNum
        } else if (currentCallerNumber.isBlank()) {
            currentCallerNumber = cleanNum
        }
        wasIncomingRing = true

        // Deduplicate duplicate RINGING broadcasts sent ~10ms apart by Android Telephony
        if (currentCallState == "RINGING" && (now - lastRingHandledAtMs) < 3000L) {
            onComplete?.invoke()
            return
        }
        lastRingHandledAtMs = now
        currentCallState = "RINGING"
        lastBackendProbeResult = null
        emit("onCallStateChanged", mapOf(
            "state" to "RINGING",
            "callerNumber" to currentCallerNumber,
            "handleCallsAllowed" to handleCallsAllowed,
            "autoAnswerEnabled" to autoAnswerEnabled
        ))

        if (!handleCallsAllowed) {
            Log.i(TAG, "Incoming call from $currentCallerNumber ignored (user has not enabled call handling)")
            emit("onBridgeStatusChanged", mapOf(
                "status" to "CONSENT_DISABLED",
                "message" to "Incoming call detected, but 'Allow App to Handle Calls' is OFF."
            ))
            onComplete?.invoke()
            return
        }

        if (!autoAnswerEnabled) {
            Log.i(TAG, "Incoming call from $currentCallerNumber detected (auto-answer toggle is OFF)")
            emit("onBridgeStatusChanged", mapOf(
                "status" to "AUTO_ATTEND_PAUSED",
                "message" to "Incoming call from $currentCallerNumber — Automatic Call Attending is OFF (tap Answer to attend)."
            ))
            onComplete?.invoke()
            return
        }

        // Verify ANSWER_PHONE_CALLS permission when answering via TelecomManager (non-InCallService path)
        if (activeInCall == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val hasAnswerPerm = ContextCompat.checkSelfPermission(
                appCtx,
                Manifest.permission.ANSWER_PHONE_CALLS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasAnswerPerm) {
                Log.w(TAG, "Cannot auto-attend: ANSWER_PHONE_CALLS permission not granted")
                emit("onBridgeStatusChanged", mapOf(
                    "status" to "PERMISSION_MISSING",
                    "message" to "Grant 'Answer Calls' permission in the app to enable automatic call attending."
                ))
                onComplete?.invoke()
                return
            }
        }

        cancelPendingAutoAnswer()
        acquireRingWakeLock(appCtx)

        val ringStartMs = System.currentTimeMillis()
        val configuredDelayMs = autoAnswerDelayMs.coerceIn(0L, 15000L)

        // Probe backend ENABLE_CELLULAR_CALLS with a fast timeout so calls are never missed
        Thread({
            val probeResult = try {
                val probe = AiWebRtcConnector({}, {}, { _, _ -> }, {}, { _, _ -> })
                val st = probe.fetchCellularStatus(backendUrl, BACKEND_PROBE_TIMEOUT_MS)
                if (st.optBoolean("enabled", false)) {
                    BackendProbeResult.ENABLED
                } else {
                    BackendProbeResult.DISABLED
                }
            } catch (e: Exception) {
                Log.w(TAG, "Backend cellular status unreachable: ${e.message}")
                BackendProbeResult.UNREACHABLE
            }
            lastBackendProbeResult = probeResult

            if (probeResult == BackendProbeResult.DISABLED) {
                emit("onBridgeStatusChanged", mapOf(
                    "status" to "SERVER_CELLULAR_DISABLED",
                    "message" to "Backend ENABLE_CELLULAR_CALLS is false; not auto-answering SIM call."
                ))
                releaseRingWakeLock()
                onComplete?.invoke()
                return@Thread
            }

            if (probeResult == BackendProbeResult.UNREACHABLE && requireBackendOnline) {
                emit("onBridgeStatusChanged", mapOf(
                    "status" to "SERVER_UNREACHABLE",
                    "message" to "AI server unreachable and 'Only Answer When AI Server Online' is ON; not auto-answering."
                ))
                releaseRingWakeLock()
                onComplete?.invoke()
                return@Thread
            }

            val elapsedMs = System.currentTimeMillis() - ringStartMs
            val remainingDelayMs = (configuredDelayMs - elapsedMs).coerceAtLeast(0L)
            emit("onBridgeStatusChanged", mapOf(
                "status" to "AUTO_ATTENDING",
                "message" to "Auto-attending call from $currentCallerNumber" +
                    if (remainingDelayMs > 0L) " in ${remainingDelayMs}ms..." else " now..."
            ))

            val answerTask = Runnable {
                pendingAutoAnswerRunnable = null
                try {
                    if (currentCallState == "RINGING" && handleCallsAllowed && autoAnswerEnabled) {
                        val answered = answerIncomingCall(
                            context = appCtx,
                            autoAttended = true,
                            backendReachable = (probeResult == BackendProbeResult.ENABLED)
                        )
                        if (answered) {
                            attendedCallsCount += 1
                            lastAttendedCaller = currentCallerNumber.ifBlank { "Cellular Caller" }
                            lastAttendedAtMs = System.currentTimeMillis()
                            savePrefs(appCtx)
                            emit("onCallAutoAttended", mapOf(
                                "callerNumber" to lastAttendedCaller,
                                "attendedCallsCount" to attendedCallsCount,
                                "attendedAtMs" to lastAttendedAtMs.toDouble(),
                                "backendOnline" to (probeResult == BackendProbeResult.ENABLED)
                            ))
                        }
                    }
                } finally {
                    releaseRingWakeLock()
                    onComplete?.invoke()
                }
            }
            pendingAutoAnswerRunnable = answerTask
            if (remainingDelayMs > 0L) {
                mainHandler.postDelayed(answerTask, remainingDelayMs)
            } else {
                mainHandler.post(answerTask)
            }
        }, "AutoAttendProbe").start()
    }

    @SuppressLint("MissingPermission")
    fun answerIncomingCall(
        context: Context,
        autoAttended: Boolean = false,
        backendReachable: Boolean = true
    ): Boolean {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        cancelPendingAutoAnswer()

        try {
            var answered = false
            val call = activeInCall
            if (call != null) {
                val callState = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    call.details.state
                } else {
                    @Suppress("DEPRECATION")
                    call.state
                }
                if (callState == Call.STATE_RINGING) {
                    try {
                        call.answer(VideoProfile.STATE_AUDIO_ONLY)
                        answered = true
                        Log.i(TAG, "Answered incoming SIM call via InCallService (auto=$autoAttended)")
                    } catch (e: Exception) {
                        Log.w(TAG, "InCallService.answer failed, trying TelecomManager fallback: ${e.message}")
                    }
                }
            }

            if (!answered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val hasPerm = ContextCompat.checkSelfPermission(
                    appCtx,
                    Manifest.permission.ANSWER_PHONE_CALLS
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasPerm) {
                    emit("onBridgeStatusChanged", mapOf(
                        "status" to "PERMISSION_MISSING",
                        "message" to "ANSWER_PHONE_CALLS permission is required to answer incoming calls."
                    ))
                    return false
                }
                val tm = appCtx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                @Suppress("DEPRECATION")
                tm.acceptRingingCall()
                answered = true
                Log.i(TAG, "Answered incoming SIM call via TelecomManager.acceptRingingCall() (auto=$autoAttended)")
            }

            if (!answered) {
                emit("onBridgeStatusChanged", mapOf(
                    "status" to "ANSWER_ERROR",
                    "message" to "Android 8.0+ or InCall Dialer role is required to answer calls programmatically."
                ))
                return false
            }

            if (autoAttended && !backendReachable) {
                emit("onBridgeStatusChanged", mapOf(
                    "status" to "AUTO_ATTENDED_OFFLINE",
                    "message" to "Automatically attended call from ${currentCallerNumber.ifBlank { "Cellular Caller" }} (AI server offline)."
                ))
            }

            // Wait 600ms for Telecom to finish entering MODE_IN_CALL before starting audio bridge
            mainHandler.postDelayed({
                if (currentCallState != "IDLE" && !(isBridgeConnected() && activeBridgeIsCellular)) {
                    onCellularCallAnswered(appCtx, currentCallerNumber.ifBlank { "Cellular Caller" })
                }
            }, 600L)
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to answer incoming SIM call: ${e.message}")
            emit("onBridgeStatusChanged", mapOf(
                "status" to "ANSWER_ERROR",
                "message" to (e.message ?: "Failed to answer incoming call")
            ))
            return false
        }
    }

    fun onCellularCallAnswered(context: Context, callerNumber: String) {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        cancelPendingAutoAnswer()

        currentCallState = "ACTIVE"
        if (callerNumber.isNotBlank() && callerNumber != "SIM Caller") {
            currentCallerNumber = callerNumber
        } else if (currentCallerNumber.isBlank()) {
            currentCallerNumber = "Cellular Caller"
        }
        emit("onCallStateChanged", mapOf(
            "state" to "ACTIVE",
            "callerNumber" to currentCallerNumber,
            "handleCallsAllowed" to handleCallsAllowed,
            "autoAnswerEnabled" to autoAnswerEnabled
        ))
        if (useBluetoothHfpBridge) {
            requestTelecomBluetoothRoute(appCtx)
        } else if (useSpeakerphoneBridge) {
            requestTelecomSpeakerRoute()
        }

        // If backend was explicitly unreachable during auto-attend, keep the SIM call answered cleanly
        // without spamming a broken WebSocket loop; otherwise connect the AI voice bridge.
        if (lastBackendProbeResult == BackendProbeResult.UNREACHABLE) {
            Log.i(TAG, "SIM call active (auto-attended while AI backend unreachable)")
            return
        }

        // Always replace any stale manual test session with a fresh cellular call bridge!
        if (!(isBridgeConnected() && activeBridgeIsCellular)) {
            startAiBridge(appCtx, currentCallerNumber, isCellularCall = true)
        }
    }

    fun onCellularCallEnded() {
        cancelPendingAutoAnswer()
        currentCallState = "IDLE"
        wasIncomingRing = false
        lastBackendProbeResult = null
        activeInCall = null
        stopAiBridge("cellular_call_ended")
        emit("onCallStateChanged", mapOf(
            "state" to "IDLE",
            "callerNumber" to "",
            "handleCallsAllowed" to handleCallsAllowed,
            "autoAnswerEnabled" to autoAnswerEnabled
        ))
    }

    @SuppressLint("MissingPermission")
    fun hangupCall(context: Context): Boolean {
        cancelPendingAutoAnswer()
        stopAiBridge("hangup_requested")
        return try {
            val call = activeInCall
            if (call != null) {
                call.disconnect()
                activeInCall = null
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                @Suppress("DEPRECATION")
                tm.endCall()
            }
            currentCallState = "IDLE"
            wasIncomingRing = false
            lastBackendProbeResult = null
            emit("onCallStateChanged", mapOf("state" to "IDLE", "callerNumber" to ""))
            true
        } catch (e: Exception) {
            Log.w(TAG, "Hangup error: ${e.message}")
            false
        }
    }

    fun startAiBridge(
        context: Context,
        callerNumber: String = "Manual Bridge Test",
        isCellularCall: Boolean = false
    ) {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        stopAiBridge("restarting")
        activeBridgeIsCellular = isCellularCall

        val wantBluetoothHfp = isCellularCall && useBluetoothHfpBridge
        val bridge = CellularAudioBridge(
            context = appCtx,
            onCapturedPcmFrame = { frame -> aiConnector?.sendPcm16Frame(frame) },
            onAudioLevel = { rms -> emit("onAudioLevel", mapOf("rms" to rms)) }
        ).apply {
            this.useSpeakerphoneBridge = this@CellularBridgeCoordinator.useSpeakerphoneBridge
        }
        audioBridge = bridge

        val connector = AiWebRtcConnector(
            onConnected = { callId ->
                // In Bluetooth HFP mode, audio flows digitally over PC PipeWire HFP SCO;
                // only start local phone AudioRecord/AudioTrack when using app_ws mode!
                if (!wantBluetoothHfp) {
                    bridge.start()
                }
                emit("onBridgeStatusChanged", mapOf(
                    "status" to "CONNECTED",
                    "callId" to callId,
                    "message" to if (wantBluetoothHfp) {
                        "Connected to Tamil Voice AI ($callId) — routing via Bluetooth HFP"
                    } else {
                        "Connected to Tamil Voice AI ($callId)"
                    }
                ))
            },
            onDisconnected = { reason ->
                bridge.stop()
                emit("onBridgeStatusChanged", mapOf(
                    "status" to "DISCONNECTED",
                    "message" to reason
                ))
            },
            onAiPcmAudio = { pcm, sr ->
                // If backend fell back to PCM2 over WS (e.g. phone not paired via BT), auto-start local playback
                bridge.start()
                bridge.playPcm16(pcm, sr)
            },
            onJsonEvent = { json -> handleBackendJson(json, bridge) },
            onHangupRequested = { reason, delayMs ->
                val waitMs = maxOf(bridge.remainingPlaybackMs() + 600L, delayMs.coerceIn(0L, 15000L))
                Log.i(TAG, "AI requested call hangup: $reason (waiting ${waitMs}ms for confirmation audio drain)")
                pendingHangupRunnable?.let { mainHandler.removeCallbacks(it) }
                val task = Runnable {
                    pendingHangupRunnable = null
                    hangupCall(appCtx)
                }
                pendingHangupRunnable = task
                if (waitMs > 0L) {
                    mainHandler.postDelayed(task, waitMs)
                } else {
                    mainHandler.post(task)
                }
            }
        )
        aiConnector = connector
        connector.connect(
            baseUrl = backendUrl,
            callerNumber = callerNumber,
            inputSampleRate = CellularAudioBridge.CAPTURE_SAMPLE_RATE,
            outputSampleRate = 24000,
            autoGreet = true,
            audioMode = if (wantBluetoothHfp) "bluetooth_hfp" else "app_ws"
        )
    }

    private fun handleBackendJson(json: JSONObject, bridge: CellularAudioBridge) {
        when (json.optString("type")) {
            "bluetooth_hfp_ready" -> {
                bridge.stop()
                emit("onBridgeStatusChanged", mapOf(
                    "status" to "BLUETOOTH_HFP_ACTIVE",
                    "message" to "Bluetooth HFP active (RX=${json.optString("source")}, TX=${json.optString("sink")})"
                ))
            }
            "state" -> {
                val st = json.optString("state")
                emit("onBridgeStatusChanged", mapOf("status" to st, "message" to "AI state: $st"))
            }
            "cancelled" -> {
                bridge.interruptPlayback()
            }
            "transcript" -> {
                emit("onTranscript", mapOf(
                    "role" to "caller",
                    "text" to json.optString("text"),
                    "callId" to json.optString("call_id")
                ))
            }
            "llm_done" -> {
                emit("onAssistantReply", mapOf(
                    "role" to "assistant",
                    "text" to json.optString("text"),
                    "persona" to json.optString("persona"),
                    "callId" to json.optString("call_id")
                ))
            }
            "error" -> {
                emit("onBridgeStatusChanged", mapOf(
                    "status" to "ERROR",
                    "message" to json.optString("message", "Backend error")
                ))
            }
        }
    }

    fun sendTextToAi(text: String) {
        aiConnector?.sendTextMessage(text)
    }

    fun stopAiBridge(reason: String = "manual_stop") {
        pendingHangupRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingHangupRunnable = null
        activeBridgeIsCellular = false
        audioBridge?.stop()
        audioBridge = null
        aiConnector?.disconnect(reason)
        aiConnector = null
    }

    fun startSipTrunk(port: Int): String {
        stopSipTrunk()
        val engine = SipTrunkEngine { ev, detail ->
            emit("onSipTrunkEvent", mapOf("event" to ev, "detail" to detail))
        }
        sipTrunk = engine
        engine.start(port, backendUrl)
        return "${engine.getLocalIpAddress()}:$port"
    }

    fun stopSipTrunk() {
        sipTrunk?.stop()
        sipTrunk = null
    }

    fun isSipTrunkRunning(): Boolean = sipTrunk?.isRunning() == true

    fun isBridgeConnected(): Boolean = aiConnector?.isConnected() == true
}

/**
 * Android Telecom InCallService: receives incoming cellular SIM calls when the app
 * holds Dialer / InCall role, switches Telecom call audio cleanly to SPEAKER/BLUETOOTH (API 23–36),
 * and delegates call handling to CellularBridgeCoordinator.
 */
class CellularCallService : InCallService() {
    companion object {
        private const val TAG = "CellularCallService"
    }

    @Volatile
    private var speakerEndpoint: CallEndpoint? = null

    @Volatile
    private var bluetoothEndpoint: CallEndpoint? = null

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            Log.i(TAG, "InCallService call state changed -> $state")
            when (state) {
                Call.STATE_ACTIVE -> {
                    if (CellularBridgeCoordinator.useBluetoothHfpBridge) {
                        switchToBluetooth()
                    } else if (CellularBridgeCoordinator.useSpeakerphoneBridge) {
                        switchToSpeakerphone()
                    }
                    val num = call.details?.handle?.schemeSpecificPart ?: "SIM Caller"
                    CellularBridgeCoordinator.onCellularCallAnswered(applicationContext, num)
                }
                Call.STATE_DISCONNECTED -> {
                    call.unregisterCallback(this)
                    CellularBridgeCoordinator.onCellularCallEnded()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        CellularBridgeCoordinator.ensureLoaded(applicationContext)
        CellularBridgeCoordinator.activeInCallService = this
    }

    override fun onDestroy() {
        if (CellularBridgeCoordinator.activeInCallService === this) {
            CellularBridgeCoordinator.activeInCallService = null
        }
        super.onDestroy()
    }

    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        super.onAvailableCallEndpointsChanged(availableEndpoints)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            speakerEndpoint = availableEndpoints.firstOrNull {
                it.endpointType == CallEndpoint.TYPE_SPEAKER
            }
            bluetoothEndpoint = availableEndpoints.firstOrNull {
                it.endpointType == CallEndpoint.TYPE_BLUETOOTH
            }
            if (CellularBridgeCoordinator.currentCallState == "ACTIVE") {
                if (CellularBridgeCoordinator.useBluetoothHfpBridge && bluetoothEndpoint != null) {
                    switchToBluetooth()
                } else if (CellularBridgeCoordinator.useSpeakerphoneBridge && speakerEndpoint != null) {
                    switchToSpeakerphone()
                }
            }
        }
    }

    fun switchToBluetooth() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val ep = bluetoothEndpoint
                if (ep != null) {
                    requestCallEndpointChange(
                        ep,
                        mainExecutor,
                        object : OutcomeReceiver<Void, CallEndpointException> {
                            override fun onResult(result: Void?) {
                                Log.i(TAG, "Telecom CallEndpoint switched to BLUETOOTH")
                            }

                            override fun onError(error: CallEndpointException) {
                                Log.w(TAG, "Telecom CallEndpoint BT switch failed: ${error.message}")
                            }
                        }
                    )
                    return
                }
            }
            @Suppress("DEPRECATION")
            setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
            Log.i(TAG, "InCallService setAudioRoute(ROUTE_BLUETOOTH) called")
        } catch (e: Exception) {
            Log.w(TAG, "switchToBluetooth warning: ${e.message}")
        }
    }

    fun switchToSpeakerphone() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val ep = speakerEndpoint
                if (ep != null) {
                    requestCallEndpointChange(
                        ep,
                        mainExecutor,
                        object : OutcomeReceiver<Void, CallEndpointException> {
                            override fun onResult(result: Void?) {
                                Log.i(TAG, "Telecom CallEndpoint switched to SPEAKER")
                            }

                            override fun onError(error: CallEndpointException) {
                                Log.w(TAG, "Telecom CallEndpoint switch failed: ${error.message}")
                            }
                        }
                    )
                    return
                }
            }
            @Suppress("DEPRECATION")
            setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            Log.i(TAG, "InCallService setAudioRoute(ROUTE_SPEAKER) called")
        } catch (e: Exception) {
            Log.w(TAG, "switchToSpeakerphone warning: ${e.message}")
        }
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CellularBridgeCoordinator.ensureLoaded(applicationContext)
        CellularBridgeCoordinator.activeInCallService = this
        call.registerCallback(callCallback)
        val num = call.details?.handle?.schemeSpecificPart ?: "SIM Caller"
        val callState = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) call.details.state else @Suppress("DEPRECATION") call.state
        Log.i(TAG, "onCallAdded from $num (state=$callState)")
        if (callState == Call.STATE_RINGING) {
            CellularBridgeCoordinator.onIncomingCellularRing(applicationContext, num, call)
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(callCallback)
        CellularBridgeCoordinator.onCellularCallEnded()
    }
}
