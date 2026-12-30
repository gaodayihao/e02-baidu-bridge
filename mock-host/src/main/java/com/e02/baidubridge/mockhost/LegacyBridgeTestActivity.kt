package com.e02.baidubridge.mockhost

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.IBinder
import android.view.Gravity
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
import com.e02.baidubridge.core.legacy.LegacyCmdConstants
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Integration test harness acting as a fake XSFNaviService against LegacyBaiduBridgeService (:bridge).
 */
class LegacyBridgeTestActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private val reqSeq = AtomicInteger(1)
    private val logLines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private lateinit var tvStatus: TextView
    private lateinit var tvTelemetry: TextView
    private lateinit var tvLog: TextView
    private lateinit var logScrollView: ScrollView

    @Volatile private var service: INaviautoAPIService? = null
    @Volatile private var isBound = false
    @Volatile private var pendingAutoSmoke = false

    private var tbtSummary = "-"
    private var speedSummary = "-"
    private var laneSummary = "-"
    private var naviSummary = "-"

    private val msgListener = object : IOnMessageListener.Stub() {
        override fun onMsgArrive(cmd: String?, reqId: String?, msg: String?) {
            val preview = msg.orEmpty().let { if (it.length > 260) it.take(260) + "..." else it }
            appendLog("[onMsgArrive] cmd=$cmd reqId=$reqId msg=$preview")
        }

        override fun onPushMsg(topic: String?, msg: String?) {
            when (topic) {
                LegacyCmdConstants.TOPIC_BRIDGE_TBT -> tbtSummary = msg.orEmpty()
                LegacyCmdConstants.TOPIC_BRIDGE_SPEED -> speedSummary = msg.orEmpty()
                LegacyCmdConstants.TOPIC_BRIDGE_LANE -> laneSummary = msg.orEmpty()
                LegacyCmdConstants.CMD_STARTSTOPNAVIPUSH -> naviSummary = msg.orEmpty()
            }
            appendLog("[onPushMsg] topic=$topic msg=$msg")
            runOnUiThread { updateTelemetry() }
        }

        override fun onError(reqId: String?, errorCode: Int, errorMsg: String?) {
            appendLog("[onError] reqId=$reqId code=$errorCode msg=$errorMsg")
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = INaviautoAPIService.Stub.asInterface(binder)
            service = svc
            runOnUiThread { tvStatus.text = "LegacyBridge: 已连接 (${name?.shortClassName})" }
            appendLog("onServiceConnected: $name")
            executor.execute {
                runCatching {
                    svc.registerMessageListener(msgListener)
                    val token = svc.authSDK("")
                    appendLog("Handshake registerMessageListener OK, authSDK(\"\") => '$token'")
                    if (pendingAutoSmoke) {
                        pendingAutoSmoke = false
                        runSmokeSuite()
                    }
                }.onFailure {
                    appendLog("Handshake FAILED: ${it.javaClass.simpleName}: ${it.message}")
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            isBound = false
            runOnUiThread { tvStatus.text = "LegacyBridge: 已断开" }
            appendLog("onServiceDisconnected: $name")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildContentView())
        pendingAutoSmoke = intent?.getStringExtra("auto_mode") == "smoke"
        appendLog("LegacyBridgeTestActivity 启动 (autoSmoke=$pendingAutoSmoke)")
        bindBridgeService()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.getStringExtra("auto_mode") == "smoke") {
            if (service != null) {
                executor.execute { runSmokeSuite() }
            } else {
                pendingAutoSmoke = true
                bindBridgeService()
            }
        }
    }

    override fun onDestroy() {
        unbindBridgeService()
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun buildContentView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        tvStatus = TextView(this).apply {
            text = "LegacyBridge: 未连接"
            textSize = 13f
            setTextColor(Color.parseColor("#58A6FF"))
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(tvStatus, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        tvTelemetry = TextView(this).apply {
            text = "Navi: - | TBT: - | Speed: - | Lane: -"
            textSize = 11f
            setTextColor(Color.parseColor("#7EE787"))
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(2), 0, dp(4))
        }
        root.addView(tvTelemetry, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Row 1: Lifecycle & One-click Smoke
        root.addView(buildButtonRow(
            "一键握手+冒烟" to { executor.execute { runSmokeSuite() } },
            "重新绑定" to { bindBridgeService() },
            "解绑" to { unbindBridgeService() },
            "搜:加油站" to { callAsync("cmd_searchKeyword") { s, r -> s.searchKeyword(reqJson(r, "cmd_searchKeyword", """"keyword":"加油站"""")) } },
            "搜:空(跳页)" to { callAsync("cmd_searchKeyword") { s, r -> s.searchKeyword(reqJson(r, "cmd_searchKeyword", """"keyword":"""""")) } },
            "周边:充电站" to { callAsync("cmd_searchNearby") { s, r -> s.searchNearby(reqJson(r, "cmd_searchNearby", """"keyword":"充电站","radius":5000""")) } },
            "沿途:加油站" to { callAsync("cmd_searchAlongway") { s, r -> s.searchAlongWay(reqJson(r, "cmd_searchAlongway", """"keyword":"加油站"""")) } },
            "查家/公司" to { callAsync("cmd_getFavoriteList") { s, r -> s.getFavoriteList(reqJson(r, "cmd_getFavoriteList")) } },
            "当前定位" to { callAsync("cmd_getLastLocationInfo") { s, r -> s.getLastLocation(reqJson(r, "cmd_getLastLocationInfo")) } },
            "逆地理" to { callAsync("cmd_antiGeo") { s, r -> s.reverseGeoCode(reqJson(r, "cmd_antiGeo", """"lat":30.25,"lng":120.15""")) } },
        ))

        // Row 2: Navigation & Controls
        root.addView(buildButtonRow(
            "算路:西湖" to { withService("routePlanByDest") { it.routePlanByDest("""{"d_name":"西湖","d_lat":"30.248963","d_lng":"120.145687","coord_type":"gcj02"}""") } },
            "回家" to { withService("naviRouteHc(家)") { it.naviRouteHc("""{"type":0}""") } },
            "去公司" to { withService("naviRouteHc(公司)") { it.naviRouteHc("""{"type":1}""") } },
            "加途经点" to { withService("setNaviAddViaPoint") { appendLog("setNaviAddViaPoint => ${it.setNaviAddViaPoint("""{"name":"杭州东站","lat":"30.2909","lng":"120.2131"}""")}") } },
            "取消导航" to { withService("stopNavigation") { it.stopNavigation("{}") } },
            "放大(1->0)" to { withService("setMapScale(1)") { it.setMapScale("""{"type":1}""") } },
            "缩小(2->1)" to { withService("setMapScale(2)") { it.setMapScale("""{"type":2}""") } },
            "路况开" to { withService("setTraffic(true)") { it.setTraffic("""{"itsOn":true}""") } },
            "静音Toggle" to { withService("setMapQuite") { appendLog("setMapQuite => ${it.setMapQuite("{}")}, isMapQuite=${it.isMapQuite("{}")}") } },
            "进入地图" to { withService("enterMap") { it.enterMap("{}") } },
            "退后台" to { withService("exitMap") { it.exitMap("{}") } },
            "清空日志" to { synchronized(logLines) { logLines.clear() }; runOnUiThread { tvLog.text = "" } },
        ))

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
        root.addView(logScrollView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(6)
        })
        return root
    }

    private fun bindBridgeService() {
        if (isBound) {
            appendLog("已绑定 LegacyBaiduBridgeService")
            return
        }
        val intent = Intent(LegacyCmdConstants.ACTION_APISERVICE).apply {
            component = ComponentName(BRIDGE_PKG, BRIDGE_SVC)
        }
        isBound = runCatching { bindService(intent, conn, Context.BIND_AUTO_CREATE) }.getOrElse {
            appendLog("bindService 异常: ${it.message}")
            false
        }
        appendLog("bindService($BRIDGE_SVC) => $isBound")
    }

    private fun unbindBridgeService() {
        val svc = service
        if (svc != null) {
            runCatching { svc.unregisterMessageListener(msgListener) }
        }
        if (isBound) {
            runCatching { unbindService(conn) }
            isBound = false
        }
        service = null
        runOnUiThread { tvStatus.text = "LegacyBridge: 已解绑" }
    }

    private fun runSmokeSuite() {
        val svc = service ?: run {
            appendLog("[SMOKE] FAIL: service not connected")
            return
        }
        var passed = 0
        var failed = 0
        fun check(label: String, block: () -> String) {
            runCatching {
                val res = block()
                passed++
                appendLog("[SMOKE PASS] $label => $res")
            }.onFailure {
                failed++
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
        appendLog("=== SMOKE DONE: pass=$passed fail=$failed ===")
    }

    private fun callAsync(cmd: String, block: (INaviautoAPIService, String) -> Unit) {
        val reqId = nextReq()
        withService("$cmd($reqId)") { svc -> block(svc, reqId) }
    }

    private fun withService(label: String, block: (INaviautoAPIService) -> Unit) {
        val svc = service ?: run {
            appendLog("[$label] 跳过: 服务未连接")
            return
        }
        executor.execute {
            runCatching {
                block(svc)
                appendLog("[$label] 已发送")
            }.onFailure {
                appendLog("[$label] 异常: ${it.javaClass.simpleName}: ${it.message}")
            }
        }
    }

    private fun nextReq(): String = "mock_${reqSeq.getAndIncrement()}"

    private fun reqJson(reqId: String, cmd: String, extra: String = ""): String {
        return if (extra.isEmpty()) {
            """{"reqId":"$reqId","cmd":"$cmd","token":"mock"}"""
        } else {
            """{"reqId":"$reqId","cmd":"$cmd","token":"mock",$extra}"""
        }
    }

    private fun updateTelemetry() {
        tvTelemetry.text = "Navi: $naviSummary | TBT: $tbtSummary | Speed: $speedSummary | Lane: $laneSummary"
    }

    private fun appendLog(line: String) {
        val formatted = "${timeFormat.format(Date())} $line"
        synchronized(logLines) {
            logLines.addLast(formatted)
            while (logLines.size > 160) logLines.removeFirst()
        }
        runOnUiThread {
            tvLog.text = synchronized(logLines) { logLines.joinToString("\n") }
            logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
        }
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
            row.addView(btn, LinearLayout.LayoutParams(WRAP_CONTENT, dp(34)).apply {
                rightMargin = dp(4)
            })
        }
        scroll.addView(row)
        return scroll
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val BRIDGE_PKG = "com.e02.baidubridge.lsposed"
        private const val BRIDGE_SVC = "com.e02.baidubridge.lsposed.service.LegacyBaiduBridgeService"
    }
}
