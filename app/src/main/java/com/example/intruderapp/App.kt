package com.example.intruderapp

import android.app.Application
import android.content.Intent

class App : Application() {
    companion object {
        // Store projection permission temporarily in memory (process)
        var projectionIntent: Intent? = null
        var projectionCode: Int = 0
    }
}