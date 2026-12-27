package com.kingzcheung.xime.clipboard

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(AndroidJUnit4::class)
@Config(sdk = [29], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ClipboardGalleryRefreshTest {
    private fun installScreenshot(app: Application, start: Long, onQuery: () -> Unit = {}) {
        shadowOf(app).grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE)
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                               selectionArgs: Array<out String>?, sortOrder: String?) =
                MatrixCursor(projection!!).apply {
                    onQuery()
                    addRow(arrayOf<Any>(1, "image/png", start / 1000, "Screenshot.png", "Screenshots", 40, "Pictures/Screenshots/"))
                }
            override fun getType(uri: Uri) = "image/png"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        }
        provider.attachInfo(app, null)
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
    }

    @Test fun keptScreenshotStaysOnBoardWithoutBecomingAPasteHint() = runTest {
        // 第二十七版「最近图片」固定关：相册截图不再进剪贴板、也不出粘贴提示；
        // 只有明确固定/分组的那张仍按 ID 取回留在板上。
        val app = ApplicationProvider.getApplicationContext<Application>()
        val start = 1_000_000L
        installScreenshot(app, start)
        val prefs = app.getSharedPreferences("clipboard_board", 0)
        val key = "image:${MediaStore.Images.Media.EXTERNAL_CONTENT_URI}/1"
        prefs.edit().putStringSet("group_members", setOf("g1\t$key")).apply()
        val images = ClipboardImages(app, backgroundScope) { start }
        images.setKeyboardVisible(true)
        runCurrent()
        assertEquals(1, images.images.value.size)
        assertNull(images.preview.value)
        prefs.edit().remove("group_members").apply()
        images.refresh()
        runCurrent()
        assertNull(images.preview.value)
        assertEquals(0, images.images.value.size)
        prefs.edit().putStringSet("pins", setOf(key)).apply()
        images.refresh()
        runCurrent()
        assertNull(images.preview.value)
        assertEquals(1, images.images.value.size)
    }

    @Test fun galleryFeedIsNeverQueriedAndNoHintAppears() = runTest {
        // 最近图片固定关后：键盘弹出/收起/手动刷新都不查相册动态、不出截图提示。
        val app = ApplicationProvider.getApplicationContext<Application>()
        var queries = 0
        val start = 1_000_000L
        installScreenshot(app, start) { queries++ }
        val images = ClipboardImages(app, backgroundScope) { start + testScheduler.currentTime }
        runCurrent()
        assertEquals(0, queries)
        images.setKeyboardVisible(true)
        images.setKeyboardVisible(false)
        runCurrent()
        assertEquals(0, queries)
        images.setKeyboardVisible(true)
        runCurrent()
        assertNull(images.preview.value)
        assertEquals(0, queries)
        images.setKeyboardVisible(false)
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()
        assertNull(images.preview.value)
        assertEquals(0, queries)
        images.refresh()
        runCurrent()
        assertEquals(0, queries)
        images.setKeyboardVisible(true)
        runCurrent()
        assertEquals(0, queries)
        assertNull(images.preview.value)
    }
}
