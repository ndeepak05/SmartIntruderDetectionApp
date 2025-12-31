package com.example.intruderapp

import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import com.google.android.gms.location.LocationServices
import java.io.File
import java.io.FileOutputStream

object Utils {
    fun saveBitmapToFile(context: Context, bitmap: Bitmap, filename: String): File {
        val dir = File(context.filesDir, "evidence")
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, filename)
        FileOutputStream(f).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out) }
        return f
    }

    fun saveEvidenceFiles(context: Context, photo: Bitmap?, screenshots: List<Bitmap>, loc: Location?, cameraFile: File? = null): List<File> {
        val files = mutableListOf<File>()
        val dir = File(context.filesDir, "evidence")
        if (!dir.exists()) dir.mkdirs()

        // Add camera file if provided
        cameraFile?.let { files.add(it) }

        photo?.let {
            val f = File(dir, "intruder_${System.currentTimeMillis()}.jpg")
            FileOutputStream(f).use { out -> it.compress(Bitmap.CompressFormat.JPEG, 80, out) }
            files.add(f)
        }
        screenshots.forEachIndexed { idx, bmp ->
            val f = File(dir, "screenshot_${System.currentTimeMillis()}_$idx.jpg")
            FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 80, out) }
            files.add(f)
        }
        // optionally write a small text file with lat/long
        val locFile = File(dir, "location_${System.currentTimeMillis()}.txt")
        locFile.writeText("lat:${loc?.latitude}, lon:${loc?.longitude}")
        files.add(locFile)
        return files
    }

    fun getLastLocation(context: Context): Location? {
        // synchronous wrapper - in production you should use asynchronous FusedLocationProviderClient
        // Here we attempt to get last location synchronously - but it could be null. Better to request async in production.
        return try {
            val client = LocationServices.getFusedLocationProviderClient(context)
            val task = client.lastLocation
            // Wait up to 2 seconds for location
            var attempts = 0
            while (!task.isComplete && attempts < 40) {
                Thread.sleep(50)
                attempts++
            }
            if (task.isComplete) {
                task.result
            } else {
                android.util.Log.w("Utils", "Location task timed out")
                null
            }
        } catch (e: Exception) {
            android.util.Log.e("Utils", "Error getting location", e)
            null
        }
    }

    fun saveLocationText(context: Context, loc: Location?): File? {
        if (loc == null) return null
        val dir = File(context.filesDir, "evidence")
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, "location_${System.currentTimeMillis()}.txt")

        // Try to get address from coordinates
        val address = getAddressFromLocation(context, loc.latitude, loc.longitude)

        val locationText = buildString {
            appendLine("📍 Location Information")
            appendLine("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━")
            appendLine("Coordinates: ${loc.latitude}, ${loc.longitude}")
            appendLine("Accuracy: ${loc.accuracy} meters")
            appendLine("Timestamp: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(loc.time))}")
            appendLine()
            if (address != null) {
                appendLine("📌 Address:")
                appendLine(address)
            } else {
                appendLine("📌 Address: Unable to determine address")
                appendLine("(Network connection may be required for address lookup)")
            }
        }

        f.writeText(locationText)
        return f
    }

    private fun getAddressFromLocation(context: Context, latitude: Double, longitude: Double): String? {
        return try {
            val geocoder = android.location.Geocoder(context, java.util.Locale.getDefault())
            val addresses = geocoder.getFromLocation(latitude, longitude, 1)

            if (!addresses.isNullOrEmpty()) {
                val address = addresses[0]
                buildString {
                    // Street address
                    if (address.getAddressLine(0) != null) {
                        appendLine(address.getAddressLine(0))
                    }

                    // City, State, Country
                    val city = address.locality ?: address.subAdminArea ?: address.adminArea
                    val state = address.adminArea
                    val country = address.countryName
                    val postalCode = address.postalCode

                    val locationParts = mutableListOf<String>()
                    city?.let { locationParts.add(it) }
                    if (state != null && state != city) {
                        locationParts.add(state)
                    }
                    postalCode?.let { locationParts.add(it) }
                    country?.let { locationParts.add(it) }

                    if (locationParts.isNotEmpty()) {
                        appendLine(locationParts.joinToString(", "))
                    }
                }.trim()
            } else {
                null
            }
        } catch (e: Exception) {
            android.util.Log.e("Utils", "Error getting address from location", e)
            null
        }
    }

    fun getOwnerEmail(context: Context): String? {
        // store owner email in SharedPreferences (or encrypted preferences)
        val prefs = context.getSharedPreferences("intruder_prefs", Context.MODE_PRIVATE)
        return prefs.getString("owner_email", null)
    }

    fun saveCapturedImagePath(context: Context, path: String) {
        val prefs = context.getSharedPreferences("intruder_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("captured_image_path", path).apply()
    }

    fun getCapturedImagePath(context: Context): String? {
        val prefs = context.getSharedPreferences("intruder_prefs", Context.MODE_PRIVATE)
        return prefs.getString("captured_image_path", null)
    }

    fun clearCapturedImagePath(context: Context) {
        val prefs = context.getSharedPreferences("intruder_prefs", Context.MODE_PRIVATE)
        prefs.edit().remove("captured_image_path").apply()
    }
}
