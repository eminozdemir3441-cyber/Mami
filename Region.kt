package com.autocolor.assistant

fun pointKey(x: Float, y: Float): Long = (y.toInt().toLong() shl 20) or x.toInt().toLong()

/** Aynı renkteki birbirine bağlı hücrelerden oluşan bölge. */
class Region(
    val cells: IntArray,
    private val gw: Int,
    private val step: Int,
    private val originX: Int,
    private val originY: Int,
    private val anchorIdx: Int
) {
    private fun cx(idx: Int): Float = originX + (idx % gw) * step + step / 2f
    private fun cy(idx: Int): Float = originY + (idx / gw) * step + step / 2f

    val anchorX: Float get() = cx(anchorIdx)
    val anchorY: Float get() = cy(anchorIdx)
    val key: Long get() = pointKey(anchorX, anchorY)

    fun allKeys(): List<Long> = cells.map { pointKey(cx(it), cy(it)) }

    /** Fırça modu: satır satır (yılan düzeni) kesintisiz parçalar. [x1,y1,x2,y2] */
    fun strokes(rowStep: Int): List<FloatArray> {
        val sorted = cells.sortedArray()
        val result = ArrayList<FloatArray>()
        val minRow = sorted[0] / gw
        var i = 0
        var rowIndex = 0
        while (i < sorted.size) {
            val row = sorted[i] / gw
            var j = i
            while (j < sorted.size && sorted[j] / gw == row) j++
            if ((row - minRow) % rowStep == 0) {
                val runs = ArrayList<FloatArray>()
                var k = i
                while (k < j) {
                    var e = k
                    while (e + 1 < j && sorted[e + 1] == sorted[e] + 1) e++
                    val y = cy(sorted[k])
                    runs.add(floatArrayOf(cx(sorted[k]), y, cx(sorted[e]), y))
                    k = e + 1
                }
                if (rowIndex % 2 == 1) {
                    runs.reverse()
                    for (r in runs) {
                        val t = r[0]; r[0] = r[2]; r[2] = t
                    }
                }
                result.addAll(runs)
                rowIndex++
            }
            i = j
        }
        return result
    }
}
