package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 第40版修：分格验证码逐位分发只认纯数字码，带字母整串上屏。 */
class SmsCodeDigitsTest {
    @Test fun digitCodesSplitPerDigit() {
        assertEquals("123456", smsCodeDigits("123456"))
        assertEquals("123456789", smsCodeDigits("123456789"))
        assertEquals("0123", smsCodeDigits(" 0123 "))
    }
    @Test fun nonDigitCodesCommitWhole() {
        assertNull(smsCodeDigits("12a456"))
        assertNull(smsCodeDigits("1"))
        assertNull(smsCodeDigits(""))
    }
}
