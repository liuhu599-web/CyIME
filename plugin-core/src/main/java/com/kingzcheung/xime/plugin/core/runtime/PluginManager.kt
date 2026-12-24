package com.kingzcheung.xime.plugin.core.runtime

import android.app.Application
import android.util.Log
import com.kingzcheung.xime.plugin.core.api.IPluginEntryClass
import com.kingzcheung.xime.plugin.core.config.NoopPluginConfigStore
import com.kingzcheung.xime.plugin.core.config.PluginConfigStore
import com.kingzcheung.xime.plugin.core.model.InitState
import com.kingzcheung.xime.plugin.core.model.PluginFrameworkContext
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.runtime.loader.LoadedPluginInfo
import com.kingzcheung.xime.plugin.core.security.crash.PluginCrashHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

object PluginManager {

    private const val TAG = "PluginManager"

    fun interface PluginConfigStoreFactory {
        fun create(application: Application, pluginId: String): PluginConfigStore
    }

    @Volatile
    var configStoreFactory: PluginConfigStoreFactory =
        PluginConfigStoreFactory { _, _ -> NoopPluginConfigStore }

    /**
     * 宿主 WebSocket 白名单 API 提供者（app 层注入，按插件创建以便做域名/授权校验）。
     * 工厂参数为插件 id，宿主据此查询插件声明的域名与用户授权。
     */
    @Volatile
    var wsHostApiFactory: ((pluginId: String) -> com.kingzcheung.xime.plugin.core.lua.ws.WsHostApi)? = null

    /**
     * 宿主 HTTP 白名单 API 提供者（app 层注入，剪贴板同步等插件使用）。
     * 工厂参数为插件 id，宿主据此校验域名白名单与用户授权。
     */
    @Volatile
    var httpHostApiFactory: ((pluginId: String) -> com.kingzcheung.xime.plugin.core.lua.http.HttpHostApi)? = null

    /**
     * 宿主 SSE 流式 HTTP 白名单 API 提供者（app 层注入，AI 长文本流式生成等插件使用）。
     * 工厂参数为插件 id，宿主据此校验域名白名单与用户授权（同 httpHostApiFactory）。
     */
    @Volatile
    var sseHostApiFactory: ((pluginId: String) -> com.kingzcheung.xime.plugin.core.lua.http.SseHostApi)? = null

    /** 宿主加密/编码原语提供者（S3 SigV4 签名等，app 层注入）。 */
    @Volatile
    var cryptoHostApiFactory: (() -> com.kingzcheung.xime.plugin.core.lua.crypto.CryptoHostApi)? = null

    /**
     * 宿主快捷发送只读 API 提供者（app 层注入，读 ClipboardManager 内存缓存）。
     * 仅当插件 manifest 声明 `capabilities.quick_send_read: true` 时，
     * 生命周期管理器才会调用本工厂（未声明插件拿不到 host.quickSend）。
     */
    @Volatile
    var quickSendHostApiFactory: ((pluginId: String) -> com.kingzcheung.xime.plugin.core.lua.QuickSendHostApi)? = null

    /**
     * 宿主剪贴板只读 API 提供者（app 层注入，读系统剪贴板）。
     * 仅当插件 manifest 声明 `capabilities.clipboard_read: true` 时注入。
     */
    @Volatile
    var clipboardHostApiFactory: ((pluginId: String) -> com.kingzcheung.xime.plugin.core.lua.ClipboardHostApi)? = null

    /**
     * 宿主离线翻译 API 提供者（app 层注入，手机上的翻译模型）。
     * 仅当插件 manifest 声明 `capabilities.offline_translate: true` 时注入。
     */
    @Volatile
    var offlineTranslateHostApiFactory: ((pluginId: String) -> com.kingzcheung.xime.plugin.core.lua.OfflineTranslateHostApi)? = null

    private var frameworkContext: PluginFrameworkContext? = null
    private val _loadedPluginsFlow = MutableStateFlow<Map<String, LoadedPluginInfo>>(emptyMap())
    private val _pluginInstancesFlow = MutableStateFlow<Map<String, IPluginEntryClass>>(emptyMap())

    // 第32版首开分级：initialize 推迟到首帧后，未初始化时查状态不能抛。
    // 常驻一份流，initialize 时同步更新，awaitInitialization 首帧前调用也能等到。
    private val _initStateFlow = MutableStateFlow(InitState.NOT_INITIALIZED)
    val initStateFlow: StateFlow<InitState>
        get() = _initStateFlow

    val loadedPluginsFlow: StateFlow<Map<String, LoadedPluginInfo>>
        get() = _loadedPluginsFlow

    val pluginInstancesFlow: StateFlow<Map<String, IPluginEntryClass>>
        get() = _pluginInstancesFlow

    val isInitialized: Boolean
        get() = frameworkContext?.initState?.value == InitState.INITIALIZED

    // 强依赖入口（导入/卸载插件等用户动作才走）：initialize 在首帧画完后同步执行，
    // 用户能点到这些入口之前必然已初始化；首帧前没人该调它，调了仍抛错暴露问题。
    val installerManager: com.kingzcheung.xime.plugin.core.runtime.installer.InstallerManager
        get() = requireContext().installerManager

    private val managerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun requireContext(): PluginFrameworkContext {
        return frameworkContext
            ?: throw IllegalStateException("PluginManager has not been initialized.")
    }

    @Synchronized
    fun initialize(
        context: Application,
        onSetup: (suspend () -> Unit)? = null
    ) {
        if (frameworkContext != null && frameworkContext?.initState?.value != InitState.NOT_INITIALIZED) {
            Log.d(TAG, "Already initialized, skipping")
            return
        }

        Log.d(TAG, "Starting initialization...")
        PluginCrashHandler.initialize(context)
        frameworkContext = PluginFrameworkContext(context)
        
        requireContext().initState.value = InitState.INITIALIZING
        _initStateFlow.value = InitState.INITIALIZING

        requireContext().initializeLifecycleManager()
        requireContext().initState.value = InitState.INITIALIZED
        _initStateFlow.value = InitState.INITIALIZED
        Log.d(TAG, "Framework initialized")

        managerScope.launch {
            try {
                Log.d(TAG, "Executing onSetup asynchronously...")
                onSetup?.invoke()
                updateFlows()
                Log.d(TAG, "onSetup completed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "onSetup failed", e)
            }
        }
        Log.d(TAG, "Initialization complete (onSetup running in background)")
    }

    private fun updateFlows() {
        _loadedPluginsFlow.value = requireContext().loadedPlugins.toMap()
        _pluginInstancesFlow.value = requireContext().pluginInstances.toMap()
        Log.d(TAG, "Flows updated: ${_pluginInstancesFlow.value.size} instances")
    }

    suspend fun awaitInitialization() {
        if (isInitialized) return
        initStateFlow.first { it == InitState.INITIALIZED }
    }

    suspend fun launchPlugin(pluginId: String): Boolean {
        // 首帧前 initialize 还没跑（第32版）：插件本就停用，直接报没启动不崩。
        if (frameworkContext == null) return false
        val result = requireContext().lifecycleManager.launchPlugin(pluginId)
        updateFlows()
        return result
    }

    suspend fun unloadPlugin(pluginId: String) {
        if (frameworkContext == null) return
        requireContext().lifecycleManager.unloadPlugin(pluginId)
        updateFlows()
    }

    /**
     * 覆盖安装之后调用：正在运行的旧实例换成刚装的新版（11-03 0.3.0 上装 0.3.1，设置页还是旧版，要关了再开）。
     * 没在运行的不动，等启用时再加载。
     */
    suspend fun reloadIfRunning(pluginId: String) {
        if (frameworkContext?.loadedPlugins?.containsKey(pluginId) == true) launchPlugin(pluginId)
    }

    suspend fun loadEnabledPlugins(): Int {
        if (frameworkContext == null) return 0
        Log.d(TAG, "loadEnabledPlugins called")
        val result = requireContext().lifecycleManager.loadEnabledPlugins()
        updateFlows()
        Log.d(TAG, "loadEnabledPlugins result: $result")
        return result
    }

    /** 设置页用的临时实例，见 [PluginLifecycleManager.openForSettings]。 */
    fun openForSettings(pluginId: String): IPluginEntryClass? =
        runCatching { requireContext().lifecycleManager.openForSettings(pluginId) }.getOrNull()

    // 以下查询在首帧组合/工具栏刷新里就会被调用，而 initialize 第32版起推迟到
    // 首帧后：未初始化一律返回空，不抛 IllegalStateException（以前靠 Application
    // 同步初始化兜底，多处调用方没判 isInitialized）。
    fun getPluginInstance(pluginId: String): IPluginEntryClass? {
        return frameworkContext?.pluginInstances?.get(pluginId)
    }

    fun getPluginInfo(pluginId: String): LoadedPluginInfo? {
        return frameworkContext?.loadedPlugins?.get(pluginId)
    }

    fun getAllPluginInstances(): Map<String, IPluginEntryClass> {
        return frameworkContext?.pluginInstances?.toMap() ?: emptyMap()
    }

    fun getAllInstallPlugins(): List<PluginInfo> {
        return frameworkContext?.xmlManager?.getAllPlugins() ?: emptyList()
    }

    /**
     * 向所有运行实例广播下行事件。
     * 实际投递取决于插件是否声明了对应 `capabilities.events`，未声明/未启用通道的实例静默跳过。
     *
     * @return 成功投递（进入通道）的实例数。
     */
    fun dispatchEvent(event: com.kingzcheung.xime.plugin.core.lua.PluginEvent): Int {
        val context = frameworkContext ?: return 0
        var delivered = 0
        for ((_, loaded) in context.loadedPlugins) {
            if (!com.kingzcheung.xime.plugin.core.config.PluginEnablementStore.isEnabled(context.application, loaded.pluginInfo.id, loaded.pluginInfo.enabled)) continue
            val runtime = loaded.script ?: continue
            if (runtime.dispatchEvent(event)) delivered++
        }
        return delivered
    }

    /** 判断插件是否兼容当前主应用版本（宿主侧读取自身版本）。 */
    fun isPluginHostCompatible(plugin: PluginInfo): Boolean {
        val context = frameworkContext ?: return false
        val hostVersion = com.kingzcheung.xime.plugin.core.util.VersionUtil.getHostVersionName(context.application)
        return com.kingzcheung.xime.plugin.core.util.VersionUtil.isHostSupported(
            hostVersion ?: "", plugin.minHostVersion, plugin.maxHostVersion
        )
    }

    suspend fun setPluginEnabled(pluginId: String, enabled: Boolean): Boolean {
        // 第二十七版插件已停用：不许再启用（禁用/卸载照常，旧插件彻底不运行）。
        if (enabled) return false
        return try {
            val pluginInfo = requireContext().xmlManager.getPluginById(pluginId) ?: return false
            com.kingzcheung.xime.plugin.core.config.PluginEnablementStore.setEnabled(requireContext().application, pluginId, enabled)
            if (!enabled) {
                // 禁用时同步卸载运行中实例，避免插件继续后台运行（网络会话/剪贴板监听）
                unloadPlugin(pluginId)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun installPluginFromAssets(assetsPath: String, forceOverwrite: Boolean = true): Boolean {
        // 第二十七版插件已停用：随包/debug 安装一并封死。
        @Suppress("UNUSED_EXPRESSION") assetsPath; @Suppress("UNUSED_EXPRESSION") forceOverwrite
        return false
        @Suppress("UNREACHABLE_CODE")
        Log.d(TAG, "installPluginFromAssets: $assetsPath")
        return try {
            val context = requireContext().application
            val pluginFile = File(context.cacheDir, "temp_plugin.xipk")
            context.assets.open(assetsPath).use { input ->
                pluginFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            val result = installerManager.installPlugin(pluginFile, forceOverwrite, source = PluginSource.ASSET)
            pluginFile.delete()
            val success = result is com.kingzcheung.xime.plugin.core.runtime.installer.InstallerManager.InstallResult.Success
            (result as? com.kingzcheung.xime.plugin.core.runtime.installer.InstallerManager.InstallResult.Success)
                ?.let { reloadIfRunning(it.pluginInfo.id) }
            Log.d(TAG, "installPluginFromAssets result: $success")
            success
        } catch (e: Exception) {
            Log.e(TAG, "installPluginFromAssets failed", e)
            false
        }
    }

    suspend fun installPluginsFromAssetsForDebug(assetsDir: String = "plugins"): Int {
        Log.d(TAG, "installPluginsFromAssetsForDebug: $assetsDir")
        val context = frameworkContext?.application ?: return 0
        var installedCount = 0

        try {
            val assetFiles = context.assets.list(assetsDir) ?: return 0
            Log.d(TAG, "Found ${assetFiles.size} files in assets/$assetsDir: ${assetFiles.toList()}")
            
            for (fileName in assetFiles) {
                if (fileName.endsWith(".xipk")) {
                    val assetPath = "$assetsDir/$fileName"
                    Log.d(TAG, "Installing: $assetPath")
                    if (installPluginFromAssets(assetPath, forceOverwrite = true)) {
                        installedCount++
                        Log.d(TAG, "Successfully installed: $fileName")
                    } else {
                        Log.w(TAG, "Failed to install: $fileName")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "installPluginsFromAssetsForDebug failed", e)
        }

        Log.d(TAG, "Total installed: $installedCount")
        return installedCount
    }
}