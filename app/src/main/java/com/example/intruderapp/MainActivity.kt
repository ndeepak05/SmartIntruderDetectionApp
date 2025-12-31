package com.example.intruderapp

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import android.Manifest

class MainActivity : AppCompatActivity() {

    private lateinit var dpm: DevicePolicyManager
    private lateinit var compName: ComponentName
    private lateinit var mpm: MediaProjectionManager

    private val permissions = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.FOREGROUND_SERVICE,
        Manifest.permission.INTERNET
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Initialize managers
        dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        compName = ComponentName(this, com.example.intruderapp.DeviceAdmin::class.java)
        mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        // Request permissions on start
        requestAllPermissions()

        // Buttons
        findViewById<Button>(R.id.btnActivateAdmin).setOnClickListener { requestDeviceAdmin() }
        findViewById<Button>(R.id.btnRequestPerms).setOnClickListener { requestRuntimePermissions() }
        findViewById<Button>(R.id.btnGetProjection).setOnClickListener { requestProjection() }
        findViewById<Button>(R.id.btnStartService).setOnClickListener { startService() }
        findViewById<Button>(R.id.btnSaveConfig).setOnClickListener { saveConfiguration() }

        // Long press test button to trigger intruder manually
        findViewById<Button>(R.id.btnActivateAdmin).setOnLongClickListener {
            val svc = Intent(this@MainActivity, IntruderForegroundService::class.java).apply {
                action = IntruderForegroundService.ACTION_TRIGGER_INTRUDER
            }
            startForegroundService(svc)
            Toast.makeText(this@MainActivity, "Manual intruder trigger activated", Toast.LENGTH_SHORT).show()
            true
        }

        // Setup SMTP defaults (store in SharedPreferences) - Gmail
        val smtpPrefs = getSharedPreferences("smtp_prefs", Context.MODE_PRIVATE)
        smtpPrefs.edit()
            .putString("smtp_host", "smtp.gmail.com")
            .putString("smtp_port", "587")
            .putString("smtp_user", "deepakreddyn05@gmail.com")
            .putString("smtp_pass", "xuvbulnjnffbkppc") // Gmail App Password for IntruderDetector
            .apply()

        // Set owner email to Gmail account
        getSharedPreferences("intruder_prefs", Context.MODE_PRIVATE).edit()
            .putString("owner_email", "deepakreddyn05@gmail.com")
            .apply()
        Toast.makeText(this, "Email configured to send alerts to Gmail", Toast.LENGTH_LONG).show()

        // Load existing configuration and update status
        loadConfiguration()
        updateStatus()
    }

    private fun loadConfiguration() {
        val prefs = getSharedPreferences("intruder_prefs", Context.MODE_PRIVATE)
        findViewById<EditText>(R.id.etOwnerEmail).setText(prefs.getString("owner_email", ""))

        val smtpPrefs = getSharedPreferences("smtp_prefs", Context.MODE_PRIVATE)
        findViewById<EditText>(R.id.etSmtpHost).setText(smtpPrefs.getString("smtp_host", ""))
        findViewById<EditText>(R.id.etSmtpPort).setText(smtpPrefs.getString("smtp_port", ""))
        findViewById<EditText>(R.id.etSmtpUser).setText(smtpPrefs.getString("smtp_user", ""))
        findViewById<EditText>(R.id.etSmtpPass).setText(smtpPrefs.getString("smtp_pass", ""))
    }

    private fun updateStatus() {
        val prefs = getSharedPreferences("intruder_prefs", Context.MODE_PRIVATE)
        val hasConfig = prefs.getString("owner_email", null) != null
        val isAdminActive = dpm.isAdminActive(compName)
        val hasProjection = App.projectionCode != 0

        val statusText = when {
            !hasConfig -> "Status: Configuration Required"
            !isAdminActive -> "Status: Device Admin Required"
            !hasProjection -> "Status: Screen Capture Required"
            else -> "Status: Ready to Protect"
        }

        findViewById<TextView>(R.id.tvStatus).text = statusText
    }

    private fun requestAllPermissions() {
        ActivityCompat.requestPermissions(this, permissions, 100)
    }

    private fun requestDeviceAdmin() {
        if (!dpm.isAdminActive(compName)) {
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, compName)
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Activate to enable intruder detection.")
            }
            startActivity(intent)
        } else {
            Toast.makeText(this, "Device admin already active", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestRuntimePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val needed = permissions.filter {
                checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            }
            if (needed.isNotEmpty()) {
                requestPermissions(needed.toTypedArray(), 1001)
            } else {
                Toast.makeText(this, "Permissions already granted", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val projLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            App.projectionCode = result.resultCode
            App.projectionIntent = result.data
            Toast.makeText(this, "Screen capture permission stored", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Projection permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestProjection() {
        val intent = mpm.createScreenCaptureIntent()
        projLauncher.launch(intent)
    }

    private fun startService() {
        val serviceIntent = Intent(this, IntruderForegroundService::class.java).apply {
            action = "ACTION_SETUP_COMPLETE"
            putExtra("projCode", App.projectionCode)
            putExtra("projData", App.projectionIntent)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        Toast.makeText(this, "Service started", Toast.LENGTH_SHORT).show()
    }

    private fun saveConfiguration() {
        // Save owner email
        val ownerEmail = findViewById<EditText>(R.id.etOwnerEmail).text.toString().trim()
        if (ownerEmail.isEmpty()) {
            Toast.makeText(this, "Please enter owner email address", Toast.LENGTH_SHORT).show()
            return
        }

        // Save SMTP settings
        val smtpHost = findViewById<EditText>(R.id.etSmtpHost).text.toString().trim()
        val smtpPort = findViewById<EditText>(R.id.etSmtpPort).text.toString().trim()
        val smtpUser = findViewById<EditText>(R.id.etSmtpUser).text.toString().trim()
        val smtpPass = findViewById<EditText>(R.id.etSmtpPass).text.toString().trim()

        if (smtpHost.isEmpty() || smtpPort.isEmpty() || smtpUser.isEmpty() || smtpPass.isEmpty()) {
            Toast.makeText(this, "Please fill all SMTP fields", Toast.LENGTH_SHORT).show()
            return
        }

        // Save to SharedPreferences
        val smtpPrefs = getSharedPreferences("smtp_prefs", Context.MODE_PRIVATE)
        smtpPrefs.edit()
            .putString("smtp_host", smtpHost)
            .putString("smtp_port", smtpPort)
            .putString("smtp_user", smtpUser)
            .putString("smtp_pass", smtpPass)
            .apply()

        val intruderPrefs = getSharedPreferences("intruder_prefs", Context.MODE_PRIVATE)
        intruderPrefs.edit()
            .putString("owner_email", ownerEmail)
            .apply()

        Toast.makeText(this, "Configuration saved successfully!", Toast.LENGTH_LONG).show()
    }
}
