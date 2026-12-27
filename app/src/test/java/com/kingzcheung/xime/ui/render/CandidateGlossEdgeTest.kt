package com.kingzcheung.xime.ui.render

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.CandidateCommentMode
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-rCN-w500dp-h680dp-hdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CandidateGlossEdgeTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val words = listOf("后院", "候选", "后援", "猴园")
    private val notes = listOf("backyard", "candidate", "reinforcement and support", "")
    private val visuals = CandidateBarVisuals(Color(0xff292a30), Color.White, Color.Gray)

    /** 候选注释整组已删（第二十七版强制隐藏）：旧存值 SHOW 也不显示释义，候选照常点、右键照常展开。 */
    @Test fun storedCommentShowStillHidesGloss() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        SettingsPreferences.setCandidateCommentMode(app, CandidateCommentMode.SHOW)
        assertEquals(CandidateCommentMode.HIDE, SettingsPreferences.candidateCommentMode(app))
        var picked = -1
        var expanded = false
        rule.setContent { MaterialTheme {
            CandidateBar(state = CandidateBarState.ChineseCandidates(words, notes, inputText = "houyuan"),
                callbacks = CandidateBarCallbacks(onCandidateSelect = { picked = it }, onShowMoreCandidates = { expanded = true }),
                visuals = visuals, showPreeditPreview = false, commentsAreGlosses = true,
                modifier = Modifier.width(346.dp).height(44.dp).testTag("row"))
        } }
        rule.onNodeWithText(notes[2], useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("bar-candidate:2", useUnmergedTree = true).assertExists().performClick()
        rule.runOnIdle { assertEquals(2, picked) }
        rule.onNodeWithTag("candidate-expansion").performClick()
        rule.runOnIdle { assertTrue(expanded) }
    }

    @Test fun splitSegmentsKeepTheirOwnGlossAndOriginalSelectionIndex() {
        val gap = with(rule.density) { 124.dp.toPx() to 168.dp.toPx() }
        var focused by mutableStateOf(0)
        var picked = -1
        rule.setContent { FixedCandidateStrip(words, comments = listOf("a long backyard definition", "", "", ""),
            callbacks = CandidateBarCallbacks(onCandidateSelect = { picked = it }), visuals = visuals, fontSize = 19.sp,
            modifier = Modifier.width(320.dp), gapWindowX = gap, highlightIndex = focused,
            commentsAreGlosses = true, commentMode = CandidateCommentMode.SHOW) }
        val left = rule.onNodeWithTag("bar-candidate:0").fetchSemanticsNode().boundsInWindow
        val right = rule.onNodeWithTag("bar-candidate:1")
        assertTrue(left.right <= gap.first + 1)
        assertTrue(right.fetchSemanticsNode().boundsInWindow.left >= gap.second - 1)
        rule.runOnIdle { focused = 1 }
        right.performClick()
        rule.runOnIdle { assertEquals(1, picked) }
    }

    // 用户 11-19：实体键盘开「拼音显示英文」只剩一个候选。最右的候选字放得下、只有释义被裁时，实体键盘也算它显示了，
    // 否则每画一次少报一个，翻页分组跟着越缩越少。屏幕键盘照旧不算（展开页从它开始排，看得到全文）。
    @Test fun hardwareRowCountsTheWordWhoseGlossIsClipped() {
        val reported = mutableMapOf<Boolean, Int>()
        var width by mutableStateOf(200.dp)
        rule.setContent { Column {
            for (edge in listOf(false, true)) FixedCandidateStrip(words, comments = notes,
                callbacks = CandidateBarCallbacks(onCandidateSelect = {}, onVisibleCandidatesChanged = { reported[edge] = it.size }),
                visuals = visuals, fontSize = 19.sp, modifier = Modifier.width(width).testTag("strip-$edge"),
                commentsAreGlosses = true, commentMode = CandidateCommentMode.SHOW, glossEdgeCounts = edge)
        } }
        // 换几个宽度：最右候选只裁了释义时，实体键盘报的个数比屏幕键盘多一个，而且正好是画出来的个数。
        var seen = false
        for (w in 200..420 step 4) {
            rule.runOnIdle { width = w.dp }
            rule.waitForIdle()
            val drawn = (words.indices).count { i ->
                rule.onAllNodes(hasTestTag("bar-candidate:$i") and hasAnyAncestor(hasTestTag("strip-true"))).fetchSemanticsNodes().isNotEmpty() }
            val hardware = reported.getValue(true); val screen = reported.getValue(false)
            assertTrue("w=$w drawn=$drawn hardware=$hardware screen=$screen", hardware == drawn && (screen == drawn || screen == drawn - 1))
            if (screen == drawn - 1) seen = true
        }
        if (seen) return
        fail("没找到最右候选释义被裁掉的宽度")
    }

    private fun saveComparison() {
        val out = System.getenv("CYIME_RENDER_OUT") ?: return
        val root = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val bounds = rule.onNodeWithTag("comparison").fetchSemanticsNode().boundsInWindow
        rule.runOnIdle { root.draw(Canvas(bitmap)) }
        File(out, "candidate-gloss-edge.png").outputStream().use {
            Bitmap.createBitmap(bitmap, bounds.left.toInt(), bounds.top.toInt(), bounds.width.toInt(), bounds.height.toInt())
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
