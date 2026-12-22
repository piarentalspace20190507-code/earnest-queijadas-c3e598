package com.example.autotask

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.Calendar

object Scheduler {
    fun scheduleNext(c:Context) {
        val raw=c.getSharedPreferences("task",0).getString("time","08:00") ?: "08:00"
        val parts=raw.split(":"); require(parts.size==2)
        val h=parts[0].toInt(); val m=parts[1].toInt(); require(h in 0..23 && m in 0..59)
        val cal=Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY,h); set(Calendar.MINUTE,m); set(Calendar.SECOND,0); set(Calendar.MILLISECOND,0); if(timeInMillis<=System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR,1) }
        val pi=PendingIntent.getBroadcast(c,1001,Intent(c,AlarmReceiver::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val am=c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,cal.timeInMillis,pi)
    }
}
