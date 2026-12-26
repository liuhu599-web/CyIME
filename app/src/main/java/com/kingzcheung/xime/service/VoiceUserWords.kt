package com.kingzcheung.xime.service

import android.content.Context
import androidx.annotation.WorkerThread
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.PersonalDictManager
import com.kingzcheung.xime.speech.VoiceWords
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 主进程把语音要参考的用户词写到 files/[VoiceWords.USER_FILE]（每行一个词，重要的在前）：我的短语、个人词库，
 * 再接用户词库里选过至少两次的词（最近用过的在前）。:asr 进程加载识别模型时读它（[VoiceWords.forFiles]）。
 * 开始语音时检查，超过 [REFRESH_MS] 没更新就在后台线程重写一次；这次会话照旧用已有的文件，下一次加载模型用新的。
 * 只在本机，不上传；密码框、无痕模式本来就不进用户词库。
 */
internal object VoiceUserWords {
    private const val REFRESH_MS = 6 * 60 * 60 * 1000L
    private val running = AtomicBoolean(false)

    fun refreshIfStale(context: Context) {
        val app = context.applicationContext ?: return
        val file = File(app.filesDir ?: return, VoiceWords.USER_FILE)
        // 第十六版一次性清理：旧版把纠错词塞进 user_words 置顶，强制重写一次洗掉污染。
        val marker = File(app.filesDir, "voice/.v16_cleaned")
        if (marker.isFile && file.isFile && System.currentTimeMillis() - file.lastModified() < REFRESH_MS) return
        if (!running.compareAndSet(false, true)) return
        Thread({
            try { refresh(app); marker.parentFile?.mkdirs(); marker.writeText("1") } catch (_: Throwable) { } finally { running.set(false) }
        }, "VoiceUserWords").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    @WorkerThread
    fun refresh(context: Context) {
        val engine = RimeEngine.getInstance()
        val schema = runCatching { engine.getCurrentSchema() }.getOrDefault("")
        val own = buildList {
            PersonalDictManager.loadCustomPhrases(context).forEach { add(it.word) }
            if (schema.isNotEmpty()) {
                PersonalDictManager.loadCustomPhrases(context, schema).forEach { add(it.word) }
                runCatching { PersonalDictManager.loadEntries(context, schema) }.getOrDefault(emptyList()).forEach { add(it.word) }
            }
        }
        val raw = File(context.cacheDir, "voice_userdb.txt")
        val learned = try {
            if (engine.exportUserDict(raw.path)) raw.useLines(Charsets.UTF_8) { VoiceWords.learnedStats(it) } else null
        } finally { raw.delete() }
        // 用户词库暂时读不到（引擎在部署）时不覆盖已有文件，下次再试。
        if (learned == null && File(context.filesDir, VoiceWords.USER_FILE).isFile) return
        // 第十六版：纠错词不再置顶进 user_words（单独文件封顶参考），恢复原版词表构成。
        // 每行带来源/次数/时间元数据供词库评分；旧版读词只取第一列，向后兼容。
        val ownWords = own.filter(VoiceWords::eligible).distinct()
        val words = ownWords.map { "$it\town" } + learned.orEmpty()
            .filter { it.text !in ownWords }
            .map { "${it.text}\tlearned\t${it.commits}\t${it.tick}" }
        val file = File(context.filesDir, VoiceWords.USER_FILE)
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(words.joinToString("\n", postfix = if (words.isEmpty()) "" else "\n"), Charsets.UTF_8)
        if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
    }
}
