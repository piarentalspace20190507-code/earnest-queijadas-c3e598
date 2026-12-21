package com.example.autotask

import android.app.Activity
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Bundle
import android.app.KeyguardManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.WindowManager
import android.widget.TextView

class AutomationActivity: Activity() {
    private val handler=Handler(Looper.getMainLooper())
    private lateinit var status:TextView
    private var startedAt=0L
    private var wake:PowerManager.WakeLock?=null

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        status=TextView(this).apply { textSize=18f; setPadding(32,32,32,32); text="Wi-Fi接続を確認しています…" }
        setContentView(status)
        if(android.os.Build.VERSION.SDK_INT>=26) {
            val keyguard=getSystemService(KEYGUARD_SERVICE) as KeyguardManager
            if(keyguard.isKeyguardLocked) keyguard.requestDismissKeyguard(this,null)
        }
        val prefs=getSharedPreferences("task",0)
        val pm=getSystemService(POWER_SERVICE) as PowerManager
        wake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AutoTask:Run").also { it.acquire(10*60*1000L) }
        prefs.edit().putBoolean("running",true).putInt("step",1).putString("phase","WAIT_WIFI")
            .putString("started",System.currentTimeMillis().toString()).apply()
        val wifi=getSystemService(WIFI_SERVICE) as WifiManager
        if(!wifi.isWifiEnabled) {
            status.text="Wi-Fiを有効化して接続を待っています…"
            @Suppress("DEPRECATION")
            wifi.isWifiEnabled=true
        }
        startedAt=System.currentTimeMillis()
        waitForWifi()
    }

    private fun waitForWifi() {
        val wifi=getSystemService(WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val connected=wifi.isWifiEnabled && wifi.connectionInfo.networkId!=-1 &&
            wifi.connectionInfo.supplicantState==android.net.wifi.SupplicantState.COMPLETED
        if(connected) {
            getSharedPreferences("task",0).edit().putString("phase","WAIT_TAP").apply()
            status.text="Wi-Fi接続を確認しました。1つ目のリンクを開きます。"
            openCurrentUrl()
            handler.postDelayed({ wake?.let { if(it.isHeld) it.release() } },120000)
            return
        }
        if(System.currentTimeMillis()-startedAt>120000) {
            getSharedPreferences("task",0).edit().putBoolean("running",false).putString("phase","ERROR")
                .putString("lastResult","Wi-Fi接続タイムアウト").apply()
            status.text="Wi-Fi接続を確認できませんでした。実行を中止しました。"
            wake?.let { if(it.isHeld) it.release() }
            return
        }
        status.text="保存済みWi-Fiへの接続を待っています…"
        handler.postDelayed({ waitForWifi() },2000)
    }

    private fun openCurrentUrl() {
        val p=getSharedPreferences("task",0)
        val url=p.getString("url1","") ?: ""
        if(url.isBlank()) {
            p.edit().putBoolean("running",false).putString("phase","ERROR").putString("lastResult","1つ目のURL未設定").apply()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            handler.postDelayed({
                val now=p.getString("phase","")
                if(now=="WAIT_TAP") p.edit().putString("lastResult","1つ目のリンクを開きました").apply()
            },1000)
        } catch(e:Exception) {
            p.edit().putBoolean("running",false).putString("phase","ERROR").putString("lastResult","ブラウザ起動失敗: "+e.message).apply()
        }
    }

    override fun onDestroy() {
        wake?.let { if(it.isHeld) it.release() }
        super.onDestroy()
    }
}
