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
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions

class AutomationAccessibilityService: AccessibilityService() {
    private val handler=Handler(Looper.getMainLooper())
    private var lastActionAt=0L
    private var timeoutKey=""
    private val timeoutTasks=mutableMapOf<Int,Runnable>()
    private var runWake:PowerManager.WakeLock?=null
    private var screenWake:PowerManager.WakeLock?=null
    private var monitorTask:Runnable?=null
    private var wifiControlTask:Runnable?=null
    private var wifiPanelOpened=false
    private var internetPanelOpened=false
    private val japaneseOcr by lazy { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) }
    @Volatile private var ocrInFlight=false

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i("AutoTask","Accessibility connected")
    }

    override fun onAccessibilityEvent(event:AccessibilityEvent?) {
        val prefs=getSharedPreferences("task",0)
        if(!prefs.getBoolean("running",false)) return
        val phase=prefs.getString("phase","") ?: ""
        if(phase=="WAIT_WIFI" || phase=="WIFI_OFF") {
            startWifiControl(phase=="WAIT_WIFI")
            return
        }
        if(phase=="WAIT_DONE") {
            event?.packageName?.toString()?.takeIf { it.isNotBlank() }?.let {
                prefs.edit().putString("activePackage",it).apply()
            }
        }
        if(phase=="ERROR") {
            finishRun(prefs.getString("lastResult","処理失敗") ?: "処理失敗")
            return
        }
        val step=prefs.getInt("step",1)
        if(phase=="WAIT_DONE") {
            startWindowMonitor(step)
            val key=step.toString()+":"+phase
            if(timeoutKey!=key) {
                timeoutKey=key
                if(runWake==null || runWake?.isHeld!=true) {
                    val pm=getSystemService(POWER_SERVICE) as PowerManager
                    runWake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AutoTask:Accessibility").also { it.acquire() }
                    @Suppress("DEPRECATION")
                    screenWake=pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,"AutoTask:Screen").also { it.acquire() }
                }
            }
        }
        if(phase=="WAIT_DONE") {
            val successText=findAnySuccess(rootInActiveWindow,event)
            if(successText!=null) { handleRecognizedSuccess(step,successText); return }
            val errorText=findAnyError(rootInActiveWindow,event)
            if(errorText!=null) { handleRecognizedError(step,errorText,event?.packageName?.toString()); return }
        }
        // 完了判定用の入力欄は設けず、固定の失敗文言を監視する。
        // WAIT_DONE中は成功・失敗の確認文言だけを監視する。
        // URL先ではタップ操作を行わず、失敗文言だけを監視する。
        if(phase=="WAIT_DONE") return
    }

    // Accessibilityイベントが発生しない画面でも、表示中のウィンドウを継続走査する。
    private fun startWindowMonitor(step:Int) {
        if(monitorTask!=null) return
        val task=object:Runnable {
            override fun run() {
                val p=getSharedPreferences("task",0)
                if(!p.getBoolean("running",false) || p.getInt("step",1)!=step || p.getString("phase","")!="WAIT_DONE") {
                    monitorTask=null
                    return
                }
                val root=try { rootInActiveWindow } catch(_:Exception) { null }
                captureAndRecognizeDialog(step)
                val success=findAnySuccess(root,null)
                if(success!=null) { monitorTask=null; handleRecognizedSuccess(step,success); return }
                val error=findAnyError(root,null)
                if(error!=null) { monitorTask=null; handleRecognizedError(step,error,p.getString("activePackage","")); return }
                handler.postDelayed(this,500)
            }
        }
        monitorTask=task
        handler.post(task)
    }

    // Android 11/API 30以降はAccessibilityServiceの画面キャプチャを使い、日本語OCRでダイアログを判定する。
    private fun captureAndRecognizeDialog(step:Int) {
        if(Build.VERSION.SDK_INT<30 || ocrInFlight) return
        val p=getSharedPreferences("task",0)
        if(!p.getBoolean("running",false) || p.getInt("step",1)!=step || p.getString("phase","")!="WAIT_DONE") return
        ocrInFlight=true
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object:TakeScreenshotCallback {
                override fun onSuccess(result:ScreenshotResult) {
                    var bitmap:Bitmap?=null
                    try {
                        val wrapped=Bitmap.wrapHardwareBuffer(result.hardwareBuffer,result.colorSpace)
                        bitmap=wrapped?.copy(Bitmap.Config.ARGB_8888,false)
                    } catch(e:Exception) { Log.w("AutoTask","Screenshot conversion failed",e) }
                    finally { result.hardwareBuffer.close() }
                    if(bitmap==null) { ocrInFlight=false; return }
                    val image=InputImage.fromBitmap(bitmap,0)
                    japaneseOcr.process(image)
                        .addOnSuccessListener { visionText ->
                            val recognized=visionText.text.replace(Regex("\\s+"),"")
                            val success=listOf("成功しました","手伝いました").firstOrNull { recognized.contains(it) }
                            val failure=listOf(
                                "このイベントで招待を受けられる1日の上限数に達しました他のイベントに参加して報酬を獲得しよう！",
                                "このイベントで招待を受けられる1日の上限数に達しました",
                                "招待に失敗しました","招待に失敗","招待失敗","不明なエラー","一日一回","あなたのアカウント","参加出来ません"
                            ).firstOrNull { recognized.contains(it.replace(Regex("\\s+"),"")) }
                            val current=getSharedPreferences("task",0)
                            if(current.getBoolean("running",false) && current.getInt("step",1)==step && current.getString("phase","")=="WAIT_DONE") {
                                if(success!=null) {
                                    appendLog("画面OCRで成功文言を検出: "+success)
                                    monitorTask?.let { handler.removeCallbacks(it) }; monitorTask=null
                                    handleRecognizedSuccess(step,success)
                                } else if(failure!=null) {
                                    appendLog("画面OCRで失敗文言を検出: "+failure)
                                    monitorTask?.let { handler.removeCallbacks(it) }; monitorTask=null
                                    handleRecognizedError(step,failure,current.getString("activePackage",""))
                                }
                            }
                        }
                        .addOnFailureListener { e -> Log.w("AutoTask","Japanese OCR failed",e) }
                        .addOnCompleteListener { bitmap.recycle(); ocrInFlight=false }
                }
                override fun onFailure(errorCode:Int) { ocrInFlight=false; Log.w("AutoTask","Screenshot failed: "+errorCode) }
            })
        } catch(e:Exception) { ocrInFlight=false; Log.w("AutoTask","Screenshot request failed",e) }
    }

    private fun collectVisibleText(node:AccessibilityNodeInfo?, out:StringBuilder) {
        if(node==null) return
        try { node.text?.let { out.append(it).append(" ") } } catch(_:Exception) {}
        try { node.contentDescription?.let { out.append(it).append(" ") } } catch(_:Exception) {}
        for(i in 0 until node.childCount) {
            val child=try { node.getChild(i) } catch(_:Exception) { null } ?: continue
            collectVisibleText(child,out)
        }
    }

    private fun findAnySuccess(root:AccessibilityNodeInfo?, event:AccessibilityEvent?):String? {
        val phrases=listOf("成功しました","手伝いました")
        val visible=StringBuilder()
        event?.text?.forEach { visible.append(it).append(" ") }
        try { event?.contentDescription?.let { visible.append(it).append(" ") } } catch(_:Exception) {}
        try { collectVisibleText(event?.source,visible) } catch(_:Exception) {}
        try { collectVisibleText(root,visible) } catch(_:Exception) {}
        val combined=visible.toString().replace(Regex("\\s+")," ")
        val compact=combined.replace(Regex("\\s+"),"")
        return phrases.firstOrNull { combined.contains(it) || compact.contains(it.replace(Regex("\\s+"),"")) }
    }

    private fun handleRecognizedSuccess(step:Int, phrase:String) {
        val p=getSharedPreferences("task",0)
        timeoutTasks[step]?.let { handler.removeCallbacks(it) }
        timeoutTasks.remove(step)
        val key=if(phrase=="成功しました") "success_completed" else "success_helped"
        val countKey="phraseCount"+step+"_"+key
        p.edit().putInt(countKey,p.getInt(countKey,0)+1).apply()
        recordStepResult(step,"成功","成功文言を検出: "+phrase)
        appendLog(step.toString()+"件目: 成功文言を検出: "+phrase)
        if(step==1) advanceToSecond("1件目は成功")
        else finishRun(buildRunSummary())
    }

    private fun findAnyError(root:AccessibilityNodeInfo?, event:AccessibilityEvent?):String? {
        val phrases=listOf(
            "このイベントで招待を受けられる1日の上限数に達しました。他のイベントに参加して、報酬を獲得しよう！",
            "このイベントで招待を受けられる1日の上限数に達しました",
            "招待に失敗しました","招待に失敗","招待失敗","不明なエラー","一日一回","あなたのアカウント","参加出来ません"
        )
        val visible=StringBuilder()
        event?.text?.forEach { visible.append(it).append(" ") }
        try { event?.contentDescription?.let { visible.append(it).append(" ") } } catch(_:Exception) {}
        try { collectVisibleText(event?.source,visible) } catch(_:Exception) {}
        try { collectVisibleText(root,visible) } catch(_:Exception) {}
        val combined=visible.toString().replace(Regex("\\s+")," ")
        val compact=combined.replace(Regex("\\s+"),"")
        return phrases.firstOrNull { combined.contains(it) || compact.contains(it.replace(Regex("\\s+"),"")) }
    }

    private fun handleRecognizedError(step:Int, phrase:String, detectedPackage:String?) {
        val p=getSharedPreferences("task",0)
        val retryKey="retry"+step
        val retries=p.getInt(retryKey,0)
        recordPhraseCount(step, phrase)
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
            advanceToSecond("失敗文言を検出")
        } else finishRun(buildRunSummary())
    }

    private fun recordStepResult(step:Int,status:String,detail:String) {
        val p=getSharedPreferences("task",0)
        val now=java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.JAPAN).format(java.util.Date())
        val edit=p.edit()
        val totalKey="resultCount"+step
        edit.putInt(totalKey,p.getInt(totalKey,0)+1)
        val statusKey=if(status=="成功") "successCount"+step else "failureCount"+step
        edit.putInt(statusKey,p.getInt(statusKey,0)+1)
        edit.putString("result"+step,status+": "+detail+" ("+now+")").apply()
    }

    private fun phraseKey(phrase:String):String = when(phrase) {
        "成功しました" -> "success_phrase_completed"
        "手伝いました" -> "success_phrase_helped"
        "招待に失敗しました" -> "invite_failed_full"
        "招待に失敗" -> "invite_failed"
        "招待失敗" -> "invite_failure"
        "不明なエラー" -> "unknown_error"
        "一日一回" -> "once_per_day"
        "あなたのアカウント" -> "your_account"
        "参加出来ません" -> "cannot_join"
        "このイベントで招待を受けられる1日の上限数に達しました。他のイベントに参加して、報酬を獲得しよう！" -> "daily_invite_limit"
        "このイベントで招待を受けられる1日の上限数に達しました" -> "daily_invite_limit"
        else -> "other"
    }

    private fun recordPhraseCount(step:Int, phrase:String) {
        val p=getSharedPreferences("task",0)
        val key="phraseCount"+step+"_"+phraseKey(phrase)
        p.edit().putInt(key,p.getInt(key,0)+1).apply()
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
        fun urlSummary(step:Int):String {
            val phrases=listOf(
                "成功しました" to "success_phrase_completed",
                "手伝いました" to "success_phrase_helped",
                "招待に失敗しました" to "invite_failed_full",
                "招待に失敗" to "invite_failed",
                "招待失敗" to "invite_failure",
                "不明なエラー" to "unknown_error",
                "一日一回" to "once_per_day",
                "あなたのアカウント" to "your_account",
                "参加出来ません" to "cannot_join",
                "このイベントで招待を受けられる1日の上限数に達しました。他のイベントに参加して、報酬を獲得しよう！" to "daily_invite_limit"
            )
            val successDetails=listOf("成功しました" to "success_completed","手伝いました" to "success_helped").mapNotNull { (label,key) ->
                val count=p.getInt("phraseCount"+step+"_"+key,0)
                if(count>0) label+" "+count+"件" else null
            }
            val details=phrases.mapNotNull { (label,key) ->
                val count=p.getInt("phraseCount"+step+"_"+key,0)
                if(count>0) label+" "+count+"件" else null
            }
            return "URL"+step+" 結果"+p.getInt("resultCount"+step,0)+"件（成功"+
                p.getInt("successCount"+step,0)+"／失敗"+p.getInt("failureCount"+step,0)+"／判定不能"+p.getInt("indeterminateCount"+step,0)+"）"+
                if(details.isEmpty() && successDetails.isEmpty()) "・確認文言なし" else
                    (if(successDetails.isEmpty()) "" else "・成功: "+successDetails.joinToString("、"))+
                    (if(details.isEmpty()) "" else "・失敗: "+details.joinToString("、"))
        }
        return urlSummary(1)+" / "+urlSummary(2)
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

    private fun findAnyText(root:AccessibilityNodeInfo?, vararg phrases:String):AccessibilityNodeInfo? {
        if(root==null) return null
        for(phrase in phrases) {
            val node=findText(root,phrase)
            if(node!=null) return node
        }
        return null
    }

    private fun advanceToSecond(reason:String) {
        monitorTask?.let { handler.removeCallbacks(it) }; monitorTask=null
        val p=getSharedPreferences("task",0)
        if(!p.getBoolean("running",false) || p.getInt("step",1)!=1) return
        timeoutTasks[1]?.let { handler.removeCallbacks(it) }
        timeoutTasks.remove(1)
        p.edit().putInt("step",2).putString("phase","OPENING_URL").apply()
        appendLog(reason+"。URL2への移行を開始します")
        handler.postDelayed({
            if(p.getBoolean("running",false) && p.getInt("step",1)==2 &&
                p.getString("phase","")=="OPENING_URL") openUrl(2)
        },800)
    }

    private fun openUrl(step:Int) {
        val p=getSharedPreferences("task",0)
        val url=p.getString(if(step==1) "url1" else "url2","") ?: ""
        if(url.isBlank()) { finishRun("URL未設定"); return }
        try {
            startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            p.edit().putString("phase","WAIT_DONE").apply()
            appendLog(step.toString()+"件目のURLを開きました")
        } catch(e:Exception) {
            recordStepResult(step,"失敗","ブラウザ起動失敗: "+e.message)
            if(step==1) advanceToSecond("1件目のリンクを開けませんでした")
            else finishRun(buildRunSummary())
        }
    }

    // 成功・失敗文言が表示されるまで待機し、時間切れでは終了しない。
    private fun scheduleTimeout(step:Int, expected:String) {
        timeoutTasks[step]?.let { handler.removeCallbacks(it) }
        timeoutTasks.remove(step)
    }
    private fun checkTimeout(step:Int, expected:String) {
        val p=getSharedPreferences("task",0)
        if(!p.getBoolean("running",false) || p.getInt("step",1)!=step || p.getString("phase","")!=expected) return

        if(expected=="WAIT_DONE") {
            val totalKey="resultCount"+step
            val unknownKey="indeterminateCount"+step
            val now=java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.JAPAN).format(java.util.Date())
            p.edit().putInt(totalKey,p.getInt(totalKey,0)+1)
                .putInt(unknownKey,p.getInt(unknownKey,0)+1)
                .putString("result"+step,"判定不能: 180秒間、成功・失敗文言なし ("+now+")").apply()
            appendLog(step.toString()+"件目: 判定不能。成功・失敗文言が確認できないため次へ進みます")
            if(step==1) advanceToSecond("1件目は判定不能")
            else finishRun(buildRunSummary())
            return
        }

        val detail="判定不能: タイムアウト ("+expected+")"
        val key="indeterminateCount"+step
        p.edit().putInt("resultCount"+step,p.getInt("resultCount"+step,0)+1)
            .putInt(key,p.getInt(key,0)+1).putString("result"+step,detail).apply()
        appendLog(step.toString()+"件目: "+detail)
        if(step==1) advanceToSecond("1件目は判定不能")
        else finishRun(buildRunSummary())
    }

    private fun finishRun(message:String) {
        monitorTask?.let { handler.removeCallbacks(it) }; monitorTask=null
        timeoutTasks.values.forEach { handler.removeCallbacks(it) }
        timeoutTasks.clear()
        val p=getSharedPreferences("task",0)
        if (p.getString("phase","")=="CLEANUP_RECENTS" || p.getString("phase","")=="FINISHED") return
        p.edit().putString("phase","CLEANUP_RECENTS").putString("pendingFinishMessage",message).apply()
        appendLog("2件目の処理完了。TikTok Liteのタスクを閉じます")
        // TikTok Liteだけが前面にある状態で最近使ったアプリ一覧を開く。
        performGlobalAction(GLOBAL_ACTION_RECENTS)
        handler.postDelayed({ swipeAwayTikTokTask() },900)
    }

    private fun swipeAwayTikTokTask() {
        val p=getSharedPreferences("task",0)
        if (p.getString("phase","")!="CLEANUP_RECENTS") return
        val dm=resources.displayMetrics
        val x=dm.widthPixels/2f
        val startY=dm.heightPixels*0.72f
        val endY=dm.heightPixels*0.12f
        val path=android.graphics.Path().apply { moveTo(x,startY); lineTo(x,endY) }
        val gesture=android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path,0,420))
            .build()
        val dispatched=dispatchGesture(gesture,object:GestureResultCallback() {
            override fun onCompleted(gestureDescription:android.accessibilityservice.GestureDescription?) {
                handler.postDelayed({ completeRunCleanup() },700)
            }
            override fun onCancelled(gestureDescription:android.accessibilityservice.GestureDescription?) {
                appendLog("タスク終了スワイプがキャンセルされました。ホームへ戻ります")
                handler.postDelayed({ completeRunCleanup() },300)
            }
        },null)
        if(!dispatched) {
            appendLog("タスク終了スワイプを開始できませんでした。ホームへ戻ります")
            handler.postDelayed({ completeRunCleanup() },300)
        }
    }

    private fun completeRunCleanup() {
        val p=getSharedPreferences("task",0)
        if (p.getString("phase","")!="CLEANUP_RECENTS") return
        performGlobalAction(GLOBAL_ACTION_HOME)
        val message=p.getString("pendingFinishMessage","実行終了") ?: "実行終了"
        appendLog("TikTok Liteのタスク終了操作を完了しました")
        p.edit().putString("phase","WIFI_OFF").apply()
        startWifiControl(false)
    }

    private fun finalizeRunAfterWifiOff() {
        val p=getSharedPreferences("task",0)
        if (p.getString("phase","")!="WIFI_OFF") return
        val message=p.getString("pendingFinishMessage","実行終了") ?: "実行終了"
        p.edit().putBoolean("running",false).putString("phase","FINISHED")
            .putString("lastResult",message).putString("finished",System.currentTimeMillis().toString()).apply()
        appendLog("Wi-FiをOFFにして実行終了: "+message)
        Log.i("AutoTask","Run finished: $message")
    }

    // Wi-FiはAndroid標準のクイック設定UIから操作する。状態確認はWifiManagerで行い、
    // 表示中のスイッチ／タイルだけをAccessibility経由で押す（座標タップはしない）。
    private fun startWifiControl(enable:Boolean) {
        if(wifiControlTask!=null) return
        wifiPanelOpened=false
        internetPanelOpened=false
        val task=object:Runnable {
            override fun run() {
                val p=getSharedPreferences("task",0)
                val expected=if(enable) "WAIT_WIFI" else "WIFI_OFF"
                if(!p.getBoolean("running",false) || p.getString("phase","")!=expected) {
                    wifiControlTask=null
                    return
                }
                val wifi=try { applicationContext.getSystemService(WIFI_SERVICE) as WifiManager } catch(_:Exception) { null }
                if(wifi==null) {
                    appendLog("Wi-Fi状態を取得できません")
                    wifiControlTask=null
                    return
                }
                if(wifi.isWifiEnabled==enable) {
                    wifiControlTask=null
                    if(wifiPanelOpened) performGlobalAction(GLOBAL_ACTION_BACK)
                    if(!enable) finalizeRunAfterWifiOff()
                    else appendLog("Wi-FiがONです。接続を待ちます")
                    return
                }
                val root=try { rootInActiveWindow } catch(_:Exception) { null }
                val wifiNode=findWifiControlNode(root)
                if(wifiNode!=null) {
                    if(clickNode(wifiNode)) {
                        appendLog(if(enable) "クイック設定からWi-FiをONにします" else "クイック設定からWi-FiをOFFにします")
                    }
                } else {
                    val internet=findAnyText(root,"インターネット","Internet")
                    if(internet!=null && !internetPanelOpened) {
                        if(clickNode(internet)) internetPanelOpened=true
                    } else if(!wifiPanelOpened) {
                        performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                        wifiPanelOpened=true
                    }
                }
                handler.postDelayed(this,900)
            }
        }
        wifiControlTask=task
        handler.post(task)
    }

    private fun findWifiControlNode(root:AccessibilityNodeInfo?):AccessibilityNodeInfo? {
        if(root==null) return null
        val label=((root.text?.toString() ?: "")+" "+(root.contentDescription?.toString() ?: ""))
            .replace("‑","-").lowercase()
        if(label.contains("wi-fi") || label.contains("wifi") || label.contains("ワイファイ")) {
            var node:AccessibilityNodeInfo?=root
            while(node!=null) {
                val cls=node.className?.toString() ?: ""
                if(node.isClickable || cls.contains("Switch",true) || cls.contains("Toggle",true)) return node
                node=node.parent
            }
        }
        for(i in 0 until root.childCount) {
            val child=try { root.getChild(i) } catch(_:Exception) { null } ?: continue
            val found=findWifiControlNode(child)
            if(found!=null) return found
        }
        return null
    }

    override fun onInterrupt() {}
}
