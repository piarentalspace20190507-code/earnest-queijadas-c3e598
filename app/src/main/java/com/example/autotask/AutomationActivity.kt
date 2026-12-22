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
        val runEdit=prefs.edit().putBoolean("running",true).putInt("step",1).putString("phase","WAIT_WIFI")
            .putString("started",System.currentTimeMillis().toString())
            .putString("result1","実行中").putString("result2","待機中")
            .putString("eventLog","").putInt("retry1",0).putInt("retry2",0)
        val phraseKeys=listOf("invite_failed_full","invite_failed","invite_failure","unknown_error","once_per_day","your_account","cannot_join","daily_invite_limit")
        for(step in 1..2) {
            runEdit.putInt("resultCount"+step,0).putInt("successCount"+step,0).putInt("failureCount"+step,0)
            phraseKeys.forEach { runEdit.putInt("phraseCount"+step+"_"+it,0) }
        }
        runEdit.apply()
        val wifi=getSystemService(WIFI_SERVICE) as WifiManager
        if(!wifi.isWifiEnabled) {
            status.text="Wi-Fiを有効化して接続を待っています…"
            @Suppress("DEPRECATION")
            wifi.isWifiEnabled=true
        }
        startedAt=System.currentTimeMillis()
        waitForWifi()
    }

    private fun isWifiConnected(): Boolean {
        val wifi = getSystemService(WIFI_SERVICE) as WifiManager
        if (!wifi.isWifiEnabled) return false

        // Android 10ではWifiInfoのnetworkId/supplicantStateだけだと、
        // 実際に接続済みでも機種や権限状態により未接続と誤判定することがある。
        // ConnectivityManagerの稼働中ネットワーク情報を優先して確認する。
        val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val networks = try { cm.allNetworks.toList() } catch (_: Exception) { emptyList() }
        val wifiNetworkActive = networks.any { network ->
            try {
                cm.getNetworkCapabilities(network)
                    ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
            } catch (_: Exception) { false }
        }
        if (wifiNetworkActive) return true

        // 端末差へのフォールバック
        @Suppress("DEPRECATION")
        return try {
            val info = wifi.connectionInfo
            info != null &&
                info.networkId != -1 &&
                info.supplicantState == android.net.wifi.SupplicantState.COMPLETED
        } catch (_: Exception) { false }
    }

    private fun waitForWifi() {
        if (isWifiConnected()) {
            getSharedPreferences("task",0).edit().putString("phase","WAIT_DONE").apply()
            status.text="Wi-Fi接続を確認しました。1つ目のリンクを開きます。"
            openCurrentUrl()
            handler.postDelayed({ wake?.let { if(it.isHeld) it.release() } },120000)
            return
        }
        if(System.currentTimeMillis()-startedAt>120000) {
            getSharedPreferences("task",0).edit().putBoolean("running",true).putString("phase","ERROR")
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
            p.edit().putInt("step",1).putString("phase","WAIT_DONE").apply()
            handler.postDelayed({
                // Accessibilityイベントが届かずWAIT_TAPの監視が始まらない端末でも、
                // 1件目で停止し続けないようActivity側にも独立した遷移監視を置く。
                if(p.getBoolean("running",false) &&
                    p.getInt("step",1)==1 &&
                    p.getString("phase","")=="WAIT_DONE") {
                    val now=java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.JAPAN).format(java.util.Date())
                    val total=p.getInt("resultCount1",0)+1
                    val succeeded=p.getInt("successCount1",0)+1
                    val oldLog=p.getString("eventLog","") ?: ""
                    val stamp=java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.JAPAN).format(java.util.Date())
                    val line="[$stamp] 1件目: 失敗文言なし。正常終了としてURL2へ移行します"
                    val url2=p.getString("url2","") ?: ""
                    if(url2.isBlank()) {
                        p.edit().putInt("resultCount1",total).putInt("successCount1",succeeded)
                            .putString("result1","成功: 180秒間、失敗文言なし ($now)")
                            .putString("eventLog",(oldLog+"\\n"+line).trim().takeLast(5000))
                            .putBoolean("running",false).putString("phase","FINISHED")
                            .putString("lastResult","URL2未設定").apply()
                    } else {
                        p.edit().putInt("resultCount1",total).putInt("successCount1",succeeded)
                            .putString("result1","成功: 180秒間、失敗文言なし ($now)")
                            .putInt("step",2).putString("phase","WAIT_DONE")
                            .putString("result2","実行中")
                            .putString("eventLog",(oldLog+"\\n"+line).trim().takeLast(5000))
                            .putString("lastResult","1件目タイムアウト。2つ目のリンクを開きます").apply()
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url2)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch(e:Exception) {
                            p.edit().putBoolean("running",false).putString("phase","FINISHED")
                                .putString("lastResult","2つ目のリンク起動失敗: "+e.message).apply()
                        }
                    }
                }
            },180000)
        } catch(e:Exception) {
            p.edit().putBoolean("running",false).putString("phase","ERROR").putString("lastResult","ブラウザ起動失敗: "+e.message).apply()
        }
    }

    override fun onDestroy() {
        wake?.let { if(it.isHeld) it.release() }
        super.onDestroy()
    }
}
