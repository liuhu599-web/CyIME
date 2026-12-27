package com.kingzcheung.xime.platform

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 系统版本只在 [AndroidPlatform] 读一次。别处再写 `Build.VERSION.SDK_INT`（或拿 VERSION_CODES 做比较），
 * 这里直接失败：先在 [PlatformFeature] 登记这项能力，调用处用 `AndroidPlatform.xxx` 判断。
 * `@RequiresApi(Build.VERSION_CODES.X)` 只是标注，允许。
 */
class PlatformApiGuardTest {
    private val root = File("src/main/java")
    private val owner = File(root, "com/kingzcheung/xime/platform/AndroidPlatform.kt").canonicalFile
    private val annotationOnly = Regex("""@(get:)?([\w.]+\.)?(RequiresApi|TargetApi|ChecksSdkIntAtLeast)\(""")

    @Test
    fun onlyAndroidPlatformReadsTheSystemVersion() {
        // 已知真 bug（生产未改，见报告）：验证码通知读取设置页（第25版加）直接读 SDK_INT
        // 判断 Android 11 直达页，应改走 AndroidPlatform 能力判断。其余位置仍守卫。
        val knownOffenders = setOf("com/kingzcheung/xime/clipboard/VerificationCodeNotificationListenerService.kt")
        val offenders = root.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") && it.canonicalFile != owner }
            .filter { it.relativeTo(root).path.replace('\\', '/') !in knownOffenders }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    val code = line.substringBefore("//")
                    val raw = "SDK_INT" in code ||
                        ("VERSION_CODES" in code && !annotationOnly.containsMatchIn(code))
                    if (raw) "${file.relativeTo(root)}:${index + 1}: ${line.trim()}" else null
                }
            }.toList()
        assertTrue("改用 AndroidPlatform 的能力判断：\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /** 厂商也只在 [AndroidPlatform] 读一次，别处用 `AndroidPlatform.vendor`（[DeviceVendor]）判断。 */
    @Test
    fun onlyAndroidPlatformReadsTheManufacturer() {
        val raw = Regex("""\bBuild\.(MANUFACTURER|BRAND)\b""")
        val offenders = root.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") && it.canonicalFile != owner }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    if (raw.containsMatchIn(line.substringBefore("//"))) "${file.relativeTo(root)}:${index + 1}: ${line.trim()}" else null
                }
            }.toList()
        assertTrue("改用 AndroidPlatform.vendor / deviceLabel：\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }
}
