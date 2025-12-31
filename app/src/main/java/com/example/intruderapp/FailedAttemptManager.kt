package com.example.intruderapp

import android.content.Context

object FailedAttemptManager {
    private const val PREF = "intruder_prefs"
    private const val KEY = "failed_attempts"

    fun increment(context: Context): Int {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val now = prefs.getInt(KEY, 0) + 1
        prefs.edit().putInt(KEY, now).apply()
        return now
    }

    fun reset(context: Context) {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY, 0).apply()
    }

    fun get(context: Context): Int {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return prefs.getInt(KEY, 0)
    }
}
