package com.example

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.CallLog
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.data.AppDatabase
import com.example.data.AutoDialManager
import com.example.data.CallAttempt
import com.example.data.CallHistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AutoDialService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var db: AppDatabase
    private lateinit var repository: CallHistoryRepository
    
    private var countdownJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wasOffhook = false
    private var currentTargetNumber = ""
    private var isCurrentlyPlacingCall = false

    private val CHANNEL_ID = "AutoDialServiceChannel"
    private val NOTIFICATION_ID = 101

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val EXTRA_PHONE_NUMBER = "EXTRA_PHONE_NUMBER"
        const val EXTRA_INTERVAL_MINUTES = "EXTRA_INTERVAL_MINUTES"
    }

    private val phoneStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == TelephonyManager.ACTION_PHONE_STATE_CHANGED) {
                val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
                Log.d("AutoDialService", "Phone state changed: $state")

                when (state) {
                    TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                        wasOffhook = true
                        isCurrentlyPlacingCall = false
                        AutoDialManager.updateStatusMessage("مکالمه یا برقراری تماس...")
                        updateNotification("در حال مکالمه یا برقراری تماس...")
                    }
                    TelephonyManager.EXTRA_STATE_IDLE -> {
                        if (wasOffhook) {
                            wasOffhook = false
                            Log.d("AutoDialService", "Call ended. Checking answer status...")
                            // Call ended, check call log to see if they answered
                            AutoDialManager.updateStatusMessage("در حال بررسی وضعیت پاسخگوئی...")
                            updateNotification("در حال بررسی پاسخگوئی...")
                            
                            // Query call log after a short delay to ensure it is written
                            serviceScope.launch {
                                delay(2500) // 2.5 seconds delay for database call logs sync
                                handleCallEnded()
                            }
                        }
                    }
                    TelephonyManager.EXTRA_STATE_RINGING -> {
                        // Incoming call (we are outgoing so normally this won't fire for us, but good to handle)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d("AutoDialService", "Service created")
        db = AppDatabase.getDatabase(applicationContext)
        repository = CallHistoryRepository(db.callAttemptDao())

        // Register dynamic receiver for phone state
        val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        registerReceiver(phoneStateReceiver, filter)

        // Acquire WakeLock to hold CPU during timers
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoDialer::TimerWakeLock").apply {
            acquire(10 * 60 * 1000L /*10 minutes fallback*/)
        }

        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent.action) {
            ACTION_START -> {
                val number = intent.getStringExtra(EXTRA_PHONE_NUMBER) ?: ""
                val intervalMins = intent.getIntExtra(EXTRA_INTERVAL_MINUTES, 1)
                
                if (number.isNotBlank()) {
                    currentTargetNumber = number
                    AutoDialManager.updateTargetPhoneNumber(number)
                    AutoDialManager.updateIntervalMinutes(intervalMins)
                    AutoDialManager.updateServiceActive(true)

                    startForeground(NOTIFICATION_ID, buildNotification("شروع برنامه تماس‌گیر..."))
                    
                    // Trigger first call immediately
                    serviceScope.launch {
                        makeDirectCall()
                    }
                } else {
                    stopSelf()
                }
            }
            ACTION_STOP -> {
                stopAutoDialer()
            }
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun makeDirectCall() {
        if (currentTargetNumber.isBlank()) return

        withContext(Dispatchers.Main) {
            try {
                isCurrentlyPlacingCall = true
                AutoDialManager.updateStatusMessage("در حال شماره‌گیری...")
                updateNotification("در حال شماره‌گیری با $currentTargetNumber...")
                AutoDialManager.updateWaitingState(false)

                // Add to Room history as Dialing
                repository.insert(
                    CallAttempt(
                        phoneNumber = currentTargetNumber,
                        timestamp = System.currentTimeMillis(),
                        durationSeconds = 0,
                        statusText = "در حال شماره‌گیری",
                        isAnswered = false
                    )
                )

                // Launch direct Call intent
                val callIntent = Intent(Intent.ACTION_CALL).apply {
                    data = Uri.parse("tel:$currentTargetNumber")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(callIntent)

            } catch (e: SecurityException) {
                Log.e("AutoDialService", "CALL_PHONE Permission missing!", e)
                AutoDialManager.updateStatusMessage("خطا: دسترسی تماس داده نشده است")
                stopAutoDialer()
            } catch (e: Exception) {
                Log.e("AutoDialService", "Error initiating call", e)
                AutoDialManager.updateStatusMessage("خطا در برقراری تماس")
                scheduleNextCall()
            }
        }
    }

    private suspend fun handleCallEnded() {
        val isAnswered = checkLastCallAnswered(applicationContext, currentTargetNumber)
        val duration = getLastCallDuration(applicationContext, currentTargetNumber)

        Log.d("AutoDialService", "Call end check. Was answered: $isAnswered, Duration: $duration seconds")

        val statusText = if (isAnswered) "پاسخ داده شد" else "بی‌پاسخ"
        
        // Save the outcome in Room Database
        repository.insert(
            CallAttempt(
                phoneNumber = currentTargetNumber,
                timestamp = System.currentTimeMillis(),
                durationSeconds = duration,
                statusText = statusText,
                isAnswered = isAnswered
            )
        )

        if (isAnswered) {
            // Successfully answered! Stop dialer and success sound/alert
            AutoDialManager.updateStatusMessage("پاسخ داده شد! تماس‌های خودکار متوقف شد.")
            showFinishedNotification("برقرار شد", "تماس موفق با شماره $currentTargetNumber به مدت $duration ثانیه برقرار گردید.")
            stopAutoDialer()
        } else {
            // Unanswered: Scheduled next one
            AutoDialManager.updateStatusMessage("بی‌پاسخ. تماس بعدی برنامه‌ریزی شد.")
            scheduleNextCall()
        }
    }

    private fun scheduleNextCall() {
        countdownJob?.cancel()
        
        val totalSeconds = AutoDialManager.totalMinutesWait.value * 60
        AutoDialManager.updateWaitingState(true)

        countdownJob = serviceScope.launch {
            for (sec in totalSeconds downTo 1) {
                AutoDialManager.updateCountdown(sec)
                val displayMsg = "تماس بعدی در ${sec} ثانیه دگر..."
                AutoDialManager.updateStatusMessage(displayMsg)
                updateNotification(displayMsg)
                delay(1000)
            }
            
            // Time trigger, place next call
            makeDirectCall()
        }
    }

    private fun checkLastCallAnswered(context: Context, targetNumber: String): Boolean {
        return getLastCallDuration(context, targetNumber) > 0
    }

    private fun getLastCallDuration(context: Context, targetNumber: String): Int {
        var duration = 0
        try {
            val resolver = context.contentResolver
            val cursor: Cursor? = resolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DURATION, CallLog.Calls.TYPE, CallLog.Calls.DATE),
                null,
                null,
                CallLog.Calls.DATE + " DESC"
            )
            cursor?.use {
                var count = 0
                while (it.moveToNext() && count < 6) {
                    count++
                    val number = it.getString(it.getColumnIndexOrThrow(CallLog.Calls.NUMBER))
                    val dur = it.getInt(it.getColumnIndexOrThrow(CallLog.Calls.DURATION))
                    val type = it.getInt(it.getColumnIndexOrThrow(CallLog.Calls.TYPE))

                    // Match outgoing calls to our dial
                    if (type == CallLog.Calls.OUTGOING_TYPE && isSameNumber(number, targetNumber)) {
                        duration = dur
                        break
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("AutoDialService", "Error reading call log", e)
        }
        return duration
    }

    private fun isSameNumber(num1: String, num2: String): Boolean {
        // Clean and compare number tails (last 8 characters) to ignore prefixes (+98 etc) safely
        val clean1 = num1.replace("\\s|-|\\+|\\(|\\)".toRegex(), "")
        val clean2 = num2.replace("\\s|-|\\+|\\(|\\)".toRegex(), "")
        return if (clean1.length >= 8 && clean2.length >= 8) {
            clean1.takeLast(8) == clean2.takeLast(8)
        } else {
            clean1 == clean2
        }
    }

    private fun stopAutoDialer() {
        countdownJob?.cancel()
        AutoDialManager.updateServiceActive(false)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "تماس‌گیر خودکار"
            val descriptionText = "نمایش وضعیت برقراری تماس‌های پی‌درپی"
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }
            val notificationManager: NotificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val stopIntent = Intent(this, AutoDialService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val mainIntent = Intent(this, MainActivity::class.java)
        val mainPendingIntent = PendingIntent.getActivity(
            this,
            0,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("درحال برقراری تماس خودکار")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentIntent(mainPendingIntent)
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "توقف تماس‌ها",
                stopPendingIntent
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotification(text: String) {
        val notification = buildNotification(text)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun showFinishedNotification(status: String, details: String) {
        val mainIntent = Intent(this, MainActivity::class.java)
        val mainPendingIntent = PendingIntent.getActivity(
            this,
            0,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val successNotification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("تماس موفقیت‌آمیز")
            .setContentText(details)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentIntent(mainPendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(Notification.DEFAULT_ALL)
            .build()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(102, successNotification)
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d("AutoDialService", "Service destroyed")
        try {
            unregisterReceiver(phoneStateReceiver)
        } catch (e: Exception) {
            Log.e("AutoDialService", "Error unregistering receiver", e)
        }
        countdownJob?.cancel()
        serviceScope.cancel()

        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        AutoDialManager.updateServiceActive(false)
    }
}
