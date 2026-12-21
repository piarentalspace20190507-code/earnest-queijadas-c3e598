package com.example.autotask

import android.app.Activity
import android.os.Bundle
import android.widget.*
import android.content.Context
import android.content.Intent
import android.provider.Settings

class MainActivity : Activity() {
    private val p by lazy { getSharedPreferences("task", Context.MODE_PRIVATE) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(24,24,24,24) }
        fun field(hint:String, key:String): EditText {
            val e=EditText(this).apply { this.hint=hint; setText(p.getString(key,"")) }
            root.addView(e); return e
        }
        root.addView(TextView(this).apply { text="毎日の自動実行設定"; textSize=22f })
        val url1=field("1つ目のURL","url1")
        val tap1=field("1つ目の画面でタップする文字","tap1")
        val done1=field("1つ目の処理完了を示す文字","done1")
        val url2=field("2つ目のURL","url2")
        val tap2=field("2つ目の画面でタップする文字","tap2")
        val done2=field("2つ目の処理完了を示す文字","done2")
        val time=field("毎日の実行時刻 HH:mm","time")
        root.addView(TextView(this).apply { text="実行結果"; textSize=20f })
        val status=TextView(this).apply { textSize=14f; setPadding(0,12,0,12) }
        val resultView=TextView(this).apply { textSize=14f; setPadding(0,8,0,16) }
        root.addView(status)
        root.addView(resultView)
        fun refreshResults() {
            status.text="前回の結果: "+(p.getString("lastResult","まだ実行していません") ?: "")+
                "\n状態: "+(p.getString("phase","待機中") ?: "待機中")
            resultView.text="1つ目: "+(p.getString("result1","未実行") ?: "未実行")+
                "\n2つ目: "+(p.getString("result2","未実行") ?: "未実行")+
                "\n\n実行ログ:\n"+(p.getString("eventLog","まだログはありません") ?: "")
        }
        refreshResults()
        val save=Button(this).apply { text="設定を保存して毎日予約" }
        root.addView(save)
        save.setOnClickListener {
            p.edit().putString("url1",url1.text.toString().trim()).putString("tap1",tap1.text.toString())
                .putString("done1",done1.text.toString()).putString("url2",url2.text.toString().trim())
                .putString("tap2",tap2.text.toString()).putString("done2",done2.text.toString())
                .putString("time",time.text.toString().trim()).apply()
            try {
                require(url1.text.isNotBlank() && url2.text.isNotBlank())
                require(tap1.text.isNotBlank() && tap2.text.isNotBlank())
                require(done1.text.isNotBlank() && done2.text.isNotBlank())
                Scheduler.scheduleNext(this)
                Toast.makeText(this,"設定を保存し、毎日の予約を登録しました",Toast.LENGTH_LONG).show()
            } catch(e:Exception) {
                Toast.makeText(this,"URL・検出文字・完了文字と時刻（HH:mm）を確認してください",Toast.LENGTH_LONG).show()
            }
        }
        val accessibility=Button(this).apply { text="自動操作サービスの設定を開く" }
        root.addView(accessibility)
        accessibility.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        val test=Button(this).apply { text="今すぐテスト実行" }
        root.addView(test)
        test.setOnClickListener {
            p.edit().putString("url1",url1.text.toString().trim()).putString("tap1",tap1.text.toString())
                .putString("done1",done1.text.toString()).putString("url2",url2.text.toString().trim())
                .putString("tap2",tap2.text.toString()).putString("done2",done2.text.toString()).apply()
            startActivity(Intent(this,AutomationActivity::class.java))
        }
        val refresh=Button(this).apply { text="実行結果を更新" }
        root.addView(refresh)
        refresh.setOnClickListener { refreshResults() }
        setContentView(ScrollView(this).apply { addView(root) })
    }
}
