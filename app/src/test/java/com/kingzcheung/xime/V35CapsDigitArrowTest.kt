package com.kingzcheung.xime

import com.kingzcheung.xime.ui.keyboard.PasswordKeyboardLogic
import com.kingzcheung.xime.ui.keyboard.PasswordShift
import com.kingzcheung.xime.ui.keyboard.SR_CAPS_LOCK_LONG_PRESS_MS
import com.kingzcheung.xime.ui.keyboard.SR_LONG_PRESS_INITIAL_MS
import com.kingzcheung.xime.ui.keyboard.SR_VERTICAL_LONG_PRESS_INITIAL_MS
import com.kingzcheung.xime.ui.keyboard.keySpokenLabel
import com.kingzcheung.xime.ui.keyboard.migrateSrArrowHorizontalRepeatMs
import com.kingzcheung.xime.ui.keyboard.migrateSrArrowVerticalRepeatMs
import com.kingzcheung.xime.ui.keyboard.normalizeSrArrowVerticalRepeatMs
import com.kingzcheung.xime.settings.CellDictionaryCatalog
import com.kingzcheung.xime.settings.CellDictionaryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 第35版三条：大小写锁定原地抬手保持、密码数字长按 2 秒武装抬手上屏、编辑上下连发放慢。 */
class V35CapsDigitArrowTest {

    // 1 锁定状态机：长按锁定后抬手不补点按（接线门禁见下），锁定保持；第36版点按不取消、长按才取消；单次大写不变。
    @Test fun capsLockHeldOnReleaseAndTapCancels() {
        assertEquals(1000L, SR_CAPS_LOCK_LONG_PRESS_MS)
        // 按住满 1 秒锁定，锁定状态持续大写
        var state = PasswordKeyboardLogic.longShift(PasswordShift.OFF)
        assertEquals(PasswordShift.CAPS, state)
        val (a, afterA) = PasswordKeyboardLogic.applyLetter(state, "a")
        assertEquals("A", a)
        assertEquals(PasswordShift.CAPS, afterA)
        // 第36版锁定后点按不取消，按住满 1 秒才取消回小写
        state = PasswordKeyboardLogic.tapShift(state)
        assertEquals(PasswordShift.CAPS, state)
        state = PasswordKeyboardLogic.longShift(state)
        assertEquals(PasswordShift.OFF, state)
        // 单次大写（<1 秒抬手）只大写下一个字母，数字符号不消耗
        state = PasswordKeyboardLogic.tapShift(PasswordShift.OFF)
        state = PasswordKeyboardLogic.applyNonLetter(state)
        val (b, afterB) = PasswordKeyboardLogic.applyLetter(state, "b")
        assertEquals("B", b)
        assertEquals(PasswordShift.OFF, afterB)
        // 返回清锁定不变
        assertEquals(PasswordShift.OFF, PasswordKeyboardLogic.resetOnReturn())
    }

    // 1 根因接线门禁：screenReaderLift 与密码键盘触摸的 pointerInput 不以 label 为 key，
    // 锁定后朗读名变化不重启手势，longFired 不清零，原地抬手不补点按取消锁定。
    // 英文 Shift 同走 screenReaderLift，同一修复覆盖。
    @Test fun pointerInputNotKeyedByLabel() {
        val sr = source("ui/keyboard/ScreenReaderMode.kt")
        assertFalse(sr.contains(".pointerInput(label,"))
        assertTrue(sr.contains(".pointerInput(longPressRepeatMs, longPressOnce, twoStageDelete, longPressInitialMs)"))
        // 第37版统一结算：长按已触发且非武装/无松手回调时抬手不补点按。
        assertTrue(sr.contains("resolveSrHoverExit("))
        assertTrue(sr.contains("!longFired -> SrHoverExitOutcome.TAP"))
        val password = source("ui/keyboard/PasswordKeyboardLayout.kt")
        assertFalse(password.contains(".pointerInput(label,"))
        assertTrue(password.contains(".pointerInput(repeatTap, longPressInitialMs, longPressOnRelease)"))
        // 英文大小写键长按锁定仍走同一 screenReaderLift、阈值 1000
        val layout = source("ui/keyboard/KeyboardLayout.kt")
        assertTrue(layout.contains("longPressInitialMs = SR_CAPS_LOCK_LONG_PRESS_MS"))
    }

    // 2 数字长按门槛 2000ms：1999 抬手数字、2000 原地抬手符号、滑开取消。
    @Test fun digitLongPressTwoSecondsArmAndRelease() {
        assertEquals(2000L, PasswordKeyboardLogic.DIGIT_LONG_PRESS_MS)
        assertEquals(
            PasswordKeyboardLogic.DigitRelease.DIGIT,
            PasswordKeyboardLogic.digitRelease(heldMs = 1999L, slidOff = false))
        assertEquals(
            PasswordKeyboardLogic.DigitRelease.DIGIT,
            PasswordKeyboardLogic.digitRelease(heldMs = 600L, slidOff = false))
        assertEquals(
            PasswordKeyboardLogic.DigitRelease.SYMBOL,
            PasswordKeyboardLogic.digitRelease(heldMs = 2000L, slidOff = false))
        assertEquals(
            PasswordKeyboardLogic.DigitRelease.SYMBOL,
            PasswordKeyboardLogic.digitRelease(heldMs = 3500L, slidOff = false))
        assertEquals(
            PasswordKeyboardLogic.DigitRelease.CANCEL,
            PasswordKeyboardLogic.digitRelease(heldMs = 2000L, slidOff = true))
        assertEquals(
            PasswordKeyboardLogic.DigitRelease.CANCEL,
            PasswordKeyboardLogic.digitRelease(heldMs = 500L, slidOff = true))
        // 2→@ 对应不变，武装朗读符号名
        assertEquals("@", PasswordKeyboardLogic.digitLongSymbols["2"])
        assertEquals("艾特", keySpokenLabel("@"))
        assertEquals("美元符号", keySpokenLabel("$"))
        assertEquals("脱字符", keySpokenLabel("^"))
        // 接线：数字行传 2000ms 武装抬手执行，普通键盘长按逻辑不动（默认阈值仍 600）
        assertEquals(600L, SR_LONG_PRESS_INITIAL_MS)
        val password = source("ui/keyboard/PasswordKeyboardLayout.kt")
        assertTrue(password.contains("longPressInitialMs = PasswordKeyboardLogic.DIGIT_LONG_PRESS_MS"))
        assertTrue(password.contains("longPressOnRelease = true"))
        assertTrue(password.contains("view.announceForAccessibility(keySpokenLabel(it))"))
        val sr = source("ui/keyboard/ScreenReaderMode.kt")
        assertTrue(sr.contains("longPressReleaseAction"))
        // 第37版长按武装判定收进统一结算 resolveSrHoverExit：武装后键内抬手才执行、滑开取消
        assertTrue(sr.contains("longFired && longPressOnce && hasLongRelease -> SrHoverExitOutcome.LONG_RELEASE"))
    }

    // 3 上下连发第36版 1300/1600/2000 默认 1600，首发 1000 不变；旧档迁移与 v3 存档校验。
    @Test fun verticalRepeatSlowedAndMigration() {
        assertEquals(1000L, SR_VERTICAL_LONG_PRESS_INITIAL_MS)
        // 35版 v2 旧档：900/1200→1300、1500→1600（用户现 1500 合适升级自动落 1600）、无存档→1600
        assertEquals(1300, migrateSrArrowVerticalRepeatMs(900))
        assertEquals(1300, migrateSrArrowVerticalRepeatMs(1200))
        assertEquals(1600, migrateSrArrowVerticalRepeatMs(1500))
        assertEquals(1600, migrateSrArrowVerticalRepeatMs(null))
        assertEquals(1600, migrateSrArrowVerticalRepeatMs(400))
        // v3 新档原样保留（选回 1300 不会被反复迁移），异值落默认 1600
        assertEquals(1300, normalizeSrArrowVerticalRepeatMs(1300))
        assertEquals(1600, normalizeSrArrowVerticalRepeatMs(1600))
        assertEquals(2000, normalizeSrArrowVerticalRepeatMs(2000))
        assertEquals(1600, normalizeSrArrowVerticalRepeatMs(1500))
        assertEquals(1600, normalizeSrArrowVerticalRepeatMs(null))
        // 左右不变：首发 600、连发 300/400/500 默认 400
        assertEquals(300, migrateSrArrowHorizontalRepeatMs(300))
        assertEquals(400, migrateSrArrowHorizontalRepeatMs(null))
        assertEquals(500, migrateSrArrowHorizontalRepeatMs(500))
        // 设置两行档位与存档键接线
        val settings = source("ui/settings/InputExperienceSettings.kt")
        assertTrue(settings.contains(
            "listOf(Triple(1300, \"快速\", \"1300 毫秒\"), Triple(1600, \"中速\", \"1600 毫秒\"), Triple(2000, \"慢速\", \"2000 毫秒\"))"))
        assertTrue(settings.contains(
            "listOf(Triple(300, \"快速\", \"300 毫秒\"), Triple(400, \"中速\", \"400 毫秒\"), Triple(500, \"慢速\", \"500 毫秒\"))"))
        val prefs = source("ui/keyboard/KeyboardInputPreferences.kt")
        assertTrue(prefs.contains("sr_arrow_vertical_repeat_ms_v3"))
        assertTrue(prefs.contains("val srArrowVerticalRepeatMs: Int = 1600"))
    }

    // 4 词库下载审计：原版入口（词库页分类词库列表下载按钮）精简版还在，标签改名写明下载；
    // 联网关明确提示先开开关，状态消息 liveRegion 播报，下载按钮带词库名。
    @Test fun lexiconDownloadEntryGateAndAnnounce() {
        // 门禁：开关关明确说先到模型管理开开关；版本无联网/无权限报本地导入；全开可下载
        assertEquals(
            "联网开关关着，先到模型管理页顶部打开联网开关再下载词库，下完记得关掉",
            CellDictionaryManager.networkGateMessage(
                networkEnabled = false, offlineBuild = false, hasInternetPermission = true))
        assertEquals(
            CellDictionaryManager.NETWORK_UNAVAILABLE,
            CellDictionaryManager.networkGateMessage(
                networkEnabled = true, offlineBuild = true, hasInternetPermission = true))
        assertEquals(
            CellDictionaryManager.NETWORK_UNAVAILABLE,
            CellDictionaryManager.networkGateMessage(
                networkEnabled = true, offlineBuild = false, hasInternetPermission = false))
        assertEquals(null, CellDictionaryManager.networkGateMessage(
            networkEnabled = true, offlineBuild = false, hasInternetPermission = true))
        // 目录 55 个可下载词库，下载地址为搜狗 https 接口
        assertEquals(55, CellDictionaryCatalog.offers.size)
        assertTrue(CellDictionaryCatalog.offers.all {
            it.downloadUrl.startsWith("https://pinyin.sogou.com/d/dict/download_cell.php?id=")
        })
        // 入口显眼：词库页第三标签写明下载，首页词库副标题同步
        val dict = source("ui/settings/DictionarySettingsScreen.kt")
        assertTrue(dict.contains("\"下载/导入词库\""))
        val screen = source("ui/settings/CellDictionarySettingsScreen.kt")
        assertTrue(screen.contains("liveRegion = LiveRegionMode.Polite"))
        assertTrue(screen.contains("contentDescription = \"下载${'$'}{item.name}\""))
        // 下载后自动勾选、点应用更改经 prepare+deploy+verify 生效（接线门禁）
        val vm = source("viewmodel/CellDictionaryViewModel.kt")
        assertTrue(vm.contains("store.install(CellDictionaryManager.download(context, offer), offer)"))
        assertTrue(vm.contains("已下载，点「应用更改」后生效"))
        // 检查更新/自动更新入口已删且强制关，不顺带联网
        val auto = source("settings/CellWordAutoUpdate.kt")
        assertTrue(auto.contains("fun isEnabled(context: Context): Boolean = false"))
    }

    private fun source(relative: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/kingzcheung/xime/$relative"),
            File("src/main/java/com/kingzcheung/xime/$relative"),
        )
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("找不到源码 $relative（工作目录 ${File(".").absolutePath}）")
    }
}
