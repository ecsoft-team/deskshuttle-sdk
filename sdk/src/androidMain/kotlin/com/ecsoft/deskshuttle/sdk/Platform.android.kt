package com.ecsoft.deskshuttle.sdk

import android.content.Context
import android.content.Intent
import android.os.Build
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.File
import java.util.Locale

internal actual fun defaultHttpClient(): HttpClient = HttpClient(OkHttp)

internal actual fun platformName(): String = "android"

public actual fun deviceLanguage(): String = Locale.getDefault().language.ifEmpty { "en" }

/**
 * 기기 토큰을 앱 전용 저장소의 백업 제외 폴더(`noBackupFilesDir`)에 둔다 — 구글 자동 백업·기기 옮기기로 다른 기기에 복원되면
 * 그 기기도 같은 요청을 보게 되므로. 0.1.0 까지 SharedPreferences([FILE]) 에 두던 토큰은 처음 읽을 때 옮기고 지운다.
 */
public class AndroidTokenStore(context: Context) : TokenStore {
    private val app = context.applicationContext
    private val file = File(app.noBackupFilesDir, TOKEN_FILE)
    private var migrated = false

    @Synchronized override fun load(): String? {
        migrate()
        return runCatching { file.takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null } }.getOrNull()
    }

    @Synchronized override fun save(token: String?) {
        migrate()
        if (token == null) file.delete() else write(token)
    }

    private fun write(token: String) {
        val tmp = File(file.parentFile, "$TOKEN_FILE.tmp")
        tmp.writeText(token)
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun migrate() {
        if (migrated) return
        migrated = true
        val prefs = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val old = prefs.getString(KEY, null) ?: return
        if (!file.isFile) runCatching { write(old) }.onFailure { return }   // 못 옮기면 옛 자리에 그대로 둔다
        prefs.edit().remove(KEY).commit()
        if (Build.VERSION.SDK_INT >= 24) app.deleteSharedPreferences(FILE)
    }

    public companion object {
        /** 0.1.0 까지 쓰던 SharedPreferences 이름 (지금은 옮겨 오기만) */
        public const val FILE: String = "deskshuttle"
        private const val KEY = "device_token"
        private const val TOKEN_FILE = "deskshuttle_device_token"
    }
}

/** 공유 시트로 편집 링크 보내기 (메신저·메일로 PC 에 넘김). 링크가 없으면 null — [DeskShuttle.link] 로 새로 받기 */
public fun EditTask.shareIntent(chooserTitle: CharSequence? = null): Intent? {
    val text = shareText() ?: return null
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, title)
    return Intent.createChooser(send, chooserTitle)
}
