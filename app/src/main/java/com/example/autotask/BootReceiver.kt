package com.example.autotask

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver: BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent?) { Scheduler.scheduleNext(context) }
}
