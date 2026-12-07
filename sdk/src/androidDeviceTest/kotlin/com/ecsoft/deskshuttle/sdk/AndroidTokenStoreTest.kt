package com.ecsoft.deskshuttle.sdk

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 기기 토큰은 백업 제외 폴더에, 0.1.0 의 SharedPreferences 토큰은 옮기고 지운다 */
@RunWith(AndroidJUnit4::class)
class AndroidTokenStoreTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file get() = File(ctx.noBackupFilesDir, "deskshuttle_device_token")
    private val prefs get() = ctx.getSharedPreferences(AndroidTokenStore.FILE, Context.MODE_PRIVATE)

    @Before fun clean() {
        file.delete()
        prefs.edit().clear().commit()
    }

    @Test fun savesInNoBackupDir() {
        val s = AndroidTokenStore(ctx)
        assertNull(s.load())
        s.save("ds_ut_abc")
        assertEquals("ds_ut_abc", s.load())
        assertTrue(file.isFile)
        assertTrue(file.canonicalPath.startsWith(ctx.noBackupFilesDir.canonicalPath))
        assertEquals("ds_ut_abc", AndroidTokenStore(ctx).load())   // 새로 만들어도 그대로
        s.save(null)
        assertNull(s.load())
        assertFalse(file.exists())
    }

    @Test fun migratesOldPrefs() {
        prefs.edit().putString("device_token", "ds_ut_old").commit()
        val s = AndroidTokenStore(ctx)
        assertEquals("ds_ut_old", s.load())
        assertTrue(file.isFile)
        assertNull(ctx.getSharedPreferences(AndroidTokenStore.FILE, Context.MODE_PRIVATE).getString("device_token", null))
    }

    @Test fun newTokenWinsOverOldPrefs() {
        AndroidTokenStore(ctx).save("ds_ut_new")
        prefs.edit().putString("device_token", "ds_ut_old").commit()
        assertEquals("ds_ut_new", AndroidTokenStore(ctx).load())
    }
}
