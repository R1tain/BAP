package com.r1tain.bap.player.timer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal interface WakeAlarm {
    fun arm(deadline: Long, check: () -> Unit)
    fun cancel()
}

internal class AndroidWakeAlarm(private val context: Context) : WakeAlarm {
    private val manager = context.getSystemService(AlarmManager::class.java)
    private val action = "${context.packageName}.SLEEP_TIMER"
    private var receiver: BroadcastReceiver? = null
    private var pending: PendingIntent? = null

    override fun arm(deadline: Long, check: () -> Unit) {
        val listener = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = check()
        }
        ContextCompat.registerReceiver(context, listener, IntentFilter(action).apply {
            addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiver = listener
        val intent = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE)
        pending = intent
        manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, intent)
    }

    override fun cancel() {
        pending?.let { manager.cancel(it); it.cancel() }
        pending = null
        receiver?.let { context.unregisterReceiver(it) }
        receiver = null
    }
}

internal class SleepTimer(
    private val scope: CoroutineScope,
    private val alarm: WakeAlarm,
    private val playing: () -> Boolean,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val pause: () -> Unit,
) {
    private var countdown: Job? = null
    private var deadline: Long? = null
    private val mutable = MutableStateFlow<Int?>(null)
    val minutes = mutable.asStateFlow()

    fun schedule(value: Int?) {
        require(value == null || value in 0..1440)
        countdown?.cancel()
        countdown = null
        deadline = null
        alarm.cancel()
        mutable.value = value
        if (value == null || value == 0) return
        val end = now() + value * 60_000L
        deadline = end
        alarm.arm(end) { calibrate() }
        // 协程只负责显示分钟和 CPU 活跃时的及时触发，休眠后按同一个截止时间校准。
        countdown = scope.launch {
            while (isActive && deadline == end) {
                val left = end - now()
                if (left <= 0) {
                    calibrate()
                    break
                }
                delay((left - 1) % 60_000 + 1)
                calibrate()
            }
        }
    }

    fun calibrate(): Boolean {
        val left = (deadline ?: return false) - now()
        if (left > 0) {
            mutable.value = ((left + 59_999) / 60_000).toInt()
            return false
        }
        schedule(null)
        val shouldPause = playing()
        if (shouldPause) pause()
        return shouldPause
    }

    fun finishTrack(): Boolean {
        if (minutes.value != 0) return false
        schedule(null)
        return true
    }
}
