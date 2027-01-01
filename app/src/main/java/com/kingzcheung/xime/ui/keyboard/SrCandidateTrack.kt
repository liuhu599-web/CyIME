package com.kingzcheung.xime.ui.keyboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import com.kingzcheung.xime.util.FileLogger

/**
 * 候选栏单轨（审核测试版，用户真机定）：读屏打字、有候选、展开按钮在最右时，
 * 所有可见候选 + 最右展开按钮是同一条连续轨道、同一套抬手规则。
 *
 * 旧做法每个候选/展开各挂一套悬停（screenReaderLift/screenReaderLiftOnly），
 * 格间缝隙、原 8dp 区、tailPadding、候选上下留白都是死区：手指从最后一个候选
 * 滑向展开，途中掉进死区焦点断触/落回首选，抬手误上屏或误触，每次出现。
 * 最小修复（8dp 并入展开热区、去尾补白）仍断触，改彻底单轨：
 *
 * - 外层整条轨道统一接悬停，按落点 x 分区判定所在格；分区边界连续无死区，
 *   格间缝隙/空白归左侧格，直到下一格左边缘才换格，滑过不落回首选。
 * - 零停稳红线不变：不加停留/dwell/冷却，摸进格立即朗读（语义焦点念组词
 *   解释/展开候选词；落点在语义框外时轨道补念同一标签），同格不重念，
 *   抬手所在格立即触发，滑过滑出不触发，跨区只认最后抬手格。
 * - 子控件保留无障碍语义节点与双击 onClick 落点，但单轨生效时子控件不再
 *   挂自己的悬停抬手（屏蔽双挂），悬停抬手只走外层轨道；轨道抬手与语义
 *   点击共用同一去重闸（150ms、按格），防双触发/双上屏。
 * - 展开格放行右边缘抬手（滑到最右、擦出右界一点抬手必展开）；上下滑出
 *   轨道不触发。识别链路与其它触摸区（字母/全屏/工具栏/编辑）不动。
 */

/** 单轨一格的实际排版范围（根坐标像素）。[order] 候选为栏内序号，展开为 [EXPAND_ORDER]。 */
internal data class SrTrackCellSpan(
    val key: String,
    val order: Int,
    val startPx: Float,
    val endPx: Float,
    val isExpand: Boolean = false,
) {
    companion object { const val EXPAND_ORDER = Int.MAX_VALUE }
}

/** 分区后的一格：[partStartPx, partEndPx) 连续无缝，最后一格含右端点。 */
internal data class SrTrackPartitionCell(
    val key: String,
    val order: Int,
    val isExpand: Boolean,
    val partStartPx: Float,
    val partEndPx: Float,
    val cellStartPx: Float,
    val cellEndPx: Float,
)

/**
 * 把可见格排成连续分区（纯函数，单测覆盖边界/缝隙/展开格/越界/滚动偏移）：
 * - 按实际左边缘排序（滚动偏移已含在实际位置里），展开恒为最后一格；
 * - 候选左边缘已越过展开左边缘的（栏外预排、不可见）不进分区，隐藏候选
 *   本就不登记；右边缘已滑出轨道左边的也不进；
 * - 第一格分区从轨道左边缘起，格间缝隙/空白归左侧格、到下一格左边缘换格，
 *   展开格分区到轨道右边缘止——整条轨道每个 x 恰属一格，无死区。
 */
internal fun srTrackPartition(
    cells: List<SrTrackCellSpan>,
    trackLeftPx: Float,
    trackRightPx: Float,
): List<SrTrackPartitionCell> {
    if (trackRightPx <= trackLeftPx) return emptyList()
    val expand = cells.firstOrNull { it.isExpand } ?: return emptyList()
    val candidates = cells.filter { !it.isExpand }
        .filter { it.startPx < expand.startPx && it.endPx > trackLeftPx && it.startPx < trackRightPx }
        .sortedWith(compareBy<SrTrackCellSpan> { it.startPx }.thenBy { it.order })
        // 同左边缘只留一格（槽位复用瞬间的重复登记），防零宽分区吞格。
        .distinctBy { it.startPx }
    if (candidates.isEmpty()) return emptyList()
    val ordered = candidates + expand
    return ordered.mapIndexed { index, cell ->
        val partStart = if (index == 0) trackLeftPx
            else maxOf(cell.startPx, trackLeftPx)
        val partEnd = if (index == ordered.lastIndex) trackRightPx
            else maxOf(ordered[index + 1].startPx, partStart)
        SrTrackPartitionCell(
            key = cell.key, order = cell.order, isExpand = cell.isExpand,
            partStartPx = partStart, partEndPx = partEnd,
            cellStartPx = cell.startPx, cellEndPx = cell.endPx,
        )
    }.filter { it.partEndPx > it.partStartPx || it.isExpand }
}

/**
 * 落点所在格（纯函数）：y 出轨道上下界不触发（上下明显滑出）；
 * x 擦出左右边缘 [edgeTolerancePx] 内仍算首/末格（展开右边缘抬手放行，
 * 左端同理），再往外不触发。分区内按 [partStart, partEnd) 判定，
 * 缝隙已归左侧格，不存在无格落点。
 */
internal fun srTrackCellAt(
    partition: List<SrTrackPartitionCell>,
    xPx: Float,
    yPx: Float,
    trackTopPx: Float,
    trackBottomPx: Float,
    edgeTolerancePx: Float = SR_TRACK_EDGE_TOLERANCE_PX,
): SrTrackPartitionCell? {
    if (partition.isEmpty()) return null
    if (yPx < trackTopPx || yPx > trackBottomPx) return null
    val first = partition.first()
    val last = partition.last()
    if (xPx < first.partStartPx - edgeTolerancePx) return null
    if (xPx > last.partEndPx + edgeTolerancePx) return null
    if (xPx < first.partStartPx) return first
    if (xPx >= last.partStartPx) return last
    return partition.firstOrNull { xPx >= it.partStartPx && xPx < it.partEndPx }
}

/** 左右边缘抬手容差（像素）：擦出栏边一点抬手仍算首/末格，与展开按钮旧容差一致。 */
internal const val SR_TRACK_EDGE_TOLERANCE_PX = 16f

/** 轨道抬手与语义点击共用去重窗，与候选旧 150ms 一致。 */
internal const val SR_TRACK_COMMIT_DEDUPE_MS = 150L

/**
 * 单轨登记表：候选/展开把实际位置、朗读标签、动作登记进来，轨道手势按
 * 最新登记分区结算。标签/动作走回调读最新值，槽位复用不拿旧候选上屏。
 * 去重闸按格共用：轨道抬手与语义双击同一次手势只放行一次。
 */
class SrCandidateTrackController {
    internal class Cell(
        val key: String,
        val order: Int,
        val isExpand: Boolean,
        var bounds: Rect,
        var label: () -> String,
        var action: () -> Unit,
    )

    private val cells = LinkedHashMap<String, Cell>()
    private val lastCommitAtMs = HashMap<String, Long>()

    internal fun register(key: String, order: Int, isExpand: Boolean, bounds: Rect,
                 label: () -> String, action: () -> Unit) {
        val existing = cells[key]
        if (existing == null) {
            cells[key] = Cell(key, order, isExpand, bounds, label, action)
        } else {
            existing.bounds = bounds
            existing.label = label
            existing.action = action
        }
    }

    internal fun unregister(key: String) { cells.remove(key) }

    internal fun cell(key: String): Cell? = cells[key]

    internal fun partition(trackLeftPx: Float, trackRightPx: Float): List<SrTrackPartitionCell> =
        srTrackPartition(
            cells.values.map {
                SrTrackCellSpan(it.key, it.order, it.bounds.left, it.bounds.right, it.isExpand)
            },
            trackLeftPx, trackRightPx,
        )

    /** 共用去重闸：同格 150ms 内只放行一次（轨道抬手/语义点击谁先到谁触发）。 */
    fun tryCommit(key: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = lastCommitAtMs[key] ?: 0L
        if (!srCommitDedupeAllowed(nowMs, last, SR_TRACK_COMMIT_DEDUPE_MS)) return false
        lastCommitAtMs[key] = nowMs
        return true
    }
}

/** 候选格登记键：栏内序号（打字候选与联想接续同一序号空间）。 */
internal fun srTrackCandidateKey(order: Int): String = "cand:$order"

/** 展开格登记键。 */
internal const val SR_TRACK_EXPAND_KEY = "expand"

/**
 * 外层轨道悬停手势：挂在整条候选行（候选区 + 展开按钮）上。
 * Enter/Move 按 x 分区换格：换格立即轻震+摸键音，朗读靠语义焦点；
 * 落点在该格语义框外（展开上下 2dp、空白区跨格等）时补念同一标签，
 * 同格不重念。Exit 按落点格结算：仍是全键盘当前键且落点在轨道内
 * （含右边缘容差）才触发，滑出上下/跨区到别的键不触发。
 * 语音上滑取消候选态中只报手指 y、推进抬手判定，不触发任何格（不动语音取消）。
 * 诊断日志只记格序号与坐标数字，不记候选文字。
 */
@Composable
internal fun Modifier.srCandidateTrack(controller: SrCandidateTrackController): Modifier {
    val view = LocalView.current
    val hoverId = remember { SrHoverIds.next() }
    val origin = remember { floatArrayOf(0f, 0f) }
    return this
        .onGloballyPositioned {
            val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y
        }
        .pointerInput(controller) {
            awaitPointerEventScope {
                var currentKey: String? = null
                fun cellAtRoot(rootX: Float, rootY: Float): SrTrackPartitionCell? {
                    val partition = controller.partition(origin[0], origin[0] + size.width)
                    return srTrackCellAt(partition, rootX, rootY, origin[1], origin[1] + size.height)
                }
                fun onEnterCell(cell: SrTrackPartitionCell?, rootX: Float, rootY: Float) {
                    if (cell == null || cell.key == currentKey) return
                    currentKey = cell.key
                    FileLogger.diagnostic("CandidateTrack",
                        "event=cell order=${if (cell.isExpand) -1 else cell.order} " +
                            "x=${rootX.toInt()} y=${rootY.toInt()}")
                    srVibrate(view, light = true)
                    playSrSound(view.context, SrSound.VIEW_ENTERED)
                    // 落点在语义框内时读屏焦点自己念组词解释/展开候选词，不重复念；
                    // 在框外（上下留白、空白跨格）焦点念不到，轨道补念同一标签。
                    val registered = controller.cell(cell.key)
                    if (registered != null && !registered.bounds.contains(
                            androidx.compose.ui.geometry.Offset(rootX, rootY))) {
                        view.announceForAccessibility(registered.label())
                    }
                }
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: continue
                    val rootX = origin[0] + change.position.x
                    val rootY = origin[1] + change.position.y
                    when (event.type) {
                        PointerEventType.Enter -> {
                            if (SrHover.entered(hoverId)) {
                                SrLift.entered()
                                SrLift.voiceCancelFingerY(rootY)
                                currentKey = null
                                onEnterCell(cellAtRoot(rootX, rootY), rootX, rootY)
                            }
                        }
                        PointerEventType.Move -> {
                            SrLift.voiceCancelFingerY(rootY)
                            if (SrHover.isActive(hoverId)) {
                                onEnterCell(cellAtRoot(rootX, rootY), rootX, rootY)
                            }
                        }
                        PointerEventType.Exit -> {
                            val cell = cellAtRoot(rootX, rootY)
                            if (SrLift.voiceCancelActive) {
                                SrHover.exited(hoverId)
                                SrLift.exited { }
                                FileLogger.diagnostic("CandidateTrack",
                                    "event=settle voiceCancel=1 x=${rootX.toInt()} y=${rootY.toInt()}")
                            } else {
                                // 跨区滑到别的键时当前键已换人，迟到 Exit 不触发；
                                // 上下滑出时落点格为空，不触发；只认最后抬手格。
                                val stillCurrent = SrHover.exited(hoverId)
                                val committed = stillCurrent && cell != null &&
                                    controller.tryCommit(cell.key)
                                FileLogger.diagnostic("CandidateTrack",
                                    "event=settle order=${cell?.let { if (it.isExpand) -1 else it.order }} " +
                                        "x=${rootX.toInt()} y=${rootY.toInt()} committed=$committed")
                                if (committed && cell != null) {
                                    srVibrate(view, light = false)
                                    playSrSound(view.context, SrSound.KEY_PRESSED)
                                    controller.cell(cell.key)?.action?.invoke()
                                }
                            }
                            currentKey = null
                        }
                        else -> Unit
                    }
                }
            }
        }
}

/** 候选/展开登记自身实际位置到单轨（位置变了自动更新，滚动偏移随之更新）。 */
@Composable
internal fun Modifier.srTrackRegister(
    controller: SrCandidateTrackController,
    key: String,
    order: Int,
    isExpand: Boolean,
    label: () -> String,
    action: () -> Unit,
): Modifier {
    androidx.compose.runtime.DisposableEffect(controller, key) {
        onDispose { controller.unregister(key) }
    }
    return this.onGloballyPositioned {
        controller.register(key, order, isExpand, it.boundsInRoot(), label, action)
    }
}
