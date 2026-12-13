package com.escanner.pro

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.IntentFilter
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import android.app.Dialog
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PERMS = 1001
        private const val STATE_ACTIVE_TAB = "state_active_tab"
        private const val STATE_ENGINE_SUB_TAB = "state_engine_sub_tab"
    }

    private lateinit var obdClient: Elm327ReadOnlyClient
    @Volatile private var catalog: List<VehicleProfile> = emptyList()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var uiActive = false

    // Navigation state
    private var activeTab = 0
    private var activeEngineSubTab = 0
    private val tabPages = mutableListOf<ScrollView>()
    private val navIcons = mutableListOf<ImageView>()
    private val navLabels = mutableListOf<TextView>()
    private val engineSubBtns = mutableListOf<TextView>()
    private val engineSubPanels = mutableListOf<LinearLayout>()

    // Header & BT Connect bar views
    private lateinit var vehHeaderTxt: TextView
    private lateinit var statusBadge: TextView
    private lateinit var devSpinner: Spinner
    private lateinit var connBtn: TextView
    private var btUiReceiverRegistered = false
    private val btUiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) {
                        refreshPairedDevices()
                    }
                    if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                        obdClient.onBluetoothAdapterDisabled()
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val bond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                    if (bond == BluetoothDevice.BOND_BONDED || bond == BluetoothDevice.BOND_NONE) {
                        refreshPairedDevices()
                    }
                }
            }
        }
    }
    private var pendingConnectAfterBtEnable = false
    private val btEnableLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        refreshPairedDevices()
        val shouldConnect = pendingConnectAfterBtEnable
        pendingConnectAfterBtEnable = false
        if (shouldConnect && result.resultCode == RESULT_OK && obdClient.isBluetoothEnabled()) {
            startObdConnection(demo = false)
        }
    }
    private var pairedDevices: List<PairedBtDevice> = emptyList()
    private var lastSpinnerPlaceholder: String = ""
    private var keepScreenOnActive: Boolean = false
    private var lastSyncedMac: String = ""
    private var firstPickerShown = false
    private var waitingForPermResult = false

    // Banners
    private lateinit var errBanner: TextView
    private lateinit var standbyBanner: LinearLayout
    private lateinit var standbyBannerTxt: TextView
    private lateinit var msgBanner: TextView

    // TAB 0: Dashboard
    private lateinit var dashTsTxt: TextView
    private lateinit var chipEng: HealthChipView
    private lateinit var chipInj: HealthChipView
    private lateinit var chipCool: HealthChipView
    private lateinit var chipAc: HealthChipView
    private lateinit var chipElec: HealthChipView
    private lateinit var gRpm: ArcGaugeView
    private lateinit var gSpd: ArcGaugeView
    private lateinit var gEct: ArcGaugeView
    private lateinit var gFourth: ArcGaugeView
    private lateinit var ovKmlCard: ToneCard
    private lateinit var ovDistCard: ToneCard
    private lateinit var ovVoltCard: ToneCard
    private lateinit var ovFourthCard: ToneCard

    // TAB 1: Fuel & Economy
    private lateinit var fmAutoPill: TextView
    private lateinit var fmMetaTxt: TextView
    private lateinit var fmInstCard: ToneCard
    private lateinit var fmAvgCard: ToneCard
    private lateinit var fmDistCard: ToneCard
    private lateinit var fmBurnCard: ToneCard
    private lateinit var fmCostCard: ToneCard
    private lateinit var fmAcCard: ToneCard
    private lateinit var fmAcToggleBtn: TextView
    private lateinit var fmChart: SparklineChartView
    private lateinit var fmHistHdrTxt: TextView
    private lateinit var fmHistContainer: LinearLayout
    private var lastFuelHistSig = "__UNINIT__"

    // TAB 2: Engine (Air, Injectors, Cooling/Elec)
    private lateinit var engRpmCard: ToneCard
    private lateinit var engSpdCard: ToneCard
    private lateinit var engLoadCard: ToneCard
    private lateinit var engThrCard: ToneCard
    private lateinit var engBoostCard: ToneCard
    private lateinit var engMafCard: ToneCard
    private lateinit var engIatCard: ToneCard
    private lateinit var engEgrOrTimCard: ToneCard
    private lateinit var engFuelRateCard: ToneCard
    private lateinit var engO2OrRunCard: ToneCard
    private lateinit var engChart: SparklineChartView

    private lateinit var injInfoBanner: TextView
    private lateinit var cylHeaderSub: TextView
    private lateinit var cylContainer: LinearLayout
    private val cylCards = mutableListOf<ToneCard>()
    private var renderedCylCount = 0
    private lateinit var injDieselWrap: LinearLayout
    private lateinit var injPetrolWrap: LinearLayout
    private lateinit var injRailCard: ToneCard
    private lateinit var injRippleCard: ToneCard
    private lateinit var injJitterDCard: ToneCard
    private lateinit var injMisfCard: ToneCard
    private lateinit var injFordTdciRow: LinearLayout
    private lateinit var injFipwCard: ToneCard
    private lateinit var injMfdCard: ToneCard
    private lateinit var injRailChart: SparklineChartView
    private lateinit var injTrimCard: ToneCard
    private lateinit var injStftCard: ToneCard
    private lateinit var injLtftCard: ToneCard
    private lateinit var injO2Card: ToneCard
    private lateinit var injTimCard: ToneCard
    private lateinit var injJitterPCard: ToneCard
    private lateinit var injTrimChart: SparklineChartView
    private lateinit var mode22ProbeWrap: LinearLayout
    private lateinit var probeStatusTxt: TextView
    private lateinit var probeListContainer: LinearLayout
    private var lastProbeSig = "__UNINIT__"

    private lateinit var fanMismatchBanner: TextView
    private lateinit var hvTempCard: ToneCard
    private lateinit var hvTempBar: ProgressBar
    private lateinit var hvFordWrap: LinearLayout
    private lateinit var hvFanLoCard: ToneCard
    private lateinit var hvFanHiCard: ToneCard
    private lateinit var hvAcSwCard: ToneCard
    private lateinit var hvAcHpCard: ToneCard
    private lateinit var hvChart: SparklineChartView
    private lateinit var elStateCard: ToneCard
    private lateinit var elEcuVCard: ToneCard
    private lateinit var elAdapVCard: ToneCard
    private lateinit var elMinMaxCard: ToneCard
    private lateinit var elVrefCard: ToneCard
    private lateinit var elChart: SparklineChartView

    // TAB 3: DTC & ECU
    private lateinit var dtcLastScanTxt: TextView
    private lateinit var dtcMilCard: ToneCard
    private lateinit var dtcCountCard: ToneCard
    private lateinit var dtcDistMilCard: ToneCard
    private lateinit var dtcDistClrCard: ToneCard
    private lateinit var dtcListContainer: LinearLayout
    private lateinit var freezeFrameCard: ToneCard
    private lateinit var ecuVinCard: ToneCard
    private lateinit var ecuHeadersCard: ToneCard
    private lateinit var ecuCalCard: ToneCard
    private lateinit var ecuPidsTxt: TextView
    private lateinit var ecuM22Txt: TextView
    private lateinit var ecuTraceTxt: TextView
    private var lastDtcSig = "__UNINIT__"

    // TAB 4: Setup
    private lateinit var setupVehCard: ToneCard
    private lateinit var swAutoReconn: SwitchCompat
    private lateinit var swAutoLaunch: SwitchCompat
    private lateinit var swAutoWakeCar: SwitchCompat
    private lateinit var swAutoWakePower: SwitchCompat
    private lateinit var triggerDevCard: ToneCard
    private lateinit var battCard: ToneCard
    private lateinit var battBtn: TextView
    private lateinit var setLatCard: ToneCard
    private lateinit var setDropCard: ToneCard
    private lateinit var setChipCard: ToneCard
    private lateinit var setProtoCard: ToneCard

    private var lastAppliedVehId: String? = null
    private var lastManualAcState = false
    private var lastRenderedVersion: Long = -1L
    private var lastRenderedTab: Int = -1
    private var lastRenderedSubTab: Int = -1
    private var lastTempBarColor: Int = 0
    private var activeDialog: Dialog? = null

    private val renderScheduled = AtomicBoolean(false)

    private val instantRenderRunnable = Runnable {
        renderScheduled.set(false)
        if (!uiActive) return@Runnable
        renderSnapshot(obdClient.getSnapshot())
    }

    private fun scheduleInstantRender() {
        if (!uiActive) return
        if (renderScheduled.compareAndSet(false, true)) {
            uiHandler.post(instantRenderRunnable)
        }
    }

    // Low-overhead 1000ms idle safety heartbeat; live OBD2 packets push immediately via onStateChangedListener (<16ms)!
    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (!uiActive) return
            val snap = obdClient.getSnapshot()
            renderSnapshot(snap)
            uiHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Palette.init(applicationContext)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = if (Palette.isDark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            }
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        if (savedInstanceState != null) {
            activeTab = savedInstanceState.getInt(STATE_ACTIVE_TAB, 0).coerceIn(0, 4)
            activeEngineSubTab = savedInstanceState.getInt(STATE_ENGINE_SUB_TAB, 0).coerceIn(0, 2)
        }

        obdClient = ObdSessionHolder.get(applicationContext)

        // Preload 113-vehicle Indian catalog off the main UI thread for instant cold start
        Thread({
            catalog = VehicleCatalog.load(applicationContext)
        }, "eScannerPro-Catalog").apply { isDaemon = true; start() }

        buildNativeContentView()
        setupBackNavigation()
        val askedPermissions = ensureRequiredPermissions()
        waitingForPermResult = askedPermissions
        refreshPairedDevices()
        refreshBatteryOptimizationCard()

        if (!obdClient.hasSelectedVehicle()) {
            if (!askedPermissions) {
                firstPickerShown = true
                uiHandler.post { openVehiclePicker(allowCancel = false) }
            }
        } else if (intent?.getBooleanExtra(ObdForegroundService.EXTRA_FROM_WAKE_NOTIF, false) == true) {
            intent?.removeExtra(ObdForegroundService.EXTRA_FROM_WAKE_NOTIF)
            triggerImmediateWakeConnect()
        } else if (savedInstanceState == null) {
            tryAutoConnectOnLaunch()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(ObdForegroundService.EXTRA_FROM_WAKE_NOTIF, false)) {
            intent.removeExtra(ObdForegroundService.EXTRA_FROM_WAKE_NOTIF)
            triggerImmediateWakeConnect()
        }
    }

    private fun triggerImmediateWakeConnect() {
        if (!hasBluetoothPermissions()) {
            ensureRequiredPermissions()
            return
        }
        if (!obdClient.isBluetoothEnabled()) {
            requestEnableBluetooth(autoConnectWhenEnabled = true)
            return
        }
        val mac = obdClient.getLastSavedMac()
        if (mac.isNotBlank() && obdClient.hasSelectedVehicle()) {
            if (!obdClient.isMonitoringActive()) {
                obdClient.connectAsync(mac, demo = false)
                ObdForegroundService.start(applicationContext)
            } else {
                obdClient.nudgeReconnectNow("Connecting to ELM327...")
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ViewCompat.requestApplyInsets(window.decorView)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTab)
        outState.putInt(STATE_ENGINE_SUB_TAB, activeEngineSubTab)
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeTab != 0) {
                    selectMainTab(0)
                } else if (obdClient.isMonitoringActive()) {
                    moveTaskToBack(true)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun buildNativeContentView() {
        // True Android 15/16 edge-to-edge layout: top header fills behind status bar, bottom nav fills behind gesture/3-btn bar
        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        setContentView(mainColumn)

        // 1. NATIVE TOP APP BAR
        val topHeader = buildTopHeader()
        mainColumn.addView(topHeader)

        // 2. NATIVE BLUETOOTH QUICK-CONNECT BAR
        val btBar = buildBluetoothBar()
        mainColumn.addView(btBar)

        // Blue accent divider
        mainColumn.addView(View(this).apply {
            setBackgroundColor(Palette.BLUE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(this@MainActivity, 2))
        })

        // 3. GLOBAL ALERT BANNERS
        val bannerWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 6), UiKit.dp(this@MainActivity, 10), 0)
        }
        errBanner = TextView(this).apply {
            setTextColor(Palette.CRIT_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = UiKit.flatBox(this@MainActivity, Palette.CRIT_BG, Palette.CRIT_BORDER, 1, 6)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 6)
            }
        }
        standbyBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.flatBox(this@MainActivity, Palette.WARN_BG, Palette.WARN_BORDER, 1, 6)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 7), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 7))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 6)
            }
        }
        standbyBannerTxt = TextView(this).apply {
            setTextColor(Palette.WARN_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        standbyBanner.addView(standbyBannerTxt)
        standbyBanner.addView(UiKit.rippleButton(this, "Retry", Palette.BLUE, padH = 10, padV = 6, textSp = 11f) {
            obdClient.nudgeReconnectNow("Retrying car connection right now...")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@MainActivity, 8)
            }
        })
        msgBanner = TextView(this).apply {
            setTextColor(Palette.INFO_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            background = UiKit.flatBox(this@MainActivity, Palette.BLUE_BG, Palette.BLUE_BORDER, 1, 6)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 7), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 7))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 4)
            }
        }
        bannerWrap.addView(errBanner)
        bannerWrap.addView(standbyBanner)
        bannerWrap.addView(msgBanner)
        mainColumn.addView(bannerWrap)

        // 4. PRE-BUILT 5-TAB NATIVE VIEW STACK (0ms switching, zero recreation)
        val contentHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        tabPages.add(buildDashboardTab())
        tabPages.add(buildFuelTab())
        tabPages.add(buildEngineTab())
        tabPages.add(buildDtcEcuTab())
        tabPages.add(buildSetupTab())
        tabPages.forEachIndexed { idx, sv ->
            sv.visibility = if (idx == 0) View.VISIBLE else View.GONE
            contentHost.addView(sv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        mainColumn.addView(contentHost)

        // 5. NATIVE 5-TAB BOTTOM NAVIGATION BAR
        val bottomNav = buildBottomNav()
        mainColumn.addView(bottomNav)

        val hdrBaseL = UiKit.dp(this, 12); val hdrBaseT = UiKit.dp(this, 9)
        val hdrBaseR = UiKit.dp(this, 12); val hdrBaseB = UiKit.dp(this, 8)
        val btBaseL = UiKit.dp(this, 10); val btBaseT = UiKit.dp(this, 6)
        val btBaseR = UiKit.dp(this, 10); val btBaseB = UiKit.dp(this, 8)
        val banBaseL = UiKit.dp(this, 10); val banBaseT = UiKit.dp(this, 6); val banBaseR = UiKit.dp(this, 10)

        ViewCompat.setOnApplyWindowInsetsListener(mainColumn) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            topHeader.setPadding(hdrBaseL + bars.left, hdrBaseT + bars.top, hdrBaseR + bars.right, hdrBaseB)
            btBar.setPadding(btBaseL + bars.left, btBaseT, btBaseR + bars.right, btBaseB)
            bannerWrap.setPadding(banBaseL + bars.left, banBaseT, banBaseR + bars.right, 0)
            contentHost.setPadding(bars.left, 0, bars.right, 0)
            bottomNav.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(mainColumn)
        selectMainTab(activeTab)
    }

    private fun buildTopHeader(): LinearLayout {
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Palette.HEADER_BG)
            setPadding(UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 9), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 8))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_logo_badge)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = UiKit.flatBox(this@MainActivity, Palette.CARBON, Palette.BLUE, 1, 7)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(UiKit.dp(this@MainActivity, 38), UiKit.dp(this@MainActivity, 38)).apply {
                marginEnd = UiKit.dp(this@MainActivity, 10)
            }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val nameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nameRow.addView(TextView(this).apply {
            text = "eScanner Pro"
            setTextColor(Palette.TEXT_LIGHT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
        })
        nameRow.addView(UiKit.pillBadge(this, "V1.0", Palette.HEADER_BAR, Palette.BLUE_LIGHT, Palette.BLUE).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@MainActivity, 6)
            }
        })
        nameRow.addView(UiKit.rippleButton(
            this, "Theme", Palette.HEADER_BAR, Palette.BLUE_LIGHT, Palette.BLUE,
            radiusDp = 4, padH = 7, padV = 2, textSp = 10f
        ) { showThemeColorDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@MainActivity, 6)
            }
        })
        val vehRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@MainActivity, 2), 0, 0)
        }
        vehHeaderTxt = TextView(this).apply {
            text = "Select vehicle..."
            setTextColor(Palette.TEXT_LIGHT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val changeBtn = UiKit.rippleButton(
            this, "Change", Palette.HEADER_BAR, Palette.BLUE_LIGHT, Palette.BLUE,
            radiusDp = 4, padH = 7, padV = 2, textSp = 10f
        ) { openVehiclePicker(allowCancel = obdClient.hasSelectedVehicle()) }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@MainActivity, 6)
            }
        }
        vehRow.addView(vehHeaderTxt)
        vehRow.addView(changeBtn)
        titleCol.addView(nameRow)
        titleCol.addView(vehRow)

        val badgeCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = UiKit.dp(this@MainActivity, 8)
            }
        }
        statusBadge = UiKit.pillBadge(this, "OFFLINE", Palette.CRIT).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val roBadge = UiKit.pillBadge(this, "READ-ONLY", Palette.HEADER_BAR, Palette.BLUE_LIGHT, Palette.BLUE).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 4)
            }
        }
        badgeCol.addView(statusBadge)
        badgeCol.addView(roBadge)

        hdr.addView(logo)
        hdr.addView(titleCol)
        hdr.addView(badgeCol)
        return hdr
    }

    private fun buildBluetoothBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.HEADER_BAR)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 6), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 6)
            }
        }
        devSpinner = Spinner(this).apply {
            background = UiKit.darkSpinnerBg(this@MainActivity)
            layoutParams = LinearLayout.LayoutParams(0, UiKit.dp(this@MainActivity, 36), 1f)
        }
        val refreshBtn = UiKit.rippleButton(this, "Refresh", Palette.SLATE_BTN, padH = 10, padV = 8, textSp = 11.5f) {
            if (!hasBluetoothPermissions()) {
                ensureRequiredPermissions()
            } else if (!obdClient.isBluetoothEnabled()) {
                requestEnableBluetooth()
            } else {
                refreshPairedDevices()
                if (pairedDevices.isEmpty()) {
                    Toast.makeText(this, "No paired ELM327 found — opening Bluetooth Settings", Toast.LENGTH_SHORT).show()
                    try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Exception) {}
                } else {
                    Toast.makeText(this, "${pairedDevices.size} paired device(s) loaded", Toast.LENGTH_SHORT).show()
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, UiKit.dp(this@MainActivity, 36)).apply {
                marginStart = UiKit.dp(this@MainActivity, 6)
            }
        }
        topRow.addView(devSpinner)
        topRow.addView(refreshBtn)

        val btnRow = UiKit.rowContainer(this, 6, 0)
        connBtn = UiKit.rippleButton(this, "Connect ELM327", Palette.BLUE, padV = 8, textSp = 12f) {
            startObdConnection(demo = false)
        }
        val demoBtn = UiKit.rippleButton(this, "Demo", Palette.SLATE_BTN, padV = 8, textSp = 12f) {
            startObdConnection(demo = true)
        }
        val stopBtn = UiKit.rippleButton(this, "Stop", Palette.CRIT, padV = 8, textSp = 12f) {
            obdClient.disconnectAsync()
            ObdForegroundService.stop(applicationContext)
        }
        UiKit.addRowWeightedWrap(btnRow, connBtn, 1.5f, 0)
        UiKit.addRowWeightedWrap(btnRow, demoBtn, 0.85f, 6)
        UiKit.addRowWeightedWrap(btnRow, stopBtn, 0.75f, 6)

        bar.addView(topRow)
        bar.addView(btnRow)
        return bar
    }

    private fun makeScrollTab(): Pair<ScrollView, LinearLayout> {
        val sv = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 2), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 16))
        }
        sv.addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return sv to col
    }

    // ==================== TAB 0: DASHBOARD ====================
    private fun buildDashboardTab(): ScrollView {
        val (sv, col) = makeScrollTab()
        val (hdr0, ts) = UiKit.sectionHeader(this, "Vehicle Subsystem Status", "Updated: --")
        dashTsTxt = ts
        col.addView(hdr0)

        val chipRow1 = UiKit.rowContainer(this, 6, 6)
        chipEng = HealthChipView(this, "Engine / DTC")
        chipInj = HealthChipView(this, "Injectors")
        chipCool = HealthChipView(this, "Cooling")
        UiKit.addWeighted(chipRow1, chipEng, 1f, 0)
        UiKit.addWeighted(chipRow1, chipInj, 1f, 6)
        UiKit.addWeighted(chipRow1, chipCool, 1f, 6)
        col.addView(chipRow1)

        val chipRow2 = UiKit.rowContainer(this, 6, 4)
        chipAc = HealthChipView(this, "A/C System")
        chipElec = HealthChipView(this, "Battery / Chg")
        UiKit.addWeighted(chipRow2, chipAc, 1f, 0)
        UiKit.addWeighted(chipRow2, chipElec, 1f, 6)
        col.addView(chipRow2)

        col.addView(UiKit.sectionHeader(this, "Primary Instrument Cluster").first)
        val gRow1 = UiKit.rowContainer(this, 8, 8)
        gRpm = ArcGaugeView(this).apply { configure("Engine Speed", "RPM") }
        gSpd = ArcGaugeView(this).apply { configure("Road Speed", "KM/H") }
        UiKit.addWeighted(gRow1, gRpm, 1f, 0)
        UiKit.addWeighted(gRow1, gSpd, 1f, 8)
        col.addView(gRow1)

        val gRow2 = UiKit.rowContainer(this, 8, 4)
        gEct = ArcGaugeView(this).apply { configure("Engine Temp", "°C TEMP") }
        gFourth = ArcGaugeView(this).apply { configure("Common Rail", "BAR RAIL") }
        UiKit.addWeighted(gRow2, gEct, 1f, 0)
        UiKit.addWeighted(gRow2, gFourth, 1f, 8)
        col.addView(gRow2)

        col.addView(UiKit.sectionHeader(this, "Quick Telemetry & Running Economy").first)
        val qRow1 = UiKit.rowContainer(this, 8, 8)
        ovKmlCard = ToneCard(this, "Instant Economy", 21f)
        ovDistCard = ToneCard(this, "Auto-Saved Distance", 21f)
        UiKit.addWeighted(qRow1, ovKmlCard, 1f, 0)
        UiKit.addWeighted(qRow1, ovDistCard, 1f, 8)
        col.addView(qRow1)

        val qRow2 = UiKit.rowContainer(this, 8, 4)
        ovVoltCard = ToneCard(this, "System Voltage", 21f)
        ovFourthCard = ToneCard(this, "Turbo Boost", 21f)
        UiKit.addWeighted(qRow2, ovVoltCard, 1f, 0)
        UiKit.addWeighted(qRow2, ovFourthCard, 1f, 8)
        col.addView(qRow2)

        return sv
    }

    // ==================== TAB 1: FUEL & ECONOMY ====================
    private fun buildFuelTab(): ScrollView {
        val (sv, col) = makeScrollTab()

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.flatBox(this@MainActivity, Palette.SURFACE, Palette.BORDER, 1, 8)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 6)
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        val topLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fmAutoPill = UiKit.pillBadge(this, "AUTO-SAVING", Palette.OK)
        fmMetaTxt = TextView(this).apply {
            text = "Persists across drives"
            setTextColor(Palette.TEXT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(UiKit.dp(this@MainActivity, 8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topLine.addView(fmAutoPill)
        topLine.addView(fmMetaTxt)

        val actRow = UiKit.rowContainer(this, 6, 0).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = UiKit.dp(this@MainActivity, 8)
        }
        val cfgBtn = UiKit.rippleButton(this, "Price & Calibration", Palette.SURFACE, Palette.TEXT_DARK, Palette.BORDER) {
            showFuelSettingsDialog()
        }
        val resetBtn = UiKit.rippleButton(this, "Reset Meter", Palette.CRIT) {
            val isDemo = obdClient.getSnapshot().demoMode
            dismissActiveDialog()
            activeDialog = AlertDialog.Builder(this, Palette.dialogThemeRes)
                .setTitle(if (isDemo) "Reset Demo Trip Counters?" else "Reset Fuel Consumption Meter?")
                .setMessage(
                    if (isDemo) "Resets simulated Demo counters back to 0.00 km. Your real saved trip meter is untouched."
                    else "Your completed run will be saved in Archived Trips below, and a fresh auto-saving meter will start at 0.00 km."
                )
                .setPositiveButton(if (isDemo) "Reset Demo" else "Reset & Archive") { _, _ -> obdClient.resetFuelMeter(!isDemo) }
                .setNegativeButton("Cancel", null)
                .show()
        }
        UiKit.addRowWeightedWrap(actRow, cfgBtn, 1f, 0)
        UiKit.addRowWeightedWrap(actRow, resetBtn, 1f, 8)
        bar.addView(topLine)
        bar.addView(actRow)
        col.addView(bar)

        val r1 = UiKit.rowContainer(this, 8, 8)
        fmInstCard = ToneCard(this, "Instant Fuel Economy", 23f)
        fmAvgCard = ToneCard(this, "Average Fuel Economy", 23f)
        UiKit.addWeighted(r1, fmInstCard, 1f, 0)
        UiKit.addWeighted(r1, fmAvgCard, 1f, 8)
        col.addView(r1)

        val r2 = UiKit.rowContainer(this, 8, 8)
        fmDistCard = ToneCard(this, "Distance Covered", 22f)
        fmBurnCard = ToneCard(this, "Total Fuel Burned", 22f)
        UiKit.addWeighted(r2, fmDistCard, 1f, 0)
        UiKit.addWeighted(r2, fmBurnCard, 1f, 8)
        col.addView(r2)

        val r3 = UiKit.rowContainer(this, 8, 8)
        fmCostCard = ToneCard(this, "Total Fuel Cost", 22f)
        fmAcCard = ToneCard(this, "A/C Run During Meter", 22f)
        UiKit.addWeighted(r3, fmCostCard, 1f, 0)
        UiKit.addWeighted(r3, fmAcCard, 1f, 8)
        col.addView(r3)

        fmAcToggleBtn = UiKit.rippleButton(this, "A/C OFF — Tap When Cabin A/C Is ON", Palette.SLATE_BTN, padV = 10) {
            lastManualAcState = !lastManualAcState
            obdClient.setManualAcState(lastManualAcState)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        col.addView(fmAcToggleBtn)

        fmChart = SparklineChartView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 6)
            }
        }
        col.addView(fmChart)

        val histHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@MainActivity, 8), 0, UiKit.dp(this@MainActivity, 6))
        }
        fmHistHdrTxt = TextView(this).apply {
            text = "ARCHIVED TRIPS"
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        histHdr.addView(fmHistHdrTxt)
        histHdr.addView(UiKit.rippleButton(this, "Clear All", Palette.CRIT_BG, Palette.CRIT_TEXT, Palette.CRIT_BORDER, padH = 9, padV = 4, textSp = 10.5f) {
            if (obdClient.getSnapshot().fuelHistory.isEmpty()) {
                Toast.makeText(this, "No archived trips to delete", Toast.LENGTH_SHORT).show()
                return@rippleButton
            }
            dismissActiveDialog()
            activeDialog = AlertDialog.Builder(this, Palette.dialogThemeRes)
                .setTitle("Clear All Archived Trips?")
                .setMessage("Permanently delete every archived trip from history?")
                .setPositiveButton("Delete All") { _, _ -> obdClient.clearFuelHistory() }
                .setNegativeButton("Cancel", null)
                .show()
        })
        col.addView(histHdr)

        fmHistContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(fmHistContainer)
        return sv
    }

    // ==================== TAB 2: ENGINE (3 SUB-SECTIONS) ====================
    private fun buildEngineTab(): ScrollView {
        val (sv, col) = makeScrollTab()

        // Native 3-way Segmented Switcher
        val segRow = UiKit.rowContainer(this, 6, 8).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = UiKit.dp(this@MainActivity, 6)
        }
        listOf("Air & Power", "Injectors & Cyl", "Cooling & Elec").forEachIndexed { idx, label ->
            val btn = UiKit.rippleButton(this, label, Palette.SURFACE, Palette.TEXT_DARK, Palette.BORDER, padV = 9, textSp = 11.5f) {
                selectEngineSubTab(idx)
            }
            engineSubBtns.add(btn)
            UiKit.addRowWeightedWrap(segRow, btn, 1f, if (idx > 0) 6 else 0)
        }
        col.addView(segRow)

        // Sub-panel 0: Air & Power
        val airPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val a1 = UiKit.rowContainer(this, 8, 8)
        engRpmCard = ToneCard(this, "Engine RPM")
        engSpdCard = ToneCard(this, "Vehicle Speed")
        UiKit.addWeighted(a1, engRpmCard, 1f, 0); UiKit.addWeighted(a1, engSpdCard, 1f, 8)
        airPanel.addView(a1)

        val a2 = UiKit.rowContainer(this, 8, 8)
        engLoadCard = ToneCard(this, "Engine Load")
        engThrCard = ToneCard(this, "Throttle (TPS)")
        UiKit.addWeighted(a2, engLoadCard, 1f, 0); UiKit.addWeighted(a2, engThrCard, 1f, 8)
        airPanel.addView(a2)

        val a3 = UiKit.rowContainer(this, 8, 8)
        engBoostCard = ToneCard(this, "Turbo Boost (Rel)")
        engMafCard = ToneCard(this, "Mass Air Flow (MAF)")
        UiKit.addWeighted(a3, engBoostCard, 1f, 0); UiKit.addWeighted(a3, engMafCard, 1f, 8)
        airPanel.addView(a3)

        val a4 = UiKit.rowContainer(this, 8, 8)
        engIatCard = ToneCard(this, "Intake Air Temp")
        engEgrOrTimCard = ToneCard(this, "Commanded EGR")
        UiKit.addWeighted(a4, engIatCard, 1f, 0); UiKit.addWeighted(a4, engEgrOrTimCard, 1f, 8)
        airPanel.addView(a4)

        val a5 = UiKit.rowContainer(this, 8, 8)
        engFuelRateCard = ToneCard(this, "Live Fuel Burn Rate")
        engO2OrRunCard = ToneCard(this, "Engine Runtime")
        UiKit.addWeighted(a5, engFuelRateCard, 1f, 0); UiKit.addWeighted(a5, engO2OrRunCard, 1f, 8)
        airPanel.addView(a5)

        engChart = SparklineChartView(this)
        airPanel.addView(engChart)
        engineSubPanels.add(airPanel)
        col.addView(airPanel)

        // Sub-panel 1: Injectors & Cylinders
        val injPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        injInfoBanner = TextView(this).apply {
            setTextColor(Palette.INFO_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            background = UiKit.flatBox(this@MainActivity, Palette.BLUE_BG, Palette.BLUE_BORDER, 1, 6)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8))
        }
        injPanel.addView(injInfoBanner)

        val (chdr, csub) = UiKit.sectionHeader(this, "Per-Cylinder Injector & Misfire Status", "Firing: --")
        cylHeaderSub = csub
        injPanel.addView(chdr)
        cylContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        injPanel.addView(cylContainer)

        // Diesel / CRDI section
        injDieselWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        injDieselWrap.addView(UiKit.sectionHeader(this, "Common-Rail & Idle Balance").first)
        val d1 = UiKit.rowContainer(this, 8, 8)
        injRailCard = ToneCard(this, "Fuel Rail Pressure")
        injRippleCard = ToneCard(this, "Rail Ripple (Δ)")
        UiKit.addWeighted(d1, injRailCard, 1f, 0); UiKit.addWeighted(d1, injRippleCard, 1f, 8)
        injDieselWrap.addView(d1)

        val d2 = UiKit.rowContainer(this, 8, 8)
        injJitterDCard = ToneCard(this, "Idle RPM Jitter")
        injMisfCard = ToneCard(this, "PCM Misfire Flag")
        UiKit.addWeighted(d2, injJitterDCard, 1f, 0); UiKit.addWeighted(d2, injMisfCard, 1f, 8)
        injDieselWrap.addView(d2)

        injFordTdciRow = UiKit.rowContainer(this, 8, 8)
        injFipwCard = ToneCard(this, "Injector Pulse (221410)")
        injMfdCard = ToneCard(this, "Mass Fuel (221412)")
        UiKit.addWeighted(injFordTdciRow, injFipwCard, 1f, 0); UiKit.addWeighted(injFordTdciRow, injMfdCard, 1f, 8)
        injDieselWrap.addView(injFordTdciRow)

        injRailChart = SparklineChartView(this)
        injDieselWrap.addView(injRailChart)
        injPanel.addView(injDieselWrap)

        // Petrol / CNG / BS6 Bike section
        injPetrolWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        injPetrolWrap.addView(UiKit.sectionHeader(this, "Fuel Trim & Ignition Health").first)
        injTrimCard = ToneCard(this, "Air-Fuel Trim Assessment", 16f).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        injPetrolWrap.addView(injTrimCard)

        val p1 = UiKit.rowContainer(this, 8, 8)
        injStftCard = ToneCard(this, "Short-Term Trim (STFT)")
        injLtftCard = ToneCard(this, "Long-Term Trim (LTFT)")
        UiKit.addWeighted(p1, injStftCard, 1f, 0); UiKit.addWeighted(p1, injLtftCard, 1f, 8)
        injPetrolWrap.addView(p1)

        val p2 = UiKit.rowContainer(this, 8, 8)
        injO2Card = ToneCard(this, "O2 Sensor Bank 1")
        injTimCard = ToneCard(this, "Ignition Timing")
        UiKit.addWeighted(p2, injO2Card, 1f, 0); UiKit.addWeighted(p2, injTimCard, 1f, 8)
        injPetrolWrap.addView(p2)

        injJitterPCard = ToneCard(this, "Idle RPM Jitter (Δ)").apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        injPetrolWrap.addView(injJitterPCard)

        injTrimChart = SparklineChartView(this)
        injPetrolWrap.addView(injTrimChart)
        injPanel.addView(injPetrolWrap)

        // Ford Mode 22 Probe section
        mode22ProbeWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mode22ProbeWrap.addView(UiKit.sectionHeader(this, "Read-Only Mode 22 Injector Probe").first)
        val pBtnRow = UiKit.rowContainer(this, 8, 6)
        UiKit.addRowWeightedWrap(pBtnRow, UiKit.rippleButton(this, "Probe 28 Mode 22 PIDs", Palette.BLUE) { obdClient.probeInjectorsAsync() }, 1.2f, 0)
        UiKit.addRowWeightedWrap(pBtnRow, UiKit.rippleButton(this, "Refresh Faults", Palette.SLATE_BTN) { obdClient.rescanHealthAsync() }, 0.8f, 8)
        mode22ProbeWrap.addView(pBtnRow)
        probeStatusTxt = TextView(this).apply {
            text = "Last probe: --"
            setTextColor(Palette.TEXT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 6))
        }
        mode22ProbeWrap.addView(probeStatusTxt)
        probeListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mode22ProbeWrap.addView(probeListContainer)
        injPanel.addView(mode22ProbeWrap)

        engineSubPanels.add(injPanel)
        col.addView(injPanel)

        // Sub-panel 2: Cooling, A/C & Electrical
        val coolPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        fanMismatchBanner = TextView(this).apply {
            text = "Cooling Fan Mismatch: PCM commands fan ON while feedback reads OFF. Check radiator fan resistor & relay."
            setTextColor(Palette.WARN_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = UiKit.flatBox(this@MainActivity, Palette.WARN_BG, Palette.WARN_BORDER, 1, 6)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        coolPanel.addView(fanMismatchBanner)

        coolPanel.addView(UiKit.sectionHeader(this, "Thermal Management & A/C").first)
        hvTempCard = ToneCard(this, "Engine / Coolant Temp (ECT)", 22f).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 6)
            }
        }
        hvTempBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(this@MainActivity, 10)).apply {
                topMargin = UiKit.dp(this@MainActivity, 6)
            }
        }
        hvTempCard.addView(hvTempBar)
        coolPanel.addView(hvTempCard)

        hvFordWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val f1 = UiKit.rowContainer(this, 8, 8)
        hvFanLoCard = ToneCard(this, "Low Fan (Cmd / Act)", 17f)
        hvFanHiCard = ToneCard(this, "High Fan (Cmd / Act)", 17f)
        UiKit.addWeighted(f1, hvFanLoCard, 1f, 0); UiKit.addWeighted(f1, hvFanHiCard, 1f, 8)
        hvFordWrap.addView(f1)

        val f2 = UiKit.rowContainer(this, 8, 8)
        hvAcSwCard = ToneCard(this, "A/C Cycling Switch", 17f)
        hvAcHpCard = ToneCard(this, "A/C Head Pressure", 17f)
        UiKit.addWeighted(f2, hvAcSwCard, 1f, 0); UiKit.addWeighted(f2, hvAcHpCard, 1f, 8)
        hvFordWrap.addView(f2)
        coolPanel.addView(hvFordWrap)

        hvChart = SparklineChartView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        coolPanel.addView(hvChart)

        val elecHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@MainActivity, 8), 0, UiKit.dp(this@MainActivity, 6))
        }
        elecHdr.addView(TextView(this).apply {
            text = "ELECTRICAL & CHARGING HEALTH"
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        elecHdr.addView(UiKit.rippleButton(this, "Reset Min/Max", Palette.SURFACE, Palette.TEXT_DARK, Palette.BORDER, padH = 8, padV = 4, textSp = 10.5f) {
            obdClient.resetVoltageMinMax()
        })
        coolPanel.addView(elecHdr)

        elStateCard = ToneCard(this, "Battery & Alternator Assessment", 16f).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        coolPanel.addView(elStateCard)

        val e1 = UiKit.rowContainer(this, 8, 8)
        elEcuVCard = ToneCard(this, "ECU Voltage (0142)")
        elAdapVCard = ToneCard(this, "Adapter Pin 16 (ATRV)")
        UiKit.addWeighted(e1, elEcuVCard, 1f, 0); UiKit.addWeighted(e1, elAdapVCard, 1f, 8)
        coolPanel.addView(e1)

        val e2 = UiKit.rowContainer(this, 8, 8)
        elMinMaxCard = ToneCard(this, "Session Min / Max", 16f)
        elVrefCard = ToneCard(this, "5V Sensor Ref (VREF)")
        UiKit.addWeighted(e2, elMinMaxCard, 1f, 0); UiKit.addWeighted(e2, elVrefCard, 1f, 8)
        coolPanel.addView(e2)

        elChart = SparklineChartView(this)
        coolPanel.addView(elChart)

        engineSubPanels.add(coolPanel)
        col.addView(coolPanel)

        selectEngineSubTab(activeEngineSubTab)
        return sv
    }

    // ==================== TAB 3: DTC & ECU ====================
    private fun buildDtcEcuTab(): ScrollView {
        val (sv, col) = makeScrollTab()

        val act1 = UiKit.rowContainer(this, 6, 6).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = UiKit.dp(this@MainActivity, 6)
        }
        UiKit.addRowWeightedWrap(act1, UiKit.rippleButton(this, "Re-Scan DTCs", Palette.BLUE) { obdClient.rescanHealthAsync() }, 1f, 0)
        UiKit.addRowWeightedWrap(act1, UiKit.rippleButton(this, "Clear Codes (04)", Palette.CRIT) { showClearDtcConfirm() }, 1f, 6)
        col.addView(act1)

        val act2 = UiKit.rowContainer(this, 6, 6)
        UiKit.addRowWeightedWrap(act2, UiKit.rippleButton(this, "Share Report", Palette.OK) { shareReport() }, 1f, 0)
        UiKit.addRowWeightedWrap(act2, UiKit.rippleButton(this, "Copy Report", Palette.SURFACE, Palette.TEXT_DARK, Palette.BORDER) { copyReport() }, 1f, 6)
        col.addView(act2)

        val (dhdr, dsub) = UiKit.sectionHeader(this, "Trouble Code Summary", "Last scan: --")
        dtcLastScanTxt = dsub
        col.addView(dhdr)

        val r1 = UiKit.rowContainer(this, 8, 8)
        dtcMilCard = ToneCard(this, "Check Engine (MIL)")
        dtcCountCard = ToneCard(this, "ECU DTC Count")
        UiKit.addWeighted(r1, dtcMilCard, 1f, 0); UiKit.addWeighted(r1, dtcCountCard, 1f, 8)
        col.addView(r1)

        val r2 = UiKit.rowContainer(this, 8, 6)
        dtcDistMilCard = ToneCard(this, "Distance w/ MIL")
        dtcDistClrCard = ToneCard(this, "Distance Since Clear")
        UiKit.addWeighted(r2, dtcDistMilCard, 1f, 0); UiKit.addWeighted(r2, dtcDistClrCard, 1f, 8)
        col.addView(r2)

        col.addView(UiKit.sectionHeader(this, "Active, Pending & Permanent DTCs").first)
        dtcListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(dtcListContainer)

        col.addView(UiKit.sectionHeader(this, "Freeze Frame & ECU Identity").first)
        freezeFrameCard = ToneCard(this, "Freeze Frame Snapshot (Mode 02)", 13f).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        col.addView(freezeFrameCard)

        val e1 = UiKit.rowContainer(this, 8, 8)
        ecuVinCard = ToneCard(this, "VIN (Mode 0902)", 13f, monoValue = true)
        ecuHeadersCard = ToneCard(this, "CAN ECUs", 13f, monoValue = true)
        UiKit.addWeighted(e1, ecuVinCard, 1.3f, 0); UiKit.addWeighted(e1, ecuHeadersCard, 0.7f, 8)
        col.addView(e1)

        ecuCalCard = ToneCard(this, "Calibration ID (Mode 0904)", 12.5f, monoValue = true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        col.addView(ecuCalCard)

        fun consoleBox(title: String): TextView {
            col.addView(UiKit.sectionHeader(this, title).first)
            return TextView(this).apply {
                text = "--"
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                background = UiKit.flatBox(this@MainActivity, Palette.CARBON, Palette.DARK_BORDER, 1, 6)
                setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 9), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 9))
                setTextIsSelectable(true)
                col.addView(this)
            }
        }
        ecuPidsTxt = consoleBox("Supported Standard OBD-II PIDs")
        ecuM22Txt = consoleBox("Raw Mode 22 Hex Responses")
        ecuTraceTxt = consoleBox("Read-Only AT / OBD Command Trace")
        return sv
    }

    // ==================== TAB 4: SETUP ====================
    private fun buildSetupTab(): ScrollView {
        val (sv, col) = makeScrollTab()

        val vehHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiKit.dp(this@MainActivity, 8), 0, UiKit.dp(this@MainActivity, 6))
        }
        vehHdr.addView(TextView(this).apply {
            text = "SAVED VEHICLE PROFILE"
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        vehHdr.addView(UiKit.rippleButton(this, "Change Car / Bike", Palette.BLUE, padH = 10, padV = 5, textSp = 11f) {
            openVehiclePicker(allowCancel = true)
        })
        col.addView(vehHdr)

        setupVehCard = ToneCard(this, "Vehicle", 16f).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        col.addView(setupVehCard)

        // DAY / NIGHT MODE, BACKGROUND COLOUR & ACCENT THEME SETTINGS
        col.addView(UiKit.sectionHeader(this, "Day / Night Mode & Theme Colour").first)
        val themeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.flatBox(this@MainActivity, Palette.SURFACE, Palette.BORDER, 1, 8)
            setPadding(UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }

        // 1. Day vs Night Mode Switcher
        themeCard.addView(TextView(this).apply {
            text = "Display Mode (Blue & White Day / Deep Blue Night)"
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 7))
        })
        val modeRow = UiKit.rowContainer(this, 6, 10)
        val dayModeBtn = UiKit.rippleButton(
            this,
            if (!Palette.isDark) "✓ Day Mode (Blue & White)" else "Day Mode (Blue & White)",
            if (!Palette.isDark) Palette.BLUE else Palette.BG,
            if (!Palette.isDark) Palette.TEXT_LIGHT else Palette.TEXT_DARK,
            if (!Palette.isDark) Palette.BLUE else Palette.BORDER,
            radiusDp = 6, padH = 8, padV = 10, textSp = 11.5f
        ) {
            if (Palette.isDark) {
                Palette.saveAndApply(applicationContext, darkMode = false)
                recreate()
            }
        }
        val nightModeBtn = UiKit.rippleButton(
            this,
            if (Palette.isDark) "✓ Night Mode (Deep Blue)" else "Night Mode (Deep Blue)",
            if (Palette.isDark) Palette.BLUE else Palette.BG,
            if (Palette.isDark) Palette.TEXT_LIGHT else Palette.TEXT_DARK,
            if (Palette.isDark) Palette.BLUE else Palette.BORDER,
            radiusDp = 6, padH = 8, padV = 10, textSp = 11.5f
        ) {
            if (!Palette.isDark) {
                Palette.saveAndApply(applicationContext, darkMode = true)
                recreate()
            }
        }
        UiKit.addRowWeightedWrap(modeRow, dayModeBtn, 1f, 0)
        UiKit.addRowWeightedWrap(modeRow, nightModeBtn, 1f, 6)
        themeCard.addView(modeRow)

        // 2. Background Colour Picker (Day or Night backgrounds)
        themeCard.addView(TextView(this).apply {
            text = if (Palette.isDark) "Night Background Colour" else "Day Background Colour"
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 7))
        })
        val bgRow = UiKit.rowContainer(this, 6, 10)
        Palette.activeBgOptions.forEachIndexed { idx, style ->
            val selected = (style.id == Palette.activeBgId)
            val btnBg = if (selected) Palette.BLUE else Palette.BG
            val btnTxt = if (selected) Palette.TEXT_LIGHT else Palette.TEXT_DARK
            val btnBorder = if (selected) Palette.BLUE else Palette.BORDER
            val bgBtn = UiKit.rippleButton(
                this,
                if (selected) "✓ ${style.label}" else style.label,
                btnBg, btnTxt, btnBorder,
                radiusDp = 6, padH = 6, padV = 9, textSp = 11f
            ) {
                if (Palette.activeBgId != style.id) {
                    if (Palette.isDark) {
                        Palette.saveAndApply(applicationContext, nightBgId = style.id)
                    } else {
                        Palette.saveAndApply(applicationContext, dayBgId = style.id)
                    }
                    recreate()
                }
            }
            UiKit.addRowWeightedWrap(bgRow, bgBtn, 1f, if (idx > 0) 6 else 0)
        }
        themeCard.addView(bgRow)

        // 3. 6 Flat Automotive Accent Colours
        themeCard.addView(TextView(this).apply {
            text = "App Accent Colour"
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 7))
        })
        val swatchRow1 = UiKit.rowContainer(this, 6, 6)
        val swatchRow2 = UiKit.rowContainer(this, 6, 2)
        Palette.ACCENTS.forEachIndexed { idx, acc ->
            val selected = (acc.id == Palette.currentAccentId)
            val labelText = if (selected) "✓ ${acc.label}" else acc.label
            val swBtn = UiKit.rippleButton(
                this,
                labelText,
                acc.primary,
                Palette.TEXT_LIGHT,
                if (selected) Palette.TEXT_DARK else Color.TRANSPARENT,
                radiusDp = 6,
                padH = 6,
                padV = 9,
                textSp = 11f
            ) {
                if (Palette.currentAccentId != acc.id) {
                    Palette.saveAndApply(applicationContext, accentId = acc.id)
                    recreate()
                }
            }
            val targetRow = if (idx < 3) swatchRow1 else swatchRow2
            UiKit.addRowWeightedWrap(targetRow, swBtn, 1f, if (idx % 3 > 0) 6 else 0)
        }
        themeCard.addView(swatchRow1)
        themeCard.addView(swatchRow2)
        col.addView(themeCard)

        // ZERO-TIMEOUT BACKGROUND AUTO-CONNECT & CAR-ON AUTO-WAKE
        col.addView(UiKit.sectionHeader(this, "Background Auto-Wake & Auto-Connect").first)
        val swCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.flatBox(this@MainActivity, Palette.SURFACE, Palette.BORDER, 1, 8)
            setPadding(UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        val initSnap = obdClient.getSnapshot()
        swAutoWakeCar = SwitchCompat(this).apply {
            text = "Auto-Wake & Record Trip When Car Turns ON"
            setTextColor(Palette.TEXT_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            isChecked = initSnap.autoWakeOnCar
            UiKit.styleSwitch(this)
            setOnCheckedChangeListener { _, checked -> obdClient.setAutoWakeOnCar(checked) }
        }
        swAutoReconn = SwitchCompat(this).apply {
            text = "Endless Auto-Connect (Never Timeout on Key OFF)"
            setTextColor(Palette.TEXT_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            isChecked = initSnap.autoReconnect
            setPadding(0, UiKit.dp(this@MainActivity, 8), 0, 0)
            UiKit.styleSwitch(this)
            setOnCheckedChangeListener { _, checked -> obdClient.setAutoReconnect(checked) }
        }
        swAutoLaunch = SwitchCompat(this).apply {
            text = "Auto-Connect Last ELM327 When App Opens"
            setTextColor(Palette.TEXT_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            isChecked = initSnap.autoConnectLaunch
            setPadding(0, UiKit.dp(this@MainActivity, 8), 0, 0)
            UiKit.styleSwitch(this)
            setOnCheckedChangeListener { _, checked -> obdClient.setAutoConnectOnLaunch(checked) }
        }
        swAutoWakePower = SwitchCompat(this).apply {
            text = "Also Wake When Car USB Charger Plugs In"
            setTextColor(Palette.TEXT_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            isChecked = initSnap.autoWakeOnPower
            setPadding(0, UiKit.dp(this@MainActivity, 8), 0, 0)
            UiKit.styleSwitch(this)
            setOnCheckedChangeListener { _, checked -> obdClient.setAutoWakeOnPower(checked) }
        }
        swCard.addView(swAutoWakeCar)
        swCard.addView(swAutoWakePower)
        swCard.addView(swAutoReconn)
        swCard.addView(swAutoLaunch)
        col.addView(swCard)

        triggerDevCard = ToneCard(this, "Car-ON Bluetooth Wake Trigger (Stereo / ELM327)", 13.5f).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        triggerDevCard.addView(UiKit.rippleButton(this, "Select Car Bluetooth Trigger", Palette.BLUE, padV = 8, textSp = 11.5f) {
            showTriggerDevicePicker()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 8)
            }
        })
        col.addView(triggerDevCard)

        battCard = ToneCard(this, "Android Background Keep-Alive (Battery)", 14f).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        battBtn = UiKit.rippleButton(this, "Allow Unrestricted Background", Palette.BLUE, padV = 9) {
            openBatteryOptimizationSettings()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = UiKit.dp(this@MainActivity, 8)
            }
        }
        battCard.addView(battBtn)
        col.addView(battCard)

        col.addView(UiKit.sectionHeader(this, "Adapter & Fast CAN Speed Telemetry").first)
        val t1 = UiKit.rowContainer(this, 8, 8)
        setLatCard = ToneCard(this, "Poll Latency")
        setDropCard = ToneCard(this, "Drops / Recoveries")
        UiKit.addWeighted(t1, setLatCard, 1f, 0); UiKit.addWeighted(t1, setDropCard, 1f, 8)
        col.addView(t1)

        val t2 = UiKit.rowContainer(this, 8, 8)
        setChipCard = ToneCard(this, "Adapter Chip", 13f, monoValue = true)
        setProtoCard = ToneCard(this, "OBD Protocol", 13f, monoValue = true)
        UiKit.addWeighted(t2, setChipCard, 1f, 0); UiKit.addWeighted(t2, setProtoCard, 1f, 8)
        col.addView(t2)

        return sv
    }

    private fun buildBottomNav(): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.SURFACE)
        }
        wrap.addView(View(this).apply {
            setBackgroundColor(Palette.BORDER)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(this@MainActivity, 1))
        })
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(UiKit.dp(this@MainActivity, 2), UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 2), UiKit.dp(this@MainActivity, 6))
        }
        val items = listOf(
            "Dashboard" to R.drawable.ic_nav_dash,
            "Fuel" to R.drawable.ic_nav_fuel,
            "Engine" to R.drawable.ic_nav_engine,
            "DTC & ECU" to R.drawable.ic_nav_dtc,
            "Setup" to R.drawable.ic_nav_setup
        )
        val rippleAttr = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, rippleAttr, true)
        items.forEachIndexed { idx, (label, iconRes) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                if (rippleAttr.resourceId != 0) setBackgroundResource(rippleAttr.resourceId)
                setPadding(UiKit.dp(this@MainActivity, 2), UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 2), UiKit.dp(this@MainActivity, 3))
                setOnClickListener { selectMainTab(idx) }
            }
            val iv = ImageView(this).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(UiKit.dp(this@MainActivity, 22), UiKit.dp(this@MainActivity, 22)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            val tv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = UiKit.dp(this@MainActivity, 3)
                }
            }
            navIcons.add(iv)
            navLabels.add(tv)
            item.addView(iv)
            item.addView(tv)
            UiKit.addRowWeightedWrap(bar, item, 1f, 0)
        }
        wrap.addView(bar)
        return wrap
    }

    private fun selectMainTab(index: Int) {
        activeTab = index
        tabPages.forEachIndexed { i, sv -> sv.visibility = if (i == index) View.VISIBLE else View.GONE }
        navIcons.forEachIndexed { i, iv ->
            val color = if (i == index) Palette.BLUE else Palette.TEXT_SUB
            iv.imageTintList = ColorStateList.valueOf(color)
            navLabels[i].setTextColor(color)
        }
        if (uiActive) renderSnapshot(obdClient.getSnapshot())
    }

    private fun selectEngineSubTab(index: Int) {
        activeEngineSubTab = index
        engineSubPanels.forEachIndexed { i, p -> p.visibility = if (i == index) View.VISIBLE else View.GONE }
        engineSubBtns.forEachIndexed { i, btn ->
            val active = (i == index)
            UiKit.updateButtonBg(
                btn,
                if (active) Palette.BLUE else Palette.SURFACE,
                if (active) Palette.BLUE else Palette.BORDER
            )
            btn.setTextColor(if (active) Palette.TEXT_LIGHT else Palette.TEXT_DARK)
        }
        if (uiActive) renderSnapshot(obdClient.getSnapshot())
    }

    // ==================== DIALOGS & ACTIONS ====================
    private fun dismissActiveDialog() {
        try { activeDialog?.dismiss() } catch (_: Exception) {}
        activeDialog = null
    }

    private fun openVehiclePicker(allowCancel: Boolean) {
        val list = catalog.ifEmpty { VehicleCatalog.load(applicationContext).also { catalog = it } }
        dismissActiveDialog()
        activeDialog = VehiclePickerDialog.show(
            context = this,
            catalog = list,
            currentVehicle = obdClient.getSnapshot().vehicle,
            allowCancel = allowCancel
        ) { chosen ->
            obdClient.selectVehicle(chosen)
            renderSnapshot(obdClient.getSnapshot())
        }
    }

    private fun showFuelSettingsDialog() {
        val snap = obdClient.getSnapshot()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(this@MainActivity, 18), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 18), UiKit.dp(this@MainActivity, 4))
        }
        val unitLbl = snap.vehicle?.fuelUnit ?: "L"
        val etPrice = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(Palette.TEXT_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiKit.flatBox(this@MainActivity, Palette.BG, Palette.BORDER, 1, 6)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8))
            setText(String.format(Locale.US, "%.2f", snap.fuelPriceInr))
        }
        val etCal = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setTextColor(Palette.TEXT_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiKit.flatBox(this@MainActivity, Palette.BG, Palette.BORDER, 1, 6)
            setPadding(UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 8))
            setText(String.format(Locale.US, "%.2f", snap.fuelCalFactor))
        }
        box.addView(TextView(this).apply {
            text = "Fuel Price (₹ per $unitLbl)"
            setTextColor(Palette.TEXT_MUTED)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 4))
        })
        box.addView(etPrice)
        box.addView(TextView(this).apply {
            text = "Calibration Factor (0.50 – 2.00, default 1.00)"
            setTextColor(Palette.TEXT_MUTED)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, UiKit.dp(this@MainActivity, 12), 0, UiKit.dp(this@MainActivity, 4))
        })
        box.addView(etCal)

        dismissActiveDialog()
        activeDialog = AlertDialog.Builder(this, Palette.dialogThemeRes)
            .setTitle("Fuel & Economy Settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val rawP = etPrice.text.toString().trim().replace(',', '.')
                val rawC = etCal.text.toString().trim().replace(',', '.')
                val p = rawP.toDoubleOrNull()
                val c = rawC.toDoubleOrNull()
                if (p == null || p !in 10.0..500.0 || c == null || c !in 0.50..2.00) {
                    Toast.makeText(this, "Enter valid Price (₹10–₹500) & Calibration (0.50–2.00)", Toast.LENGTH_LONG).show()
                }
                obdClient.updateFuelConfig(p ?: snap.fuelPriceInr, c ?: snap.fuelCalFactor)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showClearDtcConfirm() {
        val snap = obdClient.getSnapshot()
        if (!snap.connected) {
            Toast.makeText(this, "Connect to ELM327 with ignition ON first", Toast.LENGTH_SHORT).show()
            return
        }
        val runningWarn = if ((snap.rpm ?: 0) > 300) {
            "WARNING: Engine is currently running (${snap.rpm} RPM)! Turn engine OFF (Key ON, Engine OFF) before clearing.\n\n"
        } else ""
        dismissActiveDialog()
        activeDialog = AlertDialog.Builder(this, Palette.dialogThemeRes)
            .setTitle("Clear Fault Codes (Mode 04)?")
            .setMessage("${runningWarn}SAFETY CHECK:\n1. Park the vehicle safely.\n2. Switch Ignition ON, Engine OFF (KOEO).\n\nSend Mode 04 clear command to the ECU now?")
            .setPositiveButton("Clear DTCs") { _, _ -> obdClient.clearDtcsAsync("CLEAR_DTCS") }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showThemeColorDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(this@MainActivity, 16), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 16), UiKit.dp(this@MainActivity, 8))
        }
        box.addView(TextView(this).apply {
            text = "Day / Night Mode"
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 6))
        })
        val mRow = UiKit.rowContainer(this, 6, 10)
        UiKit.addRowWeightedWrap(mRow, UiKit.rippleButton(
            this,
            if (!Palette.isDark) "✓ Day (White & Blue)" else "Day (White & Blue)",
            if (!Palette.isDark) Palette.BLUE else Palette.BG,
            if (!Palette.isDark) Palette.TEXT_LIGHT else Palette.TEXT_DARK,
            if (!Palette.isDark) Palette.BLUE else Palette.BORDER,
            radiusDp = 6, padH = 6, padV = 10, textSp = 11f
        ) {
            dismissActiveDialog()
            if (Palette.isDark) {
                Palette.saveAndApply(applicationContext, darkMode = false)
                recreate()
            }
        }, 1f, 0)
        UiKit.addRowWeightedWrap(mRow, UiKit.rippleButton(
            this,
            if (Palette.isDark) "✓ Night (Deep Blue)" else "Night (Deep Blue)",
            if (Palette.isDark) Palette.BLUE else Palette.BG,
            if (Palette.isDark) Palette.TEXT_LIGHT else Palette.TEXT_DARK,
            if (Palette.isDark) Palette.BLUE else Palette.BORDER,
            radiusDp = 6, padH = 6, padV = 10, textSp = 11f
        ) {
            dismissActiveDialog()
            if (!Palette.isDark) {
                Palette.saveAndApply(applicationContext, darkMode = true)
                recreate()
            }
        }, 1f, 6)
        box.addView(mRow)

        box.addView(TextView(this).apply {
            text = if (Palette.isDark) "Night Background Colour" else "Day Background Colour"
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 6))
        })
        val bRow = UiKit.rowContainer(this, 6, 10)
        Palette.activeBgOptions.forEachIndexed { idx, style ->
            val sel = style.id == Palette.activeBgId
            UiKit.addRowWeightedWrap(bRow, UiKit.rippleButton(
                this,
                if (sel) "✓ ${style.label}" else style.label,
                if (sel) Palette.BLUE else Palette.BG,
                if (sel) Palette.TEXT_LIGHT else Palette.TEXT_DARK,
                if (sel) Palette.BLUE else Palette.BORDER,
                radiusDp = 6, padH = 5, padV = 9, textSp = 10.5f
            ) {
                dismissActiveDialog()
                if (Palette.activeBgId != style.id) {
                    if (Palette.isDark) Palette.saveAndApply(applicationContext, nightBgId = style.id)
                    else Palette.saveAndApply(applicationContext, dayBgId = style.id)
                    recreate()
                }
            }, 1f, if (idx > 0) 6 else 0)
        }
        box.addView(bRow)

        box.addView(TextView(this).apply {
            text = "Accent Colour"
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, UiKit.dp(this@MainActivity, 6))
        })
        val r1 = UiKit.rowContainer(this, 6, 6)
        val r2 = UiKit.rowContainer(this, 6, 4)
        Palette.ACCENTS.forEachIndexed { idx, acc ->
            val sel = acc.id == Palette.currentAccentId
            val btn = UiKit.rippleButton(
                this,
                if (sel) "✓ ${acc.label}" else acc.label,
                acc.primary,
                Palette.TEXT_LIGHT,
                if (sel) Palette.TEXT_LIGHT else Color.TRANSPARENT,
                radiusDp = 6,
                padH = 6,
                padV = 10,
                textSp = 11f
            ) {
                dismissActiveDialog()
                if (Palette.currentAccentId != acc.id) {
                    Palette.saveAndApply(applicationContext, accentId = acc.id)
                    recreate()
                }
            }
            UiKit.addRowWeightedWrap(if (idx < 3) r1 else r2, btn, 1f, if (idx % 3 > 0) 6 else 0)
        }
        box.addView(r1)
        box.addView(r2)

        dismissActiveDialog()
        activeDialog = AlertDialog.Builder(this, Palette.dialogThemeRes)
            .setTitle("Day / Night & Theme Colour")
            .setView(box)
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showTriggerDevicePicker() {
        if (!hasBluetoothPermissions()) {
            ensureRequiredPermissions()
            return
        }
        if (!obdClient.isBluetoothEnabled()) {
            requestEnableBluetooth(autoConnectWhenEnabled = false)
            return
        }
        val devices = obdClient.getPairedDevices(true)
        val labels = mutableListOf("Auto-Detect Car Stereo / ELM327 (Recommended)")
        devices.forEach { labels.add("${it.name} (${it.address})") }
        dismissActiveDialog()
        activeDialog = AlertDialog.Builder(this, Palette.dialogThemeRes)
            .setTitle("Select Car Bluetooth Wake Trigger")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    obdClient.setTriggerDevice("", "")
                } else {
                    devices.getOrNull(which - 1)?.let { d ->
                        obdClient.setTriggerDevice(d.address, d.name)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun shareReport() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "eScanner Pro V1.0 — Diagnostic Report")
            putExtra(Intent.EXTRA_TEXT, obdClient.buildTextReport())
        }
        try {
            startActivity(Intent.createChooser(intent, "Share Diagnostic Report"))
        } catch (_: Exception) {
            copyReport()
            Toast.makeText(this, "No share app found — report copied to clipboard", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyReport() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("eScanner Pro V1.0 Report", obdClient.buildTextReport()))
        Toast.makeText(this, "Diagnostic report copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    @SuppressLint("MissingPermission")
    private fun requestEnableBluetooth(autoConnectWhenEnabled: Boolean = false) {
        pendingConnectAfterBtEnable = autoConnectWhenEnabled
        try {
            btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (_: Exception) {
            pendingConnectAfterBtEnable = false
            Toast.makeText(this, "Turn ON Bluetooth first to connect to ELM327", Toast.LENGTH_LONG).show()
            try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Exception) {}
        }
    }

    private fun startObdConnection(demo: Boolean) {
        if (!obdClient.hasSelectedVehicle()) {
            Toast.makeText(this, "Select your Car or Bike first", Toast.LENGTH_SHORT).show()
            openVehiclePicker(allowCancel = false)
            return
        }
        if (!demo && !hasBluetoothPermissions()) {
            ensureRequiredPermissions()
            return
        }
        if (!demo && !obdClient.isBluetoothEnabled()) {
            requestEnableBluetooth(autoConnectWhenEnabled = true)
            return
        }
        val selected = pairedDevices.getOrNull(devSpinner.selectedItemPosition)?.address ?: obdClient.getLastSavedMac()
        if (!demo && selected.isBlank()) {
            Toast.makeText(this, "Pair your ELM327 in Android Bluetooth Settings first", Toast.LENGTH_LONG).show()
            try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Exception) {}
            return
        }
        obdClient.connectAsync(selected, demo)
        if (!demo) ObdForegroundService.start(applicationContext)
        else ObdForegroundService.stop(applicationContext)
    }

    private fun refreshPairedDevices() {
        val currentSelectionMac = pairedDevices.getOrNull(devSpinner.selectedItemPosition)?.address ?: ""
        val hasPerm = hasBluetoothPermissions()
        val btOn = obdClient.isBluetoothEnabled()
        val fresh = obdClient.getPairedDevices(hasPerm)
        val placeholder = when {
            !hasPerm -> "Allow Bluetooth permission first"
            !btOn -> "Turn ON Bluetooth to list ELM327"
            else -> "Pair ELM327 in Android Bluetooth first"
        }
        if (fresh == pairedDevices && devSpinner.adapter != null && (fresh.isNotEmpty() || placeholder == lastSpinnerPlaceholder)) return
        pairedDevices = fresh
        lastSpinnerPlaceholder = placeholder
        val labels = if (pairedDevices.isEmpty()) {
            listOf(placeholder)
        } else {
            pairedDevices.map { it.toString() }
        }
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = super.getView(position, convertView, parent) as TextView
                tv.setTextColor(Palette.TEXT_LIGHT)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                tv.isSingleLine = true
                tv.ellipsize = TextUtils.TruncateAt.END
                tv.gravity = Gravity.CENTER_VERTICAL
                tv.setPadding(UiKit.dp(context, 10), 0, UiKit.dp(context, 32), 0)
                return tv
            }
            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = super.getDropDownView(position, convertView, parent) as TextView
                tv.setTextColor(Palette.TEXT_DARK)
                tv.setBackgroundColor(Palette.SURFACE)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                tv.setPadding(UiKit.dp(context, 12), UiKit.dp(context, 10), UiKit.dp(context, 12), UiKit.dp(context, 10))
                return tv
            }
        }
        devSpinner.adapter = adapter
        val targetMac = currentSelectionMac.ifBlank { obdClient.getLastSavedMac() }
        val matchIdx = pairedDevices.indexOfFirst { it.address.equals(targetMac, ignoreCase = true) }
        if (matchIdx >= 0) devSpinner.setSelection(matchIdx)
    }

    // ==================== DIRECT NATIVE SNAPSHOT RENDERER ====================
    private fun fmt1(v: Double?, suffix: String = ""): String =
        if (v == null) "--" else String.format(Locale.US, "%.1f%s", v, suffix)

    private fun fmt2(v: Double?, suffix: String = ""): String =
        if (v == null) "--" else String.format(Locale.US, "%.2f%s", v, suffix)

    private fun ensureCylinderCards(count: Int) {
        if (renderedCylCount == count) return
        renderedCylCount = count
        cylContainer.removeAllViews()
        cylCards.clear()
        var row: LinearLayout? = null
        for (c in 1..count) {
            if (c % 2 == 1) {
                row = UiKit.rowContainer(this, 8, 8)
                cylContainer.addView(row)
            }
            val card = ToneCard(this, "Cylinder $c Injector", 17f)
            cylCards.add(card)
            UiKit.addWeighted(row!!, card, 1f, if (c % 2 == 0) 8 else 0)
        }
        if (count % 2 == 1 && row != null) {
            // Balance odd cylinder count (1 or 3 cylinders) cleanly
            UiKit.addWeighted(row, View(this), 1f, 8)
        }
    }

    private fun renderSnapshot(s: UiSnapshot) {
        if (s.version == lastRenderedVersion && activeTab == lastRenderedTab && activeEngineSubTab == lastRenderedSubTab) return
        lastRenderedVersion = s.version
        lastRenderedTab = activeTab
        lastRenderedSubTab = activeEngineSubTab
        val v = s.vehicle
        if (v == null) {
            if (!firstPickerShown && !waitingForPermResult) {
                firstPickerShown = true
                openVehiclePicker(allowCancel = false)
            }
            return
        }

        if (s.lastMac.isNotBlank() && s.lastMac != lastSyncedMac) {
            lastSyncedMac = s.lastMac
            val idx = pairedDevices.indexOfFirst { it.address.equals(s.lastMac, ignoreCase = true) }
            if (idx >= 0) devSpinner.setSelection(idx)
        }

        // Apply layout changes only when vehicle actually changes
        if (lastAppliedVehId != v.id) {
            lastAppliedVehId = v.id
            UiKit.setTextIfChanged(vehHeaderTxt, "${v.brand} ${v.model} • ${v.cylinders}-Cyl ${v.fuel}")
            chipAc.visibility = if (v.hasAc) View.VISIBLE else View.GONE
            (chipElec.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                val wantMargin = if (v.hasAc) UiKit.dp(this, 6) else 0
                if (lp.marginStart != wantMargin) {
                    lp.marginStart = wantMargin
                    chipElec.layoutParams = lp
                }
            }
            fmAcCard.visibility = if (v.hasAc) View.VISIBLE else View.GONE
            gFourth.configure(
                if (v.isDieselOrGdi) "Common Rail" else "Engine Load",
                if (v.isDieselOrGdi) "BAR RAIL" else "% LOAD"
            )
            ovFourthCard.setTitle(if (v.isTurbo) "Turbo Boost" else "Throttle (TPS)")
            engBoostCard.setTitle(if (v.isTurbo) "Turbo Boost (Rel)" else "Manifold (MAP)")
            engEgrOrTimCard.setTitle(if (v.isDiesel) "Commanded EGR" else "Ignition Timing")
            engO2OrRunCard.setTitle(if (v.isDiesel) "Engine Runtime" else "O2 Sensor (B1S1)")
            injDieselWrap.visibility = if (v.isDiesel) View.VISIBLE else View.GONE
            injPetrolWrap.visibility = if (v.isDiesel) View.GONE else View.VISIBLE
            injFordTdciRow.visibility = if (v.isFordTdci) View.VISIBLE else View.GONE
            injMisfCard.setTitle(if (v.isFordMode22) "PCM Misfire Flag" else "Commanded EGR (012C)")
            mode22ProbeWrap.visibility = if (v.isFordMode22) View.VISIBLE else View.GONE
            hvFordWrap.visibility = if (v.isFordMode22) View.VISIBLE else View.GONE
            elVrefCard.visibility = if (v.isFordMode22) View.VISIBLE else View.GONE
            UiKit.setTextIfChanged(
                injInfoBanner,
                "${v.brand} ${v.model} (${v.engine}) — ${v.cylinders}-Cyl ${v.fuel} (${v.injection}) • ${v.connector}"
            )
            UiKit.setTextIfChanged(cylHeaderSub, "Firing Order: ${v.firingOrder}")
            setupVehCard.setTitle(if (v.isBike) "TWO-WHEELER (BS6 / OBD2)" else "PASSENGER CAR (OBD-II)")
            setupVehCard.update(
                "${v.brand} ${v.model} (${v.years})",
                "${v.engine} • ${v.cylinders}-Cyl • ${v.fuel}\n${v.connector} • ${v.protocol}",
                CardTone.INFO
            )
        }

        // Status badge + Banners
        val (bTxt, bColor) = when (s.connectionState) {
            "CONNECTED" -> (if (s.demoMode) "DEMO" else "LIVE") to Palette.OK
            "ECU_STANDBY" -> "KEY OFF" to Palette.WARN
            "BT_STANDBY" -> "STANDBY" to Palette.WARN
            "CONNECTING" -> "LINKING" to Palette.WARN
            else -> "OFFLINE" to Palette.CRIT
        }
        if (s.connected != keepScreenOnActive) {
            keepScreenOnActive = s.connected
            if (s.connected) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        UiKit.setTextIfChanged(statusBadge, bTxt)
        UiKit.updatePillBg(statusBadge, bColor)
        val (connLabel, connBg) = when (s.connectionState) {
            "CONNECTING" -> "Connecting..." to Palette.WARN
            "CONNECTED" -> (if (s.demoMode) "Connect ELM327" else "Reconnect") to Palette.BLUE
            "ECU_STANDBY", "BT_STANDBY" -> "Connect Now" to Palette.BLUE
            else -> "Connect ELM327" to Palette.BLUE
        }
        UiKit.setTextIfChanged(connBtn, connLabel)
        UiKit.updateButtonBg(connBtn, connBg)
        connBtn.isEnabled = (s.connectionState != "CONNECTING")

        if (!s.lastError.isNullOrBlank() && s.connectionState == "OFFLINE") {
            UiKit.setTextIfChanged(errBanner, s.lastError)
            errBanner.visibility = View.VISIBLE
        } else errBanner.visibility = View.GONE

        if (s.connectionState == "ECU_STANDBY" || s.connectionState == "BT_STANDBY") {
            val txt = if (s.connectionState == "ECU_STANDBY")
                "Ignition OFF — ELM327 linked in standby. Auto-resumes on engine start."
            else
                "Car out of range / Key OFF — Auto-connect standby active (checks: ${s.standbyAttempts})."
            UiKit.setTextIfChanged(standbyBannerTxt, txt)
            standbyBanner.visibility = View.VISIBLE
        } else standbyBanner.visibility = View.GONE

        if (!s.statusMessage.isNullOrBlank() && s.connectionState != "ECU_STANDBY" && s.connectionState != "BT_STANDBY") {
            UiKit.setTextIfChanged(msgBanner, s.statusMessage)
            msgBanner.visibility = View.VISIBLE
        } else msgBanner.visibility = View.GONE

        // Update only the currently visible tab for maximum frame speed & battery life!
        when (activeTab) {
            0 -> renderDashboardTab(s, v)
            1 -> renderFuelTab(s, v)
            2 -> renderEngineTab(s, v)
            3 -> renderDtcEcuTab(s)
            4 -> renderSetupTab(s)
        }
    }

    private fun renderDashboardTab(s: UiSnapshot, v: VehicleProfile) {
        val syncText = if (s.connected && s.pollLatencyMs > 0L) {
            val hz = (1000.0 / s.pollLatencyMs.coerceAtLeast(1L)).coerceAtMost(99.9)
            String.format(Locale.US, "Live: %dms (%.0f Hz) • %s", s.pollLatencyMs, hz, s.timestamp ?: "--")
        } else "Updated: ${s.timestamp ?: "--"}"
        UiKit.setTextIfChanged(dashTsTxt, syncText)

        val dtcCnt = s.dtcs.size
        chipEng.update(
            if (!s.connected) "--" else if (s.milOn) "MIL ON" else if (dtcCnt > 0) "$dtcCnt DTC" else "ALL CLEAR",
            if (!s.connected) CardTone.NEUTRAL else if (s.milOn) CardTone.CRIT else if (dtcCnt > 0) CardTone.WARN else CardTone.OK
        )
        val cylFault = s.cylinders.any { it.status == "FAULT" }
        val injWarn = if (v.isDiesel) ((s.railRippleBar ?: 0.0) > 25.0) else (s.fuelTrimTone == CardTone.WARN || s.fuelTrimTone == CardTone.CRIT)
        chipInj.update(
            if (!s.connected) "--" else if (cylFault) "FAULT" else if (injWarn) "CHECK" else "HEALTHY",
            if (!s.connected) CardTone.NEUTRAL else if (cylFault) CardTone.CRIT else if (injWarn) CardTone.WARN else CardTone.OK
        )
        val fanErr = s.fanLowMismatch || s.fanHighMismatch
        chipCool.update(
            if (!s.connected) "--" else if (fanErr) "FAN ERR" else if (s.coolantC != null) "${s.coolantC}°C" else "--",
            if (!s.connected) CardTone.NEUTRAL else if (fanErr || s.thermalTone == CardTone.CRIT) CardTone.CRIT else if (s.thermalTone == CardTone.WARN) CardTone.WARN else CardTone.OK
        )
        chipAc.update(
            if (!s.connected) "--" else if (s.acRunningNow) "ON" else "OFF",
            if (!s.connected) CardTone.NEUTRAL else if (s.fordAcHeadPressure == "HIGH/OPEN") CardTone.WARN else CardTone.OK
        )
        chipElec.update(
            if (!s.connected) "--" else fmt1(s.voltageNum, "V"),
            if (!s.connected) CardTone.NEUTRAL else s.chargingTone
        )

        val maxR = v.maxRpm.toDouble()
        gRpm.setReading(
            s.rpm?.toDouble(), 0.0, maxR,
            s.rpm?.toString() ?: "--",
            if ((s.rpm ?: 0) > maxR * 0.8) Palette.CRIT else Palette.BLUE
        )
        gSpd.setReading(
            s.speedKmh, 0.0, 160.0,
            s.speedKmh?.toInt()?.toString() ?: "--",
            Palette.BLUE
        )
        val ectColor = when (s.thermalTone) {
            CardTone.CRIT -> Palette.CRIT
            CardTone.WARN -> Palette.WARN
            CardTone.INFO -> Palette.BLUE
            else -> Palette.OK
        }
        val ectMax = if (v.isBike) 125.0 else 115.0
        gEct.setReading(s.coolantC?.toDouble(), 30.0, ectMax, s.coolantC?.toString() ?: "--", ectColor)

        if (v.isDieselOrGdi) {
            gFourth.setReading(
                s.fuelRailBar, 0.0, if (v.isDiesel) 1400.0 else 200.0,
                s.fuelRailBar?.toInt()?.toString() ?: "--",
                Palette.BLUE
            )
        } else {
            gFourth.setReading(
                s.engineLoadPct, 0.0, 100.0,
                s.engineLoadPct?.toInt()?.toString() ?: "--",
                Palette.BLUE
            )
        }

        ovKmlCard.update(fmt1(s.instKml, " km/${v.fuelUnit}"), "Running Avg: ${fmt1(s.avgKml, " km/${v.fuelUnit}")}", CardTone.OK)
        ovDistCard.update(fmt2(s.distanceKm, " km"), "Burned: ${fmt2(s.fuelBurnedLiters)} ${v.fuelUnit} • ₹${fmt2(s.costInr)}", CardTone.INFO)
        ovVoltCard.update(fmt2(s.voltageNum, " V"), s.chargingState, s.chargingTone)
        if (v.isTurbo) {
            ovFourthCard.update(fmt2(s.boostBar, " bar"), "Load: ${fmt1(s.engineLoadPct, "%")}")
        } else {
            ovFourthCard.update(fmt1(s.throttlePct, "%"), "Load: ${fmt1(s.engineLoadPct, "%")}")
        }
    }

    private fun renderFuelTab(s: UiSnapshot, v: VehicleProfile) {
        val (fmPillTxt, fmPillCol) = when {
            s.demoMode -> "DEMO (NOT SAVED)" to Palette.WARN
            s.connected -> "AUTO-SAVING LIVE" to Palette.OK
            else -> "SAVED (STANDBY)" to Palette.SLATE_BTN
        }
        UiKit.setTextIfChanged(fmAutoPill, fmPillTxt)
        UiKit.updatePillBg(fmAutoPill, fmPillCol)
        UiKit.setTextIfChanged(fmMetaTxt, "Since ${s.fuelStartTime} • Saved ${s.fuelLastSave} • Drives: ${s.runsCount}")

        fmInstCard.update(fmt1(s.instKml, " km/${v.fuelUnit}"), "Burn Rate: ${fmt2(s.fuelRateLh, " ${v.fuelUnit}/h")}", CardTone.OK)
        fmAvgCard.update(fmt1(s.avgKml, " km/${v.fuelUnit}"), "Peak Coolant: ${if (s.maxCoolant > 0.0) fmt1(s.maxCoolant, "°C") else "--"}", CardTone.INFO)
        fmDistCard.update(fmt2(s.distanceKm, " km"), "Avg/Max: ${s.avgSpeed.toInt()} / ${s.maxSpeed.toInt()} km/h")
        fmBurnCard.update(fmt2(s.fuelBurnedLiters, " ${v.fuelUnit}"), "Move ${fmt1(s.movingSec / 60.0)}m • Idle ${fmt1(s.idleSec / 60.0)}m")
        fmCostCard.update("₹${fmt2(s.costInr)}", "₹${fmt2(s.costPerKm)}/km (@ ₹${fmt1(s.fuelPriceInr)})")
        fmAcCard.update(
            "${fmt1(s.acRunSec / 60.0)} min",
            "${fmt1(s.acPct)}% of run • ${fmt2(s.acDistanceKm)} km (${if (s.acSourceMode == "ECU_AUTO") "ECU" else "Manual"})"
        )

        val showManualAc = v.hasAc && s.acSourceMode != "ECU_AUTO"
        fmAcToggleBtn.visibility = if (showManualAc) View.VISIBLE else View.GONE
        lastManualAcState = s.manualAcToggle
        if (showManualAc) {
            UiKit.setTextIfChanged(
                fmAcToggleBtn,
                if (lastManualAcState) "A/C ON (Tracking) — Tap to Turn OFF" else "A/C OFF — Tap When Cabin A/C Is ON"
            )
            UiKit.updateButtonBg(fmAcToggleBtn, if (lastManualAcState) Palette.OK else Palette.SLATE_BTN)
        }

        fmChart.setChart(
            "Instant Fuel Economy (km/${v.fuelUnit})",
            listOf(SparklineChartView.Series("km/${v.fuelUnit}", Palette.OK, s.fuelHist, 0f, if (v.isBike) 95f else 45f)), s.version
        )

        val histSig = s.fuelHistory.joinToString("|") { it.id }
        if (histSig != lastFuelHistSig) {
            lastFuelHistSig = histSig
            UiKit.setTextIfChanged(fmHistHdrTxt, "ARCHIVED TRIPS (${s.fuelHistory.size})")
            fmHistContainer.removeAllViews()
            if (s.fuelHistory.isEmpty()) {
                fmHistContainer.addView(ToneCard(this, "Archive", 13f).apply {
                    update("No archived trips yet", "Your active meter auto-saves continuously until you tap Reset Meter.")
                })
            } else {
                for (r in s.fuelHistory) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiKit.accentCardDrawable(this@MainActivity, Palette.SURFACE, Palette.BORDER, Palette.BLUE, 8)
                        setPadding(UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 9), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 9))
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = UiKit.dp(this@MainActivity, 6)
                        }
                    }
                    val infoCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    infoCol.addView(TextView(this).apply {
                        text = "${r.resetDate}  •  ${r.vehicle}"
                        setTextColor(Palette.TEXT_MUTED)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    infoCol.addView(TextView(this).apply {
                        text = "${fmt2(r.distanceKm)} km  •  ${fmt1(r.avgKml)} km/${r.fuelUnit}  •  ₹${fmt2(r.costInr)}"
                        setTextColor(Palette.TEXT_DARK)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        typeface = Typeface.DEFAULT_BOLD
                        fontFeatureSettings = "tnum"
                        setPadding(0, UiKit.dp(this@MainActivity, 2), 0, 0)
                    })
                    infoCol.addView(TextView(this).apply {
                        text = "Burned: ${fmt2(r.fuelLiters)} ${r.fuelUnit}  •  A/C: ${fmt1(r.acMin)}m (${fmt1(r.acPct)}%)  •  Drives: ${r.runs}"
                        setTextColor(Palette.TEXT_SUB)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setPadding(0, UiKit.dp(this@MainActivity, 2), 0, 0)
                    })
                    val delBtn = UiKit.rippleButton(
                        this, "Delete", Palette.CRIT_BG, Palette.CRIT_TEXT, Palette.CRIT_BORDER,
                        radiusDp = 6, padH = 9, padV = 6, textSp = 10.5f
                    ) {
                        dismissActiveDialog()
                        activeDialog = AlertDialog.Builder(this, Palette.dialogThemeRes)
                            .setTitle("Delete Archived Trip?")
                            .setMessage("Delete trip from ${r.resetDate} (${fmt2(r.distanceKm)} km, ${r.vehicle})?")
                            .setPositiveButton("Delete") { _, _ -> obdClient.deleteFuelHistoryRecord(r.id) }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginStart = UiKit.dp(this@MainActivity, 8)
                        }
                    }
                    card.addView(infoCol)
                    card.addView(delBtn)
                    fmHistContainer.addView(card)
                }
            }
        }
    }

    private fun renderEngineTab(s: UiSnapshot, v: VehicleProfile) {
        when (activeEngineSubTab) {
            0 -> {
                engRpmCard.update(s.rpm?.let { "$it rpm" } ?: "--")
                engSpdCard.update(s.speedKmh?.let { "${it.toInt()} km/h" } ?: "--")
                engLoadCard.update(fmt1(s.engineLoadPct, "%"))
                engThrCard.update(fmt1(s.throttlePct, "%"))
                if (v.isTurbo) {
                    engBoostCard.update(fmt2(s.boostBar, " bar"), "MAP ${s.mapKpa ?: "--"} / Baro ${s.baroKpa ?: "--"} kPa")
                } else {
                    engBoostCard.update(s.mapKpa?.let { "$it kPa" } ?: "--", "Baro ${s.baroKpa ?: "--"} kPa")
                }
                engMafCard.update(fmt2(s.mafGs, " g/s"))
                engIatCard.update(s.intakeTempC?.let { "$it °C" } ?: "--")
                if (v.isDiesel) {
                    engEgrOrTimCard.update(fmt1(s.egrCmdPct, "%"))
                    engO2OrRunCard.update(s.runtimeSec?.let { "${fmt1(it / 60.0)} min" } ?: "--")
                } else {
                    engEgrOrTimCard.update(fmt1(s.timingDeg, "°"))
                    engO2OrRunCard.update(fmt2(s.o2V, " V"), "Runtime: ${s.runtimeSec?.let { fmt1(it / 60.0, "m") } ?: "--"}")
                }
                engFuelRateCard.update(fmt2(s.fuelRateLh, " ${v.fuelUnit}/h"))
                engChart.setChart(
                    "Live RPM & Engine Load",
                    listOf(
                        SparklineChartView.Series("RPM", Palette.BLUE, s.rpmHist, 0f, v.maxRpm.toFloat()),
                        SparklineChartView.Series("Load %", Palette.OK, s.loadHist, 0f, 100f)
                    ), s.version
                )
            }
            1 -> {
                ensureCylinderCards(s.cylinders.size.coerceIn(1, 6))
                s.cylinders.forEachIndexed { idx, cyl ->
                    val tone = when (cyl.status) {
                        "FAULT" -> CardTone.CRIT
                        "WARNING" -> CardTone.WARN
                        "OK" -> CardTone.OK
                        else -> CardTone.NEUTRAL
                    }
                    val dtcText = if (cyl.dtcs.isEmpty()) "No active DTC" else "DTC: ${cyl.dtcs.joinToString(", ")}"
                    cylCards.getOrNull(idx)?.update(cyl.status, dtcText, tone)
                }

                val smoothLim = if (v.isBike) 75 else 45
                val warnLim = if (v.isBike) 130 else 90
                val jitTone = when {
                    s.idleRpmJitter == null -> CardTone.NEUTRAL
                    s.idleRpmJitter > warnLim -> CardTone.CRIT
                    s.idleRpmJitter > smoothLim -> CardTone.WARN
                    else -> CardTone.OK
                }
                if (v.isDiesel) {
                    injRailCard.update(fmt1(s.fuelRailBar, " bar"), s.railStatus)
                    val ripTone = when {
                        s.railRippleBar == null -> CardTone.NEUTRAL
                        s.railRippleBar > 35.0 -> CardTone.CRIT
                        s.railRippleBar > 20.0 -> CardTone.WARN
                        else -> CardTone.OK
                    }
                    injRippleCard.update(fmt1(s.railRippleBar, " bar"), "Steady idle < 20 bar", ripTone)
                    injJitterDCard.update(s.idleRpmJitter?.let { "$it rpm" } ?: "--", s.idleSmoothness, jitTone)
                    if (v.isFordMode22) {
                        injMisfCard.update(s.fordMisfireFlag ?: "--", "Ford Mode 221102")
                    } else {
                        injMisfCard.update(fmt1(s.egrCmdPct, "%"), "Standard OBD-II EGR")
                    }
                    if (v.isFordTdci) {
                        injFipwCard.update(fmt2(s.fipwMs, " ms"), "Warm idle: 0.6–1.0 ms")
                        injMfdCard.update(fmt2(s.mfdMg, " mg"), "Fuel Temp: ${s.fuelTempC?.let { "$it°C" } ?: "--"}")
                    }
                    injRailChart.setChart(
                        "Fuel Rail Pressure Stability (bar)",
                        listOf(SparklineChartView.Series("Rail bar", Palette.BLUE, s.railHist)), s.version
                    )
                } else {
                    injTrimCard.update(s.fuelTrimStatus, "Healthy STFT/LTFT: ±7.5%", s.fuelTrimTone)
                    injStftCard.update(fmt1(s.stftPct, "%"), "Short-Term correction")
                    injLtftCard.update(fmt1(s.ltftPct, "%"), "Learned baseline")
                    injO2Card.update(fmt2(s.o2V, " V"), "0.1–0.9V warm")
                    injTimCard.update(fmt1(s.timingDeg, "°"), "Spark advance BTDC")
                    injJitterPCard.update(s.idleRpmJitter?.let { "$it rpm" } ?: "--", s.idleSmoothness, jitTone)
                    injTrimChart.setChart(
                        "STFT & LTFT Fuel Trim (%)",
                        listOf(
                            SparklineChartView.Series("STFT %", Palette.BLUE, s.stftHist, -25f, 25f),
                            SparklineChartView.Series("LTFT %", Palette.OK, s.ltftHist, -25f, 25f)
                        ), s.version
                    )
                }

                if (v.isFordMode22) {
                    UiKit.setTextIfChanged(
                        probeStatusTxt,
                        if (s.probeRunning) "Probing 28 Mode 22 PIDs..." else "Last probe: ${s.probeLastRun ?: "--"}"
                    )
                    val pSig = "${s.probeFound.size}|${s.probeLastRun}"
                    if (pSig != lastProbeSig) {
                        lastProbeSig = pSig
                        probeListContainer.removeAllViews()
                        if (s.probeFound.isEmpty()) {
                            probeListContainer.addView(ToneCard(this, "Probe Results", 12.5f).apply {
                                update("Tap Probe 28 Mode 22 PIDs while idling", null)
                            })
                        } else {
                            for (p in s.probeFound) {
                                probeListContainer.addView(ToneCard(this, "${p.pid}  —  ${p.label}", 13f, monoValue = true).apply {
                                    update(p.rawHex, null, CardTone.INFO)
                                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                                        bottomMargin = UiKit.dp(this@MainActivity, 6)
                                    }
                                })
                            }
                        }
                    }
                }
            }
            2 -> {
                fanMismatchBanner.visibility = if (s.fanLowMismatch || s.fanHighMismatch) View.VISIBLE else View.GONE
                hvTempCard.update(s.coolantC?.let { "$it °C" } ?: "--", s.thermalZone, s.thermalTone)
                val tempSpan = if (v.isBike) 85.0 else 70.0
                val barPct = if (s.coolantC != null) (((s.coolantC - 40) / tempSpan) * 100.0).toInt().coerceIn(0, 100) else 0
                hvTempBar.progress = barPct
                val barCol = when (s.thermalTone) {
                    CardTone.CRIT -> Palette.CRIT
                    CardTone.WARN -> Palette.WARN
                    CardTone.INFO -> Palette.BLUE
                    else -> Palette.OK
                }
                if (barCol != lastTempBarColor) { lastTempBarColor = barCol; hvTempBar.progressTintList = ColorStateList.valueOf(barCol) }

                if (v.isFordMode22) {
                    hvFanLoCard.update(
                        "${s.fordFanLowCmd ?: "--"} / ${s.fordFanLowActual ?: "--"}",
                        "Radiator fan resistor",
                        if (s.fanLowMismatch) CardTone.CRIT else if (s.fordFanLowActual == "ON") CardTone.OK else CardTone.NEUTRAL
                    )
                    hvFanHiCard.update(
                        "${s.fordFanHighCmd ?: "--"} / ${s.fordFanHighActual ?: "--"}",
                        "Direct high-speed relay",
                        if (s.fanHighMismatch) CardTone.CRIT else if (s.fordFanHighActual == "ON") CardTone.OK else CardTone.NEUTRAL
                    )
                    hvAcSwCard.update(s.fordAcSwitch ?: "--", "WOT Cutout: ${s.fordAcWotCutout ?: "--"}")
                    hvAcHpCard.update(s.fordAcHeadPressure ?: "--", "ECT ${fmt2(s.fordEctV, "V")} • IAT ${fmt2(s.fordIatV, "V")}")
                }
                hvChart.setChart(
                    "Engine Coolant Temperature (°C)",
                    listOf(SparklineChartView.Series("Temp °C", Palette.WARN, s.ectHist, 40f, if (v.isBike) 125f else 115f)), s.version
                )

                elStateCard.update(s.chargingState, "OFF: 12.5–12.8V • Running: 13.4–14.6V", s.chargingTone)
                elEcuVCard.update(fmt2(s.ecuVoltage, " V"), if (s.fordVpwrV != null) "PCM VPWR: ${fmt2(s.fordVpwrV, " V")}" else null)
                elAdapVCard.update(s.adapterVoltage ?: "--")
                elMinMaxCard.update("${fmt2(s.voltMinSession)} / ${fmt2(s.voltMaxSession)} V", "Session Min / Max")
                val vrefTone = when {
                    s.fordVrefV == null -> CardTone.NEUTRAL
                    s.fordVrefV in 4.85..5.15 -> CardTone.OK
                    else -> CardTone.CRIT
                }
                elVrefCard.update(fmt2(s.fordVrefV, " V"), "Spec: 4.85–5.15V", vrefTone)
                elChart.setChart(
                    "System Voltage (V)",
                    listOf(SparklineChartView.Series("Volts", Palette.OK, s.voltHist, 11f, 15.5f)), s.version
                )
            }
        }
    }

    private fun renderDtcEcuTab(s: UiSnapshot) {
        UiKit.setTextIfChanged(dtcLastScanTxt, "Last scan: ${s.lastHealthScan ?: "--"}")
        dtcMilCard.update(if (s.milOn) "MIL ON" else "MIL OFF", null, if (s.milOn) CardTone.CRIT else CardTone.OK)
        dtcCountCard.update(s.dtcCount.toString(), "${s.dtcs.size} decoded code(s)")
        dtcDistMilCard.update(s.distMilKm?.let { "$it km" } ?: "--")
        dtcDistClrCard.update(s.distClrKm?.let { "$it km" } ?: "--")

        val dtcSig = s.dtcs.joinToString("|") { "${it.category}:${it.code}" }
        if (dtcSig != lastDtcSig) {
            lastDtcSig = dtcSig
            dtcListContainer.removeAllViews()
            if (s.dtcs.isEmpty()) {
                dtcListContainer.addView(ToneCard(this, "Fault Status", 14f).apply {
                    update("No Diagnostic Trouble Codes Detected", "All powertrain checks clear.", CardTone.OK)
                })
            } else {
                for (d in s.dtcs) {
                    val tone = if (d.category.startsWith("Stored")) CardTone.CRIT else CardTone.WARN
                    dtcListContainer.addView(ToneCard(this, d.category, 15f, monoValue = true).apply {
                        update(d.code, d.desc, tone)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = UiKit.dp(this@MainActivity, 6)
                        }
                    })
                }
            }
        }

        freezeFrameCard.update(s.freezeFrameText)
        ecuVinCard.update(s.vin ?: "Unavailable")
        ecuHeadersCard.update(s.ecuHeaders.joinToString(", ").ifBlank { "--" })
        ecuCalCard.update(s.calId ?: "Unavailable")
        UiKit.setTextIfChanged(ecuPidsTxt, s.supportedPids01.joinToString(", ").ifBlank { "None reported yet." })
        UiKit.setTextIfChanged(ecuM22Txt, s.rawMode22Text)
        UiKit.setTextIfChanged(ecuTraceTxt, s.rawTraceText)
    }

    private fun renderSetupTab(s: UiSnapshot) {
        swAutoWakePower.isEnabled = s.autoWakeOnCar
        swAutoWakePower.alpha = if (s.autoWakeOnCar) 1f else 0.45f
        val trigTitle = if (s.triggerMac.isBlank()) "Auto-Detect Car / ELM327" else "${s.triggerName.ifBlank { s.triggerMac }}"
        triggerDevCard.update(
            trigTitle,
            if (s.autoWakeOnCar) "Wakes background service & starts recording trip when car links via Bluetooth."
            else "Auto-Wake is OFF. Turn ON switch above for hands-free trip recording.",
            if (s.autoWakeOnCar) CardTone.OK else CardTone.NEUTRAL
        )
        val hzStr = if (s.connected && s.pollLatencyMs > 0L) {
            String.format(Locale.US, "%.1f Hz", (1000.0 / s.pollLatencyMs.coerceAtLeast(1L)).coerceAtMost(99.9))
        } else "--"
        setLatCard.update(
            "${s.pollLatencyMs} ms",
            "$hzStr • Polls: ${s.totalPolls} • ${if (s.fastCanMode) "Fast CAN" else "Standard"}",
            if (s.connected && s.pollLatencyMs < 250) CardTone.OK else CardTone.NEUTRAL
        )
        setDropCard.update("${s.dropCount} / ${s.reconnectCount}", "Auto-Skipped PIDs: ${s.skippedPids}")
        setChipCard.update(s.adapterVersion ?: "--")
        setProtoCard.update(s.adapterProtocol ?: "--")
    }

    // ==================== PERMISSIONS & LIFECYCLE ====================
    private fun tryAutoConnectOnLaunch() {
        if (hasBluetoothPermissions() && obdClient.isBluetoothEnabled() && obdClient.shouldAutoConnectOnLaunch()) {
            val savedMac = obdClient.getLastSavedMac()
            if (savedMac.isNotBlank()) {
                obdClient.connectAsync(savedMac, demo = false)
                ObdForegroundService.start(applicationContext)
            }
        }
    }

    private fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    private fun ensureRequiredPermissions(): Boolean {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                needed.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), REQ_PERMS)
            return true
        }
        return false
    }

    private fun showBluetoothPermissionSettingsDialog() {
        dismissActiveDialog()
        activeDialog = AlertDialog.Builder(this, Palette.dialogThemeRes)
            .setTitle("Bluetooth Permission Required")
            .setMessage("eScanner Pro needs Nearby Devices (Bluetooth) permission to list paired ELM327 adapters and connect to your vehicle. Open App Settings to enable it.")
            .setPositiveButton("Open App Settings") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    })
                } catch (_: Exception) {
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS) {
            waitingForPermResult = false
            refreshPairedDevices()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !hasBluetoothPermissions() &&
                !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.BLUETOOTH_CONNECT)
            ) {
                showBluetoothPermissionSettingsDialog()
            } else if (!obdClient.hasSelectedVehicle() && !firstPickerShown) {
                firstPickerShown = true
                openVehiclePicker(allowCancel = false)
            } else {
                tryAutoConnectOnLaunch()
            }
        }
    }

    private fun checkIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun refreshBatteryOptimizationCard() {
        val ok = checkIgnoringBatteryOptimizations()
        if (ok) {
            battCard.update("UNRESTRICTED — Protected", "Android will not sleep background auto-connect.", CardTone.OK)
            UiKit.setTextIfChanged(battBtn, "Background Keep-Alive Protected")
            UiKit.updateButtonBg(battBtn, Palette.OK)
        } else {
            battCard.update("OPTIMIZED — Tap Below", "Set to Unrestricted so auto-connect never times out in background.", CardTone.WARN)
            UiKit.setTextIfChanged(battBtn, "Allow Unrestricted Background")
            UiKit.updateButtonBg(battBtn, Palette.BLUE)
        }
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationSettings() {
        try {
            if (!checkIgnoringBatteryOptimizations()) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } else {
                Toast.makeText(this, "Already set to Unrestricted!", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Open Settings -> Apps -> eScanner Pro -> Battery -> Unrestricted", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!btUiReceiverRegistered) {
            val f = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            }
            try {
                ContextCompat.registerReceiver(this, btUiReceiver, f, ContextCompat.RECEIVER_EXPORTED)
                btUiReceiverRegistered = true
            } catch (_: Exception) {
            }
        }
    }

    override fun onResume() {
        super.onResume()
        uiActive = true
        obdClient.setOnStateChangedListener { scheduleInstantRender() }
        obdClient.nudgeReconnectNow("Checking car ignition...")
        refreshPairedDevices()
        refreshBatteryOptimizationCard()
        uiHandler.removeCallbacks(refreshRunnable)
        uiHandler.post(refreshRunnable)
    }

    override fun onPause() {
        uiActive = false
        obdClient.setOnStateChangedListener(null)
        renderScheduled.set(false)
        uiHandler.removeCallbacks(instantRenderRunnable)
        uiHandler.removeCallbacks(refreshRunnable)
        obdClient.flushFuelMeterNow()
        super.onPause()
    }

    override fun onStop() {
        if (btUiReceiverRegistered) {
            try { unregisterReceiver(btUiReceiver) } catch (_: Exception) {}
            btUiReceiverRegistered = false
        }
        obdClient.flushFuelMeterNow()
        super.onStop()
    }

    override fun onDestroy() {
        uiActive = false
        obdClient.setOnStateChangedListener(null)
        renderScheduled.set(false)
        uiHandler.removeCallbacks(instantRenderRunnable)
        uiHandler.removeCallbacks(refreshRunnable)
        dismissActiveDialog()
        obdClient.flushFuelMeterNow()
        super.onDestroy()
    }
}
