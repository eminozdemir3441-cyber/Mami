package com.autocolor.assistant

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.autocolor.assistant.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private class Slider(
        val seek: SeekBar,
        val label: TextView,
        val min: Int,
        val title: String,
        val fmt: (Int) -> String
    ) {
        fun value() = seek.progress + min
        fun set(v: Int) { seek.progress = v - min; refresh() }
        fun refresh() { label.text = "$title: ${fmt(value())}" }
    }

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: AppPrefs
    private lateinit var sR: Slider
    private lateinit var sG: Slider
    private lateinit var sB: Slider
    private var updating = false

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val data = res.data
            if (res.resultCode == Activity.RESULT_OK && data != null) {
                val i = Intent(this, CaptureService::class.java)
                    .setAction(CaptureService.ACTION_PREPARE)
                    .putExtra(CaptureService.EXTRA_CODE, res.resultCode)
                    .putExtra(CaptureService.EXTRA_DATA, data)
                ContextCompat.startForegroundService(this, i)
                toast("Hazır. Boyama uygulamasını açıp bildirimden Başlat'a basın.")
                moveTaskToBack(true)
            } else {
                toast("Ekran paylaşımı izni verilmedi")
            }
        }

    private val notifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { launchProjection() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = AppPrefs(this)
        buildUi()

        b.btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        b.btnCapture.setOnClickListener { onCaptureClicked() }
        b.btnPick.setOnClickListener {
            if (CaptureService.instance == null) {
                toast("Önce ekran paylaşımını başlatın"); return@setOnClickListener
            }
            startService(
                Intent(this, CaptureService::class.java)
                    .setAction(CaptureService.ACTION_PICK)
                    .putExtra(CaptureService.EXTRA_DELAY, 4000L)
            )
            toast("4 sn içinde boyama uygulamasına geçin; seçici açılacak")
            moveTaskToBack(true)
        }
        b.btnResetRoi.setOnClickListener { prefs.roi = null; refreshStatus() }
    }

    override fun onResume() {
        super.onResume()
        applyColor(prefs.targetColor)
        refreshStatus()
    }

    private fun buildUi() {
        sR = addSlider(b.containerColor, "R", 0, 255, 0, { "$it" }) {
            applyColor(Color.rgb(sR.value(), sG.value(), sB.value()), fromSliders = true)
        }
        sG = addSlider(b.containerColor, "G", 0, 255, 0, { "$it" }) {
            applyColor(Color.rgb(sR.value(), sG.value(), sB.value()), fromSliders = true)
        }
        sB = addSlider(b.containerColor, "B", 0, 255, 0, { "$it" }) {
            applyColor(Color.rgb(sR.value(), sG.value(), sB.value()), fromSliders = true)
        }
        b.etHex.doAfterTextChanged { s ->
            val t = s.toString().trim().removePrefix("#")
            if (t.length == 6) {
                runCatching { Color.parseColor("#$t") }.onSuccess { applyColor(it, fromHex = true) }
            }
        }

        b.rbHsv.isChecked = prefs.useHsv
        b.rbRgb.isChecked = !prefs.useHsv
        b.rgMatch.setOnCheckedChangeListener { _, id -> prefs.useHsv = id == b.rbHsv.id }
        b.rbDrag.isChecked = prefs.dragMode
        b.rbTap.isChecked = !prefs.dragMode
        b.rgPaint.setOnCheckedChangeListener { _, id -> prefs.dragMode = id == b.rbDrag.id }

        val c = b.containerSettings
        addSlider(c, "Renk toleransı", 0, 100, prefs.tolerance, { "%$it" }) { prefs.tolerance = it }
        addSlider(c, "Izgara adımı", 6, 40, prefs.gridStep, { "$it px" }) { prefs.gridStep = it }
        addSlider(c, "Min. bölge boyutu", 1, 200, prefs.minCells, { "$it hücre" }) { prefs.minCells = it }
        addSlider(c, "Fırça genişliği (sürükle modu)", 8, 120, prefs.brushPx, { "$it px" }) { prefs.brushPx = it }
        addSlider(c, "Hamleler arası gecikme", 30, 1500, prefs.tapDelayMs, { "$it ms" }) { prefs.tapDelayMs = it }
        addSlider(c, "Boyama sonrası bekleme (doğrulama)", 100, 3000, prefs.settleMs, { "$it ms" }) { prefs.settleMs = it }
        addSlider(c, "Bölge başına en fazla deneme", 1, 6, prefs.maxRetries, { "$it" }) { prefs.maxRetries = it }
        addSlider(c, "Toplam hamle sınırı", 100, 10000, prefs.maxActions, { "$it" }) { prefs.maxActions = it }
        addSlider(c, "Üst güvenli bant (durum çubuğu)", 0, 300, prefs.topInsetPx, { "$it px" }) { prefs.topInsetPx = it }

        b.tvHelp.text = """
            Kullanım:
            1) Erişilebilirlik hizmetini açın.
            2) "Ekran paylaşımını başlat"a basın; "Tüm ekran" seçeneğini seçin.
            3) Boyama uygulamasında şablonu açın.
            4) Bildirimden "Seç" ile renk/alan seçin (veya burada HEX girin).
            5) Bildirimden "Başlat". Durdurmak için "Durdur", tamamen çıkmak için "Kapat".
            Bildirim panelini açtığınızda uygulama otomatik duraklar; panel kapanınca devam eder.
        """.trimIndent()
    }

    private fun addSlider(
        parent: LinearLayout, title: String, min: Int, max: Int, init: Int,
        fmt: (Int) -> String, onChange: (Int) -> Unit
    ): Slider {
        val v = LayoutInflater.from(this).inflate(R.layout.item_slider, parent, false)
        val label = v.findViewById<TextView>(R.id.tvLabel)
        val seek = v.findViewById<SeekBar>(R.id.seek)
        val s = Slider(seek, label, min, title, fmt)
        seek.max = max - min
        seek.progress = (init.coerceIn(min, max)) - min
        s.refresh()
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                s.refresh()
                if (fromUser) onChange(s.value())
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        parent.addView(v)
        return s
    }

    private fun applyColor(c: Int, fromHex: Boolean = false, fromSliders: Boolean = false) {
        if (updating) return
        updating = true
        val color = c or 0xFF000000.toInt()
        prefs.targetColor = color
        b.colorPreview.setBackgroundColor(color)
        if (!fromHex) b.etHex.setText(String.format("#%06X", color and 0xFFFFFF))
        if (!fromSliders) {
            sR.set(Color.red(color)); sG.set(Color.green(color)); sB.set(Color.blue(color))
        }
        updating = false
    }

    private fun isAccessibilityOn(): Boolean {
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val cn = ComponentName(this, PaintAccessibilityService::class.java)
        return list.contains(cn.flattenToString()) || list.contains(cn.flattenToShortString())
    }

    private fun refreshStatus() {
        val acc = isAccessibilityOn()
        val cap = CaptureService.instance != null
        val r = prefs.roi
        b.tvStatus.text = "Erişilebilirlik: ${if (acc) "AÇIK ✔" else "KAPALI ✖"}\n" +
            "Ekran paylaşımı: ${if (cap) "AKTİF ✔" else "PASİF ✖"}"
        b.tvRoi.text = if (r == null) "Tarama alanı: tüm ekran"
        else "Tarama alanı: ${r.left},${r.top} → ${r.right},${r.bottom}"
    }

    private fun onCaptureClicked() {
        if (!isAccessibilityOn()) {
            toast("Önce erişilebilirlik hizmetini açın")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (CaptureService.instance != null) {
            toast("Zaten aktif. Bildirimden kontrol edin."); return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchProjection()
        }
    }

    private fun launchProjection() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()
}
