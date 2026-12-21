package com.example.autotask

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class AlarmReceiver: BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent?) {
        Scheduler.scheduleNext(context)
        val pending=goAsync()
        Thread {
            try {
                val p=context.getSharedPreferences("task",0)
                if(p.getString("syncRole","master")=="child" && p.getString("syncEndpoint","")?.isNotBlank()==true) {
                    // Offline devices retain their last successfully synchronized URLs.
                    SyncClient.syncBlocking(context)
                }
            } catch (_:Exception) { }
            try { showNotification(context) } finally { pending.finish() }
        }.start()
    }

    private fun showNotification(context:Context) {
        val channelId="autotask_alarm"
        val manager=context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if(Build.VERSION.SDK_INT>=26) {
            val channel=NotificationChannel(channelId,"自動実行アラーム",NotificationManager.IMPORTANCE_HIGH).apply {
                description="予約時刻に自動実行を開始します"
                lockscreenVisibility=Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
        val activity=Intent(context,AutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val full=PendingIntent.getActivity(context,2001,activity,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder=if(Build.VERSION.SDK_INT>=26) Notification.Builder(context,channelId) else Notification.Builder(context)
        val notification=builder.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("定時自動実行")
            .setContentText("予約した処理を開始します")
            .setCategory(Notification.CATEGORY_ALARM)
            .setPriority(Notification.PRIORITY_MAX)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setFullScreenIntent(full,true)
            .setContentIntent(full)
            .build()
        manager.notify(2001,notification)
    }
}
