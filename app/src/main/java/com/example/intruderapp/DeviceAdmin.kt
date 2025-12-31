package com.example.intruderapp

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log

class DeviceAdmin : DeviceAdminReceiver() {

    companion object {
        private const val TAG = "DeviceAdmin"
        var lastUnlockTime: Long = 0
        var isDeviceLocked = true
    }

    override fun onPasswordFailed(context: Context, intent: Intent) {
        super.onPasswordFailed(context, intent)
        Log.d(TAG, "Password/PIN/Pattern failed - triggering intruder detection")
        triggerIntruderDetection(context, "Password/PIN/Pattern")
    }

    override fun onPasswordSucceeded(context: Context, intent: Intent) {
        super.onPasswordSucceeded(context, intent)
        Log.d(TAG, "Password/PIN/Pattern succeeded")
        isDeviceLocked = false
        lastUnlockTime = System.currentTimeMillis()
        // Reset failed attempt counter on successful unlock
        FailedAttemptManager.reset(context)
    }

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.d(TAG, "Device admin enabled")
        // Register broadcast receiver for additional unlock monitoring
        registerUnlockMonitor(context)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Log.d(TAG, "Device admin disabled")
        // Note: We can't reliably unregister the receiver here since we don't have the instance
        // The system will clean it up when the process ends
        Log.d(TAG, "Device admin disabled - receiver will be cleaned up by system")
    }

    private fun registerUnlockMonitor(context: Context) {
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            val receiver = UnlockMonitorReceiver()
            context.registerReceiver(receiver, filter)
            Log.d(TAG, "Unlock monitor registered")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register unlock monitor", e)
        }
    }

    private fun triggerIntruderDetection(context: Context, authMethod: String = "Unknown") {
        // Increment failed attempts
        val attempts = FailedAttemptManager.increment(context)
        Log.d(TAG, "Failed unlock attempts: $attempts (Method: $authMethod)")

        // Trigger intruder detection for any failed unlock attempt
        Log.d(TAG, "🚨 Triggering intruder detection for failed $authMethod attempt")
        val svc = Intent(context, IntruderForegroundService::class.java).apply {
            action = IntruderForegroundService.ACTION_TRIGGER_INTRUDER
            putExtra("auth_method", authMethod)
            putExtra("attempt_count", attempts)
        }
        context.startForegroundService(svc)
    }
}