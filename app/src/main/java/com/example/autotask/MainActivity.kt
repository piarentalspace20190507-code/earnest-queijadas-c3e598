package com.example.autotask

import android.app.Activity
import android.os.Bundle
import android.widget.*
import android.content.Context

class MainActivity : Activity() {
    private val p by lazy { getSharedPreferences("task", Context.MODE_PRIVATE) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(24,24,24,24) }
        fun field(hint:String, key:String): EditText {
            val e=EditText(this).apply { this.hint=hint; setText(p.getString(key,"")) }
            root.addView(e); return e
        }
        val url1=field("1つ目のURL","url1")
        val tap1=field("1つ目でタップする文字","tap1")
        val done1=field("1つ目の完了文言","done1")
        val url2=field("2つ目のURL","url2")
        val tap2=field("2つ目でタップする文字","tap2")
        val done2=field("2つ目の完了文言","done2")
        val time=field("毎日の実行時刻 HH:mm","time")
        val save=Button(this).apply { text="設定を保存して予約" }
        root.addView(save)
        save.setOnClickListener {
            p.edit().putString("url1",url1.text.toString()).putString("tap1",tap1.text.toString())
                .putString("done1",done1.text.toString()).putString("url2",url2.text.toString())
                .putString("tap2",tap2.text.toString()).putString("done2",done2.text.toString())
                .putString("time",time.text.toString()).apply()
            try { Scheduler.scheduleNext(this); Toast.makeText(this,"設定を保存しました",Toast.LENGTH_LONG).show() }
            catch(e:Exception){ Toast.makeText(this,"時刻は HH:mm 形式で入力してください",Toast.LENGTH_LONG).show() }
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }
}
