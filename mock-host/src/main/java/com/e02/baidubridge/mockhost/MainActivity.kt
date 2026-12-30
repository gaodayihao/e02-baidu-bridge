package com.e02.baidubridge.mockhost

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Bundle
import android.os.IBinder
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.baidu.naviauto.INaviautoAPIService
import com.baidu.naviauto.IOnMessageListener
import com.e02.baidubridge.core.display.IBridgeDisplayService
import com.e02.baidubridge.core.legacy.LegacyCmdConstants
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure M2.5/M3 MockHost: ZERO direct Baidu connections.
 * Connects strictly to LegacyBaiduBridgeService (:bridge) via:
 * - INaviautoAPIService (commands + telemetry push)
 * - IBridgeDisplayService (zero-copy offscreen Surface forwarding)
 */
class MainActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private val reqSeq = AtomicInteger(1)
    private val logLines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private lateinit var tvStatus: TextView
    private lateinit var tvTelemetry: TextView
    private lateinit var laneContainer: LinearLayout
    private lateinit var tvLog: TextView
    private lateinit var logScrollView: ScrollView

    private lateinit var clusterSurfaceView: SurfaceView
    private lateinit var clusterEnlargeSurfaceView: SurfaceView
    private lateinit var widgetSurfaceView: SurfaceView
    private lateinit var widgetEnlargeSurfaceView: SurfaceView

    private var clusterSurface: Surface? = null
    private var clusterEnlargeSurface: Surface? = null
    private var widgetSurface: Surface? = null
    private var widgetEnlargeSurface: Surface? = null

    @Volatile private var clusterW = 0
    @Volatile private var clusterH = 0
    @Volatile private var widgetW = 0
    @Volatile private var widgetH = 0
    @Volatile private var clusterEnlargeW = 0
    @Volatile private var clusterEnlargeH = 0
    @Volatile private var widgetEnlargeW = 0
    @Volatile private var widgetEnlargeH = 0

    private enum class DisplayMode { NONE, CODRIVE, HUD }

    @Volatile private var desiredClusterMode = DisplayMode.NONE
    @Volatile private var desiredWidgetMode = DisplayMode.NONE
    @Volatile private var desiredEnlargeActive = false

    @Volatile private var apiService: INaviautoAPIService? = null
    @Volatile private var displayService: IBridgeDisplayService? = null
    @Volatile private var isApiBound = false
    @Volatile private var isDisplayBound = false
    @Volatile private var pendingAutoSmoke = false
    @Volatile private var pendingAutoDual = false

    private var naviText = "-"
    private var tbtText = "-"
    private var speedText = "-"

    private val messageListener = object : IOnMessageListener.Stub() {
        override fun onMsgArrive(cmd: String?, reqId: String?, msg: String?) {
            val preview = msg.orEmpty().let { if (it.length > 220) it.take(220) + "..." else it }
            appendLog("[onMsgArrive] cmd=$cmd reqId=$reqId msg=$preview")
        }

        override fun onPushMsg(topic: String?, msg: String?) {
            val payload = msg.orEmpty()
            when (topic) {
                LegacyCmdConstants.CMD_STARTSTOPNAVIPUSH -> {
                    naviText = payload
                }
                LegacyCmdConstants.TOPIC_BRIDGE_TBT -> {
                    tbtText = runCatching {
                        val o = JSONObject(payload)
                        "turn=${o.optInt("turnId")} ${o.optInt("nextTurnDistance")}m->${o.optString("nextRoadName")} rem=${o.optInt("remainDistance")}m/${o.optInt("remainTime")}s"
                    }.getOrDefault(payload)
                }
                LegacyCmdConstants.TOPIC_BRIDGE_SPEED -> {
                    speedText = runCatching {
                        "${JSONObject(payload).optInt("speedLimit")}km/h"
                    }.getOrDefault(payload)
                }
                LegacyCmdConstants.TOPIC_BRIDGE_LANE -> {
                    runOnUiThread { renderLanes(payload) }
                }
            }
            appendLog("[onPushMsg] $topic => $payload")
            runOnUiThread { updateTelemetryBar() }
        }

        override fun onError(reqId: String?, errorCode: Int, errorMsg: String?) {
            appendLog("[onError] reqId=$reqId code=$errorCode msg=$errorMsg")
        }
    }

    private val apiConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = INaviautoAPIService.Stub.asInterface(binder)
            apiService = svc
            runOnUiThread { updateStatusBar() }
            appendLog("LegacyBridge 已连接")
            executor.execute {
                runCatching {
                    svc.registerMessageListener(messageListener)
                    val token = svc.authSDK("")
                    appendLog("Handshake authSDK(\"\") => '$token'")
                    if (pendingAutoSmoke) {
                        pendingAutoSmoke = false
                        runSmokeSuite()
                    }
                }.onFailure {
                    appendLog("Handshake 失败: ${it.message}")
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            apiService = null
            isApiBound = false
            runOnUiThread { updateStatusBar() }
            appendLog("LegacyBridge 已断开")
        }
    }

    private val displayConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            displayService = IBridgeDisplayService.Stub.asInterface(binder)
            runOnUiThread { updateStatusBar() }
            appendLog("DisplayBridge 已连接")
            executor.execute {
                if (pendingAutoDual) {
                    pendingAutoDual = false
                    startDualCoDrive()
                } else {
                    reattachDesiredSurfaces()
                }
                refreshMapAidlStatus()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            displayService = null
            isDisplayBound = false
            runOnUiThread { updateStatusBar() }
            appendLog("DisplayBridge 已断开")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildContentView())
        updateStatusBar()
        updateTelemetryBar()
        appendLog("新架构 MockHost 启动（零直连百度，仅连 :bridge）")
        handleAutoMode(intent)
        bindBridgeServices()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutoMode(intent)
        if (pendingAutoSmoke && apiService != null) {
            pendingAutoSmoke = false
            executor.execute { runSmokeSuite() }
        }
        if (pendingAutoDual && displayService != null) {
            pendingAutoDual = false
            startDualCoDrive()
        }
    }

    override fun onDestroy() {
        runCatching { displayService?.destroyAllSurfaces() }
        unbindBridgeServices()
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun handleAutoMode(intent: Intent?) {
        when (intent?.getStringExtra("auto_mode")) {
            "smoke" -> pendingAutoSmoke = true
            "dual_codrive" -> pendingAutoDual = true
        }
    }

    // ---- UI Construction ----

    private fun buildContentView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#161B22"))
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        tvStatus = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#58A6FF"))
        }
        tvTelemetry = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#7EE787"))
            setPadding(0, dp(2), 0, 0)
        }
        laneContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, 0)
        }
        laneContainer.addView(makeLaneChip("车道: 无数据", false))
        header.addView(tvStatus, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        header.addView(tvTelemetry, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        header.addView(laneContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Row 1: Legacy Bridge Commands (INaviautoAPIService)
        root.addView(buildButtonRow(
            "一键冒烟" to { executor.execute { runSmokeSuite() } },
            "重连Bridge" to { unbindBridgeServices(); bindBridgeServices() },
            "搜:加油站" to { callAsync("cmd_searchKeyword") { s, r -> s.searchKeyword(reqJson(r, "cmd_searchKeyword", """"keyword":"加油站"""")) } },
            "搜:空(跳页)" to { callAsync("cmd_searchKeyword") { s, r -> s.searchKeyword(reqJson(r, "cmd_searchKeyword", """"keyword":"""""")) } },
            "周边:充电站" to { callAsync("cmd_searchNearby") { s, r -> s.searchNearby(reqJson(r, "cmd_searchNearby", """"keyword":"充电站","radius":5000""")) } },
            "沿途:加油站" to { callAsync("cmd_searchAlongway") { s, r -> s.searchAlongWay(reqJson(r, "cmd_searchAlongway", """"keyword":"加油站"""")) } },
            "查家/公司" to { callAsync("cmd_getFavoriteList") { s, r -> s.getFavoriteList(reqJson(r, "cmd_getFavoriteList")) } },
            "当前定位" to { callAsync("cmd_getLastLocationInfo") { s, r -> s.getLastLocation(reqJson(r, "cmd_getLastLocationInfo")) } },
            "逆地理" to { callAsync("cmd_antiGeo") { s, r -> s.reverseGeoCode(reqJson(r, "cmd_antiGeo", """"lat":30.25,"lng":120.15""")) } },
            "算路:西湖" to { withApi("routePlanByDest") { it.routePlanByDest("""{"d_name":"西湖","d_lat":"30.248963","d_lng":"120.145687","coord_type":"gcj02"}""") } },
            "加途经点" to { withApi("setNaviAddViaPoint") { appendLog("setNaviAddViaPoint => ${it.setNaviAddViaPoint("""{"name":"杭州东站","lat":"30.2909","lng":"120.2131"}""")}") } },
            "回家" to { withApi("naviRouteHc(家)") { it.naviRouteHc("""{"type":0}""") } },
            "去公司" to { withApi("naviRouteHc(公司)") { it.naviRouteHc("""{"type":1}""") } },
            "取消导航" to { withApi("stopNavigation") { it.stopNavigation("{}") } },
            "静音Toggle" to { withApi("setMapQuite") { appendLog("setMapQuite => ${it.setMapQuite("{}")}, isMapQuite=${it.isMapQuite("{}")}") } },
            "退后台" to { withApi("exitMap") { it.exitMap("{}") } },
        ))

        // Row 2: Bridge Offscreen Display (IBridgeDisplayService -> ScreenCoordinator)
        root.addView(buildButtonRow(
            "双CoDrive" to { setDisplayModes(DisplayMode.CODRIVE, DisplayMode.CODRIVE) },
            "双HUD" to { setDisplayModes(DisplayMode.HUD, DisplayMode.HUD) },
            "仪HUD+卡Co" to { setDisplayModes(DisplayMode.HUD, DisplayMode.CODRIVE) },
            "仪Co+卡HUD" to { setDisplayModes(DisplayMode.CODRIVE, DisplayMode.HUD) },
            "仅卡片Co" to { setDisplayModes(DisplayMode.NONE, DisplayMode.CODRIVE) },
            "仅卡片HUD" to { setDisplayModes(DisplayMode.NONE, DisplayMode.HUD) },
            "3D车头+偏移" to { applyPresetToBoth(VIEW_MODE_BIRDVIEW) },
            "2D车头" to { applyPresetToBoth(VIEW_MODE_HEADUP) },
            "副屏放大+" to { zoomBoth(true) },
            "副屏缩小-" to { zoomBoth(false) },
            "路口放大图" to { startEnlarge() },
            "暂停CoDrive" to { withDisplay("pause") { it.pauseSurface(TAG_CLUSTER); it.pauseSurface(TAG_WIDGET) } },
            "恢复CoDrive" to { withDisplay("resume") { it.resumeSurface(TAG_CLUSTER); it.resumeSurface(TAG_WIDGET) } },
            "销毁全部屏" to { destroyAllRenders() },
            "清空日志" to { synchronized(logLines) { logLines.clear() }; runOnUiThread { tvLog.text = "" } },
        ))

        // Middle: Dual SurfaceView preview area
        val previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
        }
        val clusterColumn = makePreviewColumn("仪表 1280×480 (cluster + 左侧路口图)", 1280f / 480f) { frame ->
            clusterSurfaceView = SurfaceView(this)
            frame.addView(clusterSurfaceView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

            clusterEnlargeSurfaceView = SurfaceView(this).apply {
                setZOrderMediaOverlay(true)
                // Required so Baidu hy/e.java PorterDuff.Mode.CLEAR clears to transparent instead of opaque black.
                holder.setFormat(PixelFormat.TRANSLUCENT)
            }
            val enlargeLp = FrameLayout.LayoutParams(dp(130), dp(98), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = dp(10)
            }
            frame.addView(clusterEnlargeSurfaceView, enlargeLp)
        }
        val widgetColumn = makePreviewColumn("桌面卡片 1120×642 (widget + 左下路口图)", 1120f / 642f) { frame ->
            widgetSurfaceView = SurfaceView(this)
            frame.addView(widgetSurfaceView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

            widgetEnlargeSurfaceView = SurfaceView(this).apply {
                setZOrderMediaOverlay(true)
                holder.setFormat(PixelFormat.TRANSLUCENT)
            }
            val widgetEnlargeLp = FrameLayout.LayoutParams(dp(116), dp(86), Gravity.START or Gravity.BOTTOM).apply {
                leftMargin = dp(6)
                bottomMargin = dp(6)
            }
            frame.addView(widgetEnlargeSurfaceView, widgetEnlargeLp)
        }
        previewRow.addView(clusterColumn, LinearLayout.LayoutParams(0, MATCH_PARENT, 1.35f).apply { rightMargin = dp(6) })
        previewRow.addView(widgetColumn, LinearLayout.LayoutParams(0, MATCH_PARENT, 1.0f))
        root.addView(previewRow, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.2f))

        bindSurfaceCallbacks()

        // Bottom: Log console
        logScrollView = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0A0E14"))
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        tvLog = TextView(this).apply {
            setTextColor(Color.parseColor("#C9D1D9"))
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        logScrollView.addView(tvLog, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(logScrollView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.9f).apply { topMargin = dp(4) })

        return root
    }

    private fun buildButtonRow(vararg items: Pair<String, () -> Unit>): View {
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(2))
        }
        for ((label, action) in items) {
            val btn = Button(this).apply {
                text = label
                textSize = 11f
                isAllCaps = false
                minHeight = dp(32)
                minimumHeight = dp(32)
                minWidth = 0
                minimumWidth = 0
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(2), dp(8), dp(2))
                setOnClickListener { action() }
            }
            row.addView(btn, LinearLayout.LayoutParams(WRAP_CONTENT, dp(34)).apply { rightMargin = dp(4) })
        }
        scroll.addView(row)
        return scroll
    }

    private fun makePreviewColumn(title: String, ratio: Float, populate: (FrameLayout) -> Unit): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#16202A"))
            setPadding(dp(4), dp(3), dp(4), dp(4))
        }
        col.addView(TextView(this).apply {
            text = title
            textSize = 11f
            setTextColor(Color.parseColor("#9DB4C9"))
            setPadding(dp(2), 0, dp(2), dp(2))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val frame = AspectRatioFrameLayout(this, ratio).apply { setBackgroundColor(Color.BLACK) }
        populate(frame)
        val holder = FrameLayout(this).apply {
            addView(frame, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        }
        col.addView(holder, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return col
    }

    private fun makeLaneChip(text: String, active: Boolean): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(if (active) Color.parseColor("#0D1117") else Color.parseColor("#8B949E"))
            setBackgroundColor(if (active) Color.parseColor("#7EE787") else Color.parseColor("#21262D"))
            setPadding(dp(5), dp(1), dp(5), dp(1))
        }
    }

    private fun renderLanes(json: String) {
        laneContainer.removeAllViews()
        runCatching {
            val obj = JSONObject(json)
            val enabled = obj.optBoolean("enabled", false)
            val arr = obj.optJSONArray("lanes")
            if (!enabled || arr == null || arr.length() == 0) {
                laneContainer.addView(makeLaneChip("车道: 隐藏", false))
                return
            }
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val chip = makeLaneChip("${item.optInt("number")}:${item.optString("backIcon")}", true)
                laneContainer.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    rightMargin = dp(4)
                })
            }
        }.onFailure {
            laneContainer.addView(makeLaneChip("车道: 解析失败", false))
        }
    }

    // ---- Surface lifecycle forwarding to :bridge ----

    private fun bindSurfaceCallbacks() {
        clusterSurfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                clusterSurface = holder.surface
                appendLog("cluster Surface created")
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                clusterSurface = holder.surface
                clusterW = width
                clusterH = height
                if (desiredClusterMode != DisplayMode.NONE) {
                    executor.execute { attachClusterNow() }
                }
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                clusterSurface = null
                executor.execute { runCatching { displayService?.detachSurface(TAG_CLUSTER) } }
                appendLog("cluster Surface destroyed")
            }
        })

        widgetSurfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                widgetSurface = holder.surface
                appendLog("widget Surface created")
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                widgetSurface = holder.surface
                widgetW = width
                widgetH = height
                if (desiredWidgetMode != DisplayMode.NONE) {
                    executor.execute { attachWidgetNow() }
                }
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                widgetSurface = null
                executor.execute { runCatching { displayService?.detachSurface(TAG_WIDGET) } }
                appendLog("widget Surface destroyed")
            }
        })

        clusterEnlargeSurfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                clusterEnlargeSurface = holder.surface
                appendLog("cluster enlarge Surface created")
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                clusterEnlargeSurface = holder.surface
                clusterEnlargeW = width
                clusterEnlargeH = height
                if (desiredEnlargeActive) {
                    executor.execute { attachClusterEnlargeNow() }
                }
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                clusterEnlargeSurface = null
                executor.execute { runCatching { displayService?.detachEnlargeSurface(TAG_ENLARGE_CLUSTER) } }
                appendLog("cluster enlarge Surface destroyed")
            }
        })

        widgetEnlargeSurfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                widgetEnlargeSurface = holder.surface
                appendLog("widget enlarge Surface created")
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                widgetEnlargeSurface = holder.surface
                widgetEnlargeW = width
                widgetEnlargeH = height
                if (desiredEnlargeActive) {
                    executor.execute { attachWidgetEnlargeNow() }
                }
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                widgetEnlargeSurface = null
                executor.execute { runCatching { displayService?.detachEnlargeSurface(TAG_ENLARGE_WIDGET) } }
                appendLog("widget enlarge Surface destroyed")
            }
        })
    }

    private fun startDualCoDrive() = setDisplayModes(DisplayMode.CODRIVE, DisplayMode.CODRIVE)

    private fun setDisplayModes(clusterMode: DisplayMode, widgetMode: DisplayMode) {
        desiredClusterMode = clusterMode
        desiredWidgetMode = widgetMode
        executor.execute {
            if (clusterMode == DisplayMode.NONE) {
                runCatching { displayService?.detachSurface(TAG_CLUSTER) }
            } else {
                attachClusterNow()
            }
            if (widgetMode == DisplayMode.NONE) {
                runCatching { displayService?.detachSurface(TAG_WIDGET) }
            } else {
                attachWidgetNow()
            }
        }
    }

    private fun startEnlarge() {
        desiredEnlargeActive = true
        executor.execute {
            attachClusterEnlargeNow()
            attachWidgetEnlargeNow()
        }
    }

    private fun destroyAllRenders() {
        desiredClusterMode = DisplayMode.NONE
        desiredWidgetMode = DisplayMode.NONE
        desiredEnlargeActive = false
        withDisplay("destroyAllSurfaces") { it.destroyAllSurfaces() }
    }

    private fun reattachDesiredSurfaces() {
        if (desiredClusterMode != DisplayMode.NONE) attachClusterNow()
        if (desiredWidgetMode != DisplayMode.NONE) attachWidgetNow()
        if (desiredEnlargeActive) {
            attachClusterEnlargeNow()
            attachWidgetEnlargeNow()
        }
    }

    private fun attachClusterNow() {
        val svc = displayService ?: run { appendLog("cluster attach 等待 DisplayBridge"); return }
        val surf = clusterSurface ?: return
        if (!surf.isValid || clusterW <= 0 || clusterH <= 0) return
        runCatching {
            when (desiredClusterMode) {
                DisplayMode.CODRIVE -> {
                    svc.attachCoDriveSurface(TAG_CLUSTER, surf, clusterW, clusterH, 0, 10, 20)
                    svc.applyCoDrivePreset(TAG_CLUSTER, VIEW_MODE_BIRDVIEW, 0.0, -clusterH * 0.22, 16.5f)
                    appendLog("cluster CoDrive 已转交 :bridge (${clusterW}x$clusterH)")
                }
                DisplayMode.HUD -> {
                    svc.attachHudSurface(TAG_CLUSTER, surf, clusterW, clusterH, 0.0, -clusterH * 0.22, 16.0f)
                    appendLog("cluster HUD 已转交 :bridge (${clusterW}x$clusterH)")
                }
                DisplayMode.NONE -> Unit
            }
            refreshMapAidlStatus()
        }.onFailure {
            appendLog("cluster attach 异常: ${it.message}")
        }
    }

    private fun attachWidgetNow() {
        val svc = displayService ?: run { appendLog("widget attach 等待 DisplayBridge"); return }
        val surf = widgetSurface ?: return
        if (!surf.isValid || widgetW <= 0 || widgetH <= 0) return
        runCatching {
            when (desiredWidgetMode) {
                DisplayMode.CODRIVE -> {
                    svc.attachCoDriveSurface(TAG_WIDGET, surf, widgetW, widgetH, 0, 10, 20)
                    svc.applyCoDrivePreset(TAG_WIDGET, VIEW_MODE_BIRDVIEW, widgetW * 0.22, -widgetH * 0.18, 16.5f)
                    appendLog("widget CoDrive 已转交 :bridge (${widgetW}x$widgetH)")
                }
                DisplayMode.HUD -> {
                    svc.attachHudSurface(TAG_WIDGET, surf, widgetW, widgetH, widgetW * 0.22, -widgetH * 0.18, 16.0f)
                    appendLog("widget HUD 已转交 :bridge (${widgetW}x$widgetH)")
                }
                DisplayMode.NONE -> Unit
            }
            refreshMapAidlStatus()
        }.onFailure {
            appendLog("widget attach 异常: ${it.message}")
        }
    }

    private fun attachClusterEnlargeNow() {
        val svc = displayService ?: run { appendLog("cluster enlarge attach 等待 DisplayBridge"); return }
        val surf = clusterEnlargeSurface ?: return
        if (!surf.isValid || clusterEnlargeW <= 0 || clusterEnlargeH <= 0) return
        runCatching {
            svc.attachEnlargeSurface(TAG_ENLARGE_CLUSTER, surf, clusterEnlargeW, clusterEnlargeH, Color.TRANSPARENT)
            appendLog("enlarge_cluster 已转交 :bridge (${clusterEnlargeW}x$clusterEnlargeH)")
        }.onFailure {
            appendLog("enlarge_cluster attach 异常: ${it.message}")
        }
    }

    private fun attachWidgetEnlargeNow() {
        val svc = displayService ?: run { appendLog("widget enlarge attach 等待 DisplayBridge"); return }
        val surf = widgetEnlargeSurface ?: return
        if (!surf.isValid || widgetEnlargeW <= 0 || widgetEnlargeH <= 0) return
        runCatching {
            svc.attachEnlargeSurface(TAG_ENLARGE_WIDGET, surf, widgetEnlargeW, widgetEnlargeH, Color.TRANSPARENT)
            appendLog("enlarge_widget 已转交 :bridge (${widgetEnlargeW}x$widgetEnlargeH)")
        }.onFailure {
            appendLog("enlarge_widget attach 异常: ${it.message}")
        }
    }

    private fun applyPresetToBoth(viewMode: Int) {
        withDisplay("applyPreset($viewMode)") { svc ->
            if (clusterW > 0 && clusterH > 0) {
                svc.applyCoDrivePreset(TAG_CLUSTER, viewMode, 0.0, -clusterH * 0.22, 16.5f)
            }
            if (widgetW > 0 && widgetH > 0) {
                svc.applyCoDrivePreset(TAG_WIDGET, viewMode, widgetW * 0.22, -widgetH * 0.18, 16.5f)
            }
        }
    }

    private fun zoomBoth(zoomIn: Boolean) {
        withDisplay("zoom($zoomIn)") { svc ->
            svc.zoomSurface(TAG_CLUSTER, zoomIn)
            svc.zoomSurface(TAG_WIDGET, zoomIn)
        }
    }

    // ---- Service binding ----

    private fun bindBridgeServices() {
        if (!isApiBound) {
            val intent = Intent(LegacyCmdConstants.ACTION_APISERVICE).apply {
                component = ComponentName(BRIDGE_PKG, BRIDGE_SVC)
            }
            isApiBound = runCatching { bindService(intent, apiConn, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
            appendLog("bind LegacyBridge => $isApiBound")
        }
        if (!isDisplayBound) {
            val intent = Intent(LegacyCmdConstants.ACTION_BRIDGE_DISPLAY_SERVICE).apply {
                component = ComponentName(BRIDGE_PKG, BRIDGE_SVC)
            }
            isDisplayBound = runCatching { bindService(intent, displayConn, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
            appendLog("bind DisplayBridge => $isDisplayBound")
        }
    }

    private fun unbindBridgeServices() {
        runCatching { apiService?.unregisterMessageListener(messageListener) }
        if (isApiBound) {
            runCatching { unbindService(apiConn) }
            isApiBound = false
        }
        if (isDisplayBound) {
            runCatching { unbindService(displayConn) }
            isDisplayBound = false
        }
        apiService = null
        displayService = null
        runOnUiThread { updateStatusBar() }
    }

    private fun runSmokeSuite() {
        val svc = apiService ?: run { appendLog("[SMOKE] FAIL: LegacyBridge 未连接"); return }
        var pass = 0
        var fail = 0
        fun check(label: String, block: () -> String) {
            runCatching {
                val res = block()
                pass++
                appendLog("[SMOKE PASS] $label => $res")
            }.onFailure {
                fail++
                appendLog("[SMOKE FAIL] $label => ${it.javaClass.simpleName}: ${it.message}")
            }
        }
        appendLog("=== SMOKE START ===")
        check("authSDK") { svc.authSDK("") }
        check("isNaviRunning") { svc.isNaviRunning().toString() }
        check("getTrafficStatus") { svc.getTrafficStatus(reqJson(nextReq(), "cmd_getTrafficStatus")).toString() }
        check("getMapZoomStatus") { svc.getMapZoomStatus(reqJson(nextReq(), "cmd_getMapZoomStatus")).toString() }
        check("getMapViewMode") { svc.getMapViewMode(reqJson(nextReq(), "cmd_getMapViewMode")).toString() }
        check("doCommutePush") { svc.doCommutePush(); "ok" }
        check("getMapGuideStatus") { svc.getMapGuideStatus(reqJson(nextReq(), "cmd_getMapGuideStatus")).toString() }
        check("getGuideInfo") { svc.getGuideInfo(reqJson(nextReq(), "cmd_getGuideInfo")); "sent" }
        check("getAllHistoryRoute") { svc.getAllHistoryRoute(reqJson(nextReq(), "cmd_getAllHistoryRoutes")); "sent" }
        check("getFavoriteList") { svc.getFavoriteList(reqJson(nextReq(), "cmd_getFavoriteList")); "sent" }
        check("getLastLocation") { svc.getLastLocation(reqJson(nextReq(), "cmd_getLastLocationInfo")); "sent" }
        check("searchKeyword") { svc.searchKeyword(reqJson(nextReq(), "cmd_searchKeyword", """"keyword":"加油站"""")); "sent" }
        check("searchNearby") { svc.searchNearby(reqJson(nextReq(), "cmd_searchNearby", """"keyword":"充电站","radius":5000""")); "sent" }
        check("setMapScale(1)") { svc.setMapScale("""{"type":1}"""); "sent" }
        check("setMapScale(2)") { svc.setMapScale("""{"type":2}"""); "sent" }
        check("setTraffic(true)") { svc.setTraffic("""{"itsOn":true}"""); "sent" }
        check("setMapMode(1)") { svc.setMapMode("""{"mode":1}"""); "sent" }
        check("setMapQuite(toggle1)") { svc.setMapQuite("{}").toString() }
        check("setMapQuite(toggle2)") { svc.setMapQuite("{}").toString() }
        appendLog("=== SMOKE DONE: pass=$pass fail=$fail ===")
    }

    private fun refreshMapAidlStatus() {
        val connected = runCatching { displayService?.isMapAidlConnected == true }.getOrDefault(false)
        runOnUiThread { updateStatusBar(connected) }
    }

    private fun updateStatusBar(mapAidlConnected: Boolean = false) {
        val apiTxt = if (apiService != null) "已连接" else "未连接"
        val dispTxt = if (displayService != null) "已连接" else "未连接"
        val mapTxt = if (mapAidlConnected) "已连接" else "待命"
        tvStatus.text = "LegacyBridge: $apiTxt  |  DisplayBridge: $dispTxt  |  MapAidl(via :bridge): $mapTxt"
    }

    private fun updateTelemetryBar() {
        tvTelemetry.text = "Navi: $naviText  |  TBT: $tbtText  |  Speed: $speedText"
    }

    private fun callAsync(cmd: String, block: (INaviautoAPIService, String) -> Unit) {
        val reqId = nextReq()
        withApi("$cmd($reqId)") { svc -> block(svc, reqId) }
    }

    private fun withApi(label: String, block: (INaviautoAPIService) -> Unit) {
        val svc = apiService ?: run { appendLog("[$label] 跳过: LegacyBridge 未连接"); return }
        executor.execute {
            runCatching { block(svc) }.onFailure { appendLog("[$label] 异常: ${it.message}") }
        }
    }

    private fun withDisplay(label: String, block: (IBridgeDisplayService) -> Unit) {
        val svc = displayService ?: run { appendLog("[$label] 跳过: DisplayBridge 未连接"); return }
        executor.execute {
            runCatching { block(svc) }.onFailure { appendLog("[$label] 异常: ${it.message}") }
        }
    }

    private fun nextReq(): String = "mock_${reqSeq.getAndIncrement()}"

    private fun reqJson(reqId: String, cmd: String, extra: String = ""): String =
        if (extra.isEmpty()) """{"reqId":"$reqId","cmd":"$cmd","token":"mock"}"""
        else """{"reqId":"$reqId","cmd":"$cmd","token":"mock",$extra}"""

    private fun appendLog(line: String) {
        val formatted = "${timeFormat.format(Date())} $line"
        synchronized(logLines) {
            logLines.addLast(formatted)
            while (logLines.size > 150) logLines.removeFirst()
        }
        runOnUiThread {
            tvLog.text = synchronized(logLines) { logLines.joinToString("\n") }
            logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private class AspectRatioFrameLayout(context: Context, private val ratio: Float) : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxW = MeasureSpec.getSize(widthMeasureSpec)
            val maxH = MeasureSpec.getSize(heightMeasureSpec)
            var w = maxW
            var h = (w / ratio).toInt()
            if (h > maxH && maxH > 0) {
                h = maxH
                w = (h * ratio).toInt()
            }
            super.onMeasure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
        }
    }

    companion object {
        private const val BRIDGE_PKG = "com.e02.baidubridge.lsposed"
        private const val BRIDGE_SVC = "com.e02.baidubridge.lsposed.service.LegacyBaiduBridgeService"
        private const val TAG_CLUSTER = "cluster"
        private const val TAG_WIDGET = "widget"
        private const val TAG_ENLARGE_CLUSTER = "enlarge_cluster"
        private const val TAG_ENLARGE_WIDGET = "enlarge_widget"
        private const val VIEW_MODE_BIRDVIEW = 1
        private const val VIEW_MODE_HEADUP = 2
    }
}
