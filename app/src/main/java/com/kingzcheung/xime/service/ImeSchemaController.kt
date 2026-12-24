package com.kingzcheung.xime.service

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.widget.Toast
import com.kingzcheung.xime.MainActivity
import com.kingzcheung.xime.ui.keyboard.isHandwritingSchema
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.ui.keyboard.JapaneseKanaAction
import com.kingzcheung.xime.ui.keyboard.japaneseKanaRomaji
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.settings.SchemaConfigHelper
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.InputMode
import com.kingzcheung.xime.settings.InputModes
import com.kingzcheung.xime.settings.InputProfileSelection
import com.kingzcheung.xime.settings.LanguagePreferences
import com.kingzcheung.xime.settings.LanguageSwitchPreferences
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import com.kingzcheung.xime.ui.keyboard.EditPanelState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 缺手写模型时打开的下载页（HandwritingEngine.hasModel 认的是 ochwpro）。 */
internal const val HANDWRITING_MODEL_DOWNLOAD_ROUTE = "model_market_detail/ochwpro"

/**
 * 键盘里各入口打开设置的统一通道（第31版）：能找到输入法服务就走
 * [ImeSchemaController.openSettings]（先关面板回主键盘、真收键盘再启设置）；
 * 设置页预览等没有服务的场景保留直接启动兜底。
 */
internal fun openSettingsFromKeyboard(context: android.content.Context, route: String? = null) {
    val service = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<XimeInputMethodService>().firstOrNull()
    if (service != null) service.schemaController.openSettings(route)
    else context.startActivity(settingsActivityIntent(context, route))
}

/** Reuse the settings activity; onNewIntent handles explicit destinations without recreating it. */
internal fun settingsActivityIntent(context: android.content.Context, route: String? = null) =
    Intent(context, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        route?.let { putExtra("open_fragment", it) }
    }

/**
 * 方案管理与输入模式切换。
 *
 * 承载方案切换（switchSchema/applyPageSizeSetting）、部署（reloadConfig/deploy/deploySchema/downloadSchema）、
 * 中英切换（switchInputMethod）、工具栏编辑动作、键盘高度与浮动模式调整。
 * 共享状态通过 service 引用访问。
 */
internal class ImeSchemaController(private val service: XimeInputMethodService) {
    private fun currentLanguage(): InputLanguage = if (service.rimeEngine.isAsciiMode()) InputLanguage.ENGLISH
        else InputModes.languageOf(service.rimeEngine.getCurrentSchema(), service.uiState.value.schemas)

    /** 手写面板（临时手写或手写方案页）此刻是否开着。 */
    private fun handwritingOpen(): Boolean = service.keyboardViewModel.let {
        it.hasTemporaryHandwriting || it.page.value == com.kingzcheung.xime.keyboard.KeyboardPage.Main(com.kingzcheung.xime.keyboard.MainType.HANDWRITING)
    }

    /** 手写打开时切换了语言：新语言也能手写就重新打开手写（换成新语言的识别），否则留在该语言的键盘。 */
    private fun reopenHandwriting(wasOpen: Boolean, language: InputLanguage) {
        if (wasOpen && com.kingzcheung.xime.handwriting.HandwritingLanguages.keepsHandwritingOnSwitch(language,
                com.kingzcheung.xime.handwriting.HandwritingEngine.hasModel(service, InputLanguage.CHINESE)))
            service.keyboardViewModel.enterTemporaryHandwriting()
    }

    /** 进英文之前的语言：在英文单词方案上按语言键回到这里（[com.kingzcheung.xime.settings.EnglishSchemes.nativeLanguage]）。 */
    private var nativeBeforeEnglish: InputLanguage? = null

    /**
     * 换语言前结束这一轮输入，语言键和长按语言列表共用：逐字上屏的英文、字母语言只清掉候选栏里的这个词；
     * 打着拼音时字母原样上屏，不上屏首选（Gboard 规则，用户 2026-10-24）。输入框没收下时返回 false，不换语言。
     */
    private suspend fun finishInputBeforeLanguageChange(): Boolean {
        val candState = service.candidateState.value
        if (candState.pendingEnglishText.isNotEmpty()) {
            // 英文直接上屏模式：编码字符已逐字落盘，切模式只需结束本轮输入（清状态），
            // 不可再 commitText 否则会重复输出整个词。
            withContext(Dispatchers.Main) {
                service.candidateState.value = service.candidateState.value.copy(
                    pendingEnglishText = "",
                    associationCandidates = emptyList()
                )
            }
        } else if (candState.isComposing || service.rimeEngine.getInput().isNotEmpty() ||
            service.t9PartialSegments.isNotEmpty()) {
            if (!service.textCommit.commitCompositionAndLiteral(asTyped = true)) return false
        }
        return true
    }

    /** [englishProfile]：这一次切到英文用的方案（菜单点了「直接输入」），null 按「语言与方案」里选的。 */
    internal suspend fun switchInputMethod(targetLanguage: InputLanguage? = null,
        useLanguageKeyPreference: Boolean = false,
        languageSwitchMode: com.kingzcheung.xime.settings.LanguageSwitchMode? = null,
        englishProfile: String? = null): Boolean {
        if (service.editorInputPolicy.locksNativeInput) return false
        val fromLanguage = currentLanguage()
        val currentSchema = service.rimeEngine.getCurrentSchema()
        val schemaLanguage = InputModes.languageOf(currentSchema, service.uiState.value.schemas)
        val entries = InputModes.available(service.uiState.value.schemas)
        val enabled = LanguagePreferences.enabled(service)
        val keyboardLanguages = entries.filter { it.profile.mode == InputMode.KEYBOARD }.map { it.profile.language }
            .filter { it in enabled }.toSet()
        // 英文单词方案本身就是英文：母语取进英文之前的语言，语言键才回得去。
        val nativeLanguage = com.kingzcheung.xime.settings.EnglishSchemes.nativeLanguage(schemaLanguage,
            nativeBeforeEnglish, InputModes.languageOrder(service), keyboardLanguages)
        val available = (keyboardLanguages + listOfNotNull(nativeLanguage.takeIf { currentSchema.isNotBlank() && it in enabled })).toSet()
        // Schema-options retain explicit ASCII behavior. The language key reads its preference;
        // physical shortcuts may override this one request without changing that preference.
        val target = targetLanguage ?: if (useLanguageKeyPreference)
            LanguageSwitchPreferences.target(fromLanguage, nativeLanguage, LanguageSwitchPreferences.forRequest(
                LanguageSwitchPreferences.read(service), languageSwitchMode),
                InputModes.languageOrder(service), available)
        else if (service.rimeEngine.isAsciiMode() || schemaLanguage == InputLanguage.ENGLISH) nativeLanguage else InputLanguage.ENGLISH
        if (target == null || target !in available) return false
        val localChoice = service.editorInputPolicy.schemaOverride?.takeIf { id ->
            entries.any { it.schemaId == id && it.profile.language == target }
        }
        // 英文：选了单词方案就换到它；直接输入在母语方案上开 ascii（在单词方案上先回母语方案）。
        val englishTarget = if (target != InputLanguage.ENGLISH) null else {
            val nativeSchema = InputProfileSelection.preferred(entries, nativeLanguage,
                InputModes.selectedProfiles(service)[nativeLanguage] ?: InputModes.rememberedModes(service, entries)[nativeLanguage])?.schemaId
            com.kingzcheung.xime.settings.EnglishSchemes.target(entries,
                englishProfile ?: localChoice ?: InputModes.selectedProfiles(service)[InputLanguage.ENGLISH],
                currentSchema, nativeSchema) ?: return false
        }
        val targetSchema = englishTarget?.schemaId ?: run {
            val selected = localChoice ?: InputModes.selectedProfiles(service)[target]
                ?: InputModes.rememberedModes(service, entries)[target]
            InputProfileSelection.preferred(entries, target, selected, currentSchema)?.schemaId
                ?: currentSchema.takeIf { schemaLanguage == target }
                ?: return false
        }
        val changesSchema = targetSchema != currentSchema
        val englishSource = if (target == InputLanguage.ENGLISH && englishTarget?.asciiMode == false)
            service.uiState.value.nativeKeyboardLayout() else null
        if (changesSchema && service.japaneseInputController.commit() && service.keyRouter.hasPendingCandidateCommit) return false
        val candState = service.candidateState.value
        val pendingEnglish = candState.pendingEnglishText
        FileLogger.i(XimeInputMethodService.TAG, "switchInputMethod: start, pendingEnglishLen=${pendingEnglish.length}, isComposing=${candState.isComposing}, candidates=${candState.candidates.size}")
        if (!finishInputBeforeLanguageChange()) return false
        if (changesSchema) {
            // Selecting a first T9/native candidate may only consume a prefix. Preserve the
            // complete remaining preview before replacing its engine, using the normal checked
            // commit path; a rejected editor commit must leave the original language intact.
            if (service.keyRouter.hasPendingCandidateCommit) return false
            val partial = service.t9PartialSegments.joinToString("") { it.text }
            val remainder = service.rimeEngine.conversionPreview().ifEmpty { service.rimeEngine.getInput() }
            if (partial.isNotEmpty() || remainder.isNotEmpty()) {
                service.keyRouter.commitSelectedText(partial + remainder)
                if (service.keyRouter.hasPendingCandidateCommit) return false
            }
        }
        // All engine changes remain in the key-processing FIFO, including native-language pairs.
        if (fromLanguage != InputLanguage.ENGLISH && !service.editorInputPolicy.scoped) {
            InputModes.rememberMode(service, service.hardwareLetterSchema.chosenFor(currentSchema), nativeLanguage)
        }
        if (fromLanguage != InputLanguage.ENGLISH && target == InputLanguage.ENGLISH) nativeBeforeEnglish = fromLanguage
        if (changesSchema) {
            applyPageSizeSetting(targetSchema)
            if (!service.rimeEngine.switchSchema(targetSchema)) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(service, "所选方案尚未就绪，请检查输入资源", Toast.LENGTH_SHORT).show()
                }
                return false
            }
        }
        val targetAscii = englishTarget?.asciiMode == true
        if (service.rimeEngine.isAsciiMode() != targetAscii && !service.rimeEngine.toggleAsciiMode()) {
            FileLogger.e(XimeInputMethodService.TAG, "switchInputMethod: engine unavailable")
            withContext(Dispatchers.Main) { Toast.makeText(service, "输入法引擎不可用，请稍后再试", Toast.LENGTH_SHORT).show() }
            return false
        }
        if (!service.rimeEngine.isAsciiMode()) {
            // 回到中文/日文：按用户的「全角／半角」选择回写标点宽度。
            // 过去只恢复 full_shape（且取自 user.yaml），与菜单显示用的是两套状态，
            // 于是出现"显示半角、实际输出全角"。
            service.sessionController.applyPunctuationWidth(service.rimeEngine.isAsciiMode())
        }
        service.editorInputPolicy.choose(service.rimeEngine.isAsciiMode(), targetSchema)
        service.sessionController.persistSchemaOption("ascii_mode", service.rimeEngine.isAsciiMode())
        // 换了方案就在这里先取好新方案名，和退出英文同一帧换上：以前名字要等 updateSchemaName 在后台读完，
        // 从英文切到意大利语时空格先闪一下旧的「中文26键」（11-09）。
        val switchedName = if (changesSchema) service.rimeEngine.getCurrentSchema().let { id ->
            SchemaManager.getSchemaDisplayName(service, id) ?: id } else null
        withContext(Dispatchers.Main) {
            // 显式同步 uiState.isAsciiMode（权威源 = rime 引擎状态），
            // 不依赖 updateUI 链路异步回写，避免键盘 UI 与 rime 状态脱钩。
            val ascii = service.rimeEngine.isAsciiMode()
            FileLogger.i(XimeInputMethodService.TAG, "switchInputMethod: rime ascii=$ascii, ui before=${service.uiState.value.isAsciiMode}")
            service.uiState.value = service.uiState.value.copy(isAsciiMode = ascii,
                englishWordSourceLayout = englishSource,
                currentSchemaId = service.rimeEngine.getCurrentSchema(),
                schemaName = switchedName ?: service.uiState.value.schemaName)
            val keepHandwriting = changesSchema && handwritingOpen()
            if (changesSchema) {
                com.kingzcheung.xime.handwriting.HandwritingEngine.release()
                val model = service.keyboardViewModel
                model.discardTemporaryHandwriting()
                model.asciiStateMachine.reset()
                model.switchMain(com.kingzcheung.xime.keyboard.MainType.FULL)
                // All pending text was accepted above. Reset only the old T9 display/selection
                // state here, never queue an engine clear after the new schema is installed.
                service.keyboardCallbacks?.onT9CompositionCleared?.invoke()
                service.t9PartialSegments.clear()
                service.uiState.value = service.uiState.value.copy(
                    t9RightCandidateSelectedCount = 0, t9SelectedCandidatePinyin = "")
                service.sessionController.updateSchemaName()
            }
            // 实体键盘临时换上的 26 键方案不写进设置，写回他选的布局（他 12-17）。
            val savedSchema = service.hardwareLetterSchema.chosenFor(service.rimeEngine.getCurrentSchema())
            if (!service.editorInputPolicy.scoped) SettingsPreferences.setCurrentSchema(service, savedSchema,
                com.kingzcheung.xime.settings.InputModes.languageOf(savedSchema, service.uiState.value.schemas))
            service.updateUI()
            // 主线程直接权威下发键盘布局切换（与 rime 状态一致），
            // 不依赖 Compose LaunchedEffect 侦测 uiState 后再异步 dispatch（部分机型调度延迟导致 UI 不更新）。
            val schemaId = service.rimeEngine.getCurrentSchema()
            service.keyboardViewModel.dispatch(
                com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(ascii, schemaId)
            )
            reopenHandwriting(keepHandwriting, target)
        }
        if (changesSchema) {
            // Rime 切方案会重置 emoji 等开关。九键按数字走独立队列，不能等字母键再同步。
            service.sessionController.applyCandidateOptions()
            service.japaneseInputController.cancel()
        }
        return true
    }
    
    /**
     * 设置页存了自定义布局：重新部署并切回当前方案。
     * 不挂在某个输入框上（与自定义短语同样做法）：部署要几秒，期间设置页换了焦点或键盘收起都会换一代输入会话，
     * 挂着旧会话的任务一碰引擎就被当作过期命令取消，提示「应用失败：Expired input command」（2026-10-31 平板）。
     */
    internal fun applyCustomLayouts() {
        service.inputCommands.submit(kind = "deploy") {
            val prefs = SettingsPreferences.getPrefsPublic(service)
            try {
                KeysConfigHelper.loadConfig(service)
                // 布局、双拼键位改过，方案的拼写规则就变了：模糊音补丁里抄的那份规则跟着重写，免得盖住新键位。
                runCatching { com.kingzcheung.xime.settings.SpellingPatches.sync(service) }
                    .onFailure { FileLogger.e(XimeInputMethodService.TAG, "Failed to sync spelling patches", it) }
                check(RimeConfigHelper.ensureDeployment(service)) { "方案部署失败" }
                val id = SettingsPreferences.getCurrentSchema(service)
                check(service.rimeEngine.switchSchema(id)) { "无法恢复当前输入方案" }
                withContext(Dispatchers.Main) {
                    service.sessionController.updateSchemaName()
                    service.updateUI()
                    prefs.edit().putString(com.kingzcheung.xime.settings.CustomKeyboardLayouts.STATUS, "布局已应用，可从中文输入模式选择").apply()
                }
            } catch (e: Exception) {
                prefs.edit().putString(com.kingzcheung.xime.settings.CustomKeyboardLayouts.STATUS, "已保存，但应用失败：${e.message}；可在「已安装的方案」点「重新部署(修复)」重试").apply()
            }
        }
    }

    /** 模糊音等拼写补丁已由设置页写好：增量部署改过的方案，再切回当前方案让会话用上新规则。 */
    internal fun applySpellingPatches() {
        // 同 [applyCustomLayouts]：不挂在输入框上，部署中换焦点不会让它半途作废。
        service.inputCommands.submit(kind = "deploy") {
            try {
                check(RimeConfigHelper.ensureDeployment(service)) { "方案部署失败" }
                val id = SettingsPreferences.getCurrentSchema(service)
                check(service.rimeEngine.switchSchema(id)) { "无法恢复当前输入方案" }
                withContext(Dispatchers.Main) {
                    service.sessionController.updateSchemaName()
                    service.updateUI()
                }
            } catch (e: Exception) {
                FileLogger.e(XimeInputMethodService.TAG, "Failed to apply spelling patches", e)
            }
        }
    }

    internal fun reloadConfig() {
        
        service.mainHandler.post {
            service.requestHideSelf(0)
            android.widget.Toast.makeText(service, "方案部署中...", android.widget.Toast.LENGTH_SHORT).show()
        }
        
        // 部署投递到 key-processing 队列：与按键/切换同队列串行执行，
        // 部署期间输入/切换操作排队等待，完成后自动恢复，
        // 不再因 rimeLock 被部署占用而失败或静默丢弃。
        service.keyRouter.postRimeJob {
            try {
                KeysConfigHelper.loadConfig(service)
                // 重新加载配色方案（用户可能在 xime.custom.yaml 中修改了 color_schemes）
                KeyboardThemes.reload(service)
                
                check(RimeConfigHelper.redeploy(service)) { "方案部署失败，输入会话未就绪" }

                // 部署完成后重新加载配置（Rime 可能在部署过程中改写文件）
                KeysConfigHelper.loadConfig(service)
                KeyboardThemes.reload(service)
                
                val availableSchemas = service.rimeEngine.getAvailableSchemas()
                
                val savedSchema = SettingsPreferences.getCurrentSchema(service)
                if (savedSchema in availableSchemas) {
                    applyPageSizeSetting(savedSchema)
                    service.rimeEngine.switchSchema(savedSchema)
                } else {
                    FileLogger.w(XimeInputMethodService.TAG, "Schema $savedSchema not found in available schemas")
                }
                
                // 直接在 key-processing 线程同步读取 name，避免嵌套协程的时序问题
                val currentSchemaId = service.rimeEngine.getCurrentSchema()
                val schemaName = SchemaManager.getSchemaDisplayName(
                    service, currentSchemaId
                ) ?: currentSchemaId

                val problem = RimeConfigHelper.deploymentProblem(service)
                withContext(Dispatchers.Main) {
                    service.uiState.value = service.uiState.value.copy(
                        schemaName = schemaName,
                        currentSchemaId = currentSchemaId,
                    )
                    service.updateUI()
                    android.widget.Toast.makeText(service, if (problem.isEmpty()) "方案部署完成"
                        else "方案部署完成，有方案没编译成功，详情见「已安装的方案」", android.widget.Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                FileLogger.e(XimeInputMethodService.TAG, "Failed to reload config", e)
                if (RimeConfigHelper.deploymentProblem(service).isEmpty()) RimeConfigHelper.recordFailure(service, e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(service, "方案部署失败，到「已安装的方案」点「重新部署(修复)」可看原因", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    
    internal fun openSettings(route: String? = null) {
        // 菜单「设置」不带页面时进设置首页：在设置自己的测试框里点也照样跳（以前直接 return，菜单一关什么也没有），
        // 设置已经开着时也不停在上次那一页（11-03 平板）。
        // 第31版：先关全部 overlay 回主键盘、清编辑选择状态、真收键盘，再启动设置页。
        // 以前只 startActivity，键盘窗口转交设置页残留编辑面板盖住下半屏，
        // 读屏焦点恢复还会落到收起按钮念「收起键盘」却不执行。
        runCatching {
            var page = service.keyboardViewModel.page.value
            while (page is com.kingzcheung.xime.keyboard.KeyboardPage.Overlay) {
                service.keyboardViewModel.closeOverlay()
                page = service.keyboardViewModel.page.value
            }
            service.keyboardViewModel.returnToTextKeyboard()
        }
        editSelecting = false
        editPanelActive = false
        editPanelState.value = EditPanelState()
        runCatching { service.requestHideSelf(0) }
        try {
            service.startActivity(settingsActivityIntent(service, route ?: com.kingzcheung.xime.ui.settings.SettingsRoutes.Main))
        } catch (e: Exception) {
            FileLogger.e(XimeInputMethodService.TAG, "Failed to open settings", e)
        }
    }
    
    private val editorCursor = EditorCursor()
    private val selectAllGuard = SelectAllGuard(log = { message ->
        val info = service.currentInputEditorInfo
        // 密码框不记长度。
        if (!EditorInfoClassifier.isSecretEditor(info)) FileLogger.w(XimeInputMethodService.TAG,
            "SelectAll ${info?.packageName} type=0x${Integer.toHexString(info?.inputType ?: 0)} " +
                "options=0x${Integer.toHexString(info?.imeOptions ?: 0)} $message")
    })
    private val editorPaste = EditorPaste(
        readClipboardText = { service.clipboardTextForPaste() },
        commit = { text -> service.commitPastedText(text); service.hideClipboardSuggestionsAfterPaste() },
        schedule = { delay, check -> service.mainHandler.postDelayed(check, delay) },
        unschedule = { check -> service.mainHandler.removeCallbacks(check) },
        log = { message ->
            val info = service.currentInputEditorInfo
            FileLogger.w(XimeInputMethodService.TAG, "Paste ${info?.packageName} type=0x${Integer.toHexString(info?.inputType ?: 0)} $message")
        },
    )
    private val pendingCursorSteps = PendingCursorSteps()

    /** 编辑面板 20 键禁用状态，服务层读编辑框/选区/剪贴板后推送给界面。 */
    internal val editPanelState = MutableStateFlow(EditPanelState())
    /** 编辑面板开着时宿主回报选区变化才刷新状态，平时打字不做无谓的编辑框读取。 */
    private var editPanelActive = false
    /** 选择模式（编辑面板「选择」键）：扩选动作的反馈和取消选择靠它区分普通移光标。 */
    private var editSelecting = false
    /**
     * 宿主不提供撤销栈状态，撤销/恢复是否可用只能推断：按一次文本和选区都没变就记为无记录并禁用，
     * 光标周围文字变化（打字、粘贴、移光标等）后重新可用。初始未知，按可用处理。
     */
    private var undoExhausted = false
    private var redoExhausted = false
    private var editStateFingerprint: String? = null
    private var editStateRefreshPending = false
    private val editStateRefreshRunnable = Runnable {
        editStateRefreshPending = false
        if (editPanelActive) refreshEditPanelState()
    }

    /** 打开编辑面板、删除/空格/回车之后调用：排进同一个编辑队列重读状态。 */
    internal fun refreshEditPanelState() {
        editPanelActive = true
        editCursor(finishComposition = false) { refreshEditPanelStateLocked(it) }
    }

    private fun refreshEditPanelStateLocked(ic: InputConnection) {
        val before = probeBefore(ic, 32)
        val after = probeAfter(ic, 32)
        val selectionLength = selectionLength(ic)
        val hasSelection = (selectionLength ?: 0) > 0 ||
            (selectionLength == null && !selectedText(ic).isNullOrEmpty())
        // 读不到光标两侧文字时按非空降级：键保持可用，动作本身再降级播报，不误禁用。
        val textEmpty = before != null && after != null && before.isEmpty() && after.isEmpty() && !hasSelection
        val allSelected = hasSelection && before?.isEmpty() == true && after?.isEmpty() == true
        val fingerprint = "$before|$after|$selectionLength"
        if (editStateFingerprint != null && fingerprint != editStateFingerprint) {
            undoExhausted = false
            redoExhausted = false
        }
        editStateFingerprint = fingerprint
        val terminal = !service.uiState.value.inputTarget.isInternal &&
            runCatching { service.isTerminalEditor() }.getOrDefault(false)
        editPanelState.value = EditPanelState(
            hasSelection = hasSelection,
            clipboardHasContent = clipboardHasContent(),
            textEmpty = textEmpty,
            allSelected = allSelected,
            canUndo = !undoExhausted && !terminal,
            canRedo = !redoExhausted && !terminal,
        )
    }

    private fun clipboardHasContent(): Boolean {
        val hasClip = runCatching {
            val clipboard = service.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            val clip = clipboard.primaryClip
            clip != null && clip.itemCount > 0 && (0 until clip.itemCount).any { index ->
                val item = clip.getItemAt(index)
                !item.text.isNullOrEmpty() || !item.htmlText.isNullOrEmpty() ||
                    item.uri != null || item.intent != null
            }
        }.getOrDefault(false)
        return hasClip || service.clipboardTextForPaste() != null
    }

    /** 密码框不朗读内容（全文、选中段、光标旁的字、复制回念都不念），只念计数和状态。 */
    private fun editSecret(): Boolean =
        !service.uiState.value.inputTarget.isInternal && runCatching { service.isSecretEditor() }.getOrDefault(false)

    /** 编辑反馈走与候选朗读同一套无障碍播报；只在读屏打字模式下播报。 */
    private fun announceEditFeedback(text: String) {
        if (text.isBlank()) return
        runCatching {
            if (SettingsPreferences.isScreenReaderTyping(service)) {
                service.keyboardContainer.announceForAccessibility(text)
            }
        }
    }

    private fun internalEditorText(): Triple<CharSequence, Int, Int>? {
        val target = service.uiState.value.inputTarget
        if (!target.isInternal) return null
        val editor = target.editText() ?: return null
        val text: CharSequence = editor.text ?: return null
        return Triple(
            text,
            editor.selectionStart.coerceIn(0, text.length),
            editor.selectionEnd.coerceIn(0, text.length),
        )
    }

    /** 光标（或选区起点）之前的文字，读不到返回 null。键盘自己的输入框直接读它的文字。 */
    private fun probeBefore(ic: InputConnection, count: Int): String? {
        internalEditorText()?.let { (text, start, end) ->
            val cursor = minOf(start, end)
            return text.substring((cursor - count).coerceAtLeast(0), cursor)
        }
        if (service.uiState.value.inputTarget.isInternal) return null
        return runCatching { ic.getTextBeforeCursor(count, 0)?.toString() }.getOrNull()
    }

    /** 光标（或选区终点）之后的文字，读不到返回 null。 */
    private fun probeAfter(ic: InputConnection, count: Int): String? {
        internalEditorText()?.let { (text, start, end) ->
            val cursor = maxOf(start, end)
            return text.substring(cursor, (cursor + count).coerceAtMost(text.length))
        }
        if (service.uiState.value.inputTarget.isInternal) return null
        return runCatching { ic.getTextAfterCursor(count, 0)?.toString() }.getOrNull()
    }

    private fun selectedText(ic: InputConnection): String? {
        internalEditorText()?.let { (text, start, end) ->
            return text.substring(minOf(start, end), maxOf(start, end))
        }
        if (service.uiState.value.inputTarget.isInternal) return null
        return runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()
    }

    /** 选区长度（UTF-16 单位），只问位置不读全文；读不到返回 null。 */
    private fun selectionLength(ic: InputConnection): Int? {
        internalEditorText()?.let { (_, start, end) -> return abs(end - start) }
        if (service.uiState.value.inputTarget.isInternal) return null
        val extracted = runCatching {
            ic.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = 1 }, 0)
        }.getOrNull()
        if (extracted != null && extracted.selectionStart >= 0 && extracted.selectionEnd >= 0) {
            return abs(extracted.selectionEnd - extracted.selectionStart)
        }
        return null
    }

    /**
     * 全文快照：先问宿主 ExtractedText，再用光标前后各一段拼接核对/补全；都读不到返回 null。
     * 拼接段比自称完整的 ExtractedText 还长时，说明那只是光标附近的窗口冒充全文
     * （getSurroundingText 合成的窗口 partial 偏移恒为 -1、起点为 0 时就会这样），
     * 改用拼接段并按两侧是否读满上限标文首/文末完整性，统计才不会把窗口当全文瞎报。
     * 选区一律是相对快照文本的本地偏移（见 EditorCursor.TextSnapshot）。
     */
    private fun readEditSnapshot(ic: InputConnection): EditorCursor.TextSnapshot? {
        internalEditorText()?.let { (text, start, end) ->
            return EditorCursor.TextSnapshot(
                text.toString(), start, end, complete = true, windowStartOffset = 0,
            )
        }
        if (service.uiState.value.inputTarget.isInternal) return null
        val extracted = editorCursor.textSnapshot(ic)
        val before = runCatching { ic.getTextBeforeCursor(EDIT_SNAPSHOT_LIMIT, 0) }.getOrNull()
        val selected = runCatching { ic.getSelectedText(0) }.getOrNull()
        val after = runCatching { ic.getTextAfterCursor(EDIT_SNAPSHOT_LIMIT, 0) }.getOrNull()
        if (before != null && selected != null && after != null) {
            var headComplete = before.length < EDIT_SNAPSHOT_LIMIT
            var tailComplete = after.length < EDIT_SNAPSHOT_LIMIT
            val splicedText = before.toString() + selected + after
            // 与 ExtractedText 的绝对位置交叉核对：宿主若把 getTextBefore/After 静默截得
            // 比请求还短，拼接段会误以为读到了文首/文末，行号就瞎报了；矛盾时降级不完整。
            if (extracted != null && extracted.windowStartOffset >= 0) {
                if (headComplete && extracted.absoluteSelectionStart != before.length) {
                    headComplete = false
                }
                if (tailComplete && extracted.tailComplete &&
                    splicedText.length < extracted.windowStartOffset + extracted.text.length
                ) {
                    tailComplete = false
                }
            }
            val spliced = EditorCursor.TextSnapshot(
                text = splicedText,
                selectionStart = before.length,
                selectionEnd = before.length + selected.length,
                complete = headComplete && tailComplete,
                headComplete = headComplete,
                tailComplete = tailComplete,
                windowStartOffset = if (headComplete) 0 else -1,
            )
            if (extracted?.complete != true || spliced.text.length > extracted.text.length) {
                return spliced
            }
            return extracted
        }
        return extracted
    }

    private fun charCount(text: String): Int = text.codePointCount(0, text.length)

    private fun firstCodePoint(text: String): String =
        if (text.isEmpty()) "" else text.substring(0, Character.charCount(text.codePointAt(0)))

    private fun lastCodePoint(text: String): String =
        if (text.isEmpty()) "" else text.substring(text.length - Character.charCount(Character.codePointBefore(text, text.length)))

    /** 单个字念出名字：换行、空格这类读屏念不出的字给中文名，其余照字面。 */
    private fun spokenChar(text: String): String = spokenCharName(text)

    /** 反馈里带内容时不超过 20 字念内容，超过只念字数。 */
    private fun segmentOrCount(segment: String): String {
        val count = charCount(segment)
        return when {
            count > 20 -> "${count}字"
            count == 1 -> spokenChar(segment)
            else -> segment
        }
    }

    /**
     * 左右移光标、段首段尾、行首行尾后念位置：念光标左边的字，到开头念「开头」加第一个字
     * （空文本只念开头），到结尾念最后一个字加「结尾」。读不到光标两侧文字时不念，不崩溃。
     * 开头/结尾与上下移动走各自的复探播报（performDocumentBoundary / performVerticalMove）。
     */
    private fun announceCursorPosition(ic: InputConnection, direction: Int) {
        val before = probeBefore(ic, 2)
        val after = probeAfter(ic, 2)
        if (before == null || after == null) return
        if (before.isEmpty() && after.isEmpty()) {
            announceEditFeedback(if (direction < 0) "开头" else "结尾")
            return
        }
        if (before.isEmpty()) {
            announceEditFeedback(
                if (editSecret()) "开头"
                else "开头，${spokenChar(firstCodePoint(after))}",
            )
            return
        }
        if (after.isEmpty()) {
            announceEditFeedback(
                if (editSecret()) "结尾"
                else "${spokenChar(lastCodePoint(before))}，结尾",
            )
            return
        }
        if (editSecret()) return
        announceEditFeedback(spokenChar(lastCodePoint(before)))
    }

    private data class SelectionProbe(val length: Int?, val text: String?)

    private fun probeSelection(ic: InputConnection): SelectionProbe {
        val length = selectionLength(ic)
        // 选区不大时才读内容算变化段；大选区只按长度差念字数，免得长按扩选每步搬运全文。
        val text = if (length == null || length <= 64) selectedText(ic) else null
        return SelectionProbe(length ?: text?.length, text)
    }

    /** 两段文字的增减段（公共前后缀之外的中段）；纯增或纯减时返回变化的那段。 */
    private fun diffSegment(before: String?, after: String?): String? {
        if (before == null || after == null) return null
        var prefix = 0
        while (prefix < minOf(before.length, after.length) && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (suffix < minOf(before.length, after.length) - prefix &&
            before[before.length - 1 - suffix] == after[after.length - 1 - suffix]
        ) suffix++
        val removed = before.substring(prefix, before.length - suffix)
        val added = after.substring(prefix, after.length - suffix)
        return when {
            added.isNotEmpty() && removed.isEmpty() -> added
            removed.isNotEmpty() && added.isEmpty() -> removed
            else -> null
        }
    }

    /**
     * 选择模式选区长度变化时的文案：变化段加已选中/已取消，收起到空念已清除选择；
     * 长度没变或探不到返回 null，由调用方按各自规则兜底（上下、开头/结尾不许静默）。
     */
    private fun selectionChangeText(before: SelectionProbe, after: SelectionProbe): String? {
        val beforeLength = before.length ?: return null
        val afterLength = after.length ?: return null
        return when {
            afterLength == 0 && beforeLength > 0 -> "已清除选择"
            afterLength == beforeLength -> null
            else -> {
                val verb = if (afterLength > beforeLength) "已选中" else "已取消"
                val segment = if (editSecret()) null else diffSegment(before.text, after.text)
                if (segment != null) "${segmentOrCount(segment)}，$verb"
                else "${abs(afterLength - beforeLength)}字，$verb"
            }
        }
    }

    /** 密码框不读选中内容，只记长度；其余照 [probeSelection]。 */
    private fun probeSelectionForAnnounce(ic: InputConnection): SelectionProbe =
        if (editSecret()) SelectionProbe(selectionLength(ic), null) else probeSelection(ic)

    /** 选择模式扩选/缩选后念变化段加已选中/已取消；选区收起到空念已清除选择；到头没变化念开头/结尾。 */
    private fun announceSelectionChange(ic: InputConnection, before: SelectionProbe, direction: Int) {
        val after = probeSelection(ic)
        selectionChangeText(before, after)?.let {
            announceEditFeedback(it)
            return
        }
        val beforeLength = before.length ?: return
        val afterLength = after.length ?: return
        if (afterLength == beforeLength) {
            if (direction < 0 && probeBefore(ic, 1)?.isEmpty() == true) announceEditFeedback("开头")
            else if (direction > 0 && probeAfter(ic, 1)?.isEmpty() == true) announceEditFeedback("结尾")
        }
    }

    // ---- 开头/结尾与上下移动的延迟复探播报（第二十八版）----
    // 宿主异步处理 Ctrl+Home/End、DPAD_UP/DOWN，动作后立刻探测读到的是移动前的位置：
    // 旧版 probe 为 null 就静默、或按旧位置念错。改法：同步能确认就立刻念，确认不了就
    // 延迟复探（上下等 onUpdateSelection 回报选区变化可提前），长按连发取消上一条待播、
    // 只念最后落点；任何情况都有播报，不静默。

    private var pendingEditAnnounce: Runnable? = null
    private var pendingEditAnnounceGeneration = 0
    private var pendingVerticalAnnounce: PendingVerticalAnnounce? = null

    /**
     * 上下动作代次（第三十一版）：每个新的上下动作到达时递增（不等队列执行），
     * 复探补偿只认代次仍最新的那一步。长按连发每步换代次，旧步的补发/兜底
     * 不许再补一行，免得连发时重复走行。
     */
    private var verticalMoveGeneration = 0L

    private data class VerticalBefore(
        val offsets: Pair<Int, Int>?,
        val length: Int?,
        val selection: SelectionProbe,
    )

    private class PendingVerticalAnnounce(
        val ic: InputConnection,
        val direction: Int,
        val selecting: Boolean,
        val before: VerticalBefore,
        var moveAccepted: Boolean,
        val session: Long,
        val internalEditor: android.widget.EditText?,
        /** 触发来源与连发次数，只进日志。 */
        val source: VerticalMoveSource = VerticalMoveSource.UNKNOWN,
        val repeatCount: Int = 0,
        /** 发起这一步时的上下代次；复探时与最新代次比对防重复补行。 */
        val generation: Long = 0L,
        /** 这一步走宿主 DPAD（外部多行框）才有吞键补偿；内部/单行自己 setSelection 没有。 */
        val hostDpad: Boolean = false,
        /** 非选择模式按下时已有选区：这一步只折叠、没发 DPAD，不补偿。 */
        val collapseOnly: Boolean = false,
        var retries: Int = 0,
        var fastPathed: Boolean = false,
        /** 补偿段：0 还没补、1 已补发 DPAD、2 已逻辑行兜底。 */
        var stage: Int = 0,
        var resent: Boolean = false,
        var fallbackUsed: Boolean = false,
    )

    private data class LineProbeResult(
        val firstChar: String?,
        val atFirstLine: Boolean?,
        val atLastLine: Boolean?,
    )

    private fun scheduleEditAnnounce(delayMs: Long, block: () -> Unit) {
        cancelPendingEditAnnounce()
        val generation = ++pendingEditAnnounceGeneration
        val runnable = Runnable {
            if (generation != pendingEditAnnounceGeneration) return@Runnable
            pendingEditAnnounce = null
            pendingVerticalAnnounce = null
            block()
        }
        pendingEditAnnounce = runnable
        runCatching { service.mainHandler.postDelayed(runnable, delayMs) }
            .onFailure {
                // 排不进去就立刻念，宁可念旧位置也不能静默。
                pendingEditAnnounce = null
                block()
            }
    }

    private fun cancelPendingEditAnnounce() {
        pendingEditAnnounce?.let { service.mainHandler.removeCallbacks(it) }
        pendingEditAnnounce = null
        pendingVerticalAnnounce = null
        pendingEditAnnounceGeneration++
    }

    /** 延迟播报触发时还是不是同一个输入框/会话；换了框就丢弃，不念旧框的位置。 */
    private fun editAnnounceStillValid(
        ic: InputConnection,
        session: Long,
        internalEditor: android.widget.EditText?,
    ): Boolean {
        if (service.uiState.value.inputSessionId != session) return false
        val target = service.uiState.value.inputTarget
        return if (internalEditor != null) {
            target.isInternal && target.editText() === internalEditor
        } else {
            !target.isInternal && service.currentInputConnection === ic
        }
    }

    /** 选区绝对偏移（小、大顺序）：内部框直读，外部框问 ExtractedText，问不到用宿主回报过的选区。 */
    private fun selectionOffsets(ic: InputConnection): Pair<Int, Int>? {
        internalEditorText()?.let { (_, start, end) -> return minOf(start, end) to maxOf(start, end) }
        if (service.uiState.value.inputTarget.isInternal) return null
        val extracted = runCatching {
            ic.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = 1 }, 0)
        }.getOrNull()
        if (extracted != null && extracted.startOffset >= 0 &&
            extracted.selectionStart >= 0 && extracted.selectionEnd >= 0
        ) {
            val start = extracted.startOffset + extracted.selectionStart
            val end = extracted.startOffset + extracted.selectionEnd
            return minOf(start, end) to maxOf(start, end)
        }
        return editorCursor.reportedSelection()
    }

    /**
     * 跳首尾前真结束 composing：只 finishComposingText 不够，inline 组合跟踪不清掉，
     * onUpdateSelection 的 restoreLostSpan 会把组合区重新标回去、光标被拉回拼音处。
     * 与编辑队列里 input-box 模式的 preserve 路径同一套，只是开头/结尾所有模式都做。
     */
    private fun finishComposingForDocumentJump(ic: InputConnection) {
        val composing = service.candidateState.value.let { it.isComposing || it.inputText.isNotEmpty() }
        runCatching { ic.finishComposingText() }
        if (!service.uiState.value.inputTarget.isInternal) {
            service.finishComposingInputBoxKeepingText()
        }
        if (composing) {
            service.rimeEngine.endComposition(isT9Schema(service.uiState.value.currentSchemaId))
            service.updateUI()
        }
    }

    /** 编辑面板「开头/结尾」（含选择模式扩选到首尾）：同步复探确认到了立刻念，否则延迟复探按意图念。 */
    private fun performDocumentBoundary(ic: InputConnection, toEnd: Boolean, selecting: Boolean) {
        val before = if (selecting) probeSelectionForAnnounce(ic) else null
        finishComposingForDocumentJump(ic)
        val internalEditor = service.uiState.value.inputTarget.takeIf { it.isInternal }?.editText()
        val result = editorCursor.moveToDocumentBoundary(
            ic, toEnd, selecting, keyFallback = internalEditor == null,
        )
        if (result.verifiedAtBoundary == true) {
            announceDocumentBoundary(ic, toEnd, selecting, before, atBoundary = true)
            return
        }
        val session = service.uiState.value.inputSessionId
        scheduleEditAnnounce(DOC_BOUNDARY_REPROBE_MS) {
            if (!editAnnounceStillValid(ic, session, internalEditor)) return@scheduleEditAnnounce
            val atBoundary = editorCursor.probeAtDocumentBoundary(ic, toEnd, selecting)
            FileLogger.diagnostic(
                "EditPanel",
                "docBoundary reprobe toEnd=$toEnd selecting=$selecting atBoundary=$atBoundary " +
                    "target=${result.target} setAccepted=${result.setSelectionAccepted} " +
                    "fallback=${result.fallbackSent}",
            )
            announceDocumentBoundary(ic, toEnd, selecting, before, atBoundary)
            refreshEditPanelStateLocked(ic)
        }
    }

    private fun announceDocumentBoundary(
        ic: InputConnection,
        toEnd: Boolean,
        selecting: Boolean,
        before: SelectionProbe?,
        atBoundary: Boolean?,
    ) {
        // 选择模式选区真变了先念变化段；确认没到边界时不拿变化段冒充成功，念未能跳到。
        if (selecting && before != null && atBoundary != false) {
            selectionChangeText(before, probeSelectionForAnnounce(ic))?.let {
                announceEditFeedback(it)
                return
            }
        }
        val edgeChar = when {
            editSecret() -> null
            selecting -> {
                val selected = selectedText(ic)?.takeIf { it.isNotEmpty() && it.length <= 4096 }
                when {
                    selected != null -> if (toEnd) lastCodePoint(selected) else firstCodePoint(selected)
                    (selectionLength(ic) ?: -1) == 0 ->
                        if (toEnd) probeBefore(ic, 2)?.let { lastCodePoint(it) }
                        else probeAfter(ic, 2)?.let { firstCodePoint(it) }
                    else -> null
                }
            }
            toEnd -> probeBefore(ic, 2)?.let { lastCodePoint(it) }
            else -> probeAfter(ic, 2)?.let { firstCodePoint(it) }
        }
        announceEditFeedback(documentBoundaryAnnouncement(toEnd, editSecret(), atBoundary, edgeChar))
    }

    /**
     * 编辑面板上下键（含选择模式扩选）：移动前记选区，宿主路径延迟复探，只念落点行第一个字。
     * 第三十一版：复探确认宿主吞了 DPAD（选区没变、非文首文末、同会话、无新上下动作）
     * 先补发一次 DPAD，再没变退回逻辑行 setSelection 兜底，见 [handleVerticalReprobe]。
     * [generation] 是动作到达时领的代次，长按连发每步不同，旧步不许补行。
     */
    private fun performVerticalMove(
        ic: InputConnection,
        direction: Int,
        selecting: Boolean,
        source: VerticalMoveSource = VerticalMoveSource.UNKNOWN,
        repeatCount: Int = 0,
        generation: Long = verticalMoveGeneration,
    ) {
        val before = VerticalBefore(
            offsets = selectionOffsets(ic),
            length = selectionLength(ic),
            selection = if (selecting) probeSelectionForAnnounce(ic) else SelectionProbe(null, null),
        )
        val internalEditor = service.uiState.value.inputTarget.takeIf { it.isInternal }?.editText()
        val multiLine = editorIsMultiLine()
        val lines = internalEditorLines()
        val moveAccepted = editorCursor.moveLine(ic, direction, selecting, multiLine, lines)
        val hostDpad = internalEditor == null && multiLine && lines == null
        val pending = PendingVerticalAnnounce(
            ic, direction, selecting, before, moveAccepted,
            service.uiState.value.inputSessionId, internalEditor,
            source = source,
            repeatCount = repeatCount,
            generation = generation,
            hostDpad = hostDpad,
            collapseOnly = !selecting && before.offsets != null &&
                before.offsets.first != before.offsets.second,
        )
        if (hostDpad) {
            // 多行框交给宿主按视觉行走，宿主异步处理 DPAD：立刻探测是移动前的位置，
            // 等 onUpdateSelection 回报（observeEditorSelection 里提前）或延迟复探。
            scheduleVerticalAnnounce(pending, VERTICAL_ANNOUNCE_DELAY_MS)
        } else if (!tryAnnounceVerticalMove(pending, immediate = true)) {
            // 内部框/单行框同步设选区，能确认就当场念了；确认不了延迟复探兜底，不静默。
            scheduleVerticalAnnounce(pending, VERTICAL_ANNOUNCE_DELAY_MS)
        }
    }

    private fun scheduleVerticalAnnounce(
        pending: PendingVerticalAnnounce,
        delayMs: Long,
        /** 选区回报触发的提前复探传 false：只播报/等锚点，不补偿，免得与还在路上的首发叠行。 */
        fullDelayReprobe: Boolean = true,
    ) {
        scheduleEditAnnounce(delayMs) {
            if (!editAnnounceStillValid(pending.ic, pending.session, pending.internalEditor)) {
                return@scheduleEditAnnounce
            }
            handleVerticalReprobe(pending, fullDelayReprobe)
        }
        pendingVerticalAnnounce = pending
    }

    /** 选区动没动：偏移都探得到按偏移比；偏移探不到但长度变了也算动了；其余探不到为 null。 */
    private fun verticalSelectionChanged(
        pending: PendingVerticalAnnounce,
        afterOffsets: Pair<Int, Int>?,
    ): Boolean? {
        val afterLength = afterOffsets?.let { it.second - it.first } ?: selectionLength(pending.ic)
        return when {
            pending.before.offsets != null && afterOffsets != null ->
                pending.before.offsets != afterOffsets
            pending.before.length != null && afterLength != null &&
                pending.before.length != afterLength -> true
            else -> null
        }
    }

    /**
     * 活动端确认在文首（向上）/文末（向下）true、确认不在 false、探不到 null。
     * 选择模式认活动端：锚点贴着边界不算活动端到头（活动端还在中间时照常补偿）。
     */
    private fun verticalAtDocumentEdge(
        pending: PendingVerticalAnnounce,
        afterOffsets: Pair<Int, Int>?,
    ): Boolean? {
        val active = if (pending.selecting) {
            editorCursor.selectionAnchorActive().second
        } else {
            afterOffsets?.first
        }
        if (pending.direction < 0) {
            if (active != null) return active <= 0
            val first = afterOffsets?.first ?: return probeBefore(pending.ic, 1)?.isEmpty()
            // 选区从 0 开始但活动端是哪一头探不到：不猜，探不到就不补偿。
            return if (first > 0) false else null
        }
        if (active != null && afterOffsets != null && active < afterOffsets.second) return false
        val afterEmpty = probeAfter(pending.ic, 1)?.isEmpty() ?: return null
        if (!afterEmpty) return false
        // 选区之后没字了：活动端就是选区末端（或光标折叠）才算在文末。
        return when {
            !pending.selecting -> true
            active != null && afterOffsets != null -> active >= afterOffsets.second
            afterOffsets != null && afterOffsets.first == afterOffsets.second -> true
            else -> null
        }
    }

    /** vertical 诊断日志：带来源/连发次数/代次/补偿段与兜底标记，只记偏移不记文字内容。 */
    private fun logVertical(
        pending: PendingVerticalAnnounce,
        phase: String,
        afterOffsets: Pair<Int, Int>?,
        selectionChanged: Boolean?,
        immediate: Boolean? = null,
        extra: String = "",
    ) {
        FileLogger.diagnostic(
            "EditPanel",
            "vertical phase=$phase direction=${pending.direction} selecting=${pending.selecting} " +
                "source=${pending.source.logName} repeat=${pending.repeatCount} " +
                "generation=${pending.generation} stage=${pending.stage} " +
                "resent=${pending.resent} fallback=${pending.fallbackUsed} " +
                "before=${pending.before.offsets} after=$afterOffsets changed=$selectionChanged " +
                "accepted=${pending.moveAccepted} immediate=$immediate$extra",
        )
    }

    /**
     * 延迟复探（宿主 DPAD 路径）：先按 [verticalCompensation] 决定补不补偿——
     * 选区没变、非文首文末、同会话（调用方已核）、代次最新时，第一段补发一次 DPAD
     * 再复探，第二段退回逻辑行 setSelection（选择模式带锚点）再复探播报；
     * 不补偿时照旧等锚点接回/播报。代次已旧说明有新上下动作，这一步直接丢弃不播报，
     * 免得旧落点盖掉新动作。
     */
    private fun handleVerticalReprobe(pending: PendingVerticalAnnounce, fullDelayReprobe: Boolean = true) {
        if (pending.generation != verticalMoveGeneration) {
            logVertical(pending, "stale", selectionOffsets(pending.ic), null)
            return
        }
        val afterOffsets = selectionOffsets(pending.ic)
        val selectionChanged = verticalSelectionChanged(pending, afterOffsets)
        // 选择活动端在锚点左边：选区已折叠等回报，折叠位置没变就是活动端一步没走，
        // 偏移看着变了也不能当移动成功，要走补偿；折叠位置变了是宿主真动了，等接回锚点。
        val pendingFrom = editorCursor.pendingAnchorFromOffset()
        val pendingAnchorUnmoved = pending.selecting && pendingFrom != null &&
            afterOffsets == (pendingFrom to pendingFrom)
        when (verticalCompensation(
            VerticalCompensationInput(
                hostDpad = pending.hostDpad,
                selectionChanged = selectionChanged,
                pendingAnchorUnmoved = pendingAnchorUnmoved,
                atDocumentEdge = verticalAtDocumentEdge(pending, afterOffsets),
                sameSession = true,
                generationCurrent = true,
                stage = pending.stage,
                collapseOnly = pending.collapseOnly,
                fullDelayReprobe = fullDelayReprobe,
            ),
        )) {
            VerticalCompensation.RESEND_DPAD -> {
                pending.stage = 1
                pending.resent = true
                pending.fastPathed = false
                pending.moveAccepted = editorCursor.resendVerticalHostKey(
                    pending.ic, pending.direction, pending.selecting,
                ) || pending.moveAccepted
                logVertical(pending, "resend", afterOffsets, selectionChanged)
                scheduleVerticalAnnounce(pending, VERTICAL_ANNOUNCE_DELAY_MS)
            }
            VerticalCompensation.LOGICAL_FALLBACK -> {
                pending.stage = 2
                pending.fallbackUsed = true
                pending.fastPathed = false
                pending.moveAccepted = editorCursor.fallbackVerticalLogical(
                    pending.ic, pending.direction, pending.selecting,
                ) || pending.moveAccepted
                logVertical(pending, "fallback", afterOffsets, selectionChanged)
                // setSelection 多数当场生效：确认动了就立刻念；还没确认（宿主异步）
                // 再延迟复探一次按最终位置念，不抢先念未能移动。
                if (tryAnnounceVerticalMove(pending, immediate = true, onlyIfChanged = true)) {
                    refreshEditPanelStateLocked(pending.ic)
                } else {
                    scheduleVerticalAnnounce(pending, VERTICAL_ANNOUNCE_DELAY_MS)
                }
            }
            VerticalCompensation.NONE -> {
                // 活动端在锚点左边的扩选要等宿主回报后接回锚点，接回前选区是折叠的，
                // 这时念会误报已清除选择；多等一轮，最多两轮。
                if (pending.selecting && editorCursor.hasPendingAnchor() && pending.retries < 2) {
                    pending.retries++
                    scheduleVerticalAnnounce(pending, VERTICAL_ANNOUNCE_DELAY_MS)
                    return
                }
                tryAnnounceVerticalMove(pending, immediate = false)
                refreshEditPanelStateLocked(pending.ic)
            }
        }
    }

    /**
     * 复探后念上下移动结果。[immediate] 时只有确认动了/没动（或选区长度变了）才念，
     * 探不到返回 false 交给延迟复探；延迟复探时按 [verticalMoveAnnouncement] 任何情况都念。
     * [onlyIfChanged] 时只在确认动了才念（逻辑行兜底刚设完选区、宿主可能还没生效时用）。
     */
    private fun tryAnnounceVerticalMove(
        pending: PendingVerticalAnnounce,
        immediate: Boolean,
        onlyIfChanged: Boolean = false,
    ): Boolean {
        val ic = pending.ic
        if (pending.selecting && editorCursor.hasPendingAnchor()) return false
        val afterOffsets = selectionOffsets(ic)
        val selectionChanged = verticalSelectionChanged(pending, afterOffsets)
        val segment = if (pending.selecting) {
            selectionChangeText(pending.before.selection, probeSelectionForAnnounce(ic))
        } else null
        if (onlyIfChanged && selectionChanged != true && segment == null) return false
        if (immediate && selectionChanged == null && segment == null) return false
        val secret = editSecret()
        val line = if (!secret && segment == null) {
            probeLineStart(ic, pending.direction, pending.selecting)
        } else LineProbeResult(null, null, null)
        val text = verticalMoveAnnouncement(
            VerticalAnnounceInput(
                direction = pending.direction,
                selecting = pending.selecting,
                secret = secret,
                selectionChanged = selectionChanged,
                moveAccepted = pending.moveAccepted,
                lineFirstChar = line.firstChar,
                atFirstLine = line.atFirstLine,
                atLastLine = line.atLastLine,
                selectionChangeText = segment,
            ),
        )
        logVertical(
            pending, "announce", afterOffsets, selectionChanged, immediate,
            extra = " first=${line.atFirstLine} last=${line.atLastLine}",
        )
        announceEditFeedback(text)
        return true
    }

    private fun isEditLineSeparator(char: Char): Boolean =
        char == '\n' || char == '\r' || char == '\u2028' || char == '\u2029'

    /** 选区起点之前分块探到上一个换行或文首；返回文字与是否已到文首，探不到文字为 null。 */
    private fun probeBeforeChunked(ic: InputConnection): Pair<String?, Boolean> {
        var size = LINE_PROBE_START
        while (true) {
            val text = runCatching { ic.getTextBeforeCursor(size + 1, 0)?.toString() }.getOrNull()
                ?: return null to false
            val reachedStart = text.length <= size
            if (reachedStart || text.any(::isEditLineSeparator) || size >= LINE_PROBE_MAX) {
                return text to reachedStart
            }
            size = minOf(size * 4, LINE_PROBE_MAX)
        }
    }

    /** 选区终点之后分块探到下一个换行或文末；返回文字与是否已到文末，探不到文字为 null。 */
    private fun probeAfterChunked(ic: InputConnection): Pair<String?, Boolean> {
        var size = LINE_PROBE_START
        while (true) {
            val text = runCatching { ic.getTextAfterCursor(size + 1, 0)?.toString() }.getOrNull()
                ?: return null to false
            val reachedEnd = text.length <= size
            if (reachedEnd || text.any(::isEditLineSeparator) || size >= LINE_PROBE_MAX) {
                return text to reachedEnd
            }
            size = minOf(size * 4, LINE_PROBE_MAX)
        }
    }

    /**
     * 落点行第一个字与是不是第一/最后一行。内部框用它自己的 layout 视觉行首；
     * 外部框按逻辑行（实际换行分行，软折行念段落首字），选择模式按活动端拼前后文字。
     */
    private fun probeLineStart(ic: InputConnection, direction: Int, selecting: Boolean): LineProbeResult {
        val target = service.uiState.value.inputTarget
        if (target.isInternal) {
            val editor = target.editText() ?: return LineProbeResult(null, null, null)
            val text = editor.text ?: return LineProbeResult(null, null, null)
            val (_, active) = editorCursor.selectionAnchorActive()
            val position = ((if (selecting) active else null)
                ?: if (direction < 0) minOf(editor.selectionStart, editor.selectionEnd)
                else maxOf(editor.selectionStart, editor.selectionEnd))
                .coerceIn(0, text.length)
            val layout = editor.layout
            if (layout == null) {
                val start = lineStartProbe(
                    text.substring(0, position), reachedDocumentStart = true,
                    text.substring(position),
                )
                return LineProbeResult(
                    start.firstChar, start.atFirstLine,
                    atLastLineProbe(text.substring(position), reachedDocumentEnd = true),
                )
            }
            val line = layout.getLineForOffset(position)
            val lineStart = layout.getLineStart(line)
            val firstChar = when {
                lineStart >= text.length -> ""
                isEditLineSeparator(text[lineStart]) -> ""
                else -> firstCodePoint(text.substring(lineStart, minOf(lineStart + 2, text.length)))
            }
            return LineProbeResult(firstChar, line == 0, line == layout.lineCount - 1)
        }
        val (anchor, active) = editorCursor.selectionAnchorActive()
        val forwardSelecting = selecting && anchor != null && active != null && active > anchor
        val backwardSelecting = selecting && anchor != null && active != null && active < anchor
        val selected = if (forwardSelecting || backwardSelecting) {
            val length = selectionLength(ic)
            if (length != null && length > LINE_PROBE_MAX) null else selectedText(ic)
        } else null
        val (beforeActive, reachedStart) = when {
            forwardSelecting -> {
                if (selected == null) null to false
                else {
                    val (beforeSelection, reached) = probeBeforeChunked(ic)
                    (if (beforeSelection == null) selected else beforeSelection + selected) to
                        (beforeSelection != null && reached)
                }
            }
            else -> probeBeforeChunked(ic)
        }
        val (afterActive, reachedEnd) = when {
            backwardSelecting -> {
                when {
                    selected == null -> null to false
                    selected.any(::isEditLineSeparator) -> selected to false
                    else -> {
                        val (afterSelection, reached) = probeAfterChunked(ic)
                        (if (afterSelection == null) selected else selected + afterSelection) to
                            (afterSelection != null && reached)
                    }
                }
            }
            direction > 0 -> probeAfterChunked(ic)
            else -> probeAfter(ic, 2) to false
        }
        val start = lineStartProbe(beforeActive, reachedStart, afterActive)
        return LineProbeResult(
            start.firstChar, start.atFirstLine,
            atLastLineProbe(afterActive, reachedEnd),
        )
    }

    /**
     * 统计：共 X 字、共 Y 行加光标行列（有选区念已选取 Z 字和选区所在行），文案与
     * 不完整快照/密码框的降级口径都在纯函数 [editorStatisticsAnnouncement] 里。
     * 密码框只念字符数、不念位置，读不到维持「读不到编辑框内容」。
     */
    private fun announceStatistics(ic: InputConnection) {
        val snapshot = readEditSnapshot(ic)
        val window = snapshot?.let {
            EditorTextWindow(
                text = it.text,
                selectionStart = it.selectionStart,
                selectionEnd = it.selectionEnd,
                headComplete = it.headComplete,
                tailComplete = it.tailComplete,
                windowStartOffset = it.windowStartOffset,
            )
        }
        announceEditFeedback(editorStatisticsAnnouncement(window, secret = editSecret()))
    }

    /** 朗读键：有选区念选中文本，否则念全文；空文本念内容为空，读不到降级说明。 */
    private fun announceReadAloud(ic: InputConnection) {
        if (editSecret()) {
            announceEditFeedback("密码框不朗读内容")
            return
        }
        val selected = selectedText(ic)
        if (!selected.isNullOrEmpty()) {
            announceEditFeedback(selected)
            return
        }
        val snapshot = readEditSnapshot(ic)
        when {
            snapshot == null -> announceEditFeedback("读不到编辑框内容")
            snapshot.text.isEmpty() -> announceEditFeedback("内容为空")
            else -> announceEditFeedback(snapshot.text)
        }
    }

    /**
     * 撤销/恢复：沿用 Ctrl+Z / Ctrl+Shift+Z 交给宿主，250ms 后重读全文对比念做了什么；
     * 文本和选区都没变就是没有可撤销/恢复的内容，并禁用该键直到周围文字变化；
     * 读不到全文时降级只念已撤销/已恢复。
     */
    private fun performUndoRedo(ic: InputConnection, redo: Boolean) {
        val before = readEditSnapshot(ic)
        service.sendUndoShortcut(ic, redo = redo)
        val doneText = if (redo) "已恢复" else "已撤销"
        if (before == null) {
            announceEditFeedback(doneText)
            return
        }
        val session = service.uiState.value.inputSessionId
        val scheduled = runCatching {
            service.mainHandler.postDelayed({
                if (service.uiState.value.inputSessionId != session) return@postDelayed
                if (!service.uiState.value.inputTarget.isInternal &&
                    service.currentInputConnection !== ic
                ) return@postDelayed
                val after = readEditSnapshot(ic)
                when {
                    after == null -> announceEditFeedback(doneText)
                    // 快照选区是窗口内本地偏移，撤销对比按绝对偏移比，窗口起点挪了不误判成有变化。
                    after.text == before.text &&
                        after.absoluteSelectionStart == before.absoluteSelectionStart &&
                        after.absoluteSelectionEnd == before.absoluteSelectionEnd -> {
                        if (redo) redoExhausted = true else undoExhausted = true
                        announceEditFeedback(if (redo) "没有可恢复的内容" else "没有可撤销的内容")
                    }
                    else -> {
                        if (redo) undoExhausted = false else redoExhausted = false
                        announceEditFeedback(undoRedoFeedback(before.text, after.text, redo))
                    }
                }
                refreshEditPanelStateLocked(ic)
            }, 250L)
        }.isSuccess
        if (!scheduled) announceEditFeedback(doneText)
    }

    private fun undoRedoFeedback(before: String, after: String, redo: Boolean): String {
        val base = if (redo) "已恢复" else "已撤销"
        if (editSecret() || before == after) return base
        var prefix = 0
        while (prefix < minOf(before.length, after.length) && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (suffix < minOf(before.length, after.length) - prefix &&
            before[before.length - 1 - suffix] == after[after.length - 1 - suffix]
        ) suffix++
        val removed = before.substring(prefix, before.length - suffix)
        val added = after.substring(prefix, after.length - suffix)
        val parts = mutableListOf<String>()
        if (removed.isNotEmpty()) parts += "删除了${segmentOrCount(removed)}"
        if (added.isNotEmpty()) parts += (if (redo) "输入了" else "恢复了") + segmentOrCount(added)
        return if (parts.isEmpty()) base else base + "，" + parts.joinToString("，")
    }
    private val japaneseKanaComposer = JapaneseKanaComposer()
    private var japaneseKanaSession = Long.MIN_VALUE

    internal fun resetEditorSelection() = editorCursor.resetSelection()

    internal fun handleJapaneseKanaAction(action: JapaneseKanaAction) {
        if (service.editorInputPolicy.locksNativeInput) return
        val original = service.currentInputConnection ?: return
        val inputSession = service.uiState.value.inputSessionId
        val profileId = service.uiState.value.currentSchemaId
        service.keyRouter.postRimeJob {
            if (service.currentInputConnection !== original || service.uiState.value.inputSessionId != inputSession ||
                service.rimeEngine.getCurrentSchema() != profileId || service.rimeEngine.isAsciiMode()) return@postRimeJob
            val profile = com.kingzcheung.xime.settings.InputProfiles.current(profileId)
            if (profile.scheme != com.kingzcheung.xime.settings.InputScheme.KANA ||
                profile.layout.kind != com.kingzcheung.xime.settings.LayoutKind.KANA_KEYPAD) return@postRimeJob
            // 假名输入直出模式（类似 MOJi 查词/纯假名输入）：跳过 Rime 汉字转换，单键立即上屏平/片假名。
            if (SettingsPreferences.isJapaneseDirectKanaEnabled(service)) {
                if (service.rimeEngine.getInput().isNotEmpty()) {
                    service.rimeEngine.clearComposition()
                }
                japaneseKanaComposer.reset()
                when (action) {
                    is JapaneseKanaAction.Input -> {
                        val kana = com.kingzcheung.xime.rime.JapaneseDirectKana.romajiToKana(
                            action.romaji,
                            katakana = SettingsPreferences.isJapaneseDirectKanaKatakana(service),
                        ) ?: return@postRimeJob
                        withContext(Dispatchers.Main) {
                            if (service.currentInputConnection !== original || service.uiState.value.inputSessionId != inputSession) return@withContext
                            service.commitText(kana)
                        }
                    }
                    JapaneseKanaAction.Modify -> {
                        withContext(Dispatchers.Main) {
                            if (service.currentInputConnection !== original || service.uiState.value.inputSessionId != inputSession) return@withContext
                            val last = runCatching { original.getTextBeforeCursor(1, 0) }.getOrNull()?.firstOrNull() ?: return@withContext
                            val next = com.kingzcheung.xime.rime.JapaneseDirectKana.cycleKanaModifier(last) ?: return@withContext
                            original.deleteSurroundingText(1, 0)
                            service.commitText(next.toString())
                        }
                    }
                }
                return@postRimeJob
            }
            if (japaneseKanaSession != inputSession) {
                japaneseKanaComposer.reset()
                japaneseKanaSession = inputSession
            }
            service.japaneseInputController.prepareKana(action == JapaneseKanaAction.Modify)
            val before = service.rimeEngine.getInput()
            var result: RimeProcessResult? = null
            val committed = StringBuilder()
            when (action) {
                is JapaneseKanaAction.Input -> {
                    if (action.romaji !in japaneseKanaRomaji) return@postRimeJob
                    var allProcessed = true
                    for (char in action.romaji) {
                        val next = service.rimeEngine.processQueuedKeyAndGetResult(char.code, 0)
                        result = next
                        committed.append(next.committedText)
                        if (!next.processed) { allProcessed = false; break }
                    }
                    if (allProcessed) japaneseKanaComposer.recordInput(before, action.romaji, result?.inputText.orEmpty(), committed.isNotEmpty())
                    else japaneseKanaComposer.reset()
                }
                JapaneseKanaAction.Modify -> {
                    if (japaneseKanaComposer.replacement(before) == null && before.isNotEmpty()) {
                        val boundary = service.rimeEngine.previousJapaneseBoundary(before)
                        japaneseKanaComposer.recordInput(before.take(boundary), before.drop(boundary), before, false)
                    }
                    val replacement = japaneseKanaComposer.replacement(before) ?: return@postRimeJob
                    // 整体改写引擎中的未提交编码，不发送退格，绝不删除宿主里已经上屏的字。
                    if (!service.rimeEngine.setInput(replacement.input)) return@postRimeJob
                    result = service.rimeEngine.getProcessResult(true)
                    committed.append(result.committedText)
                    if (committed.isEmpty()) japaneseKanaComposer.recordReplacement(replacement, result.inputText)
                    else japaneseKanaComposer.reset()
                }
            }
            val finalResult = result ?: return@postRimeJob
            val transformed = service.candidateTransform.transformFor(finalResult)
            withContext(Dispatchers.Main) {
                if (service.currentInputConnection !== original || service.uiState.value.inputSessionId != inputSession ||
                    service.uiState.value.currentSchemaId != profileId) return@withContext
                if (committed.isNotEmpty()) {
                    val text = committed.toString()
                    val digitSpec = if (before.isEmpty() && service.textCommit.digitSeparatorContextAllowed())
                        DigitSeparatorGuess.specFor(text, japanese = true)?.takeIf {
                            DigitSeparatorGuess.digitBefore(runCatching { original.getTextBeforeCursor(1, 0) }.getOrNull())
                        } else null
                    if (digitSpec != null && SettingsPreferences.isDigitSmartPunctuationEnabled(service)) {
                        service.commitText(digitSpec.half.toString())
                        service.digitSeparatorGuess.arm(digitSpec.half, digitSpec.full)
                    } else {
                        val directCaret = if (digitSpec != null) DigitSeparatorGuess.collapsedCaret(original) else null
                        service.commitText(text)
                        if (digitSpec != null) {
                            service.digitSeparatorGuess.armDirectFullWidth(
                                original, directCaret, digitSpec.full, digitSpec.half, SystemClock.uptimeMillis())
                        }
                    }
                }
                service.sessionController.updateUIWithResult(
                    transformed?.let { finalResult.copy(candidates = it.candidates.toTypedArray()) } ?: finalResult,
                    transformed?.actions ?: emptyList(),
                )
            }
        }
    }

    /**
     * [preeditKey] 标记手势类光标移动（键盘滑动、空格滑动）。手势按下时界面可能还没认出组合
     * （九键解码慢时常见），排队执行时却已在拼音：此时与按下时就在拼音一样转为编码内移动，
     * 编码内移动不可用时放弃这一步——绝不把未完成的拼音定格进输入框，也不清空 Rime。
     * 工具栏等明确的编辑命令不传 [preeditKey]，沿用原行为。
     */
    // 内部输入框每次新建连接会让 EditorCursor 当成换了输入框而丢掉选择锚点，同一输入框复用一个连接。
    private var internalConnection: Pair<android.widget.EditText, InputConnection>? = null

    internal fun internalConnectionFor(editor: android.widget.EditText): InputConnection? =
        internalConnection?.takeIf { it.first === editor }?.second
            ?: editor.onCreateInputConnection(android.view.inputmethod.EditorInfo())?.also { internalConnection = editor to it }

    private fun editCursor(finishComposition: Boolean = true, preeditKey: (() -> String?)? = null, action: (InputConnection) -> Unit) {
        val target = service.uiState.value.inputTarget
        if (target.isInternal) {
            val editor = target.editText() ?: return // Never fall back to the host when an internal editor owns input.
            val connection = internalConnectionFor(editor) ?: return
            editorCursor.observeSelection(connection, editor.selectionStart, editor.selectionEnd)
            action(connection)
            return
        }
        internalConnection = null
        val original = service.currentInputConnection ?: return
        val inputSession = service.uiState.value.inputSessionId
        service.keyRouter.postRimeJob {
            withContext(Dispatchers.Main) {
                // 焦点/会话检查与清理必须在同一个主线程任务内，中间不可挂起，
                // 否则队列里旧输入框的编辑操作可能清掉新输入框的组合串。
                if (service.currentInputConnection !== original || service.uiState.value.inputSessionId != inputSession ||
                    service.uiState.value.inputTarget.isInternal) {
                    return@withContext
                }
                val composing = service.candidateState.value.let { it.isComposing || it.inputText.isNotEmpty() }
                if (preeditKey != null && composing) {
                    preeditKey()?.let { service.keyboardCallbacks?.onPreeditCursorMove?.invoke(it) }
                    return@withContext
                }
                val preserveComposition = finishComposition &&
                    TerminalEditor.inputTextLocation(service) == SettingsPreferences.INPUT_TEXT_INPUT_BOX &&
                    service.candidateState.value.isComposing
                if (preserveComposition) {
                    service.finishComposingInputBoxKeepingText()
                    service.rimeEngine.endComposition(isT9Schema(service.uiState.value.currentSchemaId))
                }
                action(original)
                if (preserveComposition) service.updateUI()
            }
        }
    }

    /** 编辑面板动作统一入口：和移光标同一个队列执行，动作后立刻重读 20 键禁用状态。 */
    private fun editAction(finishComposition: Boolean = true, action: (InputConnection) -> Unit) {
        editCursor(finishComposition) { ic ->
            action(ic)
            refreshEditPanelStateLocked(ic)
        }
    }

    /**
     * 空格上下滑、实体键盘上下键之外的“上/下”：与编辑面板的上下键同一规则，多行框按宿主排版的视觉行，
     * 单行框只在文本内移动（审计 F11：以前自动折行的长段落一下跳到段首/段尾）。
     */
    internal fun moveEditorCursorVertical(steps: Int, selecting: Boolean = false, onStep: () -> Unit = {}) {
        // 这也是新的上下动作：编辑面板上一步的复探补偿见代次已旧就不再补行。
        verticalMoveGeneration++
        editCursor(preeditKey = { "preedit_cursor:${if (steps < 0) "start" else "end"}" }) { connection ->
            if (terminalTakesKeys(connection)) {
                // 终端里上下键就是翻命令历史，原样发出去。
                TerminalEditor.sendKeys(connection, if (steps < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN, abs(steps), onStep)
                return@editCursor
            }
            val multiLine = editorIsMultiLine()
            val lines = internalEditorLines()
            repeat(abs(steps).coerceAtMost(1000)) {
                if (!editorCursor.moveLine(connection, steps.sign, selecting, multiLine, lines)) return@editCursor
                onStep()
            }
        }
    }

    internal fun observeEditorSelection(start: Int, end: Int) {
        service.currentInputConnection?.let {
            editorCursor.observeSelection(it, start, end)
            selectAllGuard.selectionReported(it, start, end)
        }
        // 上下移动在等宿主处理方向键：选区回报变了就提前复探播报，不等满延迟。
        // 代次已旧（已有新上下动作）不提前，旧步的复探会自己丢弃。
        pendingVerticalAnnounce?.let { pending ->
            val before = pending.before.offsets
            if (!pending.fastPathed && pending.generation == verticalMoveGeneration &&
                start >= 0 && end >= 0 && before != null &&
                (before.first != minOf(start, end) || before.second != maxOf(start, end))
            ) {
                pending.fastPathed = true
                // 提前复探不补偿：选择折叠的回报也会触发这里，首发可能还在宿主路上。
                scheduleVerticalAnnounce(pending, VERTICAL_REPORT_DELAY_MS, fullDelayReprobe = false)
            }
        }
        // 编辑面板开着时选区/文本变化（点输入框、宿主自己改字）也要刷新禁用状态；防抖合并连发回报。
        if (editPanelActive && !editStateRefreshPending) {
            editStateRefreshPending = true
            runCatching { service.mainHandler.postDelayed(editStateRefreshRunnable, 120L) }
                .onFailure { editStateRefreshPending = false }
        }
    }

    /**
     * 拖动、空格上下滑移光标时按终端发原始方向键：真终端才这样。声明 TYPE_NULL、读得出文字的文本框
     * （[TerminalEditor.readableTextBox]）按普通输入框移，到头就停，不往文末再发右键把键盘收起（#403）。
     */
    private fun terminalTakesKeys(ic: InputConnection): Boolean {
        if (!service.isTerminalEditor()) return false
        val inputType = service.currentInputEditorInfo?.inputType ?: return true
        return !TerminalEditor.readableTextBox(inputType, ic)
    }

    /** Main thread, called inside the existing key FIFO; never enqueue a second cursor job. */
    internal fun moveHardwareCursor(event: KeyEvent) {
        selectAllGuard.cancel()
        val target = service.uiState.value.inputTarget
        val internalEditor = target.editText()
        val ic = if (target.isInternal) {
            internalEditor?.let(::internalConnectionFor) ?: return
        } else service.currentInputConnection ?: return
        if (internalEditor != null) editorCursor.observeSelection(ic, internalEditor.selectionStart, internalEditor.selectionEnd)
        // 终端读不到文字，下面的文内移动永远原地不动；方向键连同 Shift/Ctrl 交给终端自己处理。
        if (!target.isInternal && service.isTerminalEditor()) return TerminalEditor.forward(ic, event)
        editorCursor.movePhysical(ic, event.keyCode, event.isShiftPressed,
            byWord = event.isCtrlPressed, toBoundary = event.isAltPressed || event.isMetaPressed,
            lines = internalEditor?.takeIf { target.isInternal }?.let(::InternalEditorLines),
            multiLine = !target.isInternal && editorIsMultiLine())
    }

    /**
     * 拖动移光标（长按空格、键盘区滑动）的每一格。每格仍排一个队列任务，但轮到的任务把攒下的格子一次做完，
     * 见 [PendingCursorSteps]：宿主回话慢时不再一格等一格（用户 10-31：长按空格滑动延迟很大）。
     */
    internal fun moveEditorCursor(steps: Int, selecting: Boolean = false, onStep: () -> Unit = {}) {
        if (steps == 0) return
        val session = service.uiState.value.inputSessionId
        pendingCursorSteps.add(steps, selecting, session)
        editCursor(preeditKey = { pendingCursorSteps.drainNet(session)?.let { "preedit_cursor:$it" } }) { ic ->
            for (run in pendingCursorSteps.drain(session)) {
                if (terminalTakesKeys(ic)) TerminalEditor.sendKeys(ic,
                    if (run.steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT, abs(run.steps), onStep)
                else editorCursor.moveWithFeedback(ic, run.steps, run.selecting, onStep)
            }
        }
    }

    /**
     * 日语打字中（读音还没上屏）长按空格、底部留白滑动、空格上下滑：挪读音里的光标，不挪输入框光标（11-05 用户反馈：
     * 以前拖了没反应）。和按键同一个队列。不是日语打字中返回 false，照旧走拼音编辑或输入框光标。
     */
    internal fun moveJapaneseReadingCaret(steps: Int): Boolean {
        if (steps == 0 || !japaneseReadingOnScreen()) return false
        service.keyRouter.postRimeJob("japanese_caret") { service.japaneseInputController.moveCaret(steps) }
        return true
    }

    /** 日语读音正显示着（不在英数、键盘自己的输入框里）。 */
    internal fun japaneseReadingOnScreen(): Boolean {
        val state = service.uiState.value
        if (state.isAsciiMode || !state.inputProfile.capabilities.japaneseConversion || state.inputTarget.isInternal ||
            state.quickSendFormFocused || state.toolPanelInputFocused) return false
        return service.candidateState.value.let { it.isComposing || it.inputText.isNotEmpty() }
    }

    /** 已在按键队列中，不能再次排队，否则长按方向键会积压到后续操作之后。 */
    internal suspend fun moveJapaneseCursorFromKeyQueue(steps: Int) {
        val original = service.currentInputConnection ?: return
        val owner = service.uiState.value.inputSessionId
        withContext(Dispatchers.Main) {
            if (service.currentInputConnection === original && service.uiState.value.inputSessionId == owner) {
                editorCursor.move(original, steps)
            }
        }
    }

    /**
     * 编辑面板的「复制」。先交给应用；应用不接复制菜单（有的应用自己画的编辑器，选区是应用自己选的，
     * 剪切能用、复制没反应，用户 11-09 转述 MT 管理器）时，键盘把选中的字写进系统剪贴板。
     */
    private fun copySelection(connection: InputConnection): Boolean {
        if (!com.kingzcheung.xime.settings.IncognitoState.passwordField && connection.hasEmptySelection()) return false
        if (connection.performContextMenuAction(android.R.id.copy)) return true
        // 密码框不让复制是应用有意的，键盘不替它复制。
        if (com.kingzcheung.xime.settings.IncognitoState.passwordField) return false
        val selected = connection.getSelectedText(InputConnection.GET_TEXT_WITH_STYLES)?.takeIf { it.isNotEmpty() } ?: return false
        return runCatching {
            val clipboard = service.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(null, selected))
        }.onFailure { Log.w("ImeSchemaController", "Could not copy the selection", it) }.isSuccess
    }

    /**
     * 编辑面板的「剪切」。先交给应用；应用不接剪切菜单时，键盘把选中的字写进系统剪贴板再删掉（和 [copySelection] 同一规则）。
     */
    private fun cutSelection(connection: InputConnection): Boolean {
        if (!com.kingzcheung.xime.settings.IncognitoState.passwordField && connection.hasEmptySelection()) return false
        if (connection.performContextMenuAction(android.R.id.cut)) return true
        if (com.kingzcheung.xime.settings.IncognitoState.passwordField) return false
        val selected = connection.getSelectedText(InputConnection.GET_TEXT_WITH_STYLES)?.takeIf { it.isNotEmpty() } ?: return false
        val copied = runCatching {
            val clipboard = service.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(null, selected))
        }.onFailure { Log.w("ImeSchemaController", "Could not cut the selection", it) }.isSuccess
        // 没写进剪贴板就不删，免得字丢了。
        if (copied) connection.commitText("", 1)
        return copied
    }

    /** 粘贴：先交给应用，应用不接或没粘上时输入法读剪贴板上屏，见 [EditorPaste]。键盘自己的输入框照旧交给它自己。 */
    private fun pasteClipboard(connection: InputConnection, plain: Boolean): Boolean {
        service.dismissPredictionsForPaste()
        // 编辑面板/工具栏粘贴系统剪贴板：粘上后按文本匹配把历史里那条补置顶（拿不到记录 id 的路）。
        val clipText = service.clipboardTextForPaste()
        if (service.uiState.value.inputTarget.isInternal) {
            val accepted = connection.performContextMenuAction(if (plain) android.R.id.pasteAsPlainText else android.R.id.paste)
            if (accepted) {
                service.hideClipboardSuggestionsAfterPaste()
                clipText?.let { service.clipboardManager.moveToTopByText(it) }
            }
            return accepted
        }
        val session = service.uiState.value.inputSessionId
        val pasted = editorPaste.paste(connection, plain) {
            service.currentInputConnection === connection && service.uiState.value.inputSessionId == session &&
                !service.uiState.value.inputTarget.isInternal && !service.candidateState.value.isComposing
        }
        if (pasted) {
            service.hideClipboardSuggestionsAfterPaste()
            clipText?.let { service.clipboardManager.moveToTopByText(it) }
        }
        else if (plain) Toast.makeText(service, "剪贴板里没有文字", Toast.LENGTH_SHORT).show()
        return pasted
    }

    // 编辑面板的所有动作与选择、移光标同一个按键队列、同一个输入框，按点的顺序执行（审计 F05：
    // 以前全选/复制/剪切/粘贴/撤销直接作用于当前连接，排在前面的扩选还没执行就剪了旧选区）。
    // 每个动作后刷新 20 键禁用状态；读屏模式下按用户口径播报结果（见 announceEditFeedback 一带）。
    internal fun handleToolbarEditingAction(rawAction: String) {
        // 上下键动作串可带读屏来源后缀（@lift/@long_first/@repeat:N）：解析后剥掉，
        // 下面分发与终端路径只认基础动作；代次在动作到达时就递增（不等队列执行），
        // 上一步的复探补偿见代次已旧就不再补行，长按连发不重复走行。
        val verticalAction = parseVerticalAction(rawAction)
        val action = verticalAction?.baseAction ?: rawAction
        val verticalGeneration = if (verticalAction != null) ++verticalMoveGeneration
            else verticalMoveGeneration
        // 新动作先取消上一条待播（长按连发上下只念最后落点，旧待播不许盖掉新动作的播报）；
        // 本动作若要延迟播报，会在执行时重新排。
        cancelPendingEditAnnounce()
        if (service.currentInputConnection == null &&
            !service.uiState.value.inputTarget.isInternal
        ) return
        if (action != "select_all") selectAllGuard.cancel()
        if (action == "select_reset") {
            // 收起编辑面板：清选择锚点；选择模式里收起要念清除选择。
            val wasSelecting = editSelecting
            editSelecting = false
            editPanelActive = false
            editCursor(finishComposition = false) { editorCursor.resetSelection() }
            if (wasSelecting) announceEditFeedback("已清除选择")
            return
        }
        // 编辑面板长按结尾/开头（旧面板段尾/段首，11-30）：发真的 Tab / Shift+Tab 键，由输入框自己决定是缩进、补全还是跳到下一格。
        EditorTabKey.backwardFor(action)?.let { backward ->
            val target = service.uiState.value.inputTarget
            if (target.isInternal) {
                // 键盘自己的输入框收不到发过去的按键：多行的直接插一个制表符，单行的（搜索框）没有下一格，不做什么。
                if (!backward && editorIsMultiLine()) editAction { it.commitText("\t", 1) }
            } else editAction { EditorTabKey.send(it, backward) }
            return
        }
        if (service.isTerminalEditor() && !selectsInTerminalTypedTextBox(action)) {
            val key = TerminalEditor.keyForEditingAction(action)
            when {
                key != null -> editAction { TerminalEditor.sendKeys(it, key) }
                action == "paste" || action == "paste_plain" -> editAction {
                    val clip = service.clipboardTextForPaste()
                    service.pasteIntoTerminal()
                    announceEditFeedback(
                        if (clip.isNullOrEmpty()) "没有可粘贴的内容"
                        else "已粘贴${charCount(clip)}字",
                    )
                }
                // 复制交给宿主：有自己选区的终端会处理，不处理也不出错。撤销（Ctrl+Z 会挂起前台程序）、
                // 剪切、全选和选择模式在终端里没有意义，不发任何东西。
                // 类型声明错、其实是文本框的（谷歌通讯录 0x2060，缺文本类别）读得出光标：没选字就不发，免得把剪贴板清空（#654）。
                action == "copy" -> editAction {
                    if (!it.hasEmptySelection() && it.performContextMenuAction(android.R.id.copy)) {
                        announceEditFeedback("已复制")
                    }
                }
                action == "statistics" || action == "read_aloud" ->
                    announceEditFeedback("读不到编辑框内容")
                action == "undo" -> announceEditFeedback("没有可撤销的内容")
                action == "redo" -> announceEditFeedback("没有可恢复的内容")
                action == "select_begin" -> {
                    editSelecting = true
                    announceEditFeedback("开始选择")
                }
                action == "select_end" -> {
                    editSelecting = false
                    announceEditFeedback("已取消选择")
                }
            }
            return
        }
        when (action) {
            "undo", "redo" -> editAction { performUndoRedo(it, redo = action == "redo") }
            // Ctrl+回车：发送（见 EnterKeyAction.ctrlEnter）。
            "send" -> editAction { service.keyRouter.performIdleEnter(it, ctrl = true) }
            // Shift+回车：换行，不管应用把回车设成什么（见 EnterKeyAction.shiftEnter）。
            "newline" -> editAction { service.keyRouter.performIdleEnter(it, shift = true) }
            "statistics" -> editAction { announceStatistics(it) }
            "read_aloud" -> editAction { announceReadAloud(it) }
            "select_all" -> editAction { ic ->
                selectAllGuard.selectAll(ic)
                // 只问选区长度不搬运全文，大文档全选也不把整段文字读回来数。
                val selectedLength = selectionLength(ic) ?: selectedText(ic)?.length ?: 0
                when {
                    selectedLength > 0 ->
                        announceEditFeedback("已全选，共${selectedLength}字")
                    probeBefore(ic, 1)?.isEmpty() == true && probeAfter(ic, 1)?.isEmpty() == true ->
                        announceEditFeedback("内容为空")
                    else -> announceEditFeedback("已全选")
                }
            }
            "copy", "cut" -> editAction { ic ->
                val verb = if (action == "copy") "已复制" else "已剪切"
                // 选区不大时读内容回念（不超过 20 字念内容）；大选区只按长度念字数，不搬运全文。
                val selectionLength = selectionLength(ic)
                val selected = if (editSecret() || (selectionLength != null && selectionLength > 64)) {
                    null
                } else {
                    selectedText(ic)
                }
                val count = selected?.let { charCount(it) } ?: selectionLength ?: 0
                val succeeded = if (action == "copy") copySelection(ic) else cutSelection(ic)
                when {
                    succeeded && count > 0 -> announceEditFeedback(
                        if (selected != null && count <= 20) "$verb，$selected" else "$verb${count}字",
                    )
                    succeeded -> announceEditFeedback(verb)
                    editSecret() -> announceEditFeedback(
                        if (action == "copy") "密码框不能复制" else "密码框不能剪切",
                    )
                    count > 0 -> announceEditFeedback(
                        if (action == "copy") "复制失败" else "剪切失败",
                    )
                }
            }
            "paste", "paste_plain" -> editAction { ic ->
                val clip = service.clipboardTextForPaste()
                val hasClip = clipboardHasContent()
                val pasted = pasteClipboard(ic, plain = action == "paste_plain")
                when {
                    pasted && !clip.isNullOrEmpty() ->
                        announceEditFeedback("已粘贴${charCount(clip)}字")
                    pasted -> announceEditFeedback("已粘贴")
                    hasClip -> announceEditFeedback("粘贴失败")
                    else -> announceEditFeedback("没有可粘贴的内容")
                }
            }
            "select_begin" -> editAction { ic ->
                editSelecting = true
                editorCursor.beginSelection(ic)
                val length = selectionLength(ic) ?: 0
                announceEditFeedback(
                    if (length > 0) "开始选择，已选中${length}字" else "开始选择",
                )
            }
            "select_end" -> editAction(finishComposition = false) { ic ->
                val hadSelection = (selectionLength(ic) ?: 0) > 0
                // 取消选择收拢光标到选区末端退出；读不到选区时退回保留活动端的旧收拢。
                if (!editorCursor.collapseToSelectionEnd(ic)) editorCursor.endSelection(ic)
                editSelecting = false
                announceEditFeedback(if (hadSelection) "已清除选择" else "已取消选择")
            }
            "doc_start", "doc_end" -> editAction { ic ->
                performDocumentBoundary(ic, toEnd = action == "doc_end", selecting = false)
            }
            "select_doc_start", "select_doc_end" -> editAction { ic ->
                performDocumentBoundary(ic, toEnd = action == "select_doc_end", selecting = true)
            }
            "home", "end" -> editAction { ic ->
                val toEnd = action == "end"
                editorCursor.moveToParagraphBoundary(ic, toEnd = toEnd, selecting = false)
                announceCursorPosition(ic, if (toEnd) 1 else -1)
            }
            "select_paragraph_start", "select_paragraph_end" -> editAction { ic ->
                val toEnd = action.endsWith("end")
                val before = probeSelection(ic)
                editorCursor.moveToParagraphBoundary(ic, toEnd = toEnd, selecting = true)
                announceSelectionChange(ic, before, if (toEnd) 1 else -1)
            }
            "arrow_left", "arrow_right" -> editAction { ic ->
                val direction = if (action.endsWith("left")) -1 else 1
                editorCursor.move(ic, direction, selecting = false)
                announceCursorPosition(ic, direction)
            }
            "select_arrow_left", "select_arrow_right" -> editAction { ic ->
                val direction = if (action.endsWith("left")) -1 else 1
                val before = probeSelection(ic)
                editorCursor.move(ic, direction, selecting = true)
                announceSelectionChange(ic, before, direction)
            }
            "line_start", "line_end" -> editAction { ic ->
                val toEnd = action.endsWith("end")
                editorCursor.moveToLineBoundary(ic, toEnd = toEnd, selecting = false, lines = internalEditorLines())
                announceCursorPosition(ic, if (toEnd) 1 else -1)
            }
            "select_line_start", "select_line_end" -> editAction { ic ->
                val toEnd = action.endsWith("end")
                val before = probeSelection(ic)
                editorCursor.moveToLineBoundary(ic, toEnd = toEnd, selecting = true, lines = internalEditorLines())
                announceSelectionChange(ic, before, if (toEnd) 1 else -1)
            }
            "arrow_up", "arrow_down", "select_arrow_up", "select_arrow_down" -> editAction { ic ->
                performVerticalMove(
                    ic,
                    direction = verticalAction?.direction ?: if (action.endsWith("up")) -1 else 1,
                    selecting = verticalAction?.selecting ?: action.startsWith("select_"),
                    source = verticalAction?.source ?: VerticalMoveSource.UNKNOWN,
                    repeatCount = verticalAction?.repeatCount ?: 0,
                    generation = verticalGeneration,
                )
            }
        }
    }

    /** 见 [TerminalEditor.editsLikeTextBox]。全选、开始选择时记一行（只记应用包名、输入类型和走了哪条路），真机核对用。 */
    private fun selectsInTerminalTypedTextBox(action: String): Boolean {
        val connection = service.currentInputConnection ?: return false
        val info = service.currentInputEditorInfo ?: return false
        val textBox = TerminalEditor.editsLikeTextBox(action, info.inputType, connection)
        // 真机核对用：选择、全选在这类框里走了哪条路（读不出文字的照旧按终端，什么都不发）。
        if (action == "select_all" || action == "select_begin")
            FileLogger.w(XimeInputMethodService.TAG, "Terminal-type editor ${info.packageName} " +
                "type=0x${Integer.toHexString(info.inputType)}: $action ${if (textBox) "as text box" else "unreadable, as terminal"}")
        return textBox
    }

    /**
     * 键盘自己的输入框（剪贴板编辑、新增固定、剪贴板搜索）：上下、行首行尾按它自己的排版设选区。
     * 它们在没有窗口焦点的键盘窗口/悬浮窗里，发过去的方向键会被系统丢掉；应用的输入框为 null，照旧。
     */
    private fun internalEditorLines(): EditorCursor.VisualLines? =
        service.uiState.value.inputTarget.takeIf { it.isInternal }?.editText()?.let(::InternalEditorLines)

    /** 只有声明多行的文本框才交给宿主按视觉行移动；单行框里宿主的上下键可能移走焦点。 */
    private fun editorIsMultiLine(): Boolean {
        val target = service.uiState.value.inputTarget
        val type = if (target.isInternal) target.editText()?.inputType else service.currentInputEditorInfo?.inputType
        return type != null && type and android.text.InputType.TYPE_MASK_CLASS == android.text.InputType.TYPE_CLASS_TEXT &&
            type and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
    }

    internal fun applyPageSizeSetting(schemaId: String) {
        val userPageSize = SettingsPreferences.getPageSize(service)
        if (userPageSize > 0) {
            service.rimeEngine.setPageSize(schemaId, userPageSize)
        }
    }

    internal fun toggleHandwriting() {
        if (service.editorInputPolicy.locksNativeInput) return
        val model = service.keyboardViewModel
        if (model.exitTemporaryHandwriting()) {
            com.kingzcheung.xime.handwriting.HandwritingEngine.release()
            return
        }
        if (model.page.value == com.kingzcheung.xime.keyboard.KeyboardPage.Main(com.kingzcheung.xime.keyboard.MainType.HANDWRITING)) {
            switchSchema(service.previousSchemaId.ifEmpty { service.rimeEngine.getCurrentSchema() }.ifEmpty { "rime_ice" })
            return
        }
        val language = service.uiState.value.inputProfile.language
        // 中文、英文、日语都由内置汉字手写模型服务（英文取其中字母，假名拿它的输出比对模板），不需要公式模型
        val templateHandwriting = com.kingzcheung.xime.handwriting.HandwritingTemplates.Script.forLanguage(language)
            ?.available(service) == true
        val recognitionLanguage = com.kingzcheung.xime.handwriting.HandwritingLanguages.recognitionLanguageForKeyboard(language)
        if (recognitionLanguage == null && !templateHandwriting) {
            Toast.makeText(service, com.kingzcheung.xime.handwriting.HandwritingLanguages.unavailableMessage(language), Toast.LENGTH_SHORT).show()
            return
        }
        if (!templateHandwriting && !com.kingzcheung.xime.handwriting.HandwritingEngine.hasModel(service, recognitionLanguage!!)) {
            Toast.makeText(service, "请先下载手写模型", Toast.LENGTH_SHORT).show()
            // 直接打开手写模型的下载页；「模型管理」只列已安装的，没装时那里没有下载入口。
            openSettings(HANDWRITING_MODEL_DOWNLOAD_ROUTE)
            return
        }
        service.editorInputPolicy.choose(false)
        model.enterTemporaryHandwriting()
    }

    /** 手写板此刻开着（临时手写或手写方案页），给拔笔自动手写判断（[PenAutoHandwriting]）。 */
    internal fun handwritingShowing(): Boolean = handwritingOpen()

    /**
     * 拔笔、用笔点输入框自动进手写（[PenAutoHandwriting]）：和工具栏「手写」同一个临时手写（记住原来的键盘），
     * 但不弹提示、不跳下载页——自动的事做不了就安静地不做（模型没装、这种语言不能手写、密码框）。
     */
    internal fun enterHandwritingForPen(): Boolean {
        if (service.editorInputPolicy.locksNativeInput || handwritingOpen()) return false
        val language = service.uiState.value.inputProfile.language
        val templateHandwriting = com.kingzcheung.xime.handwriting.HandwritingTemplates.Script.forLanguage(language)
            ?.available(service) == true
        val recognitionLanguage = com.kingzcheung.xime.handwriting.HandwritingLanguages.recognitionLanguageForKeyboard(language)
        if (!templateHandwriting && (recognitionLanguage == null ||
                !com.kingzcheung.xime.handwriting.HandwritingEngine.hasModel(service, recognitionLanguage))) {
            FileLogger.w(XimeInputMethodService.TAG, "pen auto handwriting skipped: no handwriting for $language")
            return false
        }
        service.editorInputPolicy.choose(false)
        service.keyboardViewModel.enterTemporaryHandwriting()
        return service.keyboardViewModel.hasTemporaryHandwriting
    }

    /** 插回笔、用手指点输入框：退出自动开的临时手写，回到进之前的键盘（小鹤、九键、14 键、自建照原样）。 */
    internal fun leaveHandwritingForPen() {
        if (service.keyboardViewModel.exitTemporaryHandwriting()) com.kingzcheung.xime.handwriting.HandwritingEngine.release()
    }

    /**
     * [stayInHandwriting]：手写开着时换方案，新语言能手写就留在手写（换语言的老规矩）；
     * 从布局选择里点了布局时为 false，回到所选键盘（平板复现：手写时点 26 键仍停在手写）。
     * [quiet]：设置页已经说了换成什么（[com.kingzcheung.xime.settings.ImeSchemaRequests]），不再弹「已切换输入方案」。
     */
    internal fun switchSchema(schemaId: String, stayInHandwriting: Boolean = true, quiet: Boolean = false,
                              fromPending: Boolean = false) {
        if (service.editorInputPolicy.locksNativeInput) return
        // 切方案/语言前先定格正在组合的韩语音节，避免组合区遗留到新语言里。
        service.keyRouter.finishHangulComposition(finishSpan = true)
        // 等着换的方案还没好，用户又点了别的：不等了，「正在准备」跟着去掉。
        if (!fromPending && pendingSchema != null && pendingSchema != schemaId) clearPending()
        if (schemaId == com.kingzcheung.xime.settings.InputModes.ENGLISH) {
            service.keyRouter.postRimeJob {
                // 点的是「英文 · 直接输入」：记下这个选择，之后语言键切英文也用直接输入（不是单词方案）。
                if (!service.editorInputPolicy.scoped) InputModes.selectProfile(service, InputModes.ENGLISH, InputLanguage.ENGLISH)
                if (!service.rimeEngine.isAsciiMode() && !switchInputMethod(targetLanguage = InputLanguage.ENGLISH,
                        englishProfile = InputModes.ENGLISH)) return@postRimeJob
                val engineSchema = service.rimeEngine.getCurrentSchema()
                service.editorInputPolicy.choose(true, engineSchema)
                service.sessionController.persistSchemaOption("ascii_mode", true)
                withContext(Dispatchers.Main) {
                    val keepHandwriting = stayInHandwriting && handwritingOpen()
                    com.kingzcheung.xime.handwriting.HandwritingEngine.release()
                    service.keyboardViewModel.discardTemporaryHandwriting()
                    service.keyboardViewModel.asciiStateMachine.reset()
                    service.keyboardViewModel.switchMain(com.kingzcheung.xime.keyboard.MainType.FULL)
                    service.keyboardViewModel.dispatch(com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(true, engineSchema))
                    reopenHandwriting(keepHandwriting, InputLanguage.ENGLISH)
                    if (engineSchema.isNotEmpty() && !service.editorInputPolicy.scoped) SettingsPreferences.setCurrentSchema(service, engineSchema,
                        com.kingzcheung.xime.settings.InputModes.languageOf(engineSchema, service.uiState.value.schemas))
                    service.uiState.value = service.uiState.value.copy(isAsciiMode = true)
                    service.sessionController.updateSchemaName()
                }
            }
            return
        }
        if (com.kingzcheung.xime.settings.InputModes.languageOf(schemaId, service.uiState.value.schemas) !in
            com.kingzcheung.xime.settings.LanguagePreferences.enabled(service)) return
        if (isHandwritingSchema(schemaId)) {
            // 检查手写模型文件是否已下载
            if (!com.kingzcheung.xime.handwriting.HandwritingEngine.hasModel(service)) {
                FileLogger.w(XimeInputMethodService.TAG, "Handwriting model not found, redirecting to download")
                android.widget.Toast.makeText(
                    service, "请先下载手写模型", android.widget.Toast.LENGTH_LONG
                ).show()
                openSettings(HANDWRITING_MODEL_DOWNLOAD_ROUTE)
                return
            }
            service.keyboardViewModel.discardTemporaryHandwriting()
            service.previousSchemaId = service.rimeEngine.getCurrentSchema()
            if (!service.editorInputPolicy.scoped) SettingsPreferences.setCurrentSchema(service, schemaId,
                        com.kingzcheung.xime.settings.InputModes.languageOf(schemaId, service.uiState.value.schemas))
            service.editorInputPolicy.choose(false, schemaId)
            service.keyboardViewModel.switchMain(com.kingzcheung.xime.keyboard.MainType.HANDWRITING)
            // 手写模型按"用键盘时加载"管理：切到手写方案即展示手写键盘，
            // 由 HandwritingKeyboardLayout 创建时（LaunchedEffect）负责加载，
            // 此处不重复加载（避免与布局初始化并发双 bind/load）
            service.sessionController.updateSchemaName()
            return
        }
        // 部署还在跑：切换会卡在引擎锁上，等部署完才动，中间什么都不显示（11-23 平板实测点了 18 秒才换、没转圈）。
        // 先转圈等着，部署完自动换上。
        if (com.kingzcheung.xime.rime.SchemaChangeApplier.applying.value || service.rimeEngine.isMaintaining()) {
            holdUntilPrepared(schemaId)
            return
        }
        // 显式选择语言方案与普通按键串行，成功后一次性更新引擎、页面和模式记忆。
        service.keyRouter.postRimeJob {
            try {
                val targetLanguage = InputModes.languageOf(schemaId, service.uiState.value.schemas)
                if (targetLanguage !in LanguagePreferences.enabled(service)) return@postRimeJob
                // 长按语言列表换语言：和语言键一样先结束没打完的拼音，不留在新键盘的候选栏里（12-07 平板：
                // 中文打着 bu ga 选德语，德语键盘上方还挂着「不尴 不大」；越南语的 qweas 带回了中文 14 键）。
                // 同一语言里换布局不动。
                if (targetLanguage != currentLanguage() && !finishInputBeforeLanguageChange()) return@postRimeJob
                val englishSource = if (targetLanguage == InputLanguage.ENGLISH)
                    service.uiState.value.nativeKeyboardLayout() else null
                applyPageSizeSetting(schemaId)
                if (!service.rimeEngine.switchSchema(schemaId)) {
                    // 刚打开的方案还在部署（引擎在编译）：不是失败，记下来，好了自动换上。
                    val preparing = service.rimeEngine.isMaintaining() ||
                        com.kingzcheung.xime.rime.SchemaChangeApplier.applying.value
                    withContext(Dispatchers.Main) {
                        when {
                            preparing -> holdUntilPrepared(schemaId)
                            fromPending -> failPending(schemaId, RimeConfigHelper.deploymentProblem(service)
                                .ifEmpty { "方案尚未生效" } + "。若问题仍然存在，请在「已安装的方案」中点击「重新部署(修复)」")
                            else -> Toast.makeText(service, "方案尚未生效，请稍后重试。若问题仍然存在，请在「已安装的方案」中点击「重新部署(修复)」",
                                Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@postRimeJob
                }
                // 英文是独立入口；选中中文/日语方案必须退出此前遗留的 ASCII 模式。
                service.rimeEngine.setOption("ascii_mode", false)
                service.editorInputPolicy.choose(false, schemaId)
                service.sessionController.persistSchemaOption("ascii_mode", false)
                // 同 switchInputMethod：长按语言列表从英文选别的语言时，名字和退出英文同一帧换上，不闪旧方案名。
                val switchedName = SchemaManager.getSchemaDisplayName(service, schemaId) ?: schemaId
                withContext(Dispatchers.Main) {
                    // 换上了（等着的那个，或者用户改点了别的能用的方案）：去掉「正在准备」。
                    clearPending()
                    val keepHandwriting = stayInHandwriting && handwritingOpen()
                    com.kingzcheung.xime.handwriting.HandwritingEngine.release()
                    val model = service.keyboardViewModel
                    model.discardTemporaryHandwriting()
                    model.asciiStateMachine.reset()
                    if (!service.editorInputPolicy.scoped) SettingsPreferences.setCurrentSchema(service, schemaId,
                        com.kingzcheung.xime.settings.InputModes.languageOf(schemaId, service.uiState.value.schemas))
                    service.uiState.value.schemas.firstOrNull { it.schemaId == schemaId && !service.editorInputPolicy.scoped }?.let {
                        com.kingzcheung.xime.settings.InputModes.selectProfile(service, it)
                    }
                    service.uiState.value = service.uiState.value.copy(isAsciiMode = false, currentSchemaId = schemaId,
                        englishWordSourceLayout = englishSource,
                        schemaName = switchedName)
                    model.switchMain(com.kingzcheung.xime.keyboard.MainType.FULL)
                    model.dispatch(com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(false, schemaId))
                    reopenHandwriting(keepHandwriting, targetLanguage)
                    service.sessionController.updateSchemaName()
                    service.updateUI()
                    if (!quiet) Toast.makeText(service, "已切换输入方案", Toast.LENGTH_SHORT).show()
                }
                // 显示状态同步后再回写标点宽度：此处 uiState 可能还残留英文态，
                // 显式 asciiMode=false，保证中文/日文方案按用户选择输出标点。
                service.sessionController.applyPunctuationWidth(asciiMode = false)
                service.sessionController.applyCandidateOptions()
            } catch (e: Exception) {
                FileLogger.e(XimeInputMethodService.TAG, "Failed to switch schema", e)
            }
        }
    }
    
    /**
     * 点了还在部署的方案（刚打开，引擎正在编译它）：记下来，部署完自动换上。等的时候键盘上方一行「正在准备…」带转圈，
     * 当前键盘不盖住；部署失败或等太久就明说（用户 11-23：点了切换没反应，十几秒后才换过去，也不知道成没成）。
     * 只在主线程读写。
     */
    private var pendingSchema: String? = null
    private var pendingRevision = 0L
    private var pendingTimeout: kotlinx.coroutines.Job? = null

    private fun schemeName(schemaId: String) = SchemaManager.getSchemaDisplayName(service, schemaId) ?: schemaId

    private fun deploymentRevision(): Long =
        SettingsPreferences.getPrefsPublic(service).getLong(RimeConfigHelper.DEPLOYMENT_REVISION, 0L)

    private fun holdUntilPrepared(schemaId: String) {
        if (pendingSchema != schemaId) pendingRevision = deploymentRevision()
        pendingSchema = schemaId
        FileLogger.w(XimeInputMethodService.TAG, "switchSchema($schemaId) waits for deployment")
        service.uiState.value = service.uiState.value.copy(schemePreparing = schemeName(schemaId))
        pendingTimeout?.cancel()
        pendingTimeout = service.serviceScope.launch {
            // 不只等「方案应用完」和「键盘重新准备好」这两个通知：改模糊音、自定义布局是在输入队列里直接部署的，
            // 两个通知都不发，以前要等满 3 分钟才报没换上（11-25 用户：改完模糊音点中文 26 键，一直「正在准备」）。
            // 部署停了、键盘也能打字了就换。
            val deadline = android.os.SystemClock.uptimeMillis() + PENDING_SWITCH_LIMIT_MS
            while (pendingSchema == schemaId && android.os.SystemClock.uptimeMillis() < deadline) {
                kotlinx.coroutines.delay(PENDING_POLL_MS)
                if (pendingSchema == schemaId && pendingCanResume(com.kingzcheung.xime.rime.SchemaChangeApplier.applying.value,
                        service.rimeEngine.isMaintaining(), service.uiState.value.isDeploying,
                        service.inputReadiness.ticket() != null)) {
                    resumePendingSwitch()
                    return@launch
                }
            }
            if (pendingSchema == schemaId) failPending(schemaId, "准备了 3 分钟还没好，稍后再点一次")
        }
    }

    private fun clearPending() {
        pendingSchema = null
        pendingTimeout?.cancel()
        pendingTimeout = null
        if (service.uiState.value.schemePreparing != null) service.uiState.value = service.uiState.value.copy(schemePreparing = null)
    }

    /** 「正在准备」里点了「先不换」。 */
    internal fun cancelPendingSwitch() {
        pendingSchema?.let { FileLogger.w(XimeInputMethodService.TAG, "pending switch to $it cancelled by user") }
        clearPending()
    }

    private fun failPending(schemaId: String, reason: String) {
        clearPending()
        FileLogger.w(XimeInputMethodService.TAG, "pending switch to $schemaId failed: $reason")
        Toast.makeText(service, "无法切换到「${schemeName(schemaId)}」：$reason", Toast.LENGTH_LONG).show()
    }

    /** 部署完、键盘重新准备好（[XimeInputMethodService.initRimeEngine] 末尾）：有等着的方案就换上。 */
    internal fun resumePendingSwitch() {
        val id = pendingSchema ?: return
        clearPending()
        if (service.uiState.value.currentSchemaId == id && !service.uiState.value.isAsciiMode) return
        switchSchema(id, stayInHandwriting = false, fromPending = true)
    }

    /**
     * 一次方案部署做完（[com.kingzcheung.xime.rime.SchemaChangeApplier.finished]）。失败：等着的方案换不上，说原因。
     * 成功且没有叫键盘重新准备（部署版本号没变）：现在就换；变了的话等键盘准备好再换，免得和它抢着选方案。
     */
    internal fun deploymentFinished(usable: Boolean) {
        val id = pendingSchema ?: return
        if (!usable) failPending(id, RimeConfigHelper.deploymentProblem(service).ifEmpty { "部署没成功" } +
            "；可到「已安装的方案」点「重新部署(修复)」")
        else if (deploymentRevision() == pendingRevision && service.inputReadiness.ticket() != null) resumePendingSwitch()
    }

    private fun downloadSchema(schemaId: String) {
        service.serviceScope.launch(Dispatchers.IO) {
            service.notifyDeploymentStatus(true, "正在下载 $schemaId...")
            
            val success = SchemaConfigHelper.downloadSchema(service, schemaId)
            
            withContext(Dispatchers.Main) {
                if (success) {
                    // 下载好的方案自动编译进去（#340），不用再去设置里点。
                    com.kingzcheung.xime.rime.SchemaChangeApplier.request(service)
                    Toast.makeText(service, "$schemaId 下载成功，正在应用", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(service, "$schemaId 下载失败", Toast.LENGTH_SHORT).show()
                }
                service.notifyDeploymentStatus(false, "")
            }
        }
    }
    
    private fun updateKeyboardHeightPreview(heightDp: Int) {
        service.keyboardContainer.updateHeight(heightDp)
    }
    
    internal fun setKeyboardHeight(heightDp: Int) {
        val isLandscape = service.resources.configuration.screenWidthDp > service.resources.configuration.screenHeightDp
        SettingsPreferences.setKeyboardHeightDp(service, heightDp, isLandscape)
        service.uiState.value = service.uiState.value.copy(keyboardHeightDp = heightDp)
        Toast.makeText(service, "键盘高度已调整", Toast.LENGTH_SHORT).show()
    }

    internal fun toggleFloatingMode(enabled: Boolean, navBarDp: Int = 0, persist: Boolean = true) {
        service.restoreKeyboardDisplayMode(enabled, navBarDp, persist)
    }

    private companion object {
        /** 等部署最多这么久；首次编译大词库也就一两分钟。 */
        const val PENDING_SWITCH_LIMIT_MS = 180_000L
        /** 等着的方案多久看一次部署停了没有。 */
        const val PENDING_POLL_MS = 300L
        /** 统计/朗读/撤销对比拼全文时光标两侧各读多少字；超过就按至少多少字降级播报。 */
        const val EDIT_SNAPSHOT_LIMIT = 100_000
        /** 开头/结尾同步复探没确认到边界时，延迟这么久复探再按意图播报。 */
        const val DOC_BOUNDARY_REPROBE_MS = 150L
        /** 上下移动宿主异步处理方向键，延迟这么久复探落点再播报（长按连发只念最后落点）。 */
        const val VERTICAL_ANNOUNCE_DELAY_MS = 160L
        /** 上下移动等到宿主回报选区变化后，再留这么久让文字探针跟上就播报。 */
        const val VERTICAL_REPORT_DELAY_MS = 30L
        /** 落点行首分块探的起始/上限字数：段落再长也只探到这个上限，探不到就不猜首字。 */
        const val LINE_PROBE_START = 2_048
        const val LINE_PROBE_MAX = 65_536
    }
}

/**
 * 点了还在部署的方案、等着换上时：没有方案在应用、引擎没在编译、键盘不在重新准备、按键能进队列，就可以换了。
 * 不管这次部署是谁发起的（方案启停、模糊音、自定义布局、重新部署）。
 */
internal fun pendingCanResume(applying: Boolean, maintaining: Boolean, deploying: Boolean, inputReady: Boolean): Boolean =
    !applying && !maintaining && !deploying && inputReady
