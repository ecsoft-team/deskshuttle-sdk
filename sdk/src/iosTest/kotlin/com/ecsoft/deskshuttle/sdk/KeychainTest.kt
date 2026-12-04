package com.ecsoft.deskshuttle.sdk

import platform.Security.errSecNotAvailable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeychainTest {
    @Test fun savesLoadsAndForgets() {
        val store = KeychainTokenStore(service = "com.ecsoft.deskshuttle.test", account = "t1")
        store.save(null)
        assertNull(store.load())
        store.save("ds_ut_한글_token")
        // 앱 없이 도는 시험 실행 파일에는 키체인이 없다 (errSecNotAvailable) — 그때는 메모리 사본만 확인
        if (store.lastStatus == errSecNotAvailable) println("keychain not available in this test host — memory copy only")
        assertEquals("ds_ut_한글_token", store.load())
        store.save("ds_ut_second")
        assertEquals("ds_ut_second", store.load())
        store.save(null)
        assertNull(store.load())
    }
}
