package com.example.autotask

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.widget.TextView

class AutomationActivity: Activity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        setContentView(TextView(this).apply {
            text="自動実行の準備中\nアクセシビリティサービスの設定と端末ごとの動作確認が必要です。"
            textSize=20f; setPadding(32,32,32,32)
        })
    }
}
