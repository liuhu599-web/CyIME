package com.kingzcheung.xime.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 通知读取提取：短信通知的各种排布、普通通知不误认、两路同一条去重。 */
class VerificationCodeNotificationTextTest {
    @Test fun extractsFromBodyText() {
        assertEquals("482913", VerificationCodeNotificationText.extract(
            listOf("【某银行】您的验证码是482913，5分钟内有效", "95588")))
    }

    @Test fun keywordInTitleCodeInBody() {
        // 标题写「验证码」、正文只有数字：逐段认不出，拼起来才行。
        assertEquals("482913", VerificationCodeNotificationText.extract(
            listOf("482913，请勿泄露", "登录验证码")))
    }

    @Test fun hiddenContentHasKeywordButNoCode() {
        val texts = listOf("验证码短信，内容已隐藏", "信息")
        assertTrue(VerificationCodeNotificationText.hasKeyword(texts))
        assertNull(VerificationCodeNotificationText.extract(texts))
    }

    @Test fun ordinaryNotificationIsIgnored() {
        val texts = listOf("明天下午3点开会，会议室302", "工作群")
        assertFalse(VerificationCodeNotificationText.hasKeyword(texts))
        assertNull(VerificationCodeNotificationText.extract(texts))
    }

    @Test fun blankAndDuplicatePartsAreSkipped() {
        assertEquals("482913", VerificationCodeNotificationText.extract(
            listOf("", "验证码482913", "验证码482913")))
        assertNull(VerificationCodeNotificationText.extract(emptyList()))
    }

    @Test fun sameCodeFromBothRoutesIsDuplicate() {
        val existing = SmsCodeInbox.Code("482913", 1_000L)
        // 通知和短信广播先后几秒到同一条码：重复，不再复制/发送/朗读。
        assertTrue(VerificationCodeIntake.isDuplicate(existing, "482913", 5_000L))
        // 通知栏现存通知补扫到的旧码（到达时间更早）：也是重复。
        assertTrue(VerificationCodeIntake.isDuplicate(existing, "482913", 500L))
        // 窗口外同码再来（重新获取恰好同码）：当新的一条交付。
        assertFalse(VerificationCodeIntake.isDuplicate(existing, "482913",
            1_000L + VerificationCodeIntake.DUPLICATE_WINDOW_MS + 1))
        assertFalse(VerificationCodeIntake.isDuplicate(existing, "123456", 5_000L))
        assertFalse(VerificationCodeIntake.isDuplicate(null, "482913", 5_000L))
    }
}
