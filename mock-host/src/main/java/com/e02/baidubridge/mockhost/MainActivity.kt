package com.e02.baidubridge.mockhost

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.Log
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
import com.baidu.naviauto.imaplbs.bean.CoDriveMapConfig
import com.baidu.naviauto.imaplbs.bean.HudMapConfig
import com.e02.baidubridge.core.client.BaiduLbsClient
import com.e02.baidubridge.core.client.BaiduOffscreenMapClient
import com.e02.baidubridge.core.protocol.ApiResponse
import com.e02.baidubridge.core.protocol.BaiduFunctions
import com.e02.baidubridge.core.protocol.BaiduProtocolCodec
import com.e02.baidubridge.core.protocol.BaseSearchPoi
import com.e02.baidubridge.core.protocol.GeoPoint
import com.e02.baidubridge.core.protocol.LaneInfoParam
import com.e02.baidubridge.core.protocol.RoutePlanParams
import com.e02.baidubridge.core.protocol.SearchParams
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private val codec = BaiduProtocolCodec()
    private lateinit var lbsClient: BaiduLbsClient
    private lateinit var mapClient: BaiduOffscreenMapClient
    private val ipcExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private lateinit var tvStatus: TextView
    private lateinit var tvTelemetry: TextView
    private lateinit var laneContainer: LinearLayout
    private lateinit var tvLog: TextView
    private lateinit var logScrollView: ScrollView

    private lateinit var clusterSurfaceView: SurfaceView
    private lateinit var enlargeSurfaceView: SurfaceView
    private lateinit var widgetSurfaceView: SurfaceView

    private var clusterSurface: Surface? = null
    private var enlargeSurface: Surface? = null
    private var widgetSurface: Surface? = null

    @Volatile private var clusterW = 0
    @Volatile private var clusterH = 0
    @Volatile private var widgetW = 0
    @Volatile private var widgetH = 0
    @Volatile private var enlargeW = 0
    @Volatile private var enlargeH = 0

    @Volatile private var desiredClusterMode: ClusterRenderMode = ClusterRenderMode.NONE
    @Volatile private var attachedClusterMode: ClusterRenderMode = ClusterRenderMode.NONE
    @Volatile private var desiredWidgetActive = false
    @Volatile private var attachedWidgetActive = false
    @Volatile private var desiredEnlargeActive = false
    @Volatile private var attachedEnlargeActive = false
    @Volatile private var pendingTestHcAndVia = false

    private var lbsStateText = "未连接"
    private var mapStateText = "未连接"
    private var engineStateText = "未知"
    private var tbtText = "-"
    private var etaText = "-"
    private var speedLimitText = "-"

    private val logLines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val listenerPairs = listOf(
        BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER to BaiduFunctions.REMOVE_ON_ENGINE_INIT_STATUS_LISTENER,
        BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER to BaiduFunctions.REMOVE_ON_TURN_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_REMAIN_INFO_CHANGE_LISTENER to BaiduFunctions.REMOVE_ON_REMAIN_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_LANE_INFO_CHANGE_LISTENER to BaiduFunctions.REMOVE_ON_LANE_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_SPEED_LIMIT_CHANGE_LISTENER to BaiduFunctions.REMOVE_ON_SPEED_LIMIT_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER to BaiduFunctions.REMOVE_ON_NAVI_STATUS_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_CAMERA_INFO_CHANGE_LISTENER to BaiduFunctions.REMOVE_ON_CAMERA_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_ENLARGE_INFO_CHANGE_LISTENER to BaiduFunctions.REMOVE_ON_ENLARGE_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_HUD_ENLARGE_INFO_CHANGE_LISTENER to BaiduFunctions.REMOVE_ON_HUD_ENLARGE_INFO_CHANGE_LISTENER,
    )

    private enum class ClusterRenderMode { NONE, CODRIVE, HUD }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        lbsClient = BaiduLbsClient(applicationContext, codec)
        mapClient = BaiduOffscreenMapClient(applicationContext)

        setupCallbacks()
        setContentView(buildContentView())
        updateStatusBar()

        appendLog("MockHost 启动完成，pid=${lbsClient.clientPid}")
        bindServices()
        handleAutoMode(intent)
    }

    override fun onNewIntent(intent: android.content.Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutoMode(intent)
    }

    private fun handleAutoMode(intent: android.content.Intent?) {
        when (intent?.getStringExtra("auto_mode")) {
            "dual_codrive" -> {
                appendLog("auto_mode=dual_codrive")
                startDualCoDrive()
            }
            "hud_widget" -> {
                appendLog("auto_mode=hud_widget")
                startHudPlusWidget()
            }
            "widget_only" -> {
                appendLog("auto_mode=widget_only")
                startWidgetOnly()
            }
            "test_hc_and_via" -> {
                appendLog("auto_mode=test_hc_and_via")
                if (lbsClient.isConnected) {
                    runTestHcAndVia()
                } else {
                    pendingTestHcAndVia = true
                }
            }
        }
    }

    override fun onDestroy() {
        destroyAllRenders()
        lbsClient.unbind()
        mapClient.unbind()
        ipcExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun setupCallbacks() {
        lbsClient.setCallback(object : BaiduLbsClient.Callback {
            override fun onConnected(workKeyBase64: String) {
                val preview = workKeyBase64.replace("\n", "").take(8)
                lbsStateText = "已连接 key=$preview..."
                appendLog("LBSApiService 握手成功 pid=${lbsClient.clientPid}, workKey=$preview...")
                runOnUiThread { updateStatusBar() }
                if (pendingTestHcAndVia) {
                    pendingTestHcAndVia = false
                    runTestHcAndVia()
                }
            }

            override fun onDisconnected() {
                lbsStateText = "已断开"
                appendLog("LBSApiService 已断开")
                runOnUiThread { updateStatusBar() }
            }

            override fun onEvent(response: ApiResponse) {
                handleAsyncEvent(response)
            }

            override fun onError(message: String, cause: Throwable?) {
                lbsStateText = "错误"
                val detail = cause?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""
                appendLog("LBS 错误: $message$detail")
                runOnUiThread { updateStatusBar() }
            }
        })

        mapClient.setCallback(object : BaiduOffscreenMapClient.Callback {
            override fun onConnected() {
                mapStateText = "已连接"
                appendLog("MapAidlService 已连接")
                runOnUiThread { updateStatusBar() }
                runIpc("自动恢复渲染(onConnected)") {
                    attachClusterIfDesired()
                    attachWidgetIfDesired()
                    attachEnlargeIfDesired()
                }
            }

            override fun onDisconnected() {
                mapStateText = "已断开"
                attachedClusterMode = ClusterRenderMode.NONE
                attachedWidgetActive = false
                attachedEnlargeActive = false
                appendLog("MapAidlService 已断开")
                runOnUiThread { updateStatusBar() }
            }
        })
    }

    private fun buildContentView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E141B"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        // Top status bar
        tvStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#E6EDF3"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(6), dp(4), dp(6), dp(2))
            setBackgroundColor(Color.parseColor("#16202A"))
        }
        root.addView(tvStatus, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Telemetry summary
        tvTelemetry = TextView(this).apply {
            setTextColor(Color.parseColor("#7EE787"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(6), dp(2), dp(6), dp(4))
            setBackgroundColor(Color.parseColor("#16202A"))
        }
        root.addView(tvTelemetry, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Lane bar (free width to verify 7+ lanes without truncation)
        val laneScroll = HorizontalScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121A22"))
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        laneContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(makeLaneChip("车道: 无数据", false))
        }
        laneScroll.addView(laneContainer)
        root.addView(laneScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(2)
        })

        // Row 1: Connection & LBS controls
        root.addView(buildButtonRow(
            "冷启动FGS" to { coldBootFgs() },
            "绑定服务" to { bindServices() },
            "解绑服务" to { unbindServices() },
            "查引擎状态" to { queryEngineInit() },
            "订阅全部监听" to { subscribeAllListeners() },
            "退订全部监听" to { unsubscribeAllListeners() },
            "搜索:加油站" to { searchGasStation() },
            "查家/公司" to { queryHomeAndCompany() },
            "加途经点" to { testAddViaPoint() },
            "算路:西湖" to { routePlanWestLake() },
            "算路:机场立交" to { routePlanAirportInterchange() },
            "取消导航" to { stopNavi() },
            "静音" to { setTtsOpen(false) },
            "取消静音" to { setTtsOpen(true) },
            "回后台" to { backToBackground() },
            "Legacy Bridge 联调" to { startActivity(android.content.Intent(this, LegacyBridgeTestActivity::class.java)) },
        ))

        // Row 2: Offscreen Surface controls
        root.addView(buildButtonRow(
            "双CoDrive" to { startDualCoDrive() },
            "仅启卡片" to { startWidgetOnly() },
            "HUD+卡片" to { startHudPlusWidget() },
            "3D车头+偏移" to { applyPresetToAttached(BaiduOffscreenMapClient.VIEW_MODE_BIRDVIEW) },
            "2D车头" to { applyPresetToAttached(BaiduOffscreenMapClient.VIEW_MODE_HEADUP) },
            "副屏放大+" to { zoomAttachedCoDrive(zoomIn = true) },
            "副屏缩小-" to { zoomAttachedCoDrive(zoomIn = false) },
            "仪表切HUD" to { switchClusterToHud() },
            "启动路口图" to { startHudEnlarge() },
            "暂停CoDrive" to { pauseCoDrive() },
            "恢复CoDrive" to { resumeCoDrive() },
            "销毁全部渲染" to { destroyAllRenders() },
            "清空日志" to { clearLogs() },
        ))

        // Middle: Dual SurfaceView preview area
        val previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
        }

        val clusterColumn = makePreviewColumn("仪表 1280×480 (cluster + enlarge)", 1280f / 480f) { frame ->
            clusterSurfaceView = SurfaceView(this)
            frame.addView(clusterSurfaceView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

            enlargeSurfaceView = SurfaceView(this).apply {
                setZOrderMediaOverlay(true)
            }
            val enlargeLp = FrameLayout.LayoutParams(dp(120), dp(90), Gravity.END or Gravity.BOTTOM).apply {
                rightMargin = dp(6)
                bottomMargin = dp(6)
            }
            frame.addView(enlargeSurfaceView, enlargeLp)
        }
        val widgetColumn = makePreviewColumn("桌面卡片 1120×642 (widget)", 1120f / 642f) { frame ->
            widgetSurfaceView = SurfaceView(this)
            frame.addView(widgetSurfaceView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }

        previewRow.addView(clusterColumn, LinearLayout.LayoutParams(0, MATCH_PARENT, 1.35f).apply {
            rightMargin = dp(6)
        })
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
        root.addView(logScrollView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.9f).apply {
            topMargin = dp(4)
        })

        return root
    }

    private fun buildButtonRow(vararg items: Pair<String, () -> Unit>): View {
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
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
                setPadding(dp(8), dp(2), dp(8), dp(2))
                setOnClickListener { action() }
            }
            row.addView(btn, LinearLayout.LayoutParams(WRAP_CONTENT, dp(34)).apply {
                rightMargin = dp(4)
            })
        }
        scroll.addView(row)
        return scroll
    }

    private fun makePreviewColumn(
        title: String,
        ratio: Float,
        populate: (FrameLayout) -> Unit,
    ): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#16202A"))
            setPadding(dp(4), dp(3), dp(4), dp(4))
        }
        val header = TextView(this).apply {
            text = title
            textSize = 11f
            setTextColor(Color.parseColor("#9DB4C9"))
            setPadding(dp(2), 0, dp(2), dp(2))
        }
        col.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val frame = AspectRatioFrameLayout(this, ratio).apply {
            setBackgroundColor(Color.parseColor("#000000"))
        }
        populate(frame)
        val holder = FrameLayout(this).apply {
            addView(frame, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        }
        col.addView(holder, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return col
    }

    private fun bindSurfaceCallbacks() {
        clusterSurfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                clusterSurface = holder.surface
                appendLog("cluster Surface created")
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                clusterSurface = holder.surface
                val sizeChanged = width != clusterW || height != clusterH
                clusterW = width
                clusterH = height
                if (width <= 0 || height <= 0 || !mapClient.isConnected) return
                runIpc("cluster surfaceChanged") {
                    if (attachedClusterMode == ClusterRenderMode.NONE && desiredClusterMode != ClusterRenderMode.NONE) {
                        attachClusterIfDesired()
                    } else if (sizeChanged) {
                        when (attachedClusterMode) {
                            ClusterRenderMode.CODRIVE -> mapClient.notifyCoDriveMapSurfaceChange(TAG_CLUSTER, width, height)
                            ClusterRenderMode.HUD -> mapClient.notifyHUDMapSurfaceChange(TAG_CLUSTER, width, height)
                            ClusterRenderMode.NONE -> Unit
                        }
                    }
                }
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                clusterSurface = null
                val mode = attachedClusterMode
                attachedClusterMode = ClusterRenderMode.NONE
                if (mode != ClusterRenderMode.NONE) {
                    runIpc("cluster surfaceDestroyed") {
                        when (mode) {
                            ClusterRenderMode.CODRIVE -> mapClient.destroyCoDriveMap(TAG_CLUSTER)
                            ClusterRenderMode.HUD -> mapClient.destroyHUDMap(TAG_CLUSTER)
                            ClusterRenderMode.NONE -> Unit
                        }
                    }
                }
            }
        })

        enlargeSurfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                enlargeSurface = holder.surface
                appendLog("enlarge Surface created")
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                enlargeSurface = holder.surface
                enlargeW = width
                enlargeH = height
                if (width > 0 && height > 0 && mapClient.isConnected && desiredEnlargeActive && !attachedEnlargeActive) {
                    runIpc("enlarge surfaceChanged") { attachEnlargeIfDesired() }
                }
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                enlargeSurface = null
                if (attachedEnlargeActive) {
                    attachedEnlargeActive = false
                    runIpc("enlarge surfaceDestroyed") {
                        mapClient.destoryHUDEnlarge(TAG_ENLARGE)
                    }
                }
            }
        })

        widgetSurfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                widgetSurface = holder.surface
                appendLog("widget Surface created")
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                widgetSurface = holder.surface
                val sizeChanged = width != widgetW || height != widgetH
                widgetW = width
                widgetH = height
                if (width <= 0 || height <= 0 || !mapClient.isConnected) return
                runIpc("widget surfaceChanged") {
                    if (!attachedWidgetActive && desiredWidgetActive) {
                        attachWidgetIfDesired()
                    } else if (attachedWidgetActive && sizeChanged) {
                        mapClient.notifyCoDriveMapSurfaceChange(TAG_WIDGET, width, height)
                    }
                }
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                widgetSurface = null
                if (attachedWidgetActive) {
                    attachedWidgetActive = false
                    runIpc("widget surfaceDestroyed") {
                        mapClient.destroyCoDriveMap(TAG_WIDGET)
                    }
                }
            }
        })
    }

    // ---- LBS Actions ----

    private fun coldBootFgs() {
        runIpc("冷启动FGS") {
            val comp = BaiduLbsClient.startColdBootService(this)
            appendLog("已启动 ForeGroundBroadcastExposeService -> $comp")
        }
    }

    private fun bindServices() {
        val lbsOk = lbsClient.bind()
        val mapOk = mapClient.bind()
        lbsStateText = if (lbsOk) "绑定中..." else "bind失败"
        mapStateText = if (mapOk) "绑定中..." else "bind失败"
        appendLog("bindService: LBS=$lbsOk, MapAidl=$mapOk")
        updateStatusBar()
    }

    private fun unbindServices() {
        destroyAllRenders()
        lbsClient.unbind()
        mapClient.unbind()
        lbsStateText = "未连接"
        mapStateText = "未连接"
        appendLog("已解绑全部服务")
        updateStatusBar()
    }

    private fun queryEngineInit() {
        runIpc("查引擎状态") {
            val resp = lbsClient.isEngineInit()
            engineStateText = resp.result ?: "null"
            appendLog("is_engine_init => err=${resp.errorCode}, result=${resp.result}")
            runOnUiThread { updateStatusBar() }
        }
    }

    private fun subscribeAllListeners() {
        runIpc("订阅全部监听") {
            for ((addFn, _) in listenerPairs) {
                val resp = lbsClient.addListener(addFn)
                appendLog("ADD $addFn (id=${resp.requestId}) => err=${resp.errorCode}, result=${resp.result}")
            }
        }
    }

    private fun unsubscribeAllListeners() {
        runIpc("退订全部监听") {
            for ((addFn, removeFn) in listenerPairs) {
                try {
                    val resp = lbsClient.removeListener(removeFn, addFn)
                    appendLog("REMOVE $removeFn (id=${resp.requestId}) => err=${resp.errorCode}")
                } catch (e: IllegalStateException) {
                    appendLog("SKIP $removeFn: ${e.message}")
                }
            }
        }
    }

    private fun searchGasStation() {
        runIpc("搜索:加油站") {
            val resp = lbsClient.keywordSearch(SearchParams(keyword = "加油站", pageCount = 10))
            val taskId = codec.parseTaskId(resp.result)
            appendLog("keywordSearch 同步返回 => err=${resp.errorCode}, taskId=$taskId, raw=${resp.result}")
        }
    }

    private fun runTestHcAndVia() {
        runIpc("自动实测:get_hcinfo+add_via_point") {
            val engineResp = lbsClient.isEngineInit()
            val engineMsg = "TEST is_engine_init => err=${engineResp.errorCode}, result=${engineResp.result}"
            Log.i(LOG_TAG, engineMsg)
            appendLog(engineMsg)
            queryHomeAndCompanySync()
            testAddViaPointSync()
        }
    }

    private fun queryHomeAndCompany() {
        runIpc("查家/公司") {
            queryHomeAndCompanySync()
        }
    }

    private fun queryHomeAndCompanySync() {
        for (isCompany in listOf(false, true)) {
            val label = if (isCompany) "company(1)" else "home(0)"
            runCatching {
                val resp = lbsClient.getHomeOrCompanyInfo(isCompany)
                val parsed = runCatching { codec.parseBaseSearchPoi(resp.result) }.getOrNull()
                val msg = "TEST get_hcinfo[$label] => err=${resp.errorCode}, msg=${resp.errorMessage}, raw=${resp.result}, parsed=$parsed"
                Log.i(LOG_TAG, msg)
                appendLog(msg)
            }.onFailure {
                val msg = "TEST get_hcinfo[$label] EXCEPTION => ${it.javaClass.simpleName}: ${it.message}"
                Log.e(LOG_TAG, msg, it)
                appendLog(msg)
            }
        }
    }

    private fun testAddViaPoint() {
        runIpc("加途经点") {
            testAddViaPointSync()
        }
    }

    private fun testAddViaPointSync() {
        runCatching {
            val via = BaseSearchPoi(
                name = "天安门广场",
                address = "东长安街",
                location = GeoPoint(lat = 39.905489, lng = 116.397631),
            )
            val resp = lbsClient.addViaPoint(via)
            val msg = "TEST add_via_point => err=${resp.errorCode}, msg=${resp.errorMessage}, raw=${resp.result}"
            Log.i(LOG_TAG, msg)
            appendLog(msg)
        }.onFailure {
            val msg = "TEST add_via_point EXCEPTION => ${it.javaClass.simpleName}: ${it.message}"
            Log.e(LOG_TAG, msg, it)
            appendLog(msg)
        }
    }

    private fun routePlanWestLake() {
        runIpc("算路:西湖") {
            val dest = BaseSearchPoi(
                name = "杭州西湖",
                location = GeoPoint(lat = 30.2590, lng = 120.1388),
            )
            val resp = lbsClient.routePlan(RoutePlanParams(end = dest))
            appendLog("route_plan => err=${resp.errorCode}, msg=${resp.errorMessage}, result=${resp.result}")
        }
    }

    private fun routePlanAirportInterchange() {
        runIpc("算路:机场立交") {
            val dest = BaseSearchPoi(
                name = "北京首都国际机场T3航站楼",
                location = GeoPoint(lat = 40.0799, lng = 116.6031),
            )
            val resp = lbsClient.routePlan(RoutePlanParams(end = dest))
            appendLog("route_plan(机场立交) => err=${resp.errorCode}, msg=${resp.errorMessage}, result=${resp.result}")
        }
    }

    private fun stopNavi() {
        runIpc("取消导航") {
            val resp = lbsClient.stopNavi()
            appendLog("stop_navi => err=${resp.errorCode}, result=${resp.result}")
        }
    }

    private fun setTtsOpen(open: Boolean) {
        runIpc("set_ttsopen($open)") {
            val resp = lbsClient.setTtsOpen(open)
            appendLog("set_ttsopen($open) => err=${resp.errorCode}, result=${resp.result}")
        }
    }

    private fun backToBackground() {
        runIpc("回后台") {
            val resp = lbsClient.backToBackground()
            appendLog("back_to_background => err=${resp.errorCode}, result=${resp.result}")
        }
    }

    // ---- Offscreen Render Actions ----

    private fun previewDpi(): Int =
        (resources.displayMetrics.densityDpi * 0.65f).toInt().coerceIn(120, 240)

    private fun detachClusterLocked() {
        when (attachedClusterMode) {
            ClusterRenderMode.CODRIVE -> mapClient.destroyCoDriveMap(TAG_CLUSTER)
            ClusterRenderMode.HUD -> mapClient.destroyHUDMap(TAG_CLUSTER)
            ClusterRenderMode.NONE -> Unit
        }
        attachedClusterMode = ClusterRenderMode.NONE
    }

    private fun attachClusterIfDesired() {
        val desired = desiredClusterMode
        if (desired == ClusterRenderMode.NONE || !mapClient.isConnected) return
        val cSurface = clusterSurface ?: return
        if (!cSurface.isValid || attachedClusterMode == desired) return
        val w = if (clusterW > 0) clusterW else CLUSTER_W
        val h = if (clusterH > 0) clusterH else CLUSTER_H
        val dpi = previewDpi()

        detachClusterLocked()

        when (desired) {
            ClusterRenderMode.CODRIVE -> {
                val clusterCfg = CoDriveMapConfig.newBuilder()
                    .setWidth(w)
                    .setHeight(h)
                    .setCustomDpi(dpi)
                    .setFpsHome(10)
                    .setFpsNavi(20)
                    .build()
                mapClient.drawCoDriveMap(TAG_CLUSTER, cSurface, clusterCfg)
                attachedClusterMode = ClusterRenderMode.CODRIVE
                appendLog("已挂载仪表 drawCoDriveMap: ${w}x${h}, dpi=$dpi")
                schedulePreset(TAG_CLUSTER, isCluster = true, viewMode = BaiduOffscreenMapClient.VIEW_MODE_BIRDVIEW)
            }

            ClusterRenderMode.HUD -> {
                val hudCfg = HudMapConfig.newBuilder()
                    .setWidth(w)
                    .setHeight(h)
                    .setOffsetX(0.0)
                    .setOffsetY(-h * 0.22)
                    .setMapLevel(18.0f)
                    .build()
                mapClient.drawHUDMap(TAG_CLUSTER, cSurface, hudCfg)
                attachedClusterMode = ClusterRenderMode.HUD
                appendLog("已挂载仪表 drawHUDMap: ${w}x${h}, offset=(0,${(-h * 0.22).toInt()}), level=18.0")
            }

            ClusterRenderMode.NONE -> Unit
        }
    }

    private fun attachWidgetIfDesired() {
        if (!desiredWidgetActive || !mapClient.isConnected) return
        val wSurface = widgetSurface ?: return
        if (!wSurface.isValid || attachedWidgetActive) return
        val w = if (widgetW > 0) widgetW else WIDGET_W
        val h = if (widgetH > 0) widgetH else WIDGET_H
        val dpi = previewDpi()

        val widgetCfg = CoDriveMapConfig.newBuilder()
            .setWidth(w)
            .setHeight(h)
            .setCustomDpi(dpi)
            .setFpsHome(10)
            .setFpsNavi(20)
            .build()
        mapClient.drawCoDriveMap(TAG_WIDGET, wSurface, widgetCfg)
        attachedWidgetActive = true
        appendLog("已挂载卡片 drawCoDriveMap: ${w}x${h}, dpi=$dpi")
        schedulePreset(TAG_WIDGET, isCluster = false, viewMode = BaiduOffscreenMapClient.VIEW_MODE_BIRDVIEW)
    }

    private fun schedulePreset(surfaceTag: String, isCluster: Boolean, viewMode: Int) {
        for (delayMs in listOf(1200L, 3500L)) {
            tvStatus.postDelayed({
                runIpc("自动套用预设($surfaceTag@${delayMs}ms)") {
                    if (isCluster && attachedClusterMode != ClusterRenderMode.CODRIVE) return@runIpc
                    if (!isCluster && !attachedWidgetActive) return@runIpc
                    applyCoDriveNaviPreset(surfaceTag, isCluster, viewMode)
                }
            }, delayMs)
        }
    }

    private fun applyCoDriveNaviPreset(surfaceTag: String, isCluster: Boolean, viewMode: Int) {
        val w = (if (isCluster) (if (clusterW > 0) clusterW else CLUSTER_W) else (if (widgetW > 0) widgetW else WIDGET_W)).toDouble()
        val h = (if (isCluster) (if (clusterH > 0) clusterH else CLUSTER_H) else (if (widgetH > 0) widgetH else WIDGET_H)).toDouble()
        val level = if (isCluster) 18.5f else 18.0f
        val offsetX = if (isCluster) 0.0 else w * 0.22
        val offsetY = if (isCluster) -h * 0.22 else -h * 0.18
        mapClient.coDriveSetMapViewMode(surfaceTag, viewMode)
        mapClient.coDriveSetMapLevel(surfaceTag, level, false)
        mapClient.coDriveSetMapOffset(surfaceTag, offsetX, offsetY, false)
        mapClient.coDriveEnableFollowingCar(surfaceTag)
        appendLog("已套用预设[$surfaceTag]: mode=$viewMode, level=$level, offset=(${offsetX.toInt()},${offsetY.toInt()})")
    }

    private fun applyPresetToAttached(viewMode: Int) {
        runIpc("套用视角预设(mode=$viewMode)") {
            if (attachedClusterMode == ClusterRenderMode.CODRIVE) {
                applyCoDriveNaviPreset(TAG_CLUSTER, isCluster = true, viewMode = viewMode)
            }
            if (attachedWidgetActive) {
                applyCoDriveNaviPreset(TAG_WIDGET, isCluster = false, viewMode = viewMode)
            }
        }
    }

    private fun zoomAttachedCoDrive(zoomIn: Boolean) {
        runIpc(if (zoomIn) "副屏放大+" else "副屏缩小-") {
            if (attachedClusterMode == ClusterRenderMode.CODRIVE) {
                if (zoomIn) mapClient.coDriveZoomIn(TAG_CLUSTER) else mapClient.coDriveZoomOut(TAG_CLUSTER)
            }
            if (attachedWidgetActive) {
                if (zoomIn) mapClient.coDriveZoomIn(TAG_WIDGET) else mapClient.coDriveZoomOut(TAG_WIDGET)
            }
            appendLog(if (zoomIn) "已发送 coDriveZoomIn" else "已发送 coDriveZoomOut")
        }
    }

    private fun attachEnlargeIfDesired() {
        if (!desiredEnlargeActive || !mapClient.isConnected) return
        val eSurface = enlargeSurface ?: return
        if (!eSurface.isValid || attachedEnlargeActive) return
        val w = if (enlargeW > 0) enlargeW else ENLARGE_W
        val h = if (enlargeH > 0) enlargeH else ENLARGE_H

        mapClient.drawHUDEnlarge(TAG_ENLARGE, eSurface, w, h, Color.parseColor("#FF101820"))
        attachedEnlargeActive = true
        appendLog("已挂载 drawHUDEnlarge: ${w}x${h}")
    }

    private fun startDualCoDrive() {
        desiredClusterMode = ClusterRenderMode.CODRIVE
        desiredWidgetActive = true
        if (clusterSurface == null || widgetSurface == null) {
            appendLog("Surface 尚未就绪 (cluster=${clusterSurface != null}, widget=${widgetSurface != null})，就绪后自动挂载")
            return
        }
        runIpc("双CoDrive") {
            attachClusterIfDesired()
            attachWidgetIfDesired()
        }
    }

    private fun startWidgetOnly() {
        desiredClusterMode = ClusterRenderMode.NONE
        desiredWidgetActive = true
        runIpc("仅启卡片") {
            detachClusterLocked()
            if (widgetSurface == null) {
                appendLog("widget Surface 尚未就绪，就绪后自动挂载")
            } else {
                attachWidgetIfDesired()
            }
        }
    }

    private fun startHudPlusWidget() {
        desiredClusterMode = ClusterRenderMode.HUD
        desiredWidgetActive = true
        if (clusterSurface == null || widgetSurface == null) {
            appendLog("Surface 尚未就绪 (cluster=${clusterSurface != null}, widget=${widgetSurface != null})，就绪后自动挂载")
            return
        }
        runIpc("HUD+卡片") {
            attachClusterIfDesired()
            attachWidgetIfDesired()
        }
    }

    private fun switchClusterToHud() {
        desiredClusterMode = ClusterRenderMode.HUD
        if (clusterSurface == null) {
            appendLog("cluster Surface 尚未就绪，就绪后自动挂载 HUD")
            return
        }
        runIpc("仪表切HUD") {
            attachClusterIfDesired()
        }
    }

    private fun startHudEnlarge() {
        desiredEnlargeActive = true
        if (enlargeSurface == null) {
            appendLog("enlarge Surface 尚未就绪，就绪后自动挂载")
            return
        }
        runIpc("启动路口图") {
            attachEnlargeIfDesired()
        }
    }

    private fun pauseCoDrive() {
        runIpc("暂停CoDrive") {
            if (attachedClusterMode == ClusterRenderMode.CODRIVE) mapClient.pauseCoDriveMap(TAG_CLUSTER)
            if (attachedWidgetActive) mapClient.pauseCoDriveMap(TAG_WIDGET)
            appendLog("已发送 pauseCoDriveMap")
        }
    }

    private fun resumeCoDrive() {
        runIpc("恢复CoDrive") {
            if (attachedClusterMode == ClusterRenderMode.CODRIVE) mapClient.resumeCoDriveMap(TAG_CLUSTER)
            if (attachedWidgetActive) mapClient.resumeCoDriveMap(TAG_WIDGET)
            appendLog("已发送 resumeCoDriveMap")
        }
    }

    private fun destroyAllRenders() {
        desiredClusterMode = ClusterRenderMode.NONE
        desiredWidgetActive = false
        desiredEnlargeActive = false
        runIpc("销毁全部渲染") {
            when (attachedClusterMode) {
                ClusterRenderMode.CODRIVE -> mapClient.destroyCoDriveMap(TAG_CLUSTER)
                ClusterRenderMode.HUD -> mapClient.destroyHUDMap(TAG_CLUSTER)
                ClusterRenderMode.NONE -> Unit
            }
            attachedClusterMode = ClusterRenderMode.NONE
            if (attachedWidgetActive) {
                mapClient.destroyCoDriveMap(TAG_WIDGET)
                attachedWidgetActive = false
            }
            if (attachedEnlargeActive) {
                mapClient.destoryHUDEnlarge(TAG_ENLARGE)
                attachedEnlargeActive = false
            }
            appendLog("已销毁全部离屏渲染")
        }
    }

    // ---- Async Event Handling ----

    private fun handleAsyncEvent(response: ApiResponse) {
        when (response.function) {
            BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER -> {
                engineStateText = response.result ?: "null"
                appendLog("EVENT engine_init => ${response.result}")
                runOnUiThread { updateStatusBar() }
            }

            BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER -> {
                val list = try {
                    codec.parseTurnInfoList(response.result)
                } catch (t: Throwable) {
                    appendLog("EVENT turn_info 解析失败: ${t.message} raw=${response.result}")
                    return
                }
                val first = list.firstOrNull()
                tbtText = if (first != null) {
                    "kind=${first.turnKind} ${first.distanceToNextTurn}m -> ${first.nextRoadName}"
                } else {
                    "空列表"
                }
                appendLog("EVENT turn_info (${list.size}) => $tbtText")
                runOnUiThread { updateStatusBar() }
            }

            BaiduFunctions.ADD_ON_REMAIN_INFO_CHANGE_LISTENER -> {
                val remain = try {
                    codec.parseRemainInfo(response.result)
                } catch (t: Throwable) {
                    appendLog("EVENT remain_info 解析失败: ${t.message}")
                    return
                }
                etaText = if (remain != null) {
                    "${remain.remainDistance}m / ${remain.remainTime}s"
                } else {
                    "null"
                }
                appendLog("EVENT remain_info => $etaText")
                runOnUiThread { updateStatusBar() }
            }

            BaiduFunctions.ADD_ON_LANE_INFO_CHANGE_LISTENER -> {
                val laneParam = try {
                    codec.parseLaneInfoParam(response.result)
                } catch (t: Throwable) {
                    appendLog("EVENT lane_info 解析失败: ${t.message}")
                    return
                }
                val count = laneParam?.laneInfo?.itemList?.size ?: 0
                appendLog("EVENT lane_info => status=${laneParam?.status}, lanes=$count")
                runOnUiThread { renderLaneBar(laneParam) }
            }

            BaiduFunctions.ADD_ON_SPEED_LIMIT_CHANGE_LISTENER -> {
                speedLimitText = response.result ?: "null"
                appendLog("EVENT speed_limit => $speedLimitText")
                runOnUiThread { updateStatusBar() }
            }

            BaiduFunctions.REQUEST_KEYWORD_SEARCH -> {
                val res = try {
                    codec.parseSearchResult(response.result)
                } catch (t: Throwable) {
                    appendLog("EVENT keyword_search 解析失败: ${t.message} raw=${response.result}")
                    return
                }
                val firstPoi = res?.datas?.firstOrNull()
                appendLog(
                    "EVENT keyword_search taskId=${res?.taskId}, count=${res?.datas?.size ?: 0}, " +
                        "first=${firstPoi?.name ?: "-"} (${firstPoi?.distance ?: "-"})",
                )
            }

            BaiduFunctions.ADD_ON_ENLARGE_INFO_CHANGE_LISTENER,
            BaiduFunctions.ADD_ON_HUD_ENLARGE_INFO_CHANGE_LISTENER -> {
                val preview = response.result?.take(120) ?: "null"
                val len = response.result?.length ?: 0
                appendLog("EVENT ${response.function} (len=$len) => $preview")
            }

            else -> {
                val body = response.result?.take(160) ?: "null"
                appendLog("EVENT ${response.function} (err=${response.errorCode}) => $body")
            }
        }
    }

    private fun renderLaneBar(param: LaneInfoParam?) {
        laneContainer.removeAllViews()
        val items = param?.laneInfo?.itemList
        // Baidu LaneInfoParam status: 0 = SHOW, 1 = UPDATE, 2 = HIDE
        if (param == null || param.status == 2 || items.isNullOrEmpty()) {
            laneContainer.addView(makeLaneChip("车道: 无 (${param?.status ?: -1})", false))
            return
        }
        laneContainer.addView(makeLaneChip("车道(${items.size}) ${param.laneInfo?.remainDistance ?: 0}m", false))
        for ((idx, item) in items.withIndex()) {
            val dirs = item.directionList.joinToString("/") { "${it.direction}${if (it.validType == 1) "*" else ""}" }
            val highlight = item.directionList.any { it.validType == 1 }
            laneContainer.addView(makeLaneChip("#${idx + 1}[$dirs]", highlight))
        }
    }

    private fun makeLaneChip(text: String, highlight: Boolean): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(if (highlight) Color.parseColor("#0E141B") else Color.parseColor("#C9D1D9"))
            setBackgroundColor(if (highlight) Color.parseColor("#56D364") else Color.parseColor("#243140"))
            setPadding(dp(6), dp(2), dp(6), dp(2))
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                rightMargin = dp(4)
            }
        }
    }

    // ---- Helpers ----

    private fun runIpc(label: String, block: () -> Unit) {
        if (ipcExecutor.isShutdown) return
        ipcExecutor.execute {
            try {
                block()
            } catch (t: Throwable) {
                appendLog("$label 失败: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }

    private fun updateStatusBar() {
        tvStatus.text = "LBS: $lbsStateText | MapAidl: $mapStateText | Engine: $engineStateText | pid=${lbsClient.clientPid}"
        tvTelemetry.text = "TBT: $tbtText | ETA: $etaText | 限速: $speedLimitText"
    }

    private fun appendLog(message: String) {
        Log.i(LOG_TAG, message)
        val line = "${timeFormat.format(Date())} $message"
        runOnUiThread {
            if (logLines.size >= MAX_LOG_LINES) {
                logLines.removeFirst()
            }
            logLines.addLast(line)
            tvLog.text = logLines.joinToString("\n")
            logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun clearLogs() {
        logLines.clear()
        tvLog.text = ""
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private class AspectRatioFrameLayout(
        context: android.content.Context,
        private val aspectRatio: Float,
    ) : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxW = MeasureSpec.getSize(widthMeasureSpec)
            val maxH = MeasureSpec.getSize(heightMeasureSpec)
            if (maxW > 0 && maxH > 0) {
                val targetW: Int
                val targetH: Int
                if (maxW.toFloat() / maxH > aspectRatio) {
                    targetH = maxH
                    targetW = (maxH * aspectRatio).toInt()
                } else {
                    targetW = maxW
                    targetH = (maxW / aspectRatio).toInt()
                }
                super.onMeasure(
                    MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY),
                )
            } else {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
    }

    companion object {
        private const val LOG_TAG = "E02MockHost"
        private const val MAX_LOG_LINES = 200
        private const val TAG_CLUSTER = "cluster"
        private const val TAG_WIDGET = "widget"
        private const val TAG_ENLARGE = "enlarge"
        private const val CLUSTER_W = 1280
        private const val CLUSTER_H = 480
        private const val WIDGET_W = 1120
        private const val WIDGET_H = 642
        private const val ENLARGE_W = 320
        private const val ENLARGE_H = 240
    }
}
