package com.kingzcheung.xime.service

/**
 * 第32版首开诊断计时（纯格式化，可单测）：装包后第一次打开键盘，日志里
 * 两行 FirstShowTiming 就能把整条链拆开看——
 *
 * - 首帧行（键盘第一帧画完时记）：进程启动→Application.onCreate、
 *   Application 同步初始化段、服务构造→onCreate、建视图、弹出准备、
 *   setContent→首帧、进程年龄、Rime 是否已就绪。
 * - Rime 就绪行（部署遮罩撤下、键盘真正可用时记）：进程年龄、距首帧多久。
 *   遮罩通常在首帧之后才撤，所以单独一行；若引擎先于首帧就绪（常驻进程
 *   重建服务），这行先记、frameAgeMs=-1，首帧行里 rimeReadyAgeMs 有值。
 *
 * 所有时刻都是「距进程启动的毫秒数」（uptime 基准，见 Process.getStartUptimeMillis），
 * -1 表示还没发生/没记到。不记任何输入内容。
 */
object FirstShowTiming {

    data class Marks(
        /** Application.onCreate 入口距进程启动（进程拉起+类加载+Application 构造）。 */
        val procToAppMs: Long = -1L,
        /** ensureUnlockedInitialized 同步段耗时（首帧后任务不计）。 */
        val appInitMs: Long = -1L,
        /** 服务构造完成（字段初始化结束附近）距进程启动。 */
        val serviceCtorAgeMs: Long = -1L,
        /** initializeUnlockedService 同步段耗时。 */
        val serviceCreateMs: Long = -1L,
        /** onCreateInputView 同步段耗时（建容器+setContent 登记，不含组合绘制）。 */
        val createViewMs: Long = -1L,
        /** onStartInputView 同步段耗时。 */
        val startViewMs: Long = -1L,
        /** onCreateInputView 开始→首帧绘制完成。 */
        val setContentToFrameMs: Long = -1L,
        /** 首帧画完距进程启动。 */
        val frameAgeMs: Long = -1L,
        /** Rime 遮罩撤下（可用）距进程启动；首帧行里 -1 表示首帧时还没就绪。 */
        val rimeReadyAgeMs: Long = -1L,
        /** 记这行时距进程启动。 */
        val processAgeMs: Long = -1L,
    )

    /** 首帧行。字段名与第30/31版保持兼容（appInitMs/serviceCreateMs/createViewMs/startViewMs/setContentToFrameMs/processAgeMs），新增字段追加在后。 */
    fun frameLine(m: Marks): String =
        "FirstShowTiming appInitMs=${m.appInitMs}" +
            " serviceCreateMs=${m.serviceCreateMs}" +
            " createViewMs=${m.createViewMs}" +
            " startViewMs=${m.startViewMs}" +
            " setContentToFrameMs=${m.setContentToFrameMs}" +
            " processAgeMs=${m.processAgeMs}" +
            " procToAppMs=${m.procToAppMs}" +
            " serviceCtorAgeMs=${m.serviceCtorAgeMs}" +
            " frameAgeMs=${m.frameAgeMs}" +
            " rimeReadyAgeMs=${m.rimeReadyAgeMs}"

    /** Rime 遮罩撤下行：可用时刻距进程启动、距首帧（首帧还没画时 -1）。 */
    fun rimeReadyLine(m: Marks): String =
        "FirstShowTiming rimeReadyAgeMs=${m.rimeReadyAgeMs}" +
            " rimeReadyAfterFrameMs=${afterFrameMs(m)}" +
            " frameAgeMs=${m.frameAgeMs}" +
            " procToAppMs=${m.procToAppMs}" +
            " serviceCtorAgeMs=${m.serviceCtorAgeMs}" +
            " processAgeMs=${m.processAgeMs}"

    /** 就绪距首帧；任一时刻没记到、或就绪早于首帧（常驻引擎）时为 -1，不报负数误导。 */
    internal fun afterFrameMs(m: Marks): Long =
        if (m.rimeReadyAgeMs >= 0 && m.frameAgeMs >= 0 && m.rimeReadyAgeMs >= m.frameAgeMs) {
            m.rimeReadyAgeMs - m.frameAgeMs
        } else {
            -1L
        }

    /** [atMs] 距进程启动 [processStartMs] 的毫秒数；任一为负（没记到）时 -1。 */
    internal fun ageMs(processStartMs: Long, atMs: Long): Long =
        if (processStartMs >= 0 && atMs >= processStartMs) atMs - processStartMs else -1L
}
