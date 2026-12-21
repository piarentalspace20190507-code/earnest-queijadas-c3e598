package com.example.autotask

import android.app.Activity
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import android.widget.TextView

class AutomationActivity: Activity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        val prefs=getSharedPreferences("task",0)
        val status=TextView(this).apply { textSize=18f; setPadding(32,32,32,32); text="自動実行を開始しています…" }
        setContentView(status)
        val pm=getSystemService(POWER_SERVICE) as PowerManager
        val wake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AutoTask:Run")
        wake.acquire(10*60*1000L)
        prefs.edit().putBoolean("running",true).putInt("step",1).putString("phase","WAIT_TAP").putString("started",System.currentTimeMillis().toString()).apply()
        val wifi=getSystemService(WIFI_SERVICE) as WifiManager
        if(!wifi.isWifiEnabled) {
            status.text="Wi-Fiを有効化して接続を待っています…"
            @Suppress("DEPRECATION")
            wifi.isWifiEnabled=true
        }
        status.text="1つ目のリンクを開いています。アクセシビリティサービスが必要です。"
        openCurrentUrl()
        finish()
    }
    private fun openCurrentUrl() {
        val p=getSharedPreferences("task",0)
        val step=p.getInt("step",1)
        val url=p.getString(if(step==1) "url1" else "url2","") ?: ""
        if(url.isBlank()) { p.edit().putString("phase","ERROR").putString("lastResult","URL未設定").apply(); return }
        try {
            val i=Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch(e:Exception) {
            p.edit().putString("phase","ERROR").putString("lastResult","ブラウザ起動失敗: "+e.message).apply()
        }
    }
}
