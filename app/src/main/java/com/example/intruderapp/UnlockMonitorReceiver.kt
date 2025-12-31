package com.example.intruderapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class UnlockMonitorReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "UnlockMonitor"
        private var lastScreenOnTime: Long = 0
        private var biometricPromptShown = false
        private const val BIOMETRIC_TIMEOUT = 30000L // 30 seconds for biometric attempts
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_USER_PRESENT -> {
                Log.d(TAG, "Device unlocked - user present")
                DeviceAdmin.isDeviceLocked = false
                DeviceAdmin.lastUnlockTime = System.currentTimeMillis()
                biometricPromptShown = false
                // Reset failed attempts on successful unlock
                FailedAttemptManager.reset(context)
            }

            Intent.ACTION_SCREEN_OFF -> {
                Log.d(TAG, "Screen turned off - device locked")
                DeviceAdmin.isDeviceLocked = true
                biometricPromptShown = false
            }

            Intent.ACTION_SCREEN_ON -> {
                Log.d(TAG, "Screen turned on")
                lastScreenOnTime = System.currentTimeMillis()
                biometricPromptShown = true

                // Start monitoring for biometric timeout
                monitorBiometricTimeout(context)
            }
        }
    }

    private fun monitorBiometricTimeout(context: Context) {
        Thread {
            try {
                Thread.sleep(BIOMETRIC_TIMEOUT)
                // If we reach here and device is still locked, biometric likely failed
                if (DeviceAdmin.isDeviceLocked && biometricPromptShown) {
                    Log.d(TAG, "Biometric authentication timeout - likely failed")
                    triggerBiometricFailureDetection(context)
                }
            } catch (e: InterruptedException) {
                Log.d(TAG, "Biometric monitoring interrupted")
            }
        }.start()
    }

    private fun triggerBiometricFailureDetection(context: Context) {
        Log.d(TAG, "🚨 Triggering biometric failure detection")

        // Increment failed attempts
        val attempts = FailedAttemptManager.increment(context)
        Log.d(TAG, "Biometric failed attempts: $attempts")

        // Trigger intruder detection for biometric failure
        val svc = Intent(context, IntruderForegroundService::class.java).apply {
            action = IntruderForegroundService.ACTION_TRIGGER_INTRUDER
            putExtra("auth_method", "Biometric (Fingerprint/Face)")
            putExtra("attempt_count", attempts)
        }
        context.startForegroundService(svc)

        biometricPromptShown = false
    }
}