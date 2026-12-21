package com.example.autotask

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver: BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent?) {
        Scheduler.scheduleNext(context)
        context.startActivity(Intent(context,AutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
