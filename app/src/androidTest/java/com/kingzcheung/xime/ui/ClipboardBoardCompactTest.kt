package com.kingzcheung.xime.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.clipboard.ClipboardImage
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.clipboard.ClipboardKeyboardNavigation
import com.kingzcheung.xime.clipboard.ClipboardNavigation
import com.kingzcheung.xime.clipboard.LocalClipboardKeyboardNavigation
import com.kingzcheung.xime.settings.FrostedGlassConfig
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.menubar.ClipboardBoardView
import java.io.File
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The board receives the remaining height after the keyboard's main toolbar. */
class ClipboardBoardCompactTest {
    @get:Rule val rule = createComposeRule()
    private val height = mutableStateOf(180)
    private val dark = mutableStateOf(true)
    private val fontScale = mutableStateOf(1f)
    private val manyRecords = mutableStateOf(false)
    private val pinnedText = ClipboardItem(12, "固定文字", timestamp = 200)
    private val newestText = ClipboardItem(10, "最新普通文字", timestamp = 500)
    private val oldestText = ClipboardItem(4, "较早普通文字", timestamp = 1)
    private lateinit var imageFile: File
    private lateinit var image: ClipboardImage
    private val pins = mutableStateOf(emptySet<String>())
    private val pastedText = mutableListOf<String>()
    private val pastedImages = mutableListOf<ClipboardImage>()
    private var closed = 0
    private val keyboard = ClipboardKeyboardNavigation { closed++ }

    @Before fun createImageWithoutUsingClipboardStorage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        imageFile = File.createTempFile("clipboard-compact-fixture-", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint().apply { color = IMAGE_COLOR }
            canvas.drawRect(0f, 0f, 160f, 120f, paint)
            imageFile.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        image = ClipboardImage(Uri.fromFile(imageFile).toString(), "image/png", 100, "紧凑布局测试图片")
        // Deliberately opposite to timestamp order: Set insertion order must not drive placement.
        pins.value = linkedSetOf(imageKey(), "text:${pinnedText.id}")
    }

    @After fun removeOnlyFixtureImage() {
        keyboard.reset()
        if (::imageFile.isInitialized && imageFile.exists()) assertTrue(imageFile.delete())
    }

    @Test fun compactControlsLeaveAtLeastEightyPercentForContentAtBothKeyboardHeights() {
        showBoard()
        // 220/260dp keyboard surfaces leave 180/220dp after the main keyboard toolbar.
        for (boardHeight in listOf(180, 220)) for (isDark in listOf(true, false)) {
            rule.runOnIdle { height.value = boardHeight; dark.value = isDark }
            val board = bounds("clipboard-board")
            val controls = bounds("clipboard-controls")
            val records = bounds("clipboard-records-region")
            assertEquals(360f, board.width, 1f)
            assertEquals(boardHeight.toFloat(), board.height, 1f)
            assertEquals("classification/actions use the expression menu height", 36f, controls.height, 1f)
            assertTrue("content occupies >=80%: height=$boardHeight dark=$isDark",
                records.width * records.height >= board.width * board.height * .8f)
            assertTrue("records cannot be covered by the controls", records.top >= controls.bottom - 1f)
            assertTrue("records must remain inside the keyboard surface", records.bottom <= board.bottom + 1f)
            rule.onNodeWithTag("clipboard-expand").assertDoesNotExist()
            for (tag in listOf("clipboard-filter:ALL", "clipboard-select")) {
                val item = rule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertEquals("$tag belongs to the same row", controls.center.y, item.center.y, 1f)
                assertTrue("$tag must not create another row", item.top >= controls.top - 1f && item.bottom <= controls.bottom + 1f)
            }
            for (title in listOf("剪贴板", "固定", "最近记录")) rule.onNodeWithText(title).assertDoesNotExist()
            rule.onNodeWithContentDescription("返回键盘").assertDoesNotExist()
            // 真列表纯按使用时间：第一行是最新普通文字，收藏不压顶。
            val first = bounds("clipboard-card:text:${newestText.id}")
            assertTrue("no hidden section heading before the first record", first.top - records.top in 0f..8f)
            rule.onNodeWithTag("clipboard-records").performScrollToNode(hasTestTag("clipboard-card:${imageKey()}"))
            rule.onNodeWithTag("clipboard-card:${imageKey()}").assertIsDisplayed()
            awaitLoadedImage()
            val screenshot = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
                "clipboard-compact-$boardHeight-${if (isDark) "dark" else "light"}.png")
            screenshot.outputStream().use { stream ->
                assertTrue(rule.onNodeWithTag("clipboard-board").captureToImage().asAndroidBitmap()
                    .compress(Bitmap.CompressFormat.PNG, 100, stream))
            }
        }
    }

    @Test fun largeFontsKeepFilterTextInsideItsControlWithoutRestoringSectionRows() {
        showBoard()
        for (scale in listOf(1f, 1.3f, 2f)) {
            rule.runOnIdle { fontScale.value = scale }
            val label = rule.onNodeWithText("全部", useUnmergedTree = true).assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot
            val button = bounds("clipboard-filter:ALL")
            val controls = bounds("clipboard-controls")
            assertTrue(label.top >= button.top && label.bottom <= button.bottom)
            assertTrue(label.height >= 18f * scale - 1f)
            assertTrue(button.top >= controls.top && button.bottom <= controls.bottom)
            assertTrue(bounds("clipboard-records-region").top >= controls.bottom)
            for (title in listOf("固定", "最近记录")) rule.onNodeWithText(title).assertDoesNotExist()
        }
    }

    @Test fun horizontalRecordSwipesChangeOneCategoryWithoutPastingOrWrapping() {
        showBoard()
        // 只剩全部/收藏两个标签：左滑进收藏，再左滑到头不回绕；右滑回全部，再右滑不回绕。
        assertFilterSelected("ALL", "全部")
        rule.onNodeWithTag("clipboard-records-region").performTouchInput {
            swipe(Offset(300f, 80f), Offset(80f, 100f), 300)
        }
        assertFilterSelected("FAVORITES", "收藏")
        rule.onNodeWithTag("clipboard-card:text:${pinnedText.id}").assertIsDisplayed()
        rule.onNodeWithTag("clipboard-card:text:${newestText.id}").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-records-region").performTouchInput {
            swipe(Offset(300f, 80f), Offset(80f, 100f), 300)
        }
        assertFilterSelected("FAVORITES", "收藏")
        rule.onNodeWithTag("clipboard-records-region").performTouchInput {
            swipe(Offset(70f, 90f), Offset(290f, 80f), 300)
        }
        assertFilterSelected("ALL", "全部")
        rule.onNodeWithTag("clipboard-records-region").performTouchInput {
            swipe(Offset(70f, 90f), Offset(290f, 90f), 300)
        }
        assertFilterSelected("ALL", "全部")
        rule.runOnIdle { assertTrue(pastedText.isEmpty()); assertTrue(pastedImages.isEmpty()) }
    }

    @Test fun verticalAndDiagonalRecordSwipesScrollInsteadOfSwitchingCategories() {
        manyRecords.value = true
        showBoard()
        rule.onNodeWithTag("clipboard-card:text:160").assertIsDisplayed()
        rule.onNodeWithTag("clipboard-records-region").performTouchInput {
            swipe(Offset(280f, 145f), Offset(250f, 10f), 300)
        }
        assertFilterSelected("ALL", "全部")
        rule.onNodeWithTag("clipboard-card:text:160").assertIsNotDisplayed()
        rule.onNodeWithTag("clipboard-records-region").performTouchInput {
            swipe(Offset(250f, 130f), Offset(170f, 50f), 300)
        }
        assertFilterSelected("ALL", "全部")
        rule.runOnIdle { assertTrue(pastedText.isEmpty()); assertTrue(pastedImages.isEmpty()) }
    }

    @Test fun recordsFollowTimestampOrderAndFavoriteStarStaysInsideRow() {
        showBoard()
        val textTag = "clipboard-card:text:${pinnedText.id}"
        val imageTag = "clipboard-card:${imageKey()}"
        // 真列表一行一条、纯按使用时间：最新普通文字在最前，收藏文字和收藏图片按时间排在后面，不压顶不同排。
        val recent = bounds("clipboard-card:text:${newestText.id}")
        val pinned = bounds(textTag)
        rule.onNodeWithTag("clipboard-records").performScrollToNode(hasTestTag(imageTag))
        val pinnedImage = bounds(imageTag)
        assertTrue("newest record leads by timestamp", recent.top < pinned.top)
        assertTrue("pinned records keep timestamp order, no pin section", pinned.top < pinnedImage.top)
        for (row in listOf(recent, pinned, pinnedImage)) {
            assertEquals("every record is one full-width row", recent.left, row.left, 1f)
            assertEquals("every record is one full-width row", recent.width, row.width, 1f)
            assertEquals("row height is fixed", 52f, row.height, 1f)
        }
        awaitLoadedImage()
        rule.onNodeWithTag(imageTag).performClick()
        rule.runOnIdle { assertEquals(listOf(image), pastedImages) }

        // 收藏只作行首星标：取消收藏星标消失、行高不变；重新收藏星标回来。
        rule.runOnIdle { pins.value = emptySet() }
        rule.onNodeWithTag("clipboard-records").performScrollToNode(hasTestTag(textTag))
        rule.onNodeWithTag("clipboard-pin:text:${pinnedText.id}", useUnmergedTree = true).assertDoesNotExist()
        assertEquals("unpinning keeps the same row", 52f, bounds(textTag).height, 1f)
        rule.runOnIdle { pins.value = setOf("text:${pinnedText.id}") }
        val repinned = bounds(textTag)
        val star = rule.onNodeWithTag("clipboard-pin:text:${pinnedText.id}", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("small star belongs inside the row", star.width <= 18f && star.height <= 18f)
        assertTrue("star belongs at the row start", star.left >= repinned.left &&
            star.left - repinned.left <= 16f && star.top >= repinned.top && star.bottom <= repinned.bottom)
        rule.onNodeWithTag(textTag).performClick()
        rule.runOnIdle { assertEquals(listOf(pinnedText.text), pastedText) }
    }

    @Test fun filteringAndKeyboardConfirmationKeepMixedRecordIdentityAndCloseOnce() {
        keyboard.open()
        showBoard()
        // 纯时间序：焦点落第一行最新普通文字，向下依次是收藏文字、图片。
        rule.onNodeWithTag("clipboard-card:text:${newestText.id}").assertIsFocused()
        rule.runOnIdle {
            keyboard.dispatch(ClipboardNavigation.DOWN)
            keyboard.dispatch(ClipboardNavigation.DOWN)
        }
        rule.onNodeWithTag("clipboard-card:${imageKey()}").assertIsFocused()
        rule.runOnIdle {
            keyboard.dispatch(ClipboardNavigation.CONFIRM)
            keyboard.dispatch(ClipboardNavigation.CONFIRM)
        }
        rule.runOnIdle {
            assertEquals(listOf(image), pastedImages)
            assertTrue(pastedText.isEmpty())
            assertEquals(1, closed)
            assertFalse(keyboard.active)
        }

        // 只剩全部/收藏：没有文字/图片分类标签。刚粘贴的图片置顶进收藏第一行，
        // 普通最新文字不在收藏里；向下到收藏文字确认粘贴。
        rule.runOnIdle { keyboard.open() }
        rule.onNodeWithTag("clipboard-filter:TEXT").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-filter:IMAGE").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-filter:FAVORITES").performScrollTo().performClick()
        assertFilterSelected("FAVORITES", "收藏")
        rule.onNodeWithTag("clipboard-card:text:${newestText.id}").assertDoesNotExist()
        rule.onNodeWithTag("clipboard-card:${imageKey()}").assertIsFocused()
        rule.runOnIdle { keyboard.dispatch(ClipboardNavigation.DOWN) }
        rule.onNodeWithTag("clipboard-card:text:${pinnedText.id}").assertIsFocused().assertIsDisplayed()
        rule.runOnIdle { keyboard.dispatch(ClipboardNavigation.CONFIRM) }
        rule.runOnIdle {
            assertEquals(listOf(pinnedText.text), pastedText)
            assertEquals(2, closed)
        }

        rule.onNodeWithTag("clipboard-filter:ALL").performScrollTo().performClick()
        assertFilterSelected("ALL", "全部")
        rule.onNodeWithTag("clipboard-card:text:${newestText.id}").assertExists()
        rule.onNodeWithTag("clipboard-card:${imageKey()}").assertExists()
    }

    @Test fun imageRowShowsThumbnailAndPastingKeepsTheOriginalImage() {
        showBoard()
        rule.onNodeWithTag("clipboard-records").performScrollToNode(hasTestTag("clipboard-card:${imageKey()}"))
        awaitLoadedImage()
        // 真列表图片行是小缩略图加文字，没有旧网格的纹理覆盖层。
        rule.onNodeWithTag("clipboard-image-hatch:${imageKey()}", useUnmergedTree = true).assertDoesNotExist()
        val bitmap = rule.onNodeWithTag("clipboard-card:${imageKey()}").captureToImage().asAndroidBitmap()
        var thumbnailPixels = 0
        for (y in 4 until bitmap.height - 4) for (x in 4 until minOf(90, bitmap.width - 4)) {
            val pixel = bitmap.getPixel(x, y)
            if (abs(android.graphics.Color.red(pixel) - android.graphics.Color.red(IMAGE_COLOR)) < 12 &&
                abs(android.graphics.Color.green(pixel) - android.graphics.Color.green(IMAGE_COLOR)) < 12 &&
                abs(android.graphics.Color.blue(pixel) - android.graphics.Color.blue(IMAGE_COLOR)) < 12) thumbnailPixels++
        }
        assertTrue("thumbnail shows the image itself: $thumbnailPixels", thumbnailPixels > 400)
        rule.onNodeWithTag("clipboard-card:${imageKey()}").performClick()
        rule.runOnIdle { assertEquals(listOf(image), pastedImages) }
    }

    private fun showBoard() {
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, fontScale.value),
                LocalClipboardKeyboardNavigation provides keyboard,
                LocalKeyboardInputPreferences provides KeyboardInputPreferences(
                    frostedGlass = FrostedGlassConfig.defaults(dark.value, enabled = true)),
            ) {
                MaterialTheme(colorScheme = if (dark.value) darkColorScheme() else lightColorScheme()) {
                    Box(Modifier.requiredSize(360.dp, height.value.dp)) {
                        ClipboardBoardView(
                            textItems = if (manyRecords.value) (1L..60L).map {
                                ClipboardItem(100L + it, "历史记录 $it", timestamp = it)
                            } else listOf(oldestText, newestText, pinnedText), images = listOf(image),
                            initialImages = false, expanded = false, pins = pins.value,
                            photoAccess = false, failure = null, onBack = { fail("board must use the main toolbar's navigation") },
                            onQuickSend = {}, onSelectText = { text, _ -> pastedText += text }, onSelectImage = { pastedImages += it }, onAddQuick = {}, onPinsChange = { pins.value = it }, onRemove = {}, onSystemPaste = {}, onShare = { _, _ -> },
                        )
                    }
                }
            }
        }
    }

    /** 分类选中只写进 contentDescription（不设 selected 语义，防读屏念两遍）。 */
    private fun assertFilterSelected(key: String, label: String) {
        rule.onNodeWithTag("clipboard-filter:$key").assertContentDescriptionEquals("$label，已选中")
    }

    private fun imageKey() = "image:${image.uri}"
    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag, true).fetchSemanticsNode().boundsInRoot

    private fun awaitLoadedImage() {
        // 图片行只有行首小缩略图是原图色，整行中心是文字区：扫行首区域找原图色像素。
        rule.waitUntil(10_000) {
            val bitmap = rule.onNodeWithTag("clipboard-card:${imageKey()}").captureToImage().asAndroidBitmap()
            var found = 0
            for (y in 4 until bitmap.height - 4) for (x in 4 until minOf(90, bitmap.width - 4)) {
                val pixel = bitmap.getPixel(x, y)
                if (abs(android.graphics.Color.red(pixel) - android.graphics.Color.red(IMAGE_COLOR)) < 12 &&
                    abs(android.graphics.Color.green(pixel) - android.graphics.Color.green(IMAGE_COLOR)) < 12 &&
                    abs(android.graphics.Color.blue(pixel) - android.graphics.Color.blue(IMAGE_COLOR)) < 12) found++
            }
            found > 400
        }
    }

    private companion object { val IMAGE_COLOR: Int = android.graphics.Color.rgb(20, 160, 190) }
}
