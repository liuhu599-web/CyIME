package com.kingzcheung.xime.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 和接收端 test_feedback_report.py 用同一组例子：两边规则一样。 */
class LogRedactorTest {
    @Test fun chineseAndQuotedTextAreReplacedInVerboseLines() {
        assertEquals("PinCandidate: text='〔4字〕' pinned=true", LogRedactor.verbose("PinCandidate: text='班味十足' pinned=true"))
        assertEquals("commit 〔5字〕 len=5", LogRedactor.verbose("commit 周末去打球 len=5"))
        assertEquals("pending='〔5〕'", LogRedactor.verbose("pending='hello'"))
        assertEquals("kana 〔3字〕 hangul 〔2字〕 emoji 〔1字〕", LogRedactor.verbose("kana かなカ hangul 한국 emoji 😀"))
    }

    @Test fun punctuationAndAsciiStay() {
        val line = "start app=com.tencent.mm inputType=0x1 imeOptions=0x6 rss 512 MB → 300（主）"
        assertEquals("start app=com.tencent.mm inputType=0x1 imeOptions=0x6 rss 512 MB → 300（〔1字〕）", LogRedactor.verbose(line))
    }

    @Test fun contactLikeTextIsReplacedAtEveryLevel() {
        assertEquals("call 〔11位数〕 now", LogRedactor.line('W', "call 13812345678 now"))
        assertEquals("mail 〔邮箱〕 site 〔网址〕", LogRedactor.line('E', "mail a.b@example.com site https://x.cn/p?q=1"))
        assertEquals("size=12345678 hash=a123456789b", LogRedactor.line('W', "size=12345678 hash=a123456789b"))
    }

    @Test fun warningsKeepTheirChineseButVerboseLinesDoNot() {
        assertEquals("插件未声明同步协议，拒绝启动", LogRedactor.line('W', "插件未声明同步协议，拒绝启动"))
        assertEquals("〔9字〕，〔4字〕", LogRedactor.line('I', "插件未声明同步协议，拒绝启动"))
    }

    @Test fun logHeaderFirstLineSurvivesWholeWithChineseDevice() {
        // 第三十二版：导出合并日志逐行脱敏不能吃掉日志头第一行，中文机型/厂商/系统编译号完整保留。
        val header = "2026-12-24 10:00:00.000 [I] FileLogger: 离线输入法 1.32.0 第32版 (20261640) | " +
            "红米 K80 | 厂商：xiaomi | HyperOS 2.0 | Android 15 (API 35) | 系统编译号：OS2.0.1.0"
        assertEquals(header, LogRedactor.verbose(header))
        assertEquals(header, LogRedactor.verbose(LogRedactor.verbose(header)))
        // 行首就是日志头（无时间戳/标签）同样保留。
        val bare = "离线输入法 1.32.0 第32版 (20261640) | 红米 K80"
        assertEquals(bare, LogRedactor.verbose(bare))
        // 头里混进长数字仍脱，其余完整。
        assertEquals("离线输入法 1.32.0 第32版 (20261640) | 红米 〔11位数〕",
            LogRedactor.verbose("离线输入法 1.32.0 第32版 (20261640) | 红米 13812345678"))
    }

    @Test fun appNameEditionAndVersionWhitelistedButUserTextStillRedacted() {
        assertEquals("离线输入法 第32版 版本1.32.0 commit 〔5字〕",
            LogRedactor.verbose("离线输入法 第32版 版本1.32.0 commit 周末去打球"))
        // 伪造日志头（不在 FileLogger 行里）：只护应用名/版本号/第几版，后面的用户文字照脱。
        assertEquals("commit 离线输入法 1.32.0 第32版 (20261640) | 〔4字〕",
            LogRedactor.verbose("commit 离线输入法 1.32.0 第32版 (20261640) | 我的秘密"))
        // 引号里的候选文字哪怕正好是应用名也照脱（那是用户打的字）。
        assertFalse(LogRedactor.verbose("text='离线输入法'").contains("离线输入法"))
        assertFalse(LogRedactor.verbose("commit 我的秘密话").contains("秘密"))
    }

    @Test fun redactingTwiceChangesNothing() {
        val once = LogRedactor.verbose("text='你好' 中文 13812345678 a@b.cn")
        assertEquals("text='〔2字〕' 〔2字〕 〔11位数〕 〔邮箱〕", once)
        assertEquals(once, LogRedactor.verbose(once))
        assertFalse(once.contains("你好"))
    }
}
