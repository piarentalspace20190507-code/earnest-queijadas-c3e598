package com.example.autotask

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log

class AutomationAccessibilityService: AccessibilityService() {
    private val handler=Handler(Looper.getMainLooper())
    private var lastActionAt=0L
    private var timeoutKey=""
    private var runWake:PowerManager.WakeLock?=null
    private var screenWake:PowerManager.WakeLock?=null

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i("AutoTask","Accessibility connected")
    }

    override fun onAccessibilityEvent(event:AccessibilityEvent?) {
        val prefs=getSharedPreferences("task",0)
        if(!prefs.getBoolean("running",false)) return
        val phase=prefs.getString("phase","") ?: ""
        if(phase=="ERROR") {
            finishRun(prefs.getString("lastResult","処理失敗") ?: "処理失敗")
            return
        }
        val step=prefs.getInt("step",1)
        if(phase=="WAIT_TAP" || phase=="WAIT_DONE") {
            val key=step.toString()+":"+phase
            if(timeoutKey!=key) {
                timeoutKey=key
                handler.postDelayed({ checkTimeout(step,phase) },180000)
                if(runWake==null || runWake?.isHeld!=true) {
                    val pm=getSystemService(POWER_SERVICE) as PowerManager
                    runWake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AutoTask:Accessibility").also { it.acquire(10*60*1000L) }
                    @Suppress("DEPRECATION")
                    screenWake=pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,"AutoTask:Screen").also { it.acquire(10*60*1000L) }
                }
            }
        }
        val tapKey=if(step==1) "tap1" else "tap2"
        val doneKey=if(step==1) "done1" else "done2"
        val target=prefs.getString(if(phase=="WAIT_TAP") tapKey else doneKey,"") ?: ""
        if(target.isBlank()) return
        val root=rootInActiveWindow ?: return
        val node=findText(root,target) ?: return
        if(phase=="WAIT_TAP") {
            if(System.currentTimeMillis()-lastActionAt<1800) return
            lastActionAt=System.currentTimeMillis()
            val clicked=clickNode(node)
            if(clicked) {
                prefs.edit().putString("phase","WAIT_DONE").apply()
                Log.i("AutoTask","Tapped target text for step $step")
                handler.postDelayed({ checkTimeout(step,"WAIT_DONE") },180000)
            }
        } else if(phase=="WAIT_DONE") {
            prefs.edit().putString("phase","STEP_DONE").apply()
            Log.i("AutoTask","Completion text detected for step $step")
            if(step==1) {
                // 1件目の完了後、TikTok Liteをバックグラウンド終了してから2件目へ進む。
                prefs.edit().putString("phase","CLEANUP_TIKTOK").apply()
                handler.postDelayed({ stopTikTokAndOpenSecond() },500)
            } else finishRun("2件とも完了文言を検出")
        }
    }

    private fun findText(node:AccessibilityNodeInfo, text:String):AccessibilityNodeInfo? {
        val found=node.findAccessibilityNodeInfosByText(text)
        if(found.isNotEmpty()) return found.first()
        for(i in 0 until node.childCount) {
            val child=node.getChild(i) ?: continue
            val result=findText(child,text)
            if(result!=null) return result
        }
        return null
    }

    private fun clickNode(node:AccessibilityNodeInfo):Boolean {
        var current:AccessibilityNodeInfo?=node
        while(current!=null) {
            if(current.isClickable) return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            current=current.parent
        }
        return false
    }

    private fun stopTikTokAndOpenSecond() {
        val p=getSharedPreferences("task",0)
        if(!p.getBoolean("running",false) || p.getString("phase","")!="CLEANUP_TIKTOK") return

        // まずホームへ戻し、TikTok Liteを前面アプリではなくバックグラウンドにする。
        performGlobalAction(GLOBAL_ACTION_HOME)
        handler.postDelayed({
            try {
                val pm=getSystemService(POWER_SERVICE) as PowerManager
                val packageManager=packageManager
                @Suppress("DEPRECATION")
                val apps=packageManager.getInstalledApplications(0)
                val tiktokPackages=apps.filter { app ->
                    val packageName=app.packageName.lowercase()
                    val label=packageManager.getApplicationLabel(app).toString().lowercase()
                    packageName.contains("musically") || label.contains("tiktok")
                }.map { it.packageName }.distinct()

                val activityManager=getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
                tiktokPackages.forEach { packageName ->
                    try {
                        activityManager.killBackgroundProcesses(packageName)
                        Log.i("AutoTask","Requested background process stop: $packageName")
                    } catch(e:Exception) {
                        Log.w("AutoTask","Could not stop $packageName",e)
                    }
                }
            } catch(e:Exception) {
                Log.w("AutoTask","TikTok Lite cleanup failed",e)
            }

            // 終了要求の後に2件目のURLを開く。
            if(p.getBoolean("running",false) && p.getString("phase","")=="CLEANUP_TIKTOK") {
                p.edit().putInt("step",2).putString("phase","OPENING_URL").apply()
                handler.postDelayed({ openUrl(2) },1200)
            }
        },1500)
    }

    private fun openUrl(step:Int) {
        val p=getSharedPreferences("task",0)
        val url=p.getString(if(step==1) "url1" else "url2","") ?: ""
        if(url.isBlank()) { finishRun("URL未設定"); return }
        try {
            startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            p.edit().putString("phase","WAIT_TAP").apply()
            handler.postDelayed({ checkTimeout(step,"WAIT_TAP") },180000)
        } catch(e:Exception) { finishRun("ブラウザ起動失敗: "+e.message) }
    }

    private fun checkTimeout(step:Int, expected:String) {
        val p=getSharedPreferences("task",0)
        if(p.getBoolean("running",false) && p.getInt("step",1)==step && p.getString("phase","")==expected)
            finishRun("タイムアウト: "+step+"件目 / "+expected)
    }

    private fun finishRun(message:String) {
        val p=getSharedPreferences("task",0)
        p.edit().putBoolean("running",false).putString("phase","FINISHED")
            .putString("lastResult",message).putString("finished",System.currentTimeMillis().toString()).apply()
        try {
            val wifi=getSystemService(WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifi.isWifiEnabled=false
        } catch(e:Exception) { Log.w("AutoTask","Wi-Fi off failed",e) }
        performGlobalAction(GLOBAL_ACTION_HOME)
        handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) },1000)
        Log.i("AutoTask","Run finished: $message")
    }

    override fun onInterrupt() {}
}
