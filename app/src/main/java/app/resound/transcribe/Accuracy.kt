package app.resound.transcribe

internal fun normalizeText(value: String) = value.lowercase().codePoints()
    .filter { Character.isLetterOrDigit(it) }.toArray()

internal fun editDistance(a: IntArray,b: IntArray): Int {
    val cost = IntArray(b.size + 1) { it }
    for (i in a.indices) {
        var previous = cost[0]
        cost[0] = i + 1
        for (j in b.indices) {
            val above = cost[j+1]
            cost[j+1] = if (a[i] == b[j]) previous else 1 + minOf(previous,above,cost[j])
            previous = above
        }
    }
    return cost.last()
}

internal class Totals(var clips: Int = 0, var errors: Long = 0, var chars: Long = 0, var missing: Int = 0) {
    fun summary() = if (chars == 0L) "暂无可评分结果 · 未评分 $missing 段"
        else "字错率 %.1f%% · %d 段 · 错 %d / %d 字 · 未评分 %d 段".format(100.0*errors/chars,clips,errors,chars,missing)
}
