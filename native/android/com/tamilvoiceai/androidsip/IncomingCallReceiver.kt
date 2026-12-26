package com.tamilvoiceai.androidsip

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Listens for incoming cellular SIM PHONE_STATE broadcasts so the app can automatically
 * detect and attend incoming calls via TelecomManager even when in background or not set
 * as the system Default Dialer.
 *
 * Hydrates persisted user preferences from SharedPreferences before evaluating consent
 * and automatic call attending settings.
 */
class IncomingCallReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "IncomingCallReceiver"
        private const val RECEIVER_FINISH_SAFETY_MS = 8500L
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        @Suppress("DEPRECATION")
        val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: "SIM Caller"

        val appCtx = context.applicationContext
        CellularBridgeCoordinator.ensureLoaded(appCtx)

        Log.i(TAG, "PHONE_STATE changed -> $state (caller=$incomingNumber)")
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                val pendingResult = goAsync()
                val finished = AtomicBoolean(false)
                val finishOnce = {
                    if (finished.compareAndSet(false, true)) {
                        try {
                            pendingResult.finish()
                        } catch (_: Exception) {
                        }
                    }
                }
                // Safety timeout so Android never triggers a BroadcastReceiver ANR
                Handler(Looper.getMainLooper()).postDelayed(finishOnce, RECEIVER_FINISH_SAFETY_MS)
                CellularBridgeCoordinator.onIncomingCellularRing(
                    context = appCtx,
                    callerNumber = incomingNumber,
                    callObj = null,
                    onComplete = finishOnce
                )
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                if (CellularBridgeCoordinator.handleCallsAllowed &&
                    CellularBridgeCoordinator.wasIncomingRing &&
                    !CellularBridgeCoordinator.isBridgeConnected()
                ) {
                    CellularBridgeCoordinator.onCellularCallAnswered(appCtx, incomingNumber)
                }
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                if (CellularBridgeCoordinator.currentCallState != "IDLE" ||
                    CellularBridgeCoordinator.wasIncomingRing
                ) {
                    CellularBridgeCoordinator.onCellularCallEnded()
                }
            }
        }
    }
}
