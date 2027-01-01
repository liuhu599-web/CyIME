package com.kingzcheung.xime.keyboard

import kotlin.math.hypot

/** Measured keycaps, not a QWERTY table: reordered layouts and split gaps matter. */
data class LetterKeyRect(val x: Float, val y: Float, val width: Float, val height: Float)

/**
 * 键帽不是字母、方案按别的键码拼写的键盘（注音）：[code] 把键帽换成方案键码（不参与纠错的键给 null），
 * [encode] 把量好的键码位置编成交给引擎的邻键表。这些键不进 LetterGeometry.snapshot（滑行只认 26 个字母）。
 */
class SpellingKeyGeometry(
    val code: (String) -> Char?,
    val encode: (Map<Char, LetterKeyRect>) -> String,
    /** 一个键上有几个字母的键盘（14 键）：按键上的字母组（"qw"）给键码；没有或给 null 时按键帽 [code]。 */
    val codeOfGroup: ((String) -> Char?)? = null,
)

/**
 * 14 键的键码，和引擎一致：两个字母的键是第一个字母的大写（qw → Q），单独的 l、m 是小写。不是 14 键的组给 null。
 */
fun fourteenKeyCode(group: String): Char? {
    val g = group.lowercase()
    return when {
        g in com.kingzcheung.xime.rime.MergedLetterInput.groups -> g[0].uppercaseChar()
        g == "l" || g == "m" -> g[0]
        else -> null
    }
}

/** 14 键的 14 个键码（QETUOADGJZCB 和 l、m）。 */
/** 九键拼音的八个字母键（数字 2–9）。 */
val NINE_KEY_CODES: Set<Char> = ('2'..'9').toSet()

/**
 * 九键（12-14 起）：数字键 2–9 在屏幕上的实际位置量出邻键表，和 26 键、14 键同一个公式（[encodeKeyNeighbors]）。
 * 方案里写死的 3×3 表（t9_pinyin translator/cyime_merged_key_neighbors）只在键盘没交键位时用。八个键都量到才交，
 * 位置变了重交；键盘只在「九键打字时纠错」开着时登记，关着时交空的，所以引擎照旧由这个开关决定纠不纠。
 */
class NineKeyNeighbors(private val publish: (String) -> Unit) {
    private val keys = mutableMapOf<Char, LetterKeyRect>()
    fun place(digit: Char, rect: LetterKeyRect) {
        if (digit !in NINE_KEY_CODES) return
        if (keys.put(digit, rect) != rect && keys.size == NINE_KEY_CODES.size) {
            val snapshot = keys.toMap()
            NeighborEncodeAsync.submit({ encodeKeyNeighbors(snapshot, NINE_KEY_CODES, ";") }, publish)
        }
    }
}

/**
 * 邻键表编码移出主线程（审核测试版）：place() 在布局回调（主线程）里量键位，
 * 编码的距离计算改到单线程后台；只发布最新一代，旧布局结果丢弃不覆盖新表。
 * publish 只是写 @Volatile 字段（ImeKeyRouter.letterNeighbors），后台线程安全。
 */
object NeighborEncodeAsync {
    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "neighbor-encode").apply { isDaemon = true }
    }
    private val generation = java.util.concurrent.atomic.AtomicLong(0L)
    fun submit(encode: () -> String, publish: (String) -> Unit) {
        val gen = generation.incrementAndGet()
        executor.execute {
            val encoded = runCatching { encode() }.getOrDefault("")
            if (generation.get() == gen) publish(encoded)
        }
    }
    /** 单测等后台编码落定。 */
    internal fun awaitIdle(timeoutMs: Long = 5000) {
        val latch = java.util.concurrent.CountDownLatch(1)
        executor.execute { latch.countDown() }
        latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
    }
}

val FOURTEEN_KEY_CODES: Set<Char> =
    com.kingzcheung.xime.rime.MergedLetterInput.groups.mapTo(sortedSetOf()) { it[0].uppercaseChar() } + setOf('l', 'm')

/**
 * 14 键的邻键按屏幕上量出来的键位算（12-14 他：「所有布局、所有键位都按实际距离」），和 26 键、注音同一个 [encodeKeyNeighbors]：
 * 分体、换了键宽、折叠屏都按实际键位。引擎（librime NearSearchCorrector.RefreshNeighbors）有量出来的表时用它，
 * 方案里写死的 cyime_merged_key_neighbors 只在没量到（实体键盘、还没画出来）时用。
 */
val FOURTEEN_KEY_NEIGHBORS = SpellingKeyGeometry(
    code = { null },
    encode = { keys -> encodeKeyNeighbors(keys, FOURTEEN_KEY_CODES, ";") },
    codeOfGroup = ::fourteenKeyCode,
)

fun encodeLetterNeighbors(keys: Map<Char, LetterKeyRect>): String =
    encodeKeyNeighbors(keys, ('a'..'z').toSet(), ";")

/**
 * [keys] 正好是 [expected] 这些键时，每个键按量出来的位置列出最近的几个（最多 6 个），条目用 [separator] 隔开；
 * 缺键或量出怪值时给空串（引擎不纠）。键码里有 ; 的键盘（注音大千 ㄤ）用换行分隔，见 librime 的 RefreshNeighbors。
 */
fun encodeKeyNeighbors(keys: Map<Char, LetterKeyRect>, expected: Set<Char>, separator: String): String {
    if (keys.keys != expected || keys.values.any {
        !it.x.isFinite() || !it.y.isFinite() || !it.width.isFinite() || !it.height.isFinite() || it.width <= 0f || it.height <= 0f
    }) return ""
    // FloatArray 距离表代替 Sequence+Pair 装箱（审核测试版），排序口径不变：
    // 距离升序、同距按键码升序、取最近 6 个、距离须在 0.01..1.3。
    val letters = keys.keys.sorted()
    val n = letters.size
    val centersX = FloatArray(n); val centersY = FloatArray(n)
    val widths = FloatArray(n); val heights = FloatArray(n)
    for (i in 0 until n) {
        val r = keys.getValue(letters[i])
        centersX[i] = r.x + r.width / 2; centersY[i] = r.y + r.height / 2
        widths[i] = r.width; heights[i] = r.height
    }
    val distances = FloatArray(n)
    val order = IntArray(n)
    return buildString {
        for (i in 0 until n) {
            if (i > 0) append(separator)
            append(letters[i]); append(':')
            var count = 0
            for (j in 0 until n) {
                if (j == i) continue
                val dx = (centersX[j] - centersX[i]) / ((widths[i] + widths[j]) / 2)
                val dy = (centersY[j] - centersY[i]) / ((heights[i] + heights[j]) / 2)
                val d = hypot(dx, dy)
                if (d in 0.01f..1.3f) { distances[count] = d; order[count] = j; count++ }
            }
            // 插入排序 count 个（最多几十键），同距按键码（letters 已升序即下标）升序。
            for (a in 1 until count) {
                val d = distances[a]; val o = order[a]; var b = a - 1
                while (b >= 0 && (distances[b] > d || (distances[b] == d && order[b] > o))) {
                    distances[b + 1] = distances[b]; order[b + 1] = order[b]; b--
                }
                distances[b + 1] = d; order[b + 1] = o
            }
            for (k in 0 until minOf(6, count)) append(letters[order[k]])
        }
    }
}

/**
 * What the engine gets (Rime property cyime_neighbors): the layout with correction on, nothing with it off. With
 * [unreadableOnly] (双拼邻键纠错 off) the layout goes marked "~;", and librime's NearSearchCorrector then corrects only
 * where the typed letters start no spelling at all, so a slip into a pair that spells nothing still gives candidates
 * while every pair that reads stays as typed.
 */
fun letterNeighborsForEngine(encoded: String, correction: Boolean, unreadableOnly: Boolean): String = when {
    encoded.isEmpty() -> ""
    correction -> encoded
    unreadableOnly -> "~;$encoded"
    else -> ""
}

/**
 * 「邻键纠错」全拼、双拼共用（11-03）：关着时什么都不交。开着时全拼整串纠；双拼只纠拼不成字的两个键，
 * 「双拼邻键纠错」也开才整串纠。
 */
fun letterNeighborsForEngine(encoded: String, neighborCorrection: Boolean, doublePinyin: Boolean, doublePinyinCorrection: Boolean): String =
    letterNeighborsForEngine(encoded, correction = neighborCorrection && (!doublePinyin || doublePinyinCorrection),
        unreadableOnly = neighborCorrection && doublePinyin && !doublePinyinCorrection)
