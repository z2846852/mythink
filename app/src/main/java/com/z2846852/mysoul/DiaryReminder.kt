package com.z2846852.mysoul

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import java.time.ZonedDateTime

class DiaryReminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION) {
            try { notifyDiary(context) } finally { schedule(context) }
        } else {
            schedule(context)
        }
    }

    companion object {
        private const val ACTION = "com.z2846852.mysoul.DIARY_REMINDER"
        private const val ID = 928647
        private const val CHANNEL = "daily_diary"

        fun nextTime(now: ZonedDateTime): ZonedDateTime {
            val today = now.toLocalDate().atTime(23, 0).atZone(now.zone)
            return if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(23, 0).atZone(now.zone)
        }

        fun schedule(context: Context) {
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            val pending = PendingIntent.getBroadcast(context, ID,
                Intent(context, DiaryReminder::class.java).setAction(ACTION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val time = nextTime(ZonedDateTime.now()).toInstant().toEpochMilli()
            if (Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()) {
                try {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending)
                    return
                } catch (_: SecurityException) { }
            }
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending)
        }

        private fun notifyDiary(context: Context) {
            if (!MonthlyReviewReminder.allowed(context)) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "每日记日记", NotificationManager.IMPORTANCE_DEFAULT))
            val open = context.packageManager.getLaunchIntentForPackage("com.openai.chatgpt")
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/"))
            val click = PendingIntent.getActivity(context, ID, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            manager.notify(ID, Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("该记日记了")
                .setContentText("打开 AI 聊天，回顾今天的经历、思考和新发现。")
                .setContentIntent(click).setAutoCancel(true).build())
        }
    }
}
