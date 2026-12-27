package com.kingzcheung.xime.settings

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 读屏版插件已停用：.xipk 不管应用内选还是别的应用分享，一律拒绝安装，不加载、不运行。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class PluginUpdateReloadTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val id = "com.example.reload_test"

    @Before fun setup() {
        PluginManager.initialize(app)
    }

    private fun xipk(version: String): File {
        val file = File(app.cacheDir, "reload-$version.xipk")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.yaml"))
            zip.write(("id: $id\nname: 测试\nversion: $version\ntype: tool\nentry: main.lua\n").toByteArray())
            zip.putNextEntry(ZipEntry("main.lua"))
            zip.write("return {}\n".toByteArray())
        }
        return file
    }

    @Test fun pluginPackagesAreRefusedAndNeverRun() = runBlocking {
        for (fromOtherApp in listOf(false, true)) {
            val result = ImportManager.import(app, Uri.fromFile(xipk("1.0.0")), fromOtherApp = fromOtherApp)
            assertTrue("$result", result is ImportManager.ImportResult.Failed &&
                result.reason.contains("插件已停用"))
        }
        // 覆盖装新版同样拒绝，旧实例不存在、开关不被打开。
        val again = ImportManager.import(app, Uri.fromFile(xipk("1.1.0")))
        assertTrue(again is ImportManager.ImportResult.Failed)
        assertEquals(null, PluginManager.getPluginInstance(id))
        assertTrue(PluginManager.getAllInstallPlugins().none { it.id == id })
    }
}
