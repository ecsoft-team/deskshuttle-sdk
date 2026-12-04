package com.ecsoft.deskshuttle.sdk

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSLocale
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.preferredLanguages
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

internal actual fun defaultHttpClient(): HttpClient = HttpClient(Darwin)

internal actual fun platformName(): String = "ios"

/** 설정의 첫 언어 ("ko-KR" → "ko") */
public actual fun deviceLanguage(): String =
    (NSLocale.preferredLanguages.firstOrNull() as? String)?.substringBefore('-')?.lowercase()?.ifEmpty { null } ?: "en"

/**
 * 기기 토큰을 키체인에 둔다 (이 기기에서만 — 백업으로 다른 기기에 옮겨지지 않음).
 * 앱을 지웠다 다시 깔아도 남는다 (키체인 특성).
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
public class KeychainTokenStore(
    private val service: String = "com.ecsoft.deskshuttle",
    private val account: String = "device-token",
) : TokenStore {

    /** 마지막 키체인 쓰기 결과 (OSStatus, 0 = 성공) — 진단용 */
    internal var lastStatus: Int = 0

    /** 키체인에 못 쓴 때(앱 밖 실행 등)에도 이 실행 동안은 같은 토큰을 쓰게 */
    private var cached: String? = null

    override fun load(): String? = readKeychain() ?: cached

    private fun readKeychain(): String? = memScoped {
        val q = query()
        CFDictionaryAddValue(q, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(q, kSecMatchLimit, kSecMatchLimitOne)
        val out = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(q, out.ptr)
        CFRelease(q)
        if (status != errSecSuccess) return null
        val data = CFBridgingRelease(out.value) as? NSData ?: return null
        NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
    }

    override fun save(token: String?) {
        cached = token
        val q = query()
        SecItemDelete(q)
        if (token != null) {
            val data = NSString.create(string = token).dataUsingEncoding(NSUTF8StringEncoding)
            val ref = CFBridgingRetain(data)
            CFDictionaryAddValue(q, kSecValueData, ref)
            CFDictionaryAddValue(q, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
            lastStatus = SecItemAdd(q, null)
            ref?.let(::CFRelease)
        }
        CFRelease(q)
    }

    private fun query(): CFMutableDictionaryRef? {
        val q = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionaryAddValue(q, kSecClass, kSecClassGenericPassword)
        cf(service).let { CFDictionaryAddValue(q, kSecAttrService, it); CFRelease(it) }
        cf(account).let { CFDictionaryAddValue(q, kSecAttrAccount, it); CFRelease(it) }
        return q
    }

    private fun cf(s: String): CFTypeRef? = CFBridgingRetain(NSString.create(string = s))
}
