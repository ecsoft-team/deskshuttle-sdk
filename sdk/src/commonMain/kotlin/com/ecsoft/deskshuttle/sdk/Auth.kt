package com.ecsoft.deskshuttle.sdk

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * SDK 가 부르는 사용자 토큰 (ds_ut_…). 두 가지 방법:
 *
 * 1. 개발사 서버가 만들어 줌 — 로그인한 사용자와 이어지고, 메일 주소가 있으면 편집 링크 메일도 간다.
 *    개발사 서버가 비밀 키로 `POST /v1/user-tokens {userId, email}` 를 부르고 그 토큰을 앱에 준다.
 *    ```
 *    DeskShuttle(DeskShuttleConfig(tokens = TokenProvider { refresh -> myApi.deskShuttleToken(refresh) }))
 *    ```
 * 2. 기기 등록 ([DeviceAuth]) — 공개 키(ds_pk_…)만으로. 로그인 없는 앱에. 기기를 바꾸면 이전 요청은 못 본다.
 */
public fun interface TokenProvider {
    /**
     * 지금 쓸 토큰. SDK 는 받은 토큰을 지켜 두고 다시 부르지 않다가, 서버가 거절하면 [refresh] = true 로 한 번 더 부른다
     * (그때는 새로 받아 와야 한다).
     * 토큰이 없으면(로그아웃) 예외를 던진다.
     */
    public suspend fun token(refresh: Boolean): String
}

/** 기기 토큰을 둘 곳: Android `AndroidTokenStore(context)` · iOS `KeychainTokenStore()` · 그 밖 [InMemoryTokenStore] */
public interface TokenStore {
    public fun load(): String?
    public fun save(token: String?)
}

public class InMemoryTokenStore(private var token: String? = null) : TokenStore {
    override fun load(): String? = token
    override fun save(token: String?) { this.token = token }
}

/**
 * 공개 키로 이 기기를 등록해 사용자 토큰을 받는다 (처음 한 번, 그 뒤엔 [store] 에서 꺼냄).
 * 서버가 토큰을 거절하면(지워짐) 다시 등록한다 — 이전 요청은 볼 수 없게 된다.
 */
public class DeviceAuth(
    private val publishableKey: String,
    private val store: TokenStore,
) {
    init {
        require(publishableKey.startsWith("ds_pk_")) { "DeviceAuth needs a publishable key (ds_pk_…), never the secret key" }
    }

    private val lock = Mutex()

    internal suspend fun token(refresh: Boolean, register: suspend (String) -> String): String = lock.withLock {
        if (!refresh) store.load()?.let { return it }
        register(publishableKey).also(store::save)
    }

    /** 이 기기 토큰을 잊는다 (다음 호출 때 새로 등록) */
    public fun forget() { store.save(null) }
}
