package com.example.intruderapp

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.location.Location
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import java.io.File

class IntruderForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "intruder_service_channel"
        const val ACTION_TRIGGER_INTRUDER = "ACTION_TRIGGER_INTRUDER"
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification("Monitoring for intruders")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                1001,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(1001, notification)
        }

        // Start continuous camera monitoring when service starts
        startCameraMonitoring()

        if (intent?.action == ACTION_TRIGGER_INTRUDER) {
            handleIntruder(intent)
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Intruder Detector Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(CHANNEL_ID, "Intruder Service", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(channel)
        }
    }

    private fun handleIntruder(intent: Intent?) {
        scope.launch {
            try {
                android.util.Log.d("IntruderForegroundService", "Starting intruder handling")

                // 1) Capture actual photo from active camera
                val authMethod = intent?.getStringExtra("auth_method") ?: "Unknown"
                val attemptCount = intent?.getIntExtra("attempt_count", 1) ?: 1
                android.util.Log.d("IntruderForegroundService", "Capturing photo from active camera (Auth method: $authMethod, Attempt: $attemptCount)")
                val imageFile = capturePhotoFromActiveCamera(intent)

                val imagePath = imageFile?.absolutePath
                android.util.Log.d("IntruderForegroundService", "Captured image path: $imagePath")


                // 4) Get last-known location
                android.util.Log.d("IntruderForegroundService", "Getting location")
                val loc: Location? = Utils.getLastLocation(this@IntruderForegroundService)
                android.util.Log.d("IntruderForegroundService", "Location: $loc")

                // 5) Save small text for location
                val locFile = Utils.saveLocationText(this@IntruderForegroundService, loc)
                android.util.Log.d("IntruderForegroundService", "Location file: ${locFile?.absolutePath}")

                // 4) Collect all attachments and send email
                val prefs = getSharedPreferences("intruder_prefs", Context.MODE_PRIVATE)
                val owner = prefs.getString("owner_email", null)
                val attachments = mutableListOf<File>()

                // Add captured image if available
                imageFile?.let { file ->
                    if (file.exists()) {
                        attachments.add(file)
                        android.util.Log.d("IntruderForegroundService", "Added image attachment: ${file.absolutePath}")
                    }
                }

                // Add location file
                locFile?.let { attachments.add(it) }

                android.util.Log.d("IntruderForegroundService", "Owner email: $owner, attachments count: ${attachments.size}")

                if (owner != null) {
                    android.util.Log.d("IntruderForegroundService", "About to call MailSender.sendMail()")
                    if (attachments.isNotEmpty()) {
                        android.util.Log.d("IntruderForegroundService", "📧 CALLING MAILSENDER WITH ATTACHMENTS")
                        MailSender.sendMail(
                            context = this@IntruderForegroundService,
                            to = owner,
                            subject = "Intruder detected - Initial Alert ($authMethod)",
                            body = "An unauthorized unlock attempt was detected using $authMethod (attempt #$attemptCount). See attachments. Starting continuous monitoring...",
                            attachments = attachments
                        )
                        android.util.Log.d("IntruderForegroundService", "📧 MAILSENDER CALL COMPLETED")
                    } else {
                        // Send email even without attachments
                        android.util.Log.d("IntruderForegroundService", "📧 CALLING MAILSENDER WITHOUT ATTACHMENTS")
                        MailSender.sendMail(
                            context = this@IntruderForegroundService,
                            to = owner,
                            subject = "Intruder detected - Initial Alert",
                            body = "An unauthorized unlock attempt was detected. Camera capture failed. Starting continuous monitoring...",
                            attachments = emptyList()
                        )
                        android.util.Log.d("IntruderForegroundService", "📧 MAILSENDER CALL COMPLETED")
                    }
                } else {
                    android.util.Log.w("IntruderForegroundService", "No email configured")
                }

                // Start continuous monitoring for 60 seconds
                android.util.Log.d("IntruderForegroundService", "Starting continuous monitoring for 60 seconds")
                startContinuousMonitoring(owner)

                // Keep all evidence in storage for owner access
                // Files are retained for manual review even after email delivery
                android.util.Log.d("IntruderForegroundService", "Evidence files retained in storage for owner access")
                // Utils.clearCapturedImagePath(this@IntruderForegroundService) // Commented out to retain evidence

            } catch (e: Exception) {
                android.util.Log.e("IntruderForegroundService", "Error handling intruder", e)
            } finally {
                android.util.Log.d("IntruderForegroundService", "Initial intruder handling completed")
                // Don't stop service yet - continuous monitoring is running
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopCameraMonitoring()
        scope.cancel()
    }

    private var cameraManager: android.hardware.camera2.CameraManager? = null
    private var cameraDevice: android.hardware.camera2.CameraDevice? = null
    private var cameraSession: android.hardware.camera2.CameraCaptureSession? = null

    private fun startCameraMonitoring() {
        try {
            cameraManager = getSystemService(android.content.Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
            // Use FRONT camera for monitoring
            val cameraId = cameraManager?.cameraIdList?.firstOrNull { id ->
                val characteristics = cameraManager?.getCameraCharacteristics(id)
                val facing = characteristics?.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
                facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
            } ?: cameraManager?.cameraIdList?.get(0) ?: return

            android.util.Log.d("IntruderForegroundService", "Starting camera monitoring with camera: $cameraId")

            cameraManager?.openCamera(cameraId, object : android.hardware.camera2.CameraDevice.StateCallback() {
                override fun onOpened(camera: android.hardware.camera2.CameraDevice) {
                    cameraDevice = camera
                    android.util.Log.d("IntruderForegroundService", "Camera opened successfully - green indicator should appear")
                    createCameraPreviewSession()
                }

                override fun onDisconnected(camera: android.hardware.camera2.CameraDevice) {
                    android.util.Log.d("IntruderForegroundService", "Camera disconnected")
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: android.hardware.camera2.CameraDevice, error: Int) {
                    android.util.Log.e("IntruderForegroundService", "Camera error: $error")
                    camera.close()
                    cameraDevice = null
                }
            }, null)

        } catch (e: Exception) {
            android.util.Log.e("IntruderForegroundService", "Failed to start camera monitoring", e)
        }
    }

    private fun createCameraPreviewSession() {
        try {
            val surfaceTexture = android.graphics.SurfaceTexture(0)
            surfaceTexture.setDefaultBufferSize(640, 480)
            val surface = android.view.Surface(surfaceTexture)

            val previewRequestBuilder = cameraDevice?.createCaptureRequest(android.hardware.camera2.CameraDevice.TEMPLATE_PREVIEW)
            previewRequestBuilder?.addTarget(surface)

            cameraDevice?.createCaptureSession(listOf(surface), object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: android.hardware.camera2.CameraCaptureSession) {
                    cameraSession = session
                    try {
                        session.setRepeatingRequest(previewRequestBuilder?.build()!!, null, android.os.Handler(android.os.Looper.getMainLooper()))
                        android.util.Log.d("IntruderForegroundService", "Camera preview session started - green indicator visible")
                    } catch (e: Exception) {
                        android.util.Log.e("IntruderForegroundService", "Failed to start preview", e)
                    }
                }

                override fun onConfigureFailed(session: android.hardware.camera2.CameraCaptureSession) {
                    android.util.Log.e("IntruderForegroundService", "Camera session configuration failed")
                }
            }, android.os.Handler(android.os.Looper.getMainLooper()))

        } catch (e: Exception) {
            android.util.Log.e("IntruderForegroundService", "Failed to create camera session", e)
        }
    }

    private fun stopCameraMonitoring() {
        try {
            cameraSession?.close()
            cameraSession = null
            cameraDevice?.close()
            cameraDevice = null
            android.util.Log.d("IntruderForegroundService", "Camera monitoring stopped")
        } catch (e: Exception) {
            android.util.Log.e("IntruderForegroundService", "Error stopping camera monitoring", e)
        }
    }

    private suspend fun capturePhotoFromActiveCamera(intent: Intent?): File? {
        return try {
            android.util.Log.d("IntruderForegroundService", "Capturing photo from active camera")

            // Create output file
            val outDir = File(filesDir, "IntruderData")
            if (!outDir.exists()) outDir.mkdirs()
            val filename = "intruder_${System.currentTimeMillis()}.jpg"
            val imageFile = File(outDir, filename)

            // Use the existing camera device if available, otherwise create placeholder
            if (cameraDevice == null) {
                android.util.Log.w("IntruderForegroundService", "No camera device available, creating placeholder")
                return createPlaceholderImage(imageFile)
            }

            android.util.Log.d("IntruderForegroundService", "Camera device available, proceeding with capture")

            // Create image reader for capture
            val imageReader = android.media.ImageReader.newInstance(640, 480, android.graphics.ImageFormat.JPEG, 1)
            val captureSurface = imageReader.surface

            // Set up capture callback
            var captureCompleted = false
            var captureSuccess = false
            var capturedBytes: ByteArray? = null

            imageReader.setOnImageAvailableListener({ reader ->
                try {
                    android.util.Log.d("IntruderForegroundService", "Image available from camera")
                    val image = reader.acquireLatestImage()
                    if (image != null) {
                        val buffer = image.planes[0].buffer
                        capturedBytes = ByteArray(buffer.remaining())
                        buffer.get(capturedBytes!!)

                        android.util.Log.d("IntruderForegroundService", "Captured ${capturedBytes!!.size} bytes from camera")
                        captureSuccess = true
                        captureCompleted = true
                        image.close()
                    } else {
                        android.util.Log.w("IntruderForegroundService", "No image available from camera")
                        captureCompleted = true
                    }
                } catch (e: Exception) {
                    android.util.Log.e("IntruderForegroundService", "Error processing captured image", e)
                    captureCompleted = true
                }
            }, android.os.Handler(android.os.Looper.getMainLooper()))

            android.util.Log.d("IntruderForegroundService", "Starting camera capture...")

            // Stop the existing preview session temporarily
            val originalSession = cameraSession
            cameraSession?.close()
            cameraSession = null

            // Small delay to ensure session is closed
            Thread.sleep(200)

            // Create capture request
            val captureRequestBuilder = cameraDevice?.createCaptureRequest(android.hardware.camera2.CameraDevice.TEMPLATE_STILL_CAPTURE)
            captureRequestBuilder?.addTarget(captureSurface)

            // Create capture session
            cameraDevice?.createCaptureSession(listOf(captureSurface), object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: android.hardware.camera2.CameraCaptureSession) {
                    android.util.Log.d("IntruderForegroundService", "Capture session configured, starting capture")

                    try {
                        // Now perform the capture
                        session.capture(captureRequestBuilder?.build()!!, object : android.hardware.camera2.CameraCaptureSession.CaptureCallback() {
                            override fun onCaptureCompleted(session: android.hardware.camera2.CameraCaptureSession, request: android.hardware.camera2.CaptureRequest, result: android.hardware.camera2.TotalCaptureResult) {
                                android.util.Log.d("IntruderForegroundService", "Camera capture request completed successfully")
                                captureCompleted = true
                                session.close() // Close capture session
                            }

                            override fun onCaptureFailed(session: android.hardware.camera2.CameraCaptureSession, request: android.hardware.camera2.CaptureRequest, failure: android.hardware.camera2.CaptureFailure) {
                                android.util.Log.e("IntruderForegroundService", "Camera capture request failed: ${failure.reason}")
                                captureCompleted = true
                                session.close() // Close capture session
                            }
                        }, android.os.Handler(android.os.Looper.getMainLooper()))
                    } catch (e: Exception) {
                        android.util.Log.e("IntruderForegroundService", "Error during capture: ${e.message}")
                        captureCompleted = true
                        session.close()
                    }
                }

                override fun onConfigureFailed(session: android.hardware.camera2.CameraCaptureSession) {
                    android.util.Log.e("IntruderForegroundService", "Capture session configuration failed")
                    captureCompleted = true
                }
            }, android.os.Handler(android.os.Looper.getMainLooper()))

            // Wait for capture to complete (max 5 seconds)
            var attempts = 0
            while (!captureCompleted && attempts < 50) {
                Thread.sleep(100)
                attempts++
            }

            android.util.Log.d("IntruderForegroundService", "Capture wait completed. Success: $captureSuccess, Completed: $captureCompleted")

            // Save the captured image or create placeholder
            if (captureSuccess && capturedBytes != null) {
                java.io.FileOutputStream(imageFile).use { out ->
                    out.write(capturedBytes!!)
                }
                android.util.Log.d("IntruderForegroundService", "Saved captured photo: ${imageFile.absolutePath} (${imageFile.length()} bytes)")
            } else {
                android.util.Log.w("IntruderForegroundService", "Capture failed, creating placeholder")
                createPlaceholderImage(imageFile)
            }

            imageReader.close()

            // Restart the preview session for monitoring
            Thread.sleep(500) // Give time for capture session to close
            if (cameraDevice != null) {
                createCameraPreviewSession()
            }

            imageFile

        } catch (e: Exception) {
            android.util.Log.e("IntruderForegroundService", "Error capturing photo from camera", e)
            // Create placeholder as fallback
            val outDir = File(filesDir, "IntruderData")
            if (!outDir.exists()) outDir.mkdirs()
            val filename = "intruder_${System.currentTimeMillis()}.jpg"
            val imageFile = File(outDir, filename)
            createPlaceholderImage(imageFile)
        }
    }

    private fun createPlaceholderImage(imageFile: File): File {
        val bitmap = android.graphics.Bitmap.createBitmap(200, 200, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint()

        // Fill with red background
        paint.color = android.graphics.Color.RED
        canvas.drawRect(0f, 0f, 200f, 200f, paint)

        // Add white text "INTRUDER DETECTED"
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 20f
        paint.textAlign = android.graphics.Paint.Align.CENTER
        canvas.drawText("INTRUDER", 100f, 80f, paint)
        canvas.drawText("DETECTED", 100f, 120f, paint)

        // Add timestamp
        paint.textSize = 14f
        val timestamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        canvas.drawText(timestamp, 100f, 160f, paint)

        // Save the bitmap to file
        java.io.FileOutputStream(imageFile).use { out ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
        }
        bitmap.recycle()

        android.util.Log.d("IntruderForegroundService", "Created placeholder image: ${imageFile.absolutePath}")
        return imageFile
    }


    private fun startContinuousMonitoring(ownerEmail: String?) {
        scope.launch {
            try {
                android.util.Log.d("IntruderForegroundService", "🚀 STARTING CONTINUOUS MONITORING")

                val monitoringDuration = 60_000L // 60 seconds for testing
                val screenshotInterval = 4_000L // Exactly 4 seconds between screenshots
                val startTime = System.currentTimeMillis()

                // Start screen recording (video only, no audio) - runs for 60 seconds
                android.util.Log.d("IntruderForegroundService", "🎥 Starting screen recording (video only - 60 seconds)")
                startScreenRecording()

                var screenshotCount = 0
                val collectedFiles = mutableListOf<File>()

                // Take initial screenshot immediately after recording starts
                android.util.Log.d("IntruderForegroundService", "📸 Taking initial screenshot #${screenshotCount + 1}")
                val initialScreenshot = takeScreenshot()
                if (initialScreenshot != null) {
                    collectedFiles.add(initialScreenshot)
                    screenshotCount++
                    android.util.Log.d("IntruderForegroundService", "✅ Initial screenshot saved: ${initialScreenshot.name}")
                }

                while (System.currentTimeMillis() - startTime < monitoringDuration) {
                    try {
                        // Take screenshot every exactly 4 seconds
                        android.util.Log.d("IntruderForegroundService", "📸 Taking screenshot #${screenshotCount + 1}")
                        val screenshotFile = takeScreenshot()
                        if (screenshotFile != null) {
                            collectedFiles.add(screenshotFile)
                            screenshotCount++
                            android.util.Log.d("IntruderForegroundService", "✅ Screenshot saved: ${screenshotFile.name}")
                        }

                        // Wait exactly 4 seconds before next screenshot
                        Thread.sleep(screenshotInterval)

                    } catch (e: Exception) {
                        android.util.Log.e("IntruderForegroundService", "Error during monitoring cycle", e)
                        Thread.sleep(screenshotInterval)
                    }
                }

                // Stop screen recording with extra delay to ensure completion
                android.util.Log.d("IntruderForegroundService", "🎥 Stopping screen recording")
                Thread.sleep(1000) // Extra delay before stopping
                stopScreenRecording()

                // Add screen recording file to collected files if it exists
                screenRecordingFile?.let { recordingFile ->
                    if (recordingFile.exists() && recordingFile.length() > 0) {
                        collectedFiles.add(recordingFile)
                        android.util.Log.d("IntruderForegroundService", "✅ Added screen recording: ${recordingFile.name} (${recordingFile.length()} bytes)")
                    } else {
                        android.util.Log.w("IntruderForegroundService", "⚠️ Screen recording file exists but is empty or invalid: ${recordingFile.name} (${recordingFile.length()} bytes)")
                    }
                } ?: android.util.Log.w("IntruderForegroundService", "⚠️ No screen recording file was created")

                // Send final email with all collected data
                if (ownerEmail != null && collectedFiles.isNotEmpty()) {
                    android.util.Log.d("IntruderForegroundService", "📧 Sending final monitoring email with ${collectedFiles.size} files")

                    // Get current location for final email
                    val finalLocation = Utils.getLastLocation(this@IntruderForegroundService)
                    val locationFile = Utils.saveLocationText(this@IntruderForegroundService, finalLocation)

                    val finalAttachments = collectedFiles.toMutableList()
                    locationFile?.let { finalAttachments.add(it) }

                    val recordingText = if (screenRecordingFile != null && collectedFiles.any { it.name.contains("screen_recording") }) "screenshots and screen recording" else "screenshots"
                    MailSender.sendMail(
                        context = this@IntruderForegroundService,
                        to = ownerEmail,
                        subject = "Intruder Monitoring Complete - ${collectedFiles.size} files collected",
                        body = "Continuous monitoring completed. Collected $screenshotCount high-quality screenshots and screen recording. See all attachments.",
                        attachments = finalAttachments
                    )

                    android.util.Log.d("IntruderForegroundService", "📧 Final monitoring email sent successfully")
                }

                android.util.Log.d("IntruderForegroundService", "✅ CONTINUOUS MONITORING COMPLETED")

            } catch (e: Exception) {
                android.util.Log.e("IntruderForegroundService", "Error in continuous monitoring", e)
            } finally {
                // Keep service running for next detection - don't stop after monitoring
                android.util.Log.d("IntruderForegroundService", "📋 Monitoring cycle completed, service remains active for next detection")
                // stopSelf() // Commented out to keep service running
            }
        }
    }


    private fun takeScreenshot(): File? {
        return try {
            val outDir = File(filesDir, "IntruderData")
            if (!outDir.exists()) outDir.mkdirs()
            val filename = "screenshot_${System.currentTimeMillis()}.jpg"
            val screenshotFile = File(outDir, filename)

            // Check if we have screen capture permission
            if (App.projectionCode == 0 || App.projectionIntent == null) {
                android.util.Log.w("IntruderForegroundService", "No screen capture permission for screenshot")
                return null
            }

            // Use the existing ScreenCaptureHelper - inline the capture logic
            val mpm = getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
            val projectionIntent = App.projectionIntent!!
            val mp = mpm.getMediaProjection(App.projectionCode, projectionIntent) ?: return null

            val wm = getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager
            val metrics = android.util.DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels

            val imageReader = android.media.ImageReader.newInstance(width, height, 1, 2)
            val virtualDisplay = mp.createVirtualDisplay("screenshot", width, height, metrics.densityDpi, android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC, imageReader.surface, null, null)

            var bitmap: android.graphics.Bitmap? = null
            var attempts = 0
            while (attempts++ < 10) { // Increased attempts for better capture
                val image = imageReader.acquireLatestImage()
                if (image != null) {
                    val planes = image.planes
                    val buffer = planes[0].buffer
                    val pixelStride = planes[0].pixelStride
                    val rowStride = planes[0].rowStride
                    val rowPadding = rowStride - pixelStride * width
                    bitmap = android.graphics.Bitmap.createBitmap(width + rowPadding / pixelStride, height, android.graphics.Bitmap.Config.ARGB_8888)
                    bitmap.copyPixelsFromBuffer(buffer)
                    image.close()
                    android.util.Log.d("IntruderForegroundService", "Screenshot captured successfully on attempt $attempts")
                    break
                }
                Thread.sleep(150) // Slightly longer delay
            }

            virtualDisplay.release()
            mp.stop()
            imageReader.close()

            bitmap

            if (bitmap != null) {
                java.io.FileOutputStream(screenshotFile).use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
                }
                bitmap.recycle()
                android.util.Log.d("IntruderForegroundService", "Screenshot captured: ${screenshotFile.name} (${screenshotFile.length()} bytes)")
                screenshotFile
            } else {
                android.util.Log.w("IntruderForegroundService", "Screenshot capture failed - no bitmap")
                null
            }

        } catch (e: Exception) {
            android.util.Log.e("IntruderForegroundService", "Error taking screenshot", e)
            null
        }
    }

    private var mediaRecorder: android.media.MediaRecorder? = null
    private var screenRecordingFile: File? = null

    private fun startScreenRecording() {
        try {
            android.util.Log.d("IntruderForegroundService", "🎥 Attempting to start screen recording (video only)...")

            // Get screen capture permission from stored data
            val projectionCode = App.projectionCode
            val projectionData = App.projectionIntent

            android.util.Log.d("IntruderForegroundService", "Projection code: $projectionCode, data: ${projectionData != null}")

            if (projectionCode == 0 || projectionData == null) {
                android.util.Log.w("IntruderForegroundService", "❌ No screen capture permission available")
                return
            }

            val mpm = getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
            val mediaProjection = mpm.getMediaProjection(projectionCode, projectionData)

            // Create output file for screen recording
            val outDir = File(filesDir, "IntruderData")
            if (!outDir.exists()) outDir.mkdirs()
            screenRecordingFile = File(outDir, "screen_recording_${System.currentTimeMillis()}.mp4")

            android.util.Log.d("IntruderForegroundService", "📁 Created recording file: ${screenRecordingFile?.absolutePath}")

            mediaRecorder = android.media.MediaRecorder().apply {
                android.util.Log.d("IntruderForegroundService", "📹 Setting video source...")
                setVideoSource(android.media.MediaRecorder.VideoSource.SURFACE)
                android.util.Log.d("IntruderForegroundService", "📋 Setting output format...")
                setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
                android.util.Log.d("IntruderForegroundService", "💾 Setting output file...")
                setOutputFile(screenRecordingFile?.absolutePath)
                android.util.Log.d("IntruderForegroundService", "📐 Setting video size...")
                setVideoSize(720, 1280)
                android.util.Log.d("IntruderForegroundService", "🎬 Setting video encoder...")
                setVideoEncoder(android.media.MediaRecorder.VideoEncoder.H264)
                android.util.Log.d("IntruderForegroundService", "⚙️ Setting bitrate and framerate...")
                setVideoEncodingBitRate(3 * 1024 * 1024) // Increased to 3Mbps for better quality
                setVideoFrameRate(24) // Reduced framerate for stability
                android.util.Log.d("IntruderForegroundService", "🔧 Preparing MediaRecorder...")
                prepare()
                android.util.Log.d("IntruderForegroundService", "✅ MediaRecorder prepared successfully")
                android.util.Log.d("IntruderForegroundService", "MediaRecorder surface created: ${surface != null}")
            }

            val surface = mediaRecorder?.surface
            android.util.Log.d("IntruderForegroundService", "🖥️ Creating virtual display...")
            android.util.Log.d("IntruderForegroundService", "Surface valid: ${surface != null}, Surface size: ${surface?.let { "valid" } ?: "null"}")

            // Create virtual display with proper flags for screen recording
            val virtualDisplay = mediaProjection.createVirtualDisplay(
                "ScreenRecording",
                720, 1280, resources.displayMetrics.densityDpi,
                android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                        android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface, object : android.hardware.display.VirtualDisplay.Callback() {
                    override fun onPaused() {
                        android.util.Log.d("IntruderForegroundService", "Virtual display paused")
                    }

                    override fun onResumed() {
                        android.util.Log.d("IntruderForegroundService", "Virtual display resumed")
                    }

                    override fun onStopped() {
                        android.util.Log.d("IntruderForegroundService", "Virtual display stopped")
                    }
                }, android.os.Handler(android.os.Looper.getMainLooper())
            )

            android.util.Log.d("IntruderForegroundService", "Virtual display created: ${virtualDisplay != null}")
            android.util.Log.d("IntruderForegroundService", "Virtual display surface: ${virtualDisplay?.surface != null}")

            android.util.Log.d("IntruderForegroundService", "▶️ Starting MediaRecorder...")
            mediaRecorder?.start()
            android.util.Log.d("IntruderForegroundService", "🎥 Screen recording started successfully: ${screenRecordingFile?.name}")

            // Force a small delay to ensure recording actually begins
            Thread.sleep(500)
            android.util.Log.d("IntruderForegroundService", "Recording startup delay completed")

            // Verify recording is actually working by checking file size periodically
            Thread.sleep(1000)
            val initialSize = screenRecordingFile?.length() ?: 0
            android.util.Log.d("IntruderForegroundService", "Initial file size after 1 second: $initialSize bytes")

            // Add stabilization delay
            Thread.sleep(2000)
            val afterDelaySize = screenRecordingFile?.length() ?: 0
            android.util.Log.d("IntruderForegroundService", "File size after stabilization: $afterDelaySize bytes")

            if (afterDelaySize <= initialSize) {
                android.util.Log.w("IntruderForegroundService", "⚠️ Recording may not be working properly - file size not increasing")
                android.util.Log.w("IntruderForegroundService", "Checking virtual display surface validity...")
                android.util.Log.w("IntruderForegroundService", "MediaRecorder surface: ${mediaRecorder?.surface}")
                android.util.Log.w("IntruderForegroundService", "Virtual display surface: ${virtualDisplay?.surface}")
            } else {
                android.util.Log.d("IntruderForegroundService", "✅ Recording appears to be working - file growing normally")
            }

            // Additional check - try to get surface info
            try {
                val surfaceInfo = mediaRecorder?.surface?.let { "valid" } ?: "null"
                android.util.Log.d("IntruderForegroundService", "MediaRecorder surface status: $surfaceInfo")
            } catch (e: Exception) {
                android.util.Log.e("IntruderForegroundService", "Error checking surface: ${e.message}")
            }

        } catch (e: Exception) {
            android.util.Log.e("IntruderForegroundService", "❌ Failed to start screen recording", e)
            android.util.Log.e("IntruderForegroundService", "Error details: ${e.message}")
            e.printStackTrace()
            mediaRecorder = null
            screenRecordingFile = null
        }
    }

    private fun stopScreenRecording() {
        try {
            // Give recording more time to finalize and flush buffers
            Thread.sleep(3000)
            android.util.Log.d("IntruderForegroundService", "⏳ Waiting for MediaRecorder to finalize...")

            mediaRecorder?.stop()
            android.util.Log.d("IntruderForegroundService", "✅ MediaRecorder stopped")

            // Additional delay to ensure file is fully written and flushed
            Thread.sleep(2000)
            android.util.Log.d("IntruderForegroundService", "⏳ File flush delay completed")

            mediaRecorder?.reset()
            mediaRecorder?.release()
            mediaRecorder = null

            // Check if recording file was created and has content
            screenRecordingFile?.let { file ->
                if (file.exists()) {
                    val finalSize = file.length()
                    android.util.Log.d("IntruderForegroundService", "Screen recording stopped - file: ${file.name} (${finalSize} bytes)")

                    // Verify the file has reasonable content (should be much larger than initial size)
                    if (finalSize < 50000) { // Less than 50KB is suspicious for 40 seconds
                        android.util.Log.w("IntruderForegroundService", "⚠️ Recording file is very small (${finalSize} bytes) - may be incomplete")
                    } else {
                        android.util.Log.d("IntruderForegroundService", "✅ Recording file looks good (${finalSize} bytes)")
                    }
                } else {
                    android.util.Log.w("IntruderForegroundService", "Screen recording stopped but file doesn't exist")
                    screenRecordingFile = null
                }
            } ?: android.util.Log.w("IntruderForegroundService", "Screen recording stopped but no file was set")

        } catch (e: Exception) {
            android.util.Log.e("IntruderForegroundService", "Error stopping screen recording", e)
            screenRecordingFile = null
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
