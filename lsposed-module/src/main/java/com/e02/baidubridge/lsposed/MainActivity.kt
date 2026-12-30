package com.e02.baidubridge.lsposed

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import com.e02.baidubridge.lsposed.config.BridgeConfig
import com.e02.baidubridge.lsposed.config.BridgeLogger
import com.e02.baidubridge.lsposed.config.BridgeSettings
import com.e02.baidubridge.lsposed.config.MapModeSwitcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val logBuffer = StringBuilder()

    private lateinit var tvStatus: TextView
    private lateinit var tvLog: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var settings: BridgeSettings

    private var rootOk = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = BridgeConfig.loadFromUi(this)
        setContentView(buildContentView())
        refreshStatus()

        executor.execute {
            rootOk = MapModeSwitcher.checkRootAvailable()
            val logReady = if (rootOk) BridgeLogger.ensureWritableViaSu() else false
            runOnUiThread {
                refreshStatus()
                appendLog("初始化完成: build=v${BuildConfig.VERSION_NAME}(${BuildConfig.BUILD_GIT_HASH} ${BuildConfig.BUILD_TIME}), LSPosed=${isModuleActive()}, Root=$rootOk, 日志文件可写=$logReady, 当前地图=${settings.activeMap}")
            }
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    /**
     * Hooked by XposedEntry to return true when LSPosed module is active.
     */
    fun isModuleActive(): Boolean = false

    private fun buildContentView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val title = TextView(this).apply {
            text = "E02 百度地图 22.2.1 桥接控制台  v${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_GIT_HASH} · ${BuildConfig.BUILD_TIME})"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#E6EDF3"))
        }
        root.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        tvStatus = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#7EE787"))
            setBackgroundColor(Color.parseColor("#161B22"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        root.addView(tvStatus, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(10)
        })

        // Left column: Mode switcher & options
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#161B22"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnBaidu = Button(this).apply {
            text = "切换至\n百度地图 22.2.1"
            textSize = 15f
            isAllCaps = false
            setBackgroundColor(Color.parseColor("#1F6FEB"))
            setTextColor(Color.WHITE)
            setOnClickListener { runSwitchToBaidu() }
        }
        val btnAmap = Button(this).apply {
            text = "切回\n原厂高德（兜底）"
            textSize = 15f
            isAllCaps = false
            setBackgroundColor(Color.parseColor("#2EA043"))
            setTextColor(Color.WHITE)
            setOnClickListener { runSwitchToAmap() }
        }
        switchRow.addView(btnBaidu, LinearLayout.LayoutParams(0, dp(64), 1f).apply { rightMargin = dp(8) })
        switchRow.addView(btnAmap, LinearLayout.LayoutParams(0, dp(64), 1f))
        leftCol.addView(switchRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        leftCol.addView(sectionLabel("副屏比例尺模式（默认自动动态缩放）"))
        val zoomGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
        }
        val rbAuto = makeRadio("自动动态缩放", BridgeConfig.ZOOM_AUTO)
        val rbFollow = makeRadio("跟随主屏", BridgeConfig.ZOOM_FOLLOW_MAIN)
        val rbFixed = makeRadio("独立固定", BridgeConfig.ZOOM_FIXED)
        zoomGroup.addView(rbAuto)
        zoomGroup.addView(rbFollow)
        zoomGroup.addView(rbFixed)
        zoomGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                rbFollow.id -> BridgeConfig.ZOOM_FOLLOW_MAIN
                rbFixed.id -> BridgeConfig.ZOOM_FIXED
                else -> BridgeConfig.ZOOM_AUTO
            }
            updateSettings(settings.copy(dynamicZoomMode = mode))
        }
        leftCol.addView(zoomGroup, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        leftCol.addView(sectionLabel("仪表 / 卡片渲染样式（M3 生效）"))
        val renderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val clusterGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val rbClusterCo = makeRenderRadio("仪表CoDrive", settings.clusterRenderMode == BridgeConfig.RENDER_CODRIVE)
        val rbClusterHud = makeRenderRadio("仪表HUD", settings.clusterRenderMode == BridgeConfig.RENDER_HUD)
        clusterGroup.addView(rbClusterCo)
        clusterGroup.addView(rbClusterHud)
        clusterGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = if (checkedId == rbClusterHud.id) BridgeConfig.RENDER_HUD else BridgeConfig.RENDER_CODRIVE
            updateSettings(settings.copy(clusterRenderMode = mode))
        }
        val widgetGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val rbWidgetCo = makeRenderRadio("卡片CoDrive", settings.widgetRenderMode == BridgeConfig.RENDER_CODRIVE)
        val rbWidgetHud = makeRenderRadio("卡片HUD", settings.widgetRenderMode == BridgeConfig.RENDER_HUD)
        widgetGroup.addView(rbWidgetCo)
        widgetGroup.addView(rbWidgetHud)
        widgetGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = if (checkedId == rbWidgetHud.id) BridgeConfig.RENDER_HUD else BridgeConfig.RENDER_CODRIVE
            updateSettings(settings.copy(widgetRenderMode = mode))
        }
        renderRow.addView(clusterGroup, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        renderRow.addView(widgetGroup, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        leftCol.addView(renderRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val cbCruise = CheckBox(this).apply {
            text = "允许巡航时飞屏（默认仅导航态）"
            setTextColor(Color.parseColor("#C9D1D9"))
            isChecked = settings.cruiseClusterEnabled
            setOnCheckedChangeListener { _, checked ->
                updateSettings(settings.copy(cruiseClusterEnabled = checked))
            }
        }
        leftCol.addView(cbCruise, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })

        val cbCropLogo = CheckBox(this).apply {
            text = "裁剪副屏底部百度水印（约 50px）"
            setTextColor(Color.parseColor("#C9D1D9"))
            isChecked = settings.cropLogoEnabled
            setOnCheckedChangeListener { _, checked ->
                updateSettings(settings.copy(cropLogoEnabled = checked))
            }
        }
        leftCol.addView(cbCropLogo, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val toolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnRestartNs = Button(this).apply {
            text = "重启导航中枢"
            textSize = 12f
            isAllCaps = false
            setOnClickListener {
                executor.execute { MapModeSwitcher.restartNaviService(::appendLog) }
            }
        }
        val btnColdBoot = Button(this).apply {
            text = "百度冷启动 FGS"
            textSize = 12f
            isAllCaps = false
            setOnClickListener {
                executor.execute { MapModeSwitcher.triggerBaiduColdBoot(this@MainActivity, ::appendLog) }
            }
        }
        toolRow.addView(btnRestartNs, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        toolRow.addView(btnColdBoot, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        leftCol.addView(toolRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })

        val logRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnReadLog = Button(this).apply {
            text = "读取 Hook 日志"
            textSize = 11f
            isAllCaps = false
            setOnClickListener {
                executor.execute {
                    val content = BridgeLogger.readTailViaSu(200)
                    runOnUiThread {
                        logBuffer.setLength(0)
                        logBuffer.append(content).append('\n')
                        tvLog.text = logBuffer.toString()
                        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
                    }
                }
            }
        }
        val btnExportLog = Button(this).apply {
            text = "导出到 Download"
            textSize = 11f
            isAllCaps = false
            setOnClickListener {
                executor.execute {
                    val dst = BridgeLogger.exportToDownloadViaSu()
                    appendLog(if (dst != null) "日志已导出: $dst" else "日志导出失败（请检查 Root 或日志文件是否存在）")
                }
            }
        }
        val btnClearLog = Button(this).apply {
            text = "清空日志"
            textSize = 11f
            isAllCaps = false
            setOnClickListener {
                logBuffer.setLength(0)
                tvLog.text = ""
                executor.execute {
                    val ok = BridgeLogger.clearViaSu()
                    appendLog("已清空日志 (文件清空=$ok)")
                }
            }
        }
        logRow.addView(btnReadLog, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
        logRow.addView(btnExportLog, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
        logRow.addView(btnClearLog, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.8f))
        leftCol.addView(logRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })

        body.addView(leftCol, LinearLayout.LayoutParams(0, MATCH_PARENT, 1.15f).apply { rightMargin = dp(10) })

        // Right column: Log console
        logScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#010409"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        tvLog = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#C9D1D9"))
            setTextIsSelectable(true)
        }
        logScroll.addView(tvLog, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        body.addView(logScroll, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))

        return root
    }

    private fun makeRadio(label: String, mode: String): RadioButton {
        return RadioButton(this).apply {
            id = View.generateViewId()
            text = label
            textSize = 12f
            setTextColor(Color.parseColor("#C9D1D9"))
            isChecked = settings.dynamicZoomMode == mode
        }
    }

    private fun makeRenderRadio(label: String, checked: Boolean): RadioButton {
        return RadioButton(this).apply {
            id = View.generateViewId()
            text = label
            textSize = 11f
            setTextColor(Color.parseColor("#C9D1D9"))
            isChecked = checked
        }
    }

    private fun sectionLabel(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(Color.parseColor("#8B949E"))
            setPadding(0, dp(12), 0, dp(4))
        }
    }

    private fun updateSettings(updated: BridgeSettings) {
        settings = updated
        refreshStatus()
        executor.execute {
            BridgeConfig.saveFromUi(this, updated, ::appendLog)
            appendLog("已保存配置: map=${updated.activeMap}, zoom=${updated.dynamicZoomMode}, cruise=${updated.cruiseClusterEnabled}, cropLogo=${updated.cropLogoEnabled}")
        }
    }

    private fun runSwitchToBaidu() {
        executor.execute {
            MapModeSwitcher.switchToBaidu(this, ::appendLog)
            settings = BridgeConfig.loadFromUi(this)
            runOnUiThread { refreshStatus() }
        }
    }

    private fun runSwitchToAmap() {
        executor.execute {
            MapModeSwitcher.switchToAmap(this, ::appendLog)
            settings = BridgeConfig.loadFromUi(this)
            runOnUiThread { refreshStatus() }
        }
    }

    private fun refreshStatus() {
        val lspText = if (isModuleActive()) "已激活" else "未激活"
        val rootText = if (rootOk) "可用" else "未知/不可用"
        val mapText = if (settings.isBaiduMode) "百度 22.2.1" else "原厂高德"
        tvStatus.text = "LSPosed: $lspText  |  Root: $rootText  |  模式: $mapText  |  缩放: ${settings.dynamicZoomMode}  |  仪:${settings.clusterRenderMode} 卡:${settings.widgetRenderMode}"
    }

    private fun appendLog(msg: String) {
        val line = "${timeFormat.format(Date())} $msg\n"
        runOnUiThread {
            logBuffer.append(line)
            if (logBuffer.length > 16000) {
                logBuffer.delete(0, logBuffer.length - 12000)
            }
            tvLog.text = logBuffer.toString()
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
