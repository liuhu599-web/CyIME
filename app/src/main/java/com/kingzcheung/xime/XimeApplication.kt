package com.kingzcheung.xime

import android.app.Application
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.kingzcheung.xime.plugin.ExtensionManager
import com.kingzcheung.xime.plugin.PluginConfigStoreImpl
import com.kingzcheung.xime.util.FileLogger
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.model.ModelRuntime
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.ui.keyboard.AppFonts
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class XimeApplication : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(16 * 1024 * 1024)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(com.kingzcheung.xime.platform.DirectBoot.storageContext(this).cacheDir.resolve("coil_cache"))
                    .maxSizeBytes(32L * 1024 * 1024)
                    .build()
            }
            .build()
    }
    
    companion object {
        private const val TAG = "XimeApplication"

        /** 第31版首开诊断：ensureUnlockedInitialized 同步段耗时（第32版起首帧后任务不计），FirstShowTiming 一并记。 */
        @Volatile var unlockedInitMs: Long = -1L

        /** 第32版首开诊断：进程启动→Application.onCreate 入口的毫秒数，FirstShowTiming 一并记。 */
        @Volatile var procToAppMs: Long = -1L
    }

    private val applicationScope = CoroutineScope(Dispatchers.IO)
    private var unlockedInitialized = false
    private var cancelDirectBootUnlock: (() -> Unit)? = null

    /** 设置页首帧放行 app 门的钩子只挂一次（键盘首帧也会放行，见 FirstFrameGate）。 */
    private val activityFrameHooked = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun onCreate() {
        procToAppMs = android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()
        super.onCreate()

        FileLogger.fileHeader = com.kingzcheung.xime.platform.AndroidPlatform.diagnosticHeader(
            BuildConfig.VERSION_NAME
        )
        // 语音、联想、文字识别进程也记崩溃：以前只有主进程登记，模型进程闪退时日志里什么都没有。
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                FileLogger.e("CrashHandler", "Uncaught exception on thread: ${thread.name}", throwable)
                FileLogger.flushNow()
                // 「问题反馈」正在录：把录制队列写完；一直记着时留个记号，下次打开主进程存下这一段。
                com.kingzcheung.xime.feedback.FeedbackRecorder.flushNow()
                com.kingzcheung.xime.feedback.FeedbackRecorder.noteCrash(thread.name, throwable)
            } catch (_: Exception) {
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
        // Model services run in separate processes. They must not copy/deploy the
        // same Rime directory or load the keyboard/plugin runtime a second time.
        val processName = getProcessName()
        if (processName != packageName) {
            if (com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(this)) {
                FileLogger.init(this)
                com.kingzcheung.xime.service.CpuUsageLog.registerChild(this, processName)
            }
            return
        }
        // 键盘和设置页都收起后把用完的 Java 堆还给系统（见 HeapReclaim）。仅注册纯内存回调，避免解锁补跑时重复注册。
        registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                com.kingzcheung.xime.service.HeapReclaim.onActivityStarted()
                // 键盘收着时设置页开着：那段 CPU 记成 app-ui，不算收起后偷跑（见 CpuUsageLog）。
                com.kingzcheung.xime.service.CpuUsageLog.onActivityStarted(activity.javaClass.name)
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                com.kingzcheung.xime.service.HeapReclaim.onActivityStopped()
                com.kingzcheung.xime.service.CpuUsageLog.onActivityStopped(activity.javaClass.name)
            }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) {
                // 第32版首开分级：设置页第一帧画完放行 Application 后台初始化（app 门）。
                // OnDraw 在绘制遍历开始时回调，再 post 一下等主线程把这一帧画完才放行，
                // 后台活不与首帧绘制抢主线程。只挂一次；这个 Activity 没画就销毁时
                // 键盘首帧仍会放行 app 门，不会永久堵住。
                if (com.kingzcheung.xime.service.FirstFrameGate.app.isReleased) return
                val decor = activity.window?.decorView ?: return
                if (!activityFrameHooked.compareAndSet(false, true)) return
                decor.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
                    private var posted = false
                    override fun onDraw() {
                        if (posted) return
                        posted = true
                        decor.post {
                            runCatching { decor.viewTreeObserver.removeOnDrawListener(this) }
                            com.kingzcheung.xime.service.FirstFrameGate.app.release("activity-first-frame")
                        }
                    }
                })
            }
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
        if (!com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(this)) {
            Log.w(TAG, "Direct Boot active: deferring credential-encrypted app startup until user unlock")
            cancelDirectBootUnlock = com.kingzcheung.xime.platform.DirectBoot.registerUnlockOnce(this) {
                ensureUnlockedInitialized()
            }
            return
        }
        ensureUnlockedInitialized()
    }

    /**
     * 凭据加密区已解锁后执行的完整主进程初始化（幂等）：
     * 常规已解锁启动在 [onCreate] 内同步执行；重启后锁屏首次唤起键盘时延后至 [android.content.Intent.ACTION_USER_UNLOCKED] 执行。
     */
    @Synchronized
    internal fun ensureUnlockedInitialized() {
        if (unlockedInitialized || !com.kingzcheung.xime.platform.DirectBoot.isUserUnlocked(this)) return
        val initT0 = android.os.SystemClock.uptimeMillis()
        unlockedInitialized = true
        cancelDirectBootUnlock?.invoke()
        cancelDirectBootUnlock = null

        // 第32版首开分级：同步段只留首帧前必须就绪的——日志（崩溃也要记）、
        // 无痕版本重置（首帧读到的无痕状态必须是对的）、崩溃录制监听、
        // 设备默认配置（首装原子快照，必须先于其它首装 prefs 写入者，见
        // DeviceDefaults.initialize 注释，挪不动）、外观 prefs、字体目录登记、
        // 插件配置工厂登记。其余全部绑 app 首帧门（设置页或键盘任一首帧画完
        // 再启动），不再进程起来就立即 launch 与首帧组合绘制抢 CPU。
        FileLogger.init(this)
        SettingsPreferences.initializeIncognitoForVersion(this, BuildConfig.VERSION_CODE)
        com.kingzcheung.xime.feedback.Feedbacks.init(this)
        com.kingzcheung.xime.model.DeviceDefaults.initialize(this)
        // 外观 prefs 合并成一次读取：同一份 kime_settings 只开一次句柄，
        // 视觉风格/键形/图标外观一次读齐（以前三处各开一次、图标还重读一遍
        // 视觉风格）。首帧主题靠这几个值，必须同步。
        val appearancePrefs = SettingsPreferences.getPrefsPublic(this)
        val visualStyleId = appearancePrefs.getString(SettingsPreferences.KEY_VISUAL_STYLE, null)
        com.kingzcheung.xime.ui.theme.VisualStyles.current =
            com.kingzcheung.xime.ui.theme.VisualStyle.forKeyboard(
                com.kingzcheung.xime.ui.theme.VisualStyle.fromId(visualStyleId))
        com.kingzcheung.xime.ui.theme.KeyShapes.current =
            com.kingzcheung.xime.ui.theme.KeyShape.fromId(
                appearancePrefs.getString(SettingsPreferences.KEY_KEY_SHAPE, null))
        com.kingzcheung.xime.ui.theme.IconAppearance.reload(appearancePrefs, visualStyleId)
        AppFonts.initialize(this)

        PluginManager.configStoreFactory =
            PluginManager.PluginConfigStoreFactory { app, pluginId ->
                PluginConfigStoreImpl(app, pluginId)
            }
        // 第二十七版纵深防御：不再注入 ws/http/sse/crypto/quickSend/剪贴板/离线翻译 HostApi 工厂。
        // 插件本就不加载（生命周期早返回）；即使那层被误改，Lua 也拿不到网络和剪贴板全文接口。

        val gate = com.kingzcheung.xime.service.FirstFrameGate.app
        // PluginManager.initialize 首帧后同步执行（构造注册表对象，onSetup 本就异步）：
        // 首帧组合里查已装列表的入口已在 PluginManager 内补判空，未初始化返回空表不崩；
        // 放行后、用户能点任何东西之前就初始化完，installerManager 等强依赖入口照常可用。
        gate.runAfterFirstFrame {
            PluginManager.initialize(this) {
                // 第二十六版插件/字幕已删：不安装、不加载插件。
                // 日语不再是插件（12-14，和别的语言一样在「语言与方案」开关）：装着的日语插件收掉一次，日语开关和词库不动。
                com.kingzcheung.xime.settings.JapanesePlugin.retireOnce(this@XimeApplication)
                com.kingzcheung.xime.transcribe.TranscribePlugin.sync(this@XimeApplication)
            }
        }
        // 模型运行时（内存压力回调登记）：首帧前没有模型加载，晚登记无影响。
        gate.runAfterFirstFrame { ModelRuntime.attach(this) }
        // 语言默认集补写（commit 同步落盘）、语音本地迁移标记、更新器安装来源
        // 查询（PackageManager IPC）：都不影响首帧，首帧后 IO 线程逐项做，
        // 一项失败不拖累其它项。语言读取端对未补写的默认集有兜底（enabled()）。
        gate.runAfterFirstFrame {
            applicationScope.launch {
                runCatching { com.kingzcheung.xime.settings.LanguagePreferences.initialize(this@XimeApplication) }
                runCatching { SettingsPreferences.migrateSttUseLocalOnce(this@XimeApplication) }
                runCatching { com.kingzcheung.xime.update.AppUpdater.init(this@XimeApplication) }
            }
        }
        // 残留清理的目录列举以前在主线程同步做；现在首帧后 IO 线程列举，
        // 仍排在默认模型下载之前（同一协程顺序执行），保持「先列残留再下载」。
        // 模型目录缓存读盘也在下载前补上（模型管理页读同一份缓存）。
        gate.runAfterFirstFrame {
            applicationScope.launch {
                com.kingzcheung.xime.settings.StorageHousekeeping.sweepAtStartup(this@XimeApplication, applicationScope)
                runCatching { com.kingzcheung.xime.model.ModelManager.loadCachedRemote(this@XimeApplication) }
                com.kingzcheung.xime.model.DefaultModelInstaller.start(this@XimeApplication)
            }
        }
        // xime.yaml 配色与默认主题解析（66KB YAML 冷解析）+ 桌面图标同步：
        // 首帧先用内置默认主题缓存（themesCache 是 Compose 状态，解析完自动重组刷新）；
        // 用户自选主题存 prefs 不受影响，只有没选过主题时默认主题晚一帧补上。
        gate.runAfterFirstFrame {
            applicationScope.launch {
                KeyboardThemes.initFromConfig(this@XimeApplication)
                SettingsPreferences.defaultKeyboardTheme = KeysConfigHelper.loadDefaultThemeId(this@XimeApplication)
                SettingsPreferences.defaultDarkMode = KeysConfigHelper.loadDefaultDarkMode(this@XimeApplication)
                SettingsPreferences.applyForkThemeDefaults(this@XimeApplication)
                try {
                    com.kingzcheung.xime.ui.theme.LauncherIcons.apply(this@XimeApplication, com.kingzcheung.xime.ui.theme.IconAppearance.effective)
                } catch (e: RuntimeException) {
                    // A launcher failure must not prevent typing. The explicit settings action reports it too.
                    FileLogger.e(TAG, "Unable to synchronize launcher icon", e)
                }
            }
        }
        // WindowsDevices/ExtensionManager 与首帧无关。ExtensionManager 依赖
        // PluginManager 已初始化：上面 PluginManager 任务在门队列里排在前面、
        // 同步执行完才轮到这里 launch，顺序有保证。
        gate.runAfterFirstFrame {
            applicationScope.launch {
                com.kingzcheung.xime.clipboard.sync.WindowsDevices.initialize(this@XimeApplication)
                ExtensionManager.initialize(this@XimeApplication)
            }
        }
        // 诊断类：上次为什么结束（问系统走跨进程调用）、输入法启用恢复检查。
        gate.runAfterFirstFrame {
            applicationScope.launch {
                if (com.kingzcheung.xime.platform.AndroidPlatform.processExitReasons) {
                    com.kingzcheung.xime.platform.LastProcessExit.log(this@XimeApplication)
                }
                com.kingzcheung.xime.platform.ImeEnableRecovery.recordAndCheck(this@XimeApplication)
                com.kingzcheung.xime.platform.ImeEnableRecovery.publishRestoreShortcut(this@XimeApplication)
            }
        }
        // Rime 预部署也等首帧：键盘先出（部署遮罩在），部署随后在 IO 线程跑；
        // 与服务 initRimeEngine 的部署由 preparationMutex 串行限并发，不重复编译。
        gate.runAfterFirstFrame { preInitializeRimeEngine() }
        unlockedInitMs = android.os.SystemClock.uptimeMillis() - initT0
    }
    
    private fun preInitializeRimeEngine() {
        if (RimeEngine.isInitialized()) {
            return
        }
        
        applicationScope.launch {
            try {
                RimeConfigHelper.prepareAutomatically(this@XimeApplication)

            } catch (e: Exception) {
                Log.e(TAG, "Failed to pre-initialize Rime engine", e)
            }
        }
    }
}
