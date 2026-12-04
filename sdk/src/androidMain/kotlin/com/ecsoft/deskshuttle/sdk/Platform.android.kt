package com.ecsoft.deskshuttle.sdk

import android.content.Context
import android.content.Intent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.Locale

internal actual fun defaultHttpClient(): HttpClient = HttpClient(OkHttp)

internal actual fun platformName(): String = "android"

public actual fun deviceLanguage(): String = Locale.getDefault().language.ifEmpty { "en" }

/**
 * 기기 토큰을 앱 전용 SharedPreferences 에 둔다 (자동 백업에서 빼려면 앱의 backup 규칙에 [FILE] 을 넣는다 —
 * 다른 기기로 복원되면 그 기기도 같은 요청을 보게 된다).
 */
public class AndroidTokenStore(context: Context) : TokenStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    override fun load(): String? = prefs.getString(KEY, null)
    override fun save(token: String?) { prefs.edit().apply { if (token == null) remove(KEY) else putString(KEY, token) }.apply() }

    public companion object {
        public const val FILE: String = "deskshuttle"
        private const val KEY = "device_token"
    }
}

/** 공유 시트로 편집 링크 보내기 (메신저·메일로 PC 에 넘김). 링크가 없으면 null — [DeskShuttle.link] 로 새로 받기 */
public fun EditTask.shareIntent(chooserTitle: CharSequence? = null): Intent? {
    val text = shareText() ?: return null
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, title)
    return Intent.createChooser(send, chooserTitle)
}
