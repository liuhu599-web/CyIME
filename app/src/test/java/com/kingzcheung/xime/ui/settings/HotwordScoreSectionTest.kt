package com.kingzcheung.xime.ui.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w420dp-h800dp-hdpi")
class HotwordScoreSectionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun threeOptionsClickableWithReadableSelection() {
        KeyboardThemes.initFromConfig(rule.activity)
        rule.setContent { XimeTheme(darkTheme = false) { HotwordScoreSection() } }
        rule.waitForIdle()
        for (tag in listOf("enabled", "shadow", "legacy")) {
            val node = rule.onNodeWithTag("hotword-score:$tag")
            assertTrue(node.fetchSemanticsNode().config.contains(SemanticsActions.OnClick))
            assertTrue(node.fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
                .any { it.contains("选中") })
        }
        rule.onNodeWithTag("hotword-score:shadow").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("hotword-score:shadow").assertIsSelected()
    }
}
