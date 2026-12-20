package com.autocolor.assistant

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

object RegionDetector {

    fun detect(frame: Bitmap, cfg: PaintConfig, blacklist: Set<Long>): List<Region> {
        var left = 0
        var top = max(cfg.topInsetPx, 0)
        var right = frame.width
        var bottom = frame.height
        cfg.roi?.let {
            left = max(left, it.left)
            top = max(top, it.top)
            right = min(right, it.right)
            bottom = min(bottom, it.bottom)
        }
        val w = right - left
        val h = bottom - top
        val step = cfg.gridStep
        if (w < step * 2 || h < step * 2) return emptyList()

        val px = IntArray(w * h)
        frame.getPixels(px, 0, w, left, top, w, h)

        val gw = w / step
        val gh = h / step
        val matcher = ColorMatcher(cfg.targetColor, cfg.tolerance, cfg.useHsv)
        val mask = BooleanArray(gw * gh)
        val c = step / 2
        val q = max(1, step / 4)
        val offs = intArrayOf(0, 0, -q, -q, q, -q, -q, q, q, q)

        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                var hits = 0
                var k = 0
                while (k < offs.size) {
                    val x = gx * step + c + offs[k]
                    val y = gy * step + c + offs[k + 1]
                    if (matcher.matches(px[y * w + x])) hits++
                    k += 2
                }
                mask[gy * gw + gx] = hits >= 3
            }
        }

        val visited = BooleanArray(gw * gh)
        val queue = IntArray(gw * gh)
        val out = ArrayList<Region>()

        for (s in mask.indices) {
            if (!mask[s] || visited[s]) continue
            var head = 0
            var tail = 0
            queue[tail++] = s
            visited[s] = true
            var sx = 0L
            var sy = 0L
            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % gw
                val cy = cur / gw
                sx += cx; sy += cy
                if (cx > 0) { val n = cur - 1; if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n } }
                if (cx < gw - 1) { val n = cur + 1; if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n } }
                if (cy > 0) { val n = cur - gw; if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n } }
                if (cy < gh - 1) { val n = cur + gw; if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n } }
            }
            if (tail < cfg.minCells) continue

            val cells = queue.copyOfRange(0, tail)
            val mx = sx.toDouble() / tail
            val my = sy.toDouble() / tail
            var best = cells[0]
            var bd = Double.MAX_VALUE
            for (cell in cells) {
                val dx = cell % gw - mx
                val dy = cell / gw - my
                val d = dx * dx + dy * dy
                if (d < bd) { bd = d; best = cell }
            }
            val region = Region(cells, gw, step, left, top, best)
            if (blacklist.isNotEmpty() && blacklist.contains(region.key)) continue
            out.add(region)
        }
        return out
    }
}
