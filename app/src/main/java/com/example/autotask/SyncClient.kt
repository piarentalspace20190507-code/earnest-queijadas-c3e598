package com.example.autotask

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object SyncClient {
    data class Result(val ok:Boolean, val message:String)

    fun sync(context:Context, callback:(Result)->Unit) {
        Thread {
            val result = try { syncBlocking(context.applicationContext) }
                catch (e:Exception) { Result(false, e.message ?: "同期に失敗しました") }
            android.os.Handler(android.os.Looper.getMainLooper()).post { callback(result) }
        }.start()
    }

    fun syncBlocking(context:Context):Result {
        val p=context.getSharedPreferences("task",Context.MODE_PRIVATE)
        val endpoint=p.getString("syncEndpoint","")?.trim().orEmpty()
        val key=p.getString("syncKey","")?.trim().orEmpty()
        val role=p.getString("syncRole","master") ?: "master"
        if(endpoint.isBlank() || key.isBlank()) return Result(false,"同期先URLとグループキーを設定してください")
        if(!endpoint.startsWith("https://")) return Result(false,"同期先URLはHTTPSである必要があります")
        val body=JSONObject().put("key",key)
            .put("action",if(role=="master") "set" else "get")
        if(role=="master") {
            val u1=p.getString("url1","")?.trim().orEmpty()
            val u2=p.getString("url2","")?.trim().orEmpty()
            if(u1.isBlank() || u2.isBlank()) return Result(false,"親機のURLが未設定です")
            body.put("url1",u1).put("url2",u2)
        }
        val conn=(URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod="POST"
            connectTimeout=8000
            readTimeout=8000
            doOutput=true
            setRequestProperty("Content-Type","application/json; charset=utf-8")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code=conn.responseCode
            val stream=if(code in 200..299) conn.inputStream else conn.errorStream
            val response=stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if(code !in 200..299) return Result(false,"同期サーバー応答エラー ($code)")
            val json=JSONObject(response)
            if(!json.optBoolean("ok",false)) return Result(false,json.optString("error","同期に失敗しました"))
            if(role!="master") {
                val u1=json.optString("url1","")
                val u2=json.optString("url2","")
                if(!u1.startsWith("http") || !u2.startsWith("http")) return Result(false,"親機のURL設定が不完全です")
                p.edit().putString("url1",u1).putString("url2",u2)
                    .putLong("syncRevision",json.optLong("revision",0L))
                    .putString("lastSyncAt",System.currentTimeMillis().toString()).apply()
            } else {
                p.edit().putLong("syncRevision",json.optLong("revision",0L))
                    .putString("lastSyncAt",System.currentTimeMillis().toString()).apply()
            }
            return Result(true,if(role=="master") "親機のURLをクラウドへ保存しました" else "親機のURLを同期しました")
        } finally { conn.disconnect() }
    }
}
