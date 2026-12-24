package com.kingzcheung.xime.model

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModelDownloadQueueTest {
    @Test fun leavingPageDoesNotCancelDownloadAndReturningReusesIt() = runTest {
        val queue = ModelDownloadQueue(backgroundScope)
        var installs = 0
        val task = queue.start("model") { delay(500); installs++ }
        val page = launch { task.await() }
        runCurrent(); page.cancelAndJoin()
        assertFalse(task.isCancelled)
        assertSame(task, queue.start("model") { fail("duplicate download") })
        advanceTimeBy(600); runCurrent()
        assertEquals(1, installs)
        assertTrue(task.isCompleted)
    }
}

/** 第三十二版第 3 条：节流、播报门控、字节加权、语义文案的纯逻辑。 */
class ModelDownloadProgressLogicTest {
    private fun progress(
        phase: ModelDownloadPhase = ModelDownloadPhase.DOWNLOADING,
        percent: Int? = 37,
        source: ModelDownloadSource = ModelDownloadSource.MANUAL,
    ) = ModelDownloadProgress("m", phase, percent, 370, 1000, source)

    @Test fun throttleEmitsOnPercentOrPhaseChangeOr500ms() {
        val throttle = ModelDownloadProgressThrottle()
        assertTrue(throttle.shouldEmit(ModelDownloadPhase.DOWNLOADING, 10, 0))
        // 百分比没变、没到 500ms：不发，免得读屏和界面被回调刷爆。
        assertFalse(throttle.shouldEmit(ModelDownloadPhase.DOWNLOADING, 10, 100))
        assertTrue(throttle.shouldEmit(ModelDownloadPhase.DOWNLOADING, 10, 500))
        // 百分比变了立刻发，不等 500ms。
        assertTrue(throttle.shouldEmit(ModelDownloadPhase.DOWNLOADING, 11, 600))
        // 阶段变了立刻发；终局不受节流挡。
        assertTrue(throttle.shouldEmit(ModelDownloadPhase.VERIFYING, 11, 650))
        assertTrue(throttle.shouldEmit(ModelDownloadPhase.COMPLETE, 100, 660))
        // 百分比不知道时靠 500ms 那条。
        val unknown = ModelDownloadProgressThrottle()
        assertTrue(unknown.shouldEmit(ModelDownloadPhase.DOWNLOADING, null, 0))
        assertFalse(unknown.shouldEmit(ModelDownloadPhase.DOWNLOADING, null, 499))
        assertTrue(unknown.shouldEmit(ModelDownloadPhase.DOWNLOADING, null, 500))
    }

    @Test fun progressAnnouncerOnlyManualEveryTenPercentAndFiveSeconds() {
        val announcer = ModelDownloadProgressAnnouncer()
        // 自动更新/后台不念进度。
        assertFalse(announcer.shouldAnnounce(ModelDownloadSource.AUTO_UPDATE, 50, 0))
        assertFalse(announcer.shouldAnnounce(ModelDownloadSource.BACKGROUND, 50, 0))
        // 10% 档到了但离开始太近：先不念，也不记账，间隔够了补念当前百分比。
        assertFalse(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, 9, 60_000))
        assertTrue(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, 10, 60_000))
        assertFalse(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, 19, 70_000))
        // 跨到 20% 档但离上次念不到 5 秒：等够了还在这一档就补念。
        assertFalse(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, 25, 63_000))
        assertTrue(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, 28, 65_000))
        // 100% 不单独念，后面紧跟着校验播报。
        assertFalse(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, 100, 90_000))
        assertFalse(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, null, 90_000))
    }

    @Test fun progressAnnouncerSeededByResumeDoesNotRepeatSameBucket() {
        val announcer = ModelDownloadProgressAnnouncer()
        announcer.seed(37, 0)
        assertFalse(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, 39, 10_000))
        assertFalse(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, 41, 4_000))
        assertTrue(announcer.shouldAnnounce(ModelDownloadSource.MANUAL, 41, 5_000))
    }

    @Test fun percentIsByteWeightedNotFileCount() {
        // 大文件 900 字节下了一半、小文件 100 字节还没下：按字节是 45%，
        // 按文件个数平均会假装 25%（或下完小文件就跳 50%）。
        assertEquals(45, modelDownloadByteWeightedPercent(0, 450, 1000))
        assertEquals(95, modelDownloadByteWeightedPercent(900, 50, 1000))
        assertEquals(100, modelDownloadByteWeightedPercent(1000, 50, 1000))
        assertNull(modelDownloadByteWeightedPercent(10, 10, -1))
        assertNull(modelDownloadPercent(10, 0))
    }

    @Test fun resumePercentFromPartialBytes() {
        assertEquals(37, modelDownloadResumePercent(370, 1000))
        assertEquals(100, modelDownloadResumePercent(1200, 1000))
        assertNull(modelDownloadResumePercent(0, 1000))
        assertNull(modelDownloadResumePercent(370, -1))
    }

    @Test fun buttonAndRowSemanticsCarryNameSizePercent() {
        assertEquals("排队中", modelDownloadPhaseButtonText(progress(ModelDownloadPhase.QUEUED, null)))
        assertEquals("下载中37%", modelDownloadPhaseButtonText(progress()))
        assertEquals("下载中", modelDownloadPhaseButtonText(progress(percent = null)))
        assertEquals("校验中", modelDownloadPhaseButtonText(progress(ModelDownloadPhase.VERIFYING, 100)))
        assertEquals("安装中", modelDownloadPhaseButtonText(progress(ModelDownloadPhase.INSTALLING, 100)))
        val description = modelDownloadProgressButtonDescription("SenseVoice", "200.0 MB", progress())
        assertTrue(description.contains("SenseVoice"))
        assertTrue(description.contains("200.0 MB"))
        assertTrue(description.contains("百分之37"))
        assertTrue(description.contains("点按朗读当前进度"))
        val row = modelDownloadRowDescription("SenseVoice", "停顿后校正", "200.0 MB", "下载中 37%", null)
        assertEquals("「SenseVoice」，停顿后校正，大小 200.0 MB，下载中 37%", row)
        assertEquals("「SenseVoice」下载中 37%", modelDownloadTapProgressText("SenseVoice", progress()))
    }

    @Test fun startButtonShowsResumeAndRetry() {
        assertEquals("下载", modelDownloadStartButtonText(false, null, 0))
        assertEquals("继续下载（已下37%）", modelDownloadStartButtonText(false, 37, 370))
        assertEquals("重试下载（已下37%）", modelDownloadStartButtonText(true, 37, 370))
        assertEquals("下载完整档", modelDownloadStartButtonText(false, null, 0, "完整档"))
        assertEquals("继续下载小档（已下37%）", modelDownloadStartButtonText(false, 37, 370, "小档"))
        val description = modelDownloadStartButtonDescription("整句模型小档", "24.0 MB", false, 37, 370)
        assertTrue(description.contains("已下百分之37"))
        assertTrue(description.contains("接着下"))
    }

    @Test fun startProgressVerifyInstallTexts() {
        val start = modelDownloadStartText("SenseVoice", "200.0 MB", ModelDownloadPhase.QUEUED, 37)
        assertTrue(start.contains("SenseVoice"))
        assertTrue(start.contains("200.0 MB"))
        assertTrue(start.contains("已下百分之37"))
        assertEquals("「SenseVoice」已下载百分之40", modelDownloadProgressText("SenseVoice", 40))
        assertTrue(modelDownloadVerifyingText("SenseVoice").contains("校验"))
        assertTrue(modelDownloadInstallingText("SenseVoice").contains("安装"))
    }

    @Test fun completeTextDistinguishesAutoSelectedFromNeedsChoose() {
        val auto = modelDownloadCompleteText("整句模型小档", ModelDownloadSource.MANUAL,
            ModelDownloadCompletion.AUTO_SELECTED, networkOn = true)
        assertTrue(auto.contains("下载完成"))
        assertTrue(auto.contains("已自动选用"))
        assertTrue(auto.contains("关掉"))
        val choose = modelDownloadCompleteText("SenseVoice", ModelDownloadSource.MANUAL,
            ModelDownloadCompletion.NEEDS_CHOOSE, networkOn = false)
        assertTrue(choose.contains("点这一行的「选用」才生效"))
        assertFalse(choose.contains("关掉"))
        val updated = modelDownloadCompleteText("SenseVoice", ModelDownloadSource.AUTO_UPDATE,
            ModelDownloadCompletion.UPDATED_KEEP_CHOICE, networkOn = true)
        assertTrue(updated.contains("自动更新完成"))
        assertTrue(updated.contains("原来的选用不变"))
        val prereq = modelDownloadCompleteText("X-ASR", ModelDownloadSource.MANUAL,
            ModelDownloadCompletion.NEEDS_PREREQUISITES, networkOn = false)
        assertTrue(prereq.contains("先下载 Paraformer 和 SenseVoice"))
    }

    @Test fun failureTextHasReasonAndRetryOnce() {
        val failure = modelDownloadFailureText("SenseVoice", "连不上下载服务器", ModelDownloadSource.MANUAL)
        assertTrue(failure.contains("下载失败"))
        assertTrue(failure.contains("连不上下载服务器"))
        assertTrue(failure.contains("重试下载"))
        // 原因里已经写了重试就不重复指一遍。
        val already = modelDownloadFailureText("SenseVoice", "文件不完整，请点重试重新下载",
            ModelDownloadSource.MANUAL)
        assertEquals(1, already.split("重试").size - 1)
        val auto = modelDownloadFailureText("SenseVoice", "连不上", ModelDownloadSource.AUTO_UPDATE)
        assertTrue(auto.contains("自动更新「SenseVoice」失败"))
    }

    @Test fun sentenceBlockedReasonNamesBlockingTier() {
        val reason = modelDownloadSentenceBlockedReason("整句模型完整档", progress())
        assertTrue(reason.contains("整句模型完整档"))
        assertTrue(reason.contains("下载中 37%"))
        assertTrue(reason.contains("一次只能下一档"))
    }

    @Test fun speechCompletionFollowsManualChoiceAndPrerequisites() {
        val all = setOf("paraformer-zh-en-int8", "sensevoice-multilingual-int8", "xasr-zh-en-punct-int8")
        // 自动安排：下完自动用上。
        assertEquals(ModelDownloadCompletion.AUTO_SELECTED,
            modelDownloadSpeechCompletion("sensevoice-multilingual-int8", null, all))
        // 手动组合包含它：组合齐了自动生效。
        assertEquals(ModelDownloadCompletion.AUTO_SELECTED,
            modelDownloadSpeechCompletion("sensevoice-multilingual-int8", "paraformer:sensevoice", all))
        // 手动指定了别的组合：点选用才生效。
        assertEquals(ModelDownloadCompletion.NEEDS_CHOOSE,
            modelDownloadSpeechCompletion("sensevoice-multilingual-int8", "paraformer:", all))
        // X-ASR 没齐前置模型：还选不了。
        assertEquals(ModelDownloadCompletion.NEEDS_PREREQUISITES,
            modelDownloadSpeechCompletion("xasr-zh-en-punct-int8", null,
                setOf("xasr-zh-en-punct-int8")))
    }

    @Test fun announcementEncodeDecodeRoundTrips() {
        val event = ModelDownloadAnnouncement(42, "sensevoice-multilingual-int8",
            ModelDownloadAnnouncementKind.COMPLETE,
            "下载完成：「SenseVoice」，已自动选用|含分隔符和\n换行",
            ModelDownloadSource.AUTO_UPDATE, persistent = true, createdAtMs = 123L)
        assertEquals(event, ModelDownloadAnnouncement.decode(event.encode()))
        assertNull(ModelDownloadAnnouncement.decode("坏行"))
        assertNull(ModelDownloadAnnouncement.decode("1|m|NOPE|MANUAL|1|2|x"))
    }

    @Test fun queueStartIfAbsentReportsDuplicate() = runTest {
        val queue = ModelDownloadQueue(backgroundScope)
        val (first, startedFirst) = queue.startIfAbsent("model") { delay(500) }
        val (second, startedSecond) = queue.startIfAbsent("model") { fail("duplicate") }
        assertTrue(startedFirst)
        assertFalse(startedSecond)
        assertSame(first, second)
        assertTrue(queue.isActive("model"))
        advanceTimeBy(600); runCurrent()
        assertFalse(queue.isActive("model"))
    }
}
