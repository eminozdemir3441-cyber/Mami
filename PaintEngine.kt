package com.autocolor.assistant

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

enum class EngineState { READY, WAITING, RUNNING, PAUSED, FINISHED, STOPPED, ERROR }

/**
 * Yakala -> maskele -> bölgele -> dokun -> doğrula döngüsü.
 * Koruma katmanları: durdurma kilidi, komut debounce'u, hedef uygulama doğrulaması,
 * bölge başı deneme sınırı + kara liste, ilerleme yoksa otomatik bitirme, toplam hamle sınırı.
 */
class PaintEngine(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val capturer: ScreenCapturer,
    private val prefs: AppPrefs,
    private val onState: (EngineState, String) -> Unit
) {
    @Volatile
    var state = EngineState.READY
        private set

    private var job: Job? = null
    private val stopFlag = AtomicBoolean(false)
    private var lastCmd = 0L

    val isBusy: Boolean
        get() = state == EngineState.WAITING || state == EngineState.RUNNING || state == EngineState.PAUSED

    private fun set(s: EngineState, msg: String) {
        state = s
        onState(s, msg)
    }

    fun start() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastCmd < 600) return          // debounce
        lastCmd = now
        if (job?.isActive == true) return        // önceki oturum bitmeden yenisi başlamaz (kilit)
        stopFlag.set(false)
        val cfg = prefs.snapshot()
        job = scope.launch {
            try {
                execute(cfg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                set(EngineState.ERROR, "Hata: ${e.message}")
            }
        }
    }

    fun stop() {
        val now = SystemClock.elapsedRealtime()
        lastCmd = now
        stopFlag.set(true)
        job?.cancel()
        if (isBusy) set(EngineState.STOPPED, "Durduruldu. Yeniden başlatmak için Başlat'a basın.")
    }

    private suspend fun execute(cfg: PaintConfig) {
        val acc = PaintAccessibilityService.instance
        if (acc == null) {
            set(EngineState.ERROR, "Erişilebilirlik hizmeti kapalı")
            return
        }
        set(EngineState.WAITING, "Bildirim panelini kapatıp boyama uygulamasına geçin…")
        val target = waitForTarget(acc)
        if (target == null) {
            if (!stopFlag.get()) set(EngineState.ERROR, "Hedef uygulama algılanamadı")
            return
        }

        val blacklist = HashSet<Long>()
        val attempts = HashMap<Long, Int>()
        var actions = 0
        var passes = 0
        var emptyScans = 0
        var stagnant = 0
        var prevTotal = Int.MAX_VALUE
        var failStreak = 0
        var lastX = -1f
        var lastY = -1f
        set(EngineState.RUNNING, "Boyanıyor…")

        while (!stopFlag.get()) {
            if (!awaitTarget(acc, target)) return
            val frame = capturer.grabFrame()
            if (frame == null) { delay(300); continue }
            val regions = RegionDetector.detect(frame, cfg, blacklist)
            frame.recycle()
            passes++

            if (regions.isEmpty()) {
                emptyScans++
                if (emptyScans >= 2) {
                    set(EngineState.FINISHED, "Bitti ✔ ($actions hamle)")
                    return
                }
                delay(cfg.settleMs)
                continue
            }
            emptyScans = 0

            val total = regions.sumOf { it.cells.size }
            if (total >= prevTotal) stagnant++ else stagnant = 0
            prevTotal = total
            if (stagnant >= 3) {
                set(EngineState.FINISHED, "İlerleme yok, otomatik durdu ($actions hamle)")
                return
            }
            if (passes > 300) {
                set(EngineState.FINISHED, "Tur sınırına ulaşıldı ($actions hamle)")
                return
            }

            for (r in order(regions, lastX, lastY)) {
                if (stopFlag.get()) return
                val key = r.key
                val n = (attempts[key] ?: 0) + 1
                attempts[key] = n
                if (n > cfg.maxRetries) {
                    blacklist.addAll(r.allKeys())
                    continue
                }
                if (!awaitTarget(acc, target)) return
                val ok = paintRegion(acc, r, cfg)
                actions++
                lastX = r.anchorX; lastY = r.anchorY
                if (ok) failStreak = 0 else failStreak++
                if (failStreak >= 6) {
                    set(EngineState.ERROR, "Hareketler gönderilemiyor (erişilebilirlik kısıtlı olabilir)")
                    return
                }
                if (actions >= cfg.maxActions) {
                    set(EngineState.FINISHED, "Hamle sınırına ulaşıldı ($actions)")
                    return
                }
                if (actions % 5 == 0) set(EngineState.RUNNING, "Boyanıyor… $actions hamle")
                delay(cfg.tapDelayMs)
            }
            delay(cfg.settleMs)   // uygulamanın boyamayı işlemesini bekle, sonra doğrula
        }
    }

    private suspend fun paintRegion(acc: PaintAccessibilityService, r: Region, cfg: PaintConfig): Boolean {
        if (!cfg.dragMode) return acc.tap(r.anchorX, r.anchorY, 45)
        val rowStep = (cfg.brushPx / cfg.gridStep).coerceAtLeast(1)
        var ok = false
        for (s in r.strokes(rowStep)) {
            if (stopFlag.get()) return ok
            val dist = hypot(s[2] - s[0], s[3] - s[1])
            val good = if (dist < 1f) {
                acc.tap(s[0], s[1], 45)
            } else {
                acc.swipe(s[0], s[1], s[2], s[3], (dist * 1000f / 1400f).toLong().coerceAtLeast(60L))
            }
            ok = ok || good
            delay(maxOf(25L, cfg.tapDelayMs / 3))
        }
        return ok
    }

    /** En yakın komşu sıralaması: gereksiz uzun atlamaları azaltır. */
    private fun order(rs: List<Region>, sx: Float, sy: Float): List<Region> {
        val left = rs.toMutableList()
        val out = ArrayList<Region>(rs.size)
        var cx = if (sx < 0) 0f else sx
        var cy = if (sy < 0) 0f else sy
        while (left.isNotEmpty()) {
            var bi = 0
            var bd = Float.MAX_VALUE
            for (i in left.indices) {
                val dx = left[i].anchorX - cx
                val dy = left[i].anchorY - cy
                val d = dx * dx + dy * dy
                if (d < bd) { bd = d; bi = i }
            }
            val r = left.removeAt(bi)
            out.add(r)
            cx = r.anchorX; cy = r.anchorY
        }
        return out
    }

    private fun homePackage(): String? {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return ctx.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
    }

    /** Kendi uygulamamız, sistem arayüzü ve ana ekran dışındaki, 1.2 sn sabit kalan ilk uygulama = hedef. */
    private suspend fun waitForTarget(acc: PaintAccessibilityService): String? {
        val own = ctx.packageName
        val home = homePackage()
        var cand: String? = null
        var stable = 0L
        val t0 = SystemClock.elapsedRealtime()
        while (!stopFlag.get()) {
            val p = acc.activePackage()
            val valid = p != null && p != own && p != "com.android.systemui" && p != home
            if (valid && p == cand) {
                stable += 250
            } else {
                cand = if (valid) p else null
                stable = 0
            }
            if (cand != null && stable >= 1200) return cand
            if (SystemClock.elapsedRealtime() - t0 > 90_000) return null
            delay(250)
        }
        return null
    }

    /** Hedef uygulama ön planda değilse (bildirim paneli, başka uygulama) bekler; dokunma göndermez. */
    private suspend fun awaitTarget(acc: PaintAccessibilityService, target: String): Boolean {
        var paused = false
        while (!stopFlag.get()) {
            if (acc.activePackage() == target) {
                if (paused) {
                    delay(800)
                    set(EngineState.RUNNING, "Devam ediyor…")
                }
                return true
            }
            if (!paused) {
                paused = true
                set(EngineState.PAUSED, "Duraklatıldı: boyama uygulaması ön planda değil")
            }
            delay(250)
        }
        return false
    }
}
