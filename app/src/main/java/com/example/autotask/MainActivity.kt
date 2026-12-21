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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }

        fun field(hint: String, key: String): EditText {
            val e = EditText(this).apply {
                this.hint = hint
                setText(p.getString(key, ""))
                setSingleLine(true)
            }
            root.addView(e)
            return e
        }

        root.addView(TextView(this).apply {
            text = "毎日の自動実行設定"
            textSize = 22f
        })

        val url1 = field("1つ目に開くURL", "url1")
        val url2 = field("2つ目に開くURL", "url2")
        val time = field("毎日の実行時刻（HH:mm）", "time")

        root.addView(TextView(this).apply {
            text = "実行結果"
            textSize = 20f
            setPadding(0, 20, 0, 0)
        })
        val status = TextView(this).apply {
            textSize = 14f
            setPadding(0, 12, 0, 12)
        }
        val resultView = TextView(this).apply {
            textSize = 14f
            setPadding(0, 8, 0, 16)
        }
        root.addView(status)
        root.addView(resultView)

        fun refreshResults() {
            status.text = "前回の結果: " + (p.getString("lastResult", "まだ実行していません") ?: "") +
                "\n状態: " + (p.getString("phase", "待機中") ?: "待機中")
            resultView.text = "1つ目: " + (p.getString("result1", "未実行") ?: "未実行") +
                "\n2つ目: " + (p.getString("result2", "未実行") ?: "未実行") +
                "\n\n実行ログ:\n" + (p.getString("eventLog", "まだログはありません") ?: "")
        }
        refreshResults()

        fun validateAndSave(): Boolean {
            val first = url1.text.toString().trim()
            val second = url2.text.toString().trim()
            val runTime = time.text.toString().trim()
            val validTime = Regex("^([01]\\d|2[0-3]):[0-5]\\d$").matches(runTime)
            if (first.isBlank() || second.isBlank() || !validTime) {
                Toast.makeText(this, "2つのURLと実行時刻（HH:mm）を確認してください", Toast.LENGTH_LONG).show()
                return false
            }
            p.edit()
                .putString("url1", first)
                .putString("url2", second)
                .putString("time", runTime)
                // タップ文字列と判定文言はアプリ内の固定値。ユーザー入力は不要。
                .putString("tap1", "TikTok Liteをダウンロード/開く")
                .putString("tap2", "今すぐ参加")
                .remove("done1")
                .remove("done2")
                .apply()
            return true
        }

        root.addView(Button(this).apply {
            text = "設定を保存して毎日予約"
            setOnClickListener {
                if (validateAndSave()) {
                    Scheduler.scheduleNext(this@MainActivity)
                    Toast.makeText(this@MainActivity, "設定を保存し、毎日の予約を登録しました", Toast.LENGTH_LONG).show()
                }
            }
        })

        root.addView(Button(this).apply {
            text = "自動操作サービスの設定を開く"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })

        root.addView(Button(this).apply {
            text = "今すぐテスト実行"
            setOnClickListener {
                if (validateAndSave()) {
                    startActivity(Intent(this@MainActivity, AutomationActivity::class.java))
                }
            }
        })

        root.addView(Button(this).apply {
            text = "実行結果を更新"
            setOnClickListener { refreshResults() }
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }
}
