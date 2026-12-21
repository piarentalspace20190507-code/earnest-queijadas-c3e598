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
    private val timeoutTasks=mutableMapOf<Int,Runnable>()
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
                scheduleTimeout(step,phase)
                if(runWake==null || runWake?.isHeld!=true) {
                    val pm=getSystemService(POWER_SERVICE) as PowerManager
                    runWake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AutoTask:Accessibility").also { it.acquire(10*60*1000L) }
                    @Suppress("DEPRECATION")
                    screenWake=pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,"AutoTask:Screen").also { it.acquire(10*60*1000L) }
                }
            }
        }
        if(phase=="WAIT_TAP" || phase=="WAIT_DONE") { val errorText=findAnyError(rootInActiveWindow ?: return); if(errorText!=null) { handleRecognizedError(step,errorText); return } }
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
                scheduleTimeout(step,"WAIT_DONE")
            }
        } else if(phase=="WAIT_DONE") {
            timeoutTasks[step]?.let { handler.removeCallbacks(it) }
            timeoutTasks.remove(step)
            prefs.edit().putString("phase","STEP_DONE").apply()
            Log.i("AutoTask","Completion text detected for step $step")
            recordStepResult(step,"成功","完了文言を検出")
            if(step==1) {
                // 1件目の完了後、TikTok Liteをバックグラウンド終了してから2件目へ進む。
                prefs.edit().putString("phase","CLEANUP_TIKTOK").apply()
                handler.postDelayed({ stopTikTokAndOpenSecond() },500)
            } else finishRun(buildRunSummary())
        }
    }

    private fun findAnyError(root:AccessibilityNodeInfo):String? {
        val phrases=listOf("不明なエラー","一日一回","あなたのアカウント","参加出来ません","状態に失敗しました")
        return phrases.firstOrNull { phrase -> findText(root,phrase)!=null }
    }

    private fun handleRecognizedError(step:Int, phrase:String) {
        val p=getSharedPreferences("task",0)
        val retryKey="retry"+step
        val retries=p.getInt(retryKey,0)
        if(phrase=="不明なエラー" && retries<2) {
            val next=retries+1
            p.edit().putInt(retryKey,next).putString("phase","RETRYING").apply()
            appendLog(step.toString()+"件目: 不明なエラー。URLを再度開き直します ("+next+"/2)")
            handler.postDelayed({
                if(p.getBoolean("running",false) && p.getInt("step",1)==step && p.getString("phase","")=="RETRYING") {
                    p.edit().putString("phase","OPENING_URL").apply()
                    openUrl(step)
                }
            },1800)
            return
        }
        timeoutTasks[step]?.let { handler.removeCallbacks(it) }
        timeoutTasks.remove(step)
        val detail=if(phrase=="不明なエラー") "再試行上限到達: "+phrase else "失敗文言を検出: "+phrase
        recordStepResult(step,"失敗",detail)
        appendLog(step.toString()+"件目: "+detail+"。次のURLへ進みます")
        if(step==1) {
            p.edit().putString("phase","CLEANUP_TIKTOK").apply()
            handler.postDelayed({ stopTikTokAndOpenSecond() },500)
        } else finishRun(buildRunSummary())
    }

    private fun recordStepResult(step:Int,status:String,detail:String) {
        val p=getSharedPreferences("task",0)
        val now=java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.JAPAN).format(java.util.Date())
        p.edit().putString("result"+step,status+": "+detail+" ("+now+")").apply()
    }

    private fun appendLog(line:String) {
        val p=getSharedPreferences("task",0)
        val old=p.getString("eventLog","") ?: ""
        val stamp=java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.JAPAN).format(java.util.Date())
        val updated=(old+"\n["+stamp+"] "+line).trim().takeLast(5000)
        p.edit().putString("eventLog",updated).putString("lastEvent",line).apply()
    }

    private fun buildRunSummary():String {
        val p=getSharedPreferences("task",0)
        return "1件目: "+(p.getString("result1","未記録") ?: "未記録")+" / 2件目: "+(p.getString("result2","未記録") ?: "未記録")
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
            appendLog(step.toString()+"件目のURLを開きました")
            scheduleTimeout(step,"WAIT_TAP")
        } catch(e:Exception) {
            recordStepResult(step,"失敗","ブラウザ起動失敗: "+e.message)
            if(step==1) { p.edit().putString("phase","CLEANUP_TIKTOK").apply(); handler.postDelayed({ stopTikTokAndOpenSecond() },500) }
            else finishRun(buildRunSummary())
        }
    }

    private fun scheduleTimeout(step:Int, expected:String) {
        timeoutTasks[step]?.let { handler.removeCallbacks(it) }
        val task=Runnable { timeoutTasks.remove(step); checkTimeout(step,expected) }
        timeoutTasks[step]=task
        handler.postDelayed(task,180000)
    }
    private fun checkTimeout(step:Int, expected:String) {
        val p=getSharedPreferences("task",0)
        if(p.getBoolean("running",false) && p.getInt("step",1)==step && p.getString("phase","")==expected) {
            val detail = "タイムアウト: " + expected
            recordStepResult(step,"失敗",detail)
            appendLog(step.toString()+"件目: "+detail)
            if(step==1) {
                appendLog("1件目の判定時間を超過したため、2件目へ進みます")
                p.edit().putString("phase","CLEANUP_TIKTOK").apply()
                handler.postDelayed({ stopTikTokAndOpenSecond() },500)
            } else {
                finishRun(buildRunSummary())
            }
        }
    }

    private fun finishRun(message:String) {
        val p=getSharedPreferences("task",0)
        timeoutTasks.values.forEach { handler.removeCallbacks(it) }
        timeoutTasks.clear()
        appendLog("実行終了: "+message)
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
