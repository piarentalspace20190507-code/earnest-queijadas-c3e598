package com.example.autotask

import android.app.Activity
import android.os.Bundle
import android.widget.*
import android.content.Context
import android.content.Intent
import android.provider.Settings

class MainActivity : Activity() {
    private val p by lazy { getSharedPreferences("task", Context.MODE_PRIVATE) }
    private val syncEndpoint = "https://script.google.com/macros/s/AKfycby8048xOAhAovC_ib5utIXr-KXjli5vQ6sSwKRZ38JVAr2HkwCLj6mk4AUbRIjF8LTURQ/exec"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(24,24,24,24) }
        fun field(hint:String,key:String):EditText {
            val e=EditText(this).apply { this.hint=hint; setText(p.getString(key,"")); setSingleLine(true) }
            root.addView(e); return e
        }
        root.addView(TextView(this).apply { text="毎日の自動実行設定"; textSize=22f })
        root.addView(TextView(this).apply { text="端末の役割"; textSize=16f; setPadding(0,16,0,4) })
        val role=Spinner(this)
        role.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("親機（URLを管理）","子機（URLを自動同期）"))
        role.setSelection(if(p.getString("syncRole","master")=="child") 1 else 0)
        root.addView(role)

        val key=field("同期グループキー（親機・子機で共通）","syncKey")
        val url1=field("1つ目に開くURL（親機で編集）","url1")
        val url2=field("2つ目に開くURL（親機で編集）","url2")
        val time=field("この端末の毎日の実行時刻（HH:mm）","time")
        val syncStatus=TextView(this).apply { textSize=13f; setPadding(0,8,0,8) }
        root.addView(syncStatus)
        fun isMaster()=role.selectedItemPosition==0
        fun updateRole() {
            url1.visibility=if(isMaster()) android.view.View.VISIBLE else android.view.View.GONE
            url2.visibility=if(isMaster()) android.view.View.VISIBLE else android.view.View.GONE
            syncStatus.text=if(isMaster()) "親機：URLを編集して子機へ配信します" else "子機：URL入力は不要です。親機のURLを自動受信します。実行時刻はこの端末だけの設定です"
        }
        role.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:android.view.View?,position:Int,id:Long) { updateRole() }
        }
        updateRole()

        fun saveLocal():Boolean {
            val runTime=time.text.toString().trim()
            if(!Regex("^([01]\\d|2[0-3]):[0-5]\\d$").matches(runTime)) {
                Toast.makeText(this,"実行時刻はHH:mmで入力してください",Toast.LENGTH_LONG).show(); return false
            }
            val groupKey=key.text.toString().trim()
            if(groupKey.isBlank()) {
                Toast.makeText(this,"同期グループキーを入力してください",Toast.LENGTH_LONG).show(); return false
            }
            if(isMaster() && (url1.text.toString().trim().isBlank() || url2.text.toString().trim().isBlank())) {
                Toast.makeText(this,"親機の2つのURLを入力してください",Toast.LENGTH_LONG).show(); return false
            }
            p.edit().putString("syncRole",if(isMaster()) "master" else "child")
                .putString("syncEndpoint",syncEndpoint).putString("syncKey",groupKey).putString("time",runTime)
                .putString("tap1","TikTok Liteをダウンロード/開く").putString("tap2","今すぐ参加")
                .apply()
            if(isMaster()) p.edit().putString("url1",url1.text.toString().trim()).putString("url2",url2.text.toString().trim()).apply()
            return true
        }

        root.addView(Button(this).apply {
            text="設定を保存して同期"
            setOnClickListener {
                if(!saveLocal()) return@setOnClickListener
                SyncClient.sync(this@MainActivity) { result ->
                    syncStatus.text=result.message
                    if(result.ok) {
                        Scheduler.scheduleNext(this@MainActivity)
                        Toast.makeText(this@MainActivity,result.message+"。毎日の予約を登録しました",Toast.LENGTH_LONG).show()
                    } else Toast.makeText(this@MainActivity,result.message,Toast.LENGTH_LONG).show()
                }
            }
        })
        root.addView(Button(this).apply {
            text="今すぐ同期"
            setOnClickListener {
                if(!saveLocal()) return@setOnClickListener
                SyncClient.sync(this@MainActivity) { result ->
                    syncStatus.text=result.message
                    Toast.makeText(this@MainActivity,result.message,Toast.LENGTH_LONG).show()
                }
            }
        })

        val status=TextView(this).apply { textSize=14f; setPadding(0,20,0,8) }
        val resultView=TextView(this).apply { textSize=13f; setPadding(0,8,0,16) }
        root.addView(TextView(this).apply { text="実行結果"; textSize=20f })
        root.addView(status); root.addView(resultView)
        fun refreshResults() {
            status.text="前回の結果: "+(p.getString("lastResult","まだ実行していません")?:"")+
                "\n状態: "+(p.getString("phase","待機中")?:"待機中")+
                "\n最終同期: "+(p.getString("lastSyncAt","未同期")?:"未同期")
            fun urlCounts(step:Int):String {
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
                val successPhrases=listOf("成功しました" to "success_completed","手伝いました" to "success_helped")
                val successBreakdown=successPhrases.mapNotNull { (label,key) ->
                    val count=p.getInt("phraseCount"+step+"_"+key,0)
                    if(count>0) "・"+label+": "+count+"件" else null
                }
                val breakdown=phrases.mapNotNull { (label,key) ->
                    val count=p.getInt("phraseCount"+step+"_"+key,0)
                    if(count>0) "・"+label+": "+count+"件" else null
                }
                return "URL"+step+" 結果数: "+p.getInt("resultCount"+step,0)+"件（成功"+
                    p.getInt("successCount"+step,0)+"件／失敗"+p.getInt("failureCount"+step,0)+"件／判定不能"+p.getInt("indeterminateCount"+step,0)+"件）"+
                    "\n成功文言: "+if(successBreakdown.isEmpty()) "まだ検出なし" else "\n"+successBreakdown.joinToString("\n")+
                "\n失敗文言: "+if(breakdown.isEmpty()) "まだ検出なし" else "\n"+breakdown.joinToString("\n")
            }
            resultView.text="【1つ目のURL】\n"+(p.getString("result1","未実行")?:"未実行")+"\n"+urlCounts(1)+
                "\n\n【2つ目のURL】\n"+(p.getString("result2","未実行")?:"未実行")+"\n"+urlCounts(2)+
                "\n\n【最終集計】\n"+urlCounts(1)+"\n"+urlCounts(2)+
                "\n\n実行ログ:\n"+(p.getString("eventLog","まだログはありません")?:"")
        }
        refreshResults()
        root.addView(Button(this).apply { text="自動操作サービスの設定を開く"; setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } })
        root.addView(Button(this).apply {
            text="今すぐテスト実行"
            setOnClickListener {
                if(saveLocal()) {
                    if(p.getString("syncRole","master")=="child") {
                        SyncClient.sync(this@MainActivity) { result ->
                            syncStatus.text=result.message
                            if(result.ok) startActivity(Intent(this@MainActivity,AutomationActivity::class.java))
                            else Toast.makeText(this@MainActivity,result.message,Toast.LENGTH_LONG).show()
                        }
                    } else startActivity(Intent(this@MainActivity,AutomationActivity::class.java))
                }
            }
        })
        root.addView(Button(this).apply { text="実行結果を更新"; setOnClickListener { refreshResults() } })
        setContentView(ScrollView(this).apply { addView(root) })

        if(p.getString("syncRole","master")=="child") {
            p.edit().putString("syncEndpoint",syncEndpoint).apply()
            SyncClient.sync(this) { result -> syncStatus.text=result.message }
        }
    }
}
