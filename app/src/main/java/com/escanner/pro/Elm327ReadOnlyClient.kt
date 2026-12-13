package com.escanner.pro

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin

class Elm327ReadOnlyClient(private val context: Context) {

    private data class CmdResult(
        val lines: List<String>,
        val gotPrompt: Boolean,
        val gotAnyData: Boolean
    )

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val PREFS_NAME = "escanner_pro_v1_prefs"
        private const val KEY_SELECTED_VEHICLE = "selected_vehicle_json"
        private const val KEY_FUEL_METER = "auto_fuel_meter_json"
        private const val KEY_FUEL_HISTORY = "fuel_history_json"
        private const val KEY_FUEL_PRICE = "fuel_price_inr"
        private const val KEY_CAL_FACTOR = "fuel_cal_factor"
        private const val KEY_AUTO_RECONNECT = "auto_reconnect"
        private const val KEY_AUTO_CONNECT_LAUNCH = "auto_connect_launch"
        private const val KEY_LAST_MAC = "last_connected_mac"
        private const val KEY_LAST_DEV_NAME = "last_connected_name"
        private const val KEY_SOCKET_MODE = "preferred_socket_mode"
        private const val KEY_MONITORING_ENABLED = "bg_monitoring_enabled"
        private const val KEY_AUTO_WAKE_CAR = "auto_wake_on_car_bt"
        private const val KEY_AUTO_WAKE_POWER = "auto_wake_on_power"
        private const val KEY_TRIGGER_MAC = "car_trigger_mac"
        private const val KEY_TRIGGER_NAME = "car_trigger_name"
        private const val KEY_LAST_PROTO_NUM = "last_obd_proto_num"
        private const val MAX_CHART_PTS = 60

        // Strict read-only allowlist (only '04' allowed via confirmed clearDtcs)
        private val READ_ONLY_PREFIXES = listOf("AT", "01", "02", "03", "07", "09", "0A", "22")
        private val BLOCKED_PREFIXES = listOf("04", "10", "11", "27", "2E", "2F", "31", "3B")
        private val CORE_HEARTBEAT_PIDS = setOf("010C", "010D", "0104")

        private val TIME_FMT = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss", Locale.US) }
        private val DATETIME_FMT = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
        private val HEX_CLEAN_RE = Regex("[^0-9A-F]")
        private val ISOTP_PREFIX_RE = Regex("^[0-9A-F]:")
        private val ISOTP_LEN_RE = Regex("^[0-9A-F]{3}$")
        private val VOLT_NUM_RE = Regex("([0-9]+\\.[0-9]+|[0-9]+)")
        private val LITER_RE = Regex("([0-9]+\\.[0-9]+)\\s*L", RegexOption.IGNORE_CASE)
        private val CC_RE = Regex("([0-9]{2,4})\\s*cc", RegexOption.IGNORE_CASE)

        private val DTC_LOOKUP = mapOf(
            "P0087" to "Fuel Rail/System Pressure Too Low",
            "P0088" to "Fuel Rail/System Pressure Too High",
            "P0089" to "Fuel Pressure Regulator 1 Performance",
            "P0101" to "Mass Air Flow (MAF) Circuit Range/Performance",
            "P0105" to "Manifold Absolute Pressure (MAP) Circuit Malfunction",
            "P0107" to "MAP Sensor Circuit Low Input",
            "P0108" to "MAP Sensor Circuit High Input",
            "P0113" to "Intake Air Temperature (IAT) Sensor Circuit High",
            "P0115" to "Engine Coolant Temperature (ECT) Sensor Circuit",
            "P0118" to "Engine Coolant Temperature (ECT) Sensor Circuit High",
            "P0120" to "Throttle Position Sensor (TPS) Circuit Malfunction",
            "P0122" to "Throttle Position Sensor (TPS) Circuit Low",
            "P0123" to "Throttle Position Sensor (TPS) Circuit High",
            "P0130" to "O2 Sensor Circuit (Bank 1 Sensor 1)",
            "P0131" to "O2 Sensor Circuit Low Voltage (B1S1)",
            "P0132" to "O2 Sensor Circuit High Voltage (B1S1)",
            "P0135" to "O2 Sensor Heater Circuit (Bank 1 Sensor 1)",
            "P0141" to "O2 Sensor Heater Circuit (Bank 1 Sensor 2)",
            "P0171" to "System Too Lean (Bank 1)",
            "P0172" to "System Too Rich (Bank 1)",
            "P0180" to "Fuel Temperature Sensor A Circuit",
            "P0182" to "Fuel Temperature Sensor A Circuit Low",
            "P0183" to "Fuel Temperature Sensor A Circuit High",
            "P0184" to "Fuel Temperature Sensor A Circuit Intermittent",
            "P0190" to "Fuel Rail Pressure Sensor Circuit",
            "P0192" to "Fuel Rail Pressure Sensor Circuit Low",
            "P0193" to "Fuel Rail Pressure Sensor Circuit High",
            "P0200" to "Injector Circuit/Open (General)",
            "P0201" to "Injector Circuit/Open - Cylinder 1",
            "P0202" to "Injector Circuit/Open - Cylinder 2",
            "P0203" to "Injector Circuit/Open - Cylinder 3",
            "P0204" to "Injector Circuit/Open - Cylinder 4",
            "P0205" to "Injector Circuit/Open - Cylinder 5",
            "P0206" to "Injector Circuit/Open - Cylinder 6",
            "P0234" to "Turbocharger Overboost Condition",
            "P0261" to "Cylinder 1 Injector Circuit Low",
            "P0262" to "Cylinder 1 Injector Circuit High",
            "P0263" to "Cylinder 1 Contribution/Balance Fault",
            "P0264" to "Cylinder 2 Injector Circuit Low",
            "P0265" to "Cylinder 2 Injector Circuit High",
            "P0266" to "Cylinder 2 Contribution/Balance Fault",
            "P0267" to "Cylinder 3 Injector Circuit Low",
            "P0268" to "Cylinder 3 Injector Circuit High",
            "P0269" to "Cylinder 3 Contribution/Balance Fault",
            "P0270" to "Cylinder 4 Injector Circuit Low",
            "P0271" to "Cylinder 4 Injector Circuit High",
            "P0272" to "Cylinder 4 Contribution/Balance Fault",
            "P0273" to "Cylinder 5 Injector Circuit Low",
            "P0274" to "Cylinder 5 Injector Circuit High",
            "P0275" to "Cylinder 5 Contribution/Balance Fault",
            "P0276" to "Cylinder 6 Injector Circuit Low",
            "P0277" to "Cylinder 6 Injector Circuit High",
            "P0278" to "Cylinder 6 Contribution/Balance Fault",
            "P0299" to "Turbocharger Underboost Condition",
            "P0300" to "Random/Multiple Cylinder Misfire Detected",
            "P0301" to "Cylinder 1 Misfire Detected",
            "P0302" to "Cylinder 2 Misfire Detected",
            "P0303" to "Cylinder 3 Misfire Detected",
            "P0304" to "Cylinder 4 Misfire Detected",
            "P0305" to "Cylinder 5 Misfire Detected",
            "P0306" to "Cylinder 6 Misfire Detected",
            "P0335" to "Crankshaft Position Sensor A Circuit",
            "P0340" to "Camshaft Position Sensor A Circuit",
            "P0351" to "Ignition Coil A Primary/Secondary Circuit",
            "P0352" to "Ignition Coil B Primary/Secondary Circuit",
            "P0353" to "Ignition Coil C Primary/Secondary Circuit",
            "P0354" to "Ignition Coil D Primary/Secondary Circuit",
            "P0380" to "Glow Plug/Heater Circuit A",
            "P0401" to "EGR Flow Insufficient Detected",
            "P0404" to "EGR Control Circuit Range/Performance",
            "P0420" to "Catalyst System Efficiency Below Threshold (Bank 1)",
            "P0480" to "Cooling Fan 1 Control Circuit (Low Speed / Resistor)",
            "P0481" to "Cooling Fan 2 Control Circuit (High Speed)",
            "P0500" to "Vehicle Speed Sensor (VSS) Malfunction",
            "P0505" to "Idle Control System Malfunction",
            "P0530" to "A/C Refrigerant Pressure Sensor Circuit",
            "P0532" to "A/C Refrigerant Pressure Sensor Circuit Low",
            "P0533" to "A/C Refrigerant Pressure Sensor Circuit High",
            "P0562" to "System Voltage Low",
            "P0563" to "System Voltage High",
            "P0645" to "A/C Clutch Relay Control Circuit",
            "P1201" to "Ford: Injector Circuit Open/Shorted - Cylinder 1",
            "P1202" to "Ford: Injector Circuit Open/Shorted - Cylinder 2",
            "P1203" to "Ford: Injector Circuit Open/Shorted - Cylinder 3",
            "P1204" to "Ford: Injector Circuit Open/Shorted - Cylinder 4",
            "P2002" to "Diesel Particulate Filter (DPF) Efficiency Below Threshold",
            "P2452" to "DPF Pressure Sensor A Circuit",
            "P2463" to "DPF Restriction - Soot Accumulation"
        )

        private val CYLINDER_DTC_MAP = mapOf(
            1 to setOf("P0201", "P0261", "P0262", "P0263", "P0301", "P0351", "P1201"),
            2 to setOf("P0202", "P0264", "P0265", "P0266", "P0302", "P0352", "P1202"),
            3 to setOf("P0203", "P0267", "P0268", "P0269", "P0303", "P0353", "P1203"),
            4 to setOf("P0204", "P0270", "P0271", "P0272", "P0304", "P0354", "P1204"),
            5 to setOf("P0205", "P0273", "P0274", "P0275", "P0305"),
            6 to setOf("P0206", "P0276", "P0277", "P0278", "P0306")
        )

        private val INJECTOR_PROBE_CANDIDATES = listOf(
            "221410" to "Fuel Injector Pulse Width (FIPW)",
            "221412" to "Mass Fuel Desired (MFD)",
            "221440" to "Ford Enhanced MAP",
            "221141" to "Fuel Rail Pressure Sensor Input",
            "22114F" to "Fuel Temperature Sensor Input",
            "221150" to "Fuel Temp / Cylinder Sensor Candidate",
            "221127" to "Injector Bank 1 Pulse Width Candidate",
            "221128" to "Injector Bank 2 Pulse Width Candidate",
            "221166" to "Fuel Pressure Regulator / IMV Duty Candidate",
            "2209D4" to "Fuel Rail Pressure Desired Candidate",
            "220311" to "Cylinder 1 Balance Candidate A",
            "220312" to "Cylinder 2 Balance Candidate A",
            "220313" to "Cylinder 3 Balance Candidate A",
            "220314" to "Cylinder 4 Balance Candidate A",
            "2216C1" to "Cylinder 1 Balance Candidate B",
            "2216C2" to "Cylinder 2 Balance Candidate B",
            "2216C3" to "Cylinder 3 Balance Candidate B",
            "2216C4" to "Cylinder 4 Balance Candidate B",
            "220511" to "Cylinder 1 Ratio Candidate C",
            "220512" to "Cylinder 2 Ratio Candidate C",
            "220513" to "Cylinder 3 Ratio Candidate C",
            "220514" to "Cylinder 4 Ratio Candidate C",
            "2211A1" to "Injector 1 Correction Candidate D",
            "2211A2" to "Injector 2 Correction Candidate D",
            "2211A3" to "Injector 3 Correction Candidate D",
            "2211A4" to "Injector 4 Correction Candidate D",
            "22F190" to "UDS VIN",
            "22F188" to "UDS ECU Software / Calibration ID"
        )
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val ioLock = Any()
    private val stateLock = Any()
    private val wakeLock = ReentrantLock()
    private val wakeCond = wakeLock.newCondition()
    private val actionExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "eScannerPro-Action").apply { isDaemon = true }
    }
    private val connectWatchdog = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "eScannerPro-BtWatchdog").apply { isDaemon = true }
    }
    private val connectGen = AtomicInteger(0)
    @Volatile private var onStateChangedListener: (() -> Unit)? = null
    private var stateVersion: Long = 1L
    private var cachedSnapshotVersion: Long = -1L
    private var cachedSnapshot: UiSnapshot? = null
    // Reusable I/O buffers (accessed exclusively under ioLock -> 0 GC allocations per PID!)
    private val ioDrainBuf = ByteArray(256)
    private val ioReadBuf = ByteArray(512)
    private val ioRespSb = StringBuilder(256)

    @Volatile private var pendingConnectSocket: BluetoothSocket? = null
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var inputStream: InputStream? = null
    @Volatile private var outputStream: OutputStream? = null
    @Volatile private var connected = false
    @Volatile private var demoMode = false
    @Volatile private var running = false
    @Volatile private var monitoringRequested = false
    @Volatile private var userRequestedDisconnect = false
    @Volatile private var lastManualStopMonoMs = 0L
    @Volatile private var autoReconnect = true
    @Volatile private var autoConnectOnLaunch = true
    @Volatile private var autoWakeOnCar = true
    @Volatile private var autoWakeOnPower = false
    @Volatile private var connectionState: String = "OFFLINE"
    @Volatile private var pollThread: Thread? = null

    @Volatile private var lastMacAddress: String = ""
    private var lastDeviceName: String = ""
    @Volatile private var triggerMacAddress: String = ""
    private var triggerDeviceName: String = ""
    @Volatile private var lastProtoNum: String = ""
    @Volatile private var preferredSocketMode: Int = 1
    private var adapterVersion: String? = null
    private var adapterProtocol: String? = null
    private var adapterPort: String? = null
    private var lastError: String? = null
    private var statusMessage: String? = null

    @Volatile private var useCanFrameHint = false
    @Volatile private var isCanProtocol = false
    // 0 = untested, 1 = ECU supports single-frame multi-PID (010C0D / 010411), -1 = single-PID fallback
    @Volatile private var canMultiPidRpmSpd: Int = 0
    @Volatile private var canMultiPidLoadThr: Int = 0
    private var elmInAutoSearch = true
    private var ecuStandbyTick = 0
    private var secondaryCursor: Int = 0
    private var slowCursor: Int = 0
    private var fordM22Cursor: Int = 0
    private val unsupportedPids = ConcurrentHashMap.newKeySet<String>()
    private val noDataCounts = ConcurrentHashMap<String, Int>()
    private var pollTick: Int = 0
    private var directFuelRateSupported: Boolean = false
    private var consecutiveAdapterSilent: Int = 0
    private var consecutiveSilentReads: Int = 0

    // Selected Vehicle Profile
    @Volatile private var selectedVehicle: VehicleProfile? = null
    private var vehDisplacementL: Double = 1.2

    // Link diagnostics
    private var pollLatencyMs: Long = 0L
    private var totalPolls: Int = 0
    private var dropCount: Int = 0
    private var reconnectCount: Int = 0
    @Volatile private var standbyAttemptCount: Int = 0
    private var consecutiveEcuNoData: Int = 0
    private val rawTraceLog = ArrayDeque<String>()

    // Idle smoothing windows
    private val rpmWindow = mutableListOf<Int>()
    private val railWindow = mutableListOf<Double>()

    // Native Chart History Ring Buffers (persisted across screen rotation!)
    private val rpmHist = ArrayDeque<Float>()
    private val loadHist = ArrayDeque<Float>()
    private val railHist = ArrayDeque<Float>()
    private val ectHist = ArrayDeque<Float>()
    private val voltHist = ArrayDeque<Float>()
    private val fuelHist = ArrayDeque<Float>()
    private val stftHist = ArrayDeque<Float>()
    private val ltftHist = ArrayDeque<Float>()
    private var lastChartSampleMonoMs: Long = 0L
    private var chartHistVersion: Long = 0L
    private var cachedChartHistVersion: Long = -1L
    private var cRpmHist = FloatArray(0)
    private var cLoadHist = FloatArray(0)
    private var cRailHist = FloatArray(0)
    private var cEctHist = FloatArray(0)
    private var cVoltHist = FloatArray(0)
    private var cFuelHist = FloatArray(0)
    private var cStftHist = FloatArray(0)
    private var cLtftHist = FloatArray(0)

    // Live readings (typed fields — zero boxing/map lookup overhead!)
    private var liveTimestamp: String? = null
    private var liveRpm: Int? = null
    private var liveSpeedKmh: Double? = null
    private var liveCoolantC: Int? = null
    private var liveIntakeTempC: Int? = null
    private var liveEngineLoadPct: Double? = null
    private var liveMapKpa: Int? = null
    private var liveBaroKpa: Int? = null
    private var liveBoostBar: Double? = null
    private var liveMafGs: Double? = null
    private var liveFuelRailBar: Double? = null
    private var liveEgrCmdPct: Double? = null
    private var liveThrottlePct: Double? = null
    private var liveStftPct: Double? = null
    private var liveLtftPct: Double? = null
    private var liveO2V: Double? = null
    private var liveTimingDeg: Double? = null
    private var liveRuntimeSec: Int? = null
    private var liveDistMilKm: Int? = null
    private var liveDistClrKm: Int? = null
    private var liveEcuVoltage: Double? = null
    private var liveAdapterVoltage: String? = null
    private var liveFuelRateLh: Double? = null
    private var liveInstKml: Double = 0.0

    // Ford Mode 22 fields
    private var fordVpwrV: Double? = null
    private var fordVrefV: Double? = null
    private var fordEctV: Double? = null
    private var fordIatV: Double? = null
    private var fordAcSwitch: String? = null
    private var fordAcHeadPressure: String? = null
    private var fordAcWotCutout: String? = null
    private var fordFanLowCmd: String? = null
    private var fordFanLowActual: String? = null
    private var fordFanHighCmd: String? = null
    private var fordFanHighActual: String? = null
    private var fordMisfireFlag: String? = null

    // Electrical & Thermal
    private var voltMinSession: Double? = null
    private var voltMaxSession: Double? = null
    private var chargingState: String = "--"
    private var chargingTone: CardTone = CardTone.NEUTRAL
    private var thermalZone: String = "--"
    private var thermalTone: CardTone = CardTone.NEUTRAL
    private var fanLowMismatch: Boolean = false
    private var fanHighMismatch: Boolean = false

    // Health state
    private var milOn = false
    private var dtcCount = 0
    private var storedDtcs = listOf<Pair<String, String>>()
    private var pendingDtcs = listOf<Pair<String, String>>()
    private var permanentDtcs = listOf<Pair<String, String>>()
    private var freezeFrameText = "No freeze-frame data recorded."
    private var lastHealthScan: String? = null

    // Injectors & Cylinder state
    private val cylStatus = mutableMapOf(
        1 to "UNKNOWN", 2 to "UNKNOWN", 3 to "UNKNOWN",
        4 to "UNKNOWN", 5 to "UNKNOWN", 6 to "UNKNOWN"
    )
    private val cylDtcs = mutableMapOf(
        1 to listOf<String>(), 2 to listOf<String>(), 3 to listOf<String>(),
        4 to listOf<String>(), 5 to listOf<String>(), 6 to listOf<String>()
    )
    private var railStatus = "--"
    private var railRippleBar: Double? = null
    private var idleRpmJitter: Int? = null
    private var idleSmoothness = "--"
    private var fipwMs: Double? = null
    private var mfdMg: Double? = null
    private var fuelTempC: Int? = null
    private var fuelTrimStatus = "--"
    private var fuelTrimTone: CardTone = CardTone.NEUTRAL
    private var probeRunning = false
    private var probeLastRun: String? = null
    private var probeFound = listOf<ProbeEntry>()

    // Hidden ECU data
    private var vin: String? = null
    private var calId: String? = null
    private var supportedPids01 = listOf<String>()
    private var ecuHeaders = listOf<String>()
    private val rawMode22Dump = linkedMapOf<String, String>()

    // Auto-Saving Fuel Meter
    private var fuelMeterStartTime: String = ""
    private var fuelMeterLastSave: String = ""
    private var fuelDistanceKm: Double = 0.0
    private var fuelBurnedLiters: Double = 0.0
    private var fuelTotalRunSec: Double = 0.0
    private var fuelMovingSec: Double = 0.0
    private var fuelIdleSec: Double = 0.0
    private var fuelAcRunSec: Double = 0.0
    private var fuelAcDistanceKm: Double = 0.0
    private var fuelMaxSpeed: Double = 0.0
    private var fuelMaxCoolant: Double = 0.0
    private var fuelSpeedSum: Double = 0.0
    private var fuelSpeedSamples: Int = 0
    private var fuelRunsCount: Int = 0
    private var fuelPriceInr: Double = 98.5
    private var fuelCalFactor: Double = 1.0
    private var manualAcToggle: Boolean = false
    private var acSourceMode: String = "MANUAL"
    private var lastSampleTsMs: Long? = null
    private var lastPersistTsMs: Long = 0L
    private var fuelHistoryCache = listOf<FuelRunRecord>()

    init {
        autoReconnect = prefs.getBoolean(KEY_AUTO_RECONNECT, true)
        autoConnectOnLaunch = prefs.getBoolean(KEY_AUTO_CONNECT_LAUNCH, true)
        autoWakeOnCar = prefs.getBoolean(KEY_AUTO_WAKE_CAR, true)
        autoWakeOnPower = prefs.getBoolean(KEY_AUTO_WAKE_POWER, false)
        lastMacAddress = prefs.getString(KEY_LAST_MAC, "") ?: ""
        lastDeviceName = prefs.getString(KEY_LAST_DEV_NAME, "") ?: ""
        triggerMacAddress = prefs.getString(KEY_TRIGGER_MAC, "") ?: ""
        triggerDeviceName = prefs.getString(KEY_TRIGGER_NAME, "") ?: ""
        lastProtoNum = prefs.getString(KEY_LAST_PROTO_NUM, "") ?: ""
        preferredSocketMode = prefs.getInt(KEY_SOCKET_MODE, 1).coerceIn(0, 4)
        fuelPriceInr = round2(prefs.getFloat(KEY_FUEL_PRICE, 98.5f).toDouble())
        fuelCalFactor = round2(prefs.getFloat(KEY_CAL_FACTOR, 1.0f).toDouble())

        val savedVehRaw = prefs.getString(KEY_SELECTED_VEHICLE, null)
        if (!savedVehRaw.isNullOrBlank()) {
            try {
                applyVehicle(VehicleProfile.fromJson(JSONObject(savedVehRaw)), resetPrice = false)
            } catch (_: Exception) {
            }
        }
        loadFuelMeterFromPrefs()
        fuelHistoryCache = loadFuelHistoryFromPrefs()
    }

    private fun nowTime(): String = TIME_FMT.get()!!.format(Date())
    private fun nowDateTime(): String = DATETIME_FMT.get()!!.format(Date())
    private fun round1(v: Double): Double = round(v * 10.0) / 10.0
    private fun round2(v: Double): Double = round(v * 100.0) / 100.0

    private fun pushRing(dq: ArrayDeque<Float>, v: Float?) {
        if (v == null || v.isNaN() || v.isInfinite()) return
        dq.addLast(v)
        while (dq.size > MAX_CHART_PTS) dq.removeFirst()
    }

    private fun clearAllLiveFields() {
        liveTimestamp = null
        liveRpm = null; liveSpeedKmh = null; liveCoolantC = null; liveIntakeTempC = null
        liveEngineLoadPct = null; liveMapKpa = null; liveBaroKpa = null; liveBoostBar = null
        liveMafGs = null; liveFuelRailBar = null; liveEgrCmdPct = null; liveThrottlePct = null
        liveStftPct = null; liveLtftPct = null; liveO2V = null; liveTimingDeg = null
        liveRuntimeSec = null; liveDistMilKm = null; liveDistClrKm = null
        liveEcuVoltage = null; liveAdapterVoltage = null; liveFuelRateLh = null; liveInstKml = 0.0
        fordVpwrV = null; fordVrefV = null; fordEctV = null; fordIatV = null
        fordAcSwitch = null; fordAcHeadPressure = null; fordAcWotCutout = null
        fordFanLowCmd = null; fordFanLowActual = null; fordFanHighCmd = null; fordFanHighActual = null
        fordMisfireFlag = null
        rpmHist.clear(); loadHist.clear(); railHist.clear(); ectHist.clear()
        voltHist.clear(); fuelHist.clear(); stftHist.clear(); ltftHist.clear()
        lastChartSampleMonoMs = 0L
        chartHistVersion += 1L
        rpmWindow.clear(); railWindow.clear()
        fipwMs = null; mfdMg = null; fuelTempC = null
    }

    fun isMonitoringActive(): Boolean = monitoringRequested && !userRequestedDisconnect && !demoMode
    fun isActivelyConnected(): Boolean = connected && !demoMode && connectionState == "CONNECTED"
    fun getLastSavedMac(): String = lastMacAddress
    fun hasSelectedVehicle(): Boolean = selectedVehicle != null
    fun shouldAutoConnectOnLaunch(): Boolean =
        autoConnectOnLaunch && !monitoringRequested && !running && !userRequestedDisconnect && selectedVehicle != null && lastMacAddress.isNotBlank()

    fun shouldResumeBackgroundMonitoring(): Boolean =
        autoReconnect && !userRequestedDisconnect && prefs.getBoolean(KEY_MONITORING_ENABLED, false) && selectedVehicle != null && lastMacAddress.isNotBlank()

    private fun isInManualStopCooldown(): Boolean =
        userRequestedDisconnect && (SystemClock.elapsedRealtime() - lastManualStopMonoMs) < 30_000L

    fun shouldAutoWakeOnPower(): Boolean =
        autoWakeOnCar && autoWakeOnPower && selectedVehicle != null && lastMacAddress.isNotBlank() && !isInManualStopCooldown()

    fun setAutoWakeOnPower(enabled: Boolean) {
        synchronized(stateLock) {
            autoWakeOnPower = enabled
            prefs.edit().putBoolean(KEY_AUTO_WAKE_POWER, enabled).apply()
            statusMessage = if (enabled) "USB Car Charger wake enabled." else "USB Car Charger wake disabled."
            markDirtyLocked()
        }
    }

    fun shouldWakeForBluetoothDevice(mac: String, name: String): Boolean {
        if (!autoWakeOnCar || selectedVehicle == null || lastMacAddress.isBlank() || isInManualStopCooldown()) return false
        if (mac.isNotBlank() && mac.equals(lastMacAddress, ignoreCase = true)) return true
        if (triggerMacAddress.isNotBlank()) {
            return mac.equals(triggerMacAddress, ignoreCase = true)
        }
        val up = name.uppercase(Locale.US)
        val carKeywords = listOf(
            "OBD", "ELM", "V-LINK", "KONNWEI", "VEEPEAK", "CAR", "AUTO",
            "FORD", "SYNC", "MARUTI", "SUZUKI", "SMARTPLAY", "HYUNDAI",
            "TATA", "MAHINDRA", "HONDA", "TOYOTA", "KIA", "SKODA", "VW",
            "HANDSFREE", "STEREO", "MULTIMEDIA", "BT-AUDIO", "PIONEER", "SONY", "JVC", "KENWOOD"
        )
        return carKeywords.any { up.contains(it) }
    }

    fun setAutoWakeOnCar(enabled: Boolean) {
        synchronized(stateLock) {
            autoWakeOnCar = enabled
            prefs.edit().putBoolean(KEY_AUTO_WAKE_CAR, enabled).apply()
            statusMessage = if (enabled) "Auto-Wake ON: app will wake & record trip when car connects." else "Auto-Wake on car Bluetooth disabled."
            markDirtyLocked()
        }
    }

    fun setTriggerDevice(mac: String, name: String) {
        synchronized(stateLock) {
            triggerMacAddress = mac
            triggerDeviceName = name
            prefs.edit()
                .putString(KEY_TRIGGER_MAC, mac)
                .putString(KEY_TRIGGER_NAME, name)
                .apply()
            statusMessage = if (mac.isBlank()) "Auto-Wake trigger set to Auto-Detect Car / ELM327."
            else "Auto-Wake trigger set to $name."
            markDirtyLocked()
        }
    }

    fun setOnStateChangedListener(listener: (() -> Unit)?) {
        onStateChangedListener = listener
    }

    private fun markDirtyLocked() {
        stateVersion += 1L
        onStateChangedListener?.invoke()
    }

    fun getNotificationSummary(): String {
        synchronized(stateLock) {
            val model = selectedVehicle?.model ?: "Vehicle"
            val avgKml = if (fuelBurnedLiters > 0.01 && fuelDistanceKm > 0.05) round1((fuelDistanceKm / fuelBurnedLiters).coerceIn(0.0, 120.0)) else 0.0
            return when (connectionState) {
                "CONNECTED" -> "LIVE ($model): ${liveRpm ?: "--"}rpm • ${liveCoolantC ?: "--"}°C • Avg ${avgKml}km/${selectedVehicle?.fuelUnit ?: "L"} • ${round1(fuelDistanceKm)}km"
                "ECU_STANDBY" -> "Key OFF Standby ($model) — Waiting for ignition ON..."
                "BT_STANDBY" -> "Auto-Connect Standby — Will reconnect when you start the car"
                "CONNECTING" -> "Connecting to ${lastDeviceName.ifBlank { "ELM327" }}..."
                else -> "Standby — Tap to open eScanner Pro V1.0"
            }
        }
    }

    private fun signalWake() {
        wakeLock.withLock { wakeCond.signalAll() }
    }

    fun nudgeReconnectNow(reason: String? = null) {
        if (!running || userRequestedDisconnect || demoMode) return
        synchronized(stateLock) {
            standbyAttemptCount = 0 // Switch back into rapid-burst reconnect right away!
            if (reason != null && (connectionState == "BT_STANDBY" || connectionState == "ECU_STANDBY")) {
                statusMessage = reason
                markDirtyLocked()
            }
        }
        signalWake()
    }

    fun onBluetoothAdapterDisabled() {
        flushFuelMeterNow()
        if (!running || demoMode) return
        abortPendingConnectSocket()
        closeSocketQuietly()
        synchronized(stateLock) {
            connected = false
            liveRpm = null
            liveSpeedKmh = null
            liveFuelRateLh = 0.0
            liveInstKml = 0.0
            liveEcuVoltage = null
            fordVpwrV = null
            if (autoReconnect && !userRequestedDisconnect) {
                connectionState = "BT_STANDBY"
                lastError = null
                statusMessage = "Bluetooth turned OFF — auto-connect paused until Bluetooth is ON."
            }
            markDirtyLocked()
        }
        signalWake()
    }

    fun onRemoteAclDisconnected(mac: String) {
        flushFuelMeterNow()
        if (!running || demoMode || mac.isBlank()) return
        if (!mac.equals(lastMacAddress, ignoreCase = true)) return
        // Our ELM327 itself lost RF power (car turned OFF / unplugged) — close dead socket immediately!
        if (connectionState == "CONNECTED" || connectionState == "ECU_STANDBY") {
            closeSocketQuietly()
            signalWake()
        }
    }

    private fun sleepInterruptible(ms: Long) {
        if (ms <= 0L) return
        wakeLock.withLock {
            try { wakeCond.await(ms, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        }
    }

    private fun parseEngineDisplacementL(v: VehicleProfile): Double {
        LITER_RE.find(v.engine)?.let {
            return it.groupValues[1].toDoubleOrNull()?.coerceIn(0.6, 5.0) ?: 1.2
        }
        CC_RE.find(v.engine)?.let {
            val cc = it.groupValues[1].toDoubleOrNull() ?: 150.0
            return (cc / 1000.0).coerceIn(0.09, 2.0)
        }
        return if (v.isBike) 0.16 else 1.2
    }

    private fun applyVehicle(v: VehicleProfile, resetPrice: Boolean) {
        selectedVehicle = v
        vehDisplacementL = parseEngineDisplacementL(v)
        acSourceMode = when {
            !v.hasAc -> "NA"
            v.isFordMode22 -> "ECU_AUTO"
            else -> "MANUAL"
        }
        if (!v.hasAc) manualAcToggle = false
        if (resetPrice) {
            fuelPriceInr = v.defaultFuelPrice
            prefs.edit().putFloat(KEY_FUEL_PRICE, fuelPriceInr.toFloat()).apply()
        }
        clearAllLiveFields()
        unsupportedPids.clear()
        noDataCounts.clear()
        rawMode22Dump.clear()
        pollTick = 0
        directFuelRateSupported = false
        canMultiPidRpmSpd = 0
        canMultiPidLoadThr = 0
        secondaryCursor = 0
        slowCursor = 0
        fordM22Cursor = 0
        refreshCylinderFaultMap()
    }

    fun selectVehicle(v: VehicleProfile) {
        synchronized(stateLock) {
            val vehChanged = selectedVehicle?.id != v.id
            applyVehicle(v, resetPrice = vehChanged)
            val ed = prefs.edit().putString(KEY_SELECTED_VEHICLE, v.toJson().toString())
            if (vehChanged) {
                lastProtoNum = ""
                ed.remove(KEY_LAST_PROTO_NUM)
                // Clear previous vehicle's ECU identity, DTCs, probes, and voltage min/max so data never leaks across cars
                milOn = false
                dtcCount = 0
                storedDtcs = emptyList()
                pendingDtcs = emptyList()
                permanentDtcs = emptyList()
                freezeFrameText = "No freeze-frame data recorded."
                lastHealthScan = null
                vin = null
                calId = null
                supportedPids01 = emptyList()
                ecuHeaders = emptyList()
                probeFound = emptyList()
                probeLastRun = null
                voltMinSession = null
                voltMaxSession = null
                updateDerivedDiagnostics()
            }
            ed.apply()
            if (demoMode && connected) {
                adapterPort = "DEMO_${v.brand.uppercase(Locale.US).replace(" ", "_")}"
                vin = if (v.isBike) "ME4KC40DEMO000001" else "MAJ1XXMRJ1A000000"
                calId = "${v.obdProfile}-DEMO-CAL-01"
                supportedPids01 = if (v.isDiesel) {
                    listOf("04", "05", "0B", "0C", "0D", "0F", "10", "11", "1F", "21", "23", "2C", "31", "33", "42")
                } else {
                    listOf("04", "05", "06", "07", "0B", "0C", "0D", "0E", "0F", "10", "11", "14", "1F", "31", "42")
                }
                if (v.isFordTdci) {
                    fipwMs = 0.79; mfdMg = 5.88; fuelTempC = 41
                } else {
                    fipwMs = null; mfdMg = null; fuelTempC = null
                }
            }
            statusMessage = "Saved vehicle: ${v.brand} ${v.model} (${v.cylinders}-Cyl ${v.fuel})"
            markDirtyLocked()
        }
    }

    fun setManualAcState(isOn: Boolean) {
        synchronized(stateLock) {
            if (selectedVehicle?.hasAc == false) {
                manualAcToggle = false
                return
            }
            manualAcToggle = isOn
            if (selectedVehicle?.isFordMode22 != true) acSourceMode = "MANUAL"
            statusMessage = if (isOn) "A/C trip tracker switched ON." else "A/C trip tracker switched OFF."
            markDirtyLocked()
        }
    }

    private fun isAcCurrentlyRunning(): Boolean {
        val v = selectedVehicle ?: return false
        if (!v.hasAc) return false
        if (v.isFordMode22 && (fordAcSwitch == "ON" || fordAcSwitch == "OFF")) {
            acSourceMode = "ECU_AUTO"
            return fordAcSwitch == "ON"
        }
        acSourceMode = "MANUAL"
        return manualAcToggle
    }

    private fun loadFuelMeterFromPrefs() {
        val raw = prefs.getString(KEY_FUEL_METER, null)
        if (raw.isNullOrBlank()) {
            fuelMeterStartTime = nowDateTime()
            fuelMeterLastSave = nowTime()
            return
        }
        try {
            val o = JSONObject(raw)
            fuelMeterStartTime = o.optString("start_time", nowDateTime())
            fuelMeterLastSave = o.optString("last_save", nowTime())
            fuelDistanceKm = o.optDouble("distance_km", 0.0)
            fuelBurnedLiters = o.optDouble("fuel_liters", 0.0)
            fuelTotalRunSec = o.optDouble("total_run_sec", 0.0)
            fuelMovingSec = o.optDouble("moving_sec", 0.0)
            fuelIdleSec = o.optDouble("idle_sec", 0.0)
            fuelAcRunSec = o.optDouble("ac_run_sec", 0.0)
            fuelAcDistanceKm = o.optDouble("ac_distance_km", 0.0)
            fuelMaxSpeed = o.optDouble("max_speed", 0.0)
            fuelMaxCoolant = o.optDouble("max_coolant", 0.0)
            fuelSpeedSum = o.optDouble("speed_sum", 0.0)
            fuelSpeedSamples = o.optInt("speed_samples", 0)
            fuelRunsCount = o.optInt("runs_count", 0)
        } catch (_: Exception) {
            fuelMeterStartTime = nowDateTime()
        }
    }

    fun flushFuelMeterNow() {
        synchronized(stateLock) { persistFuelMeterLocked() }
    }

    private fun persistFuelMeterLocked() {
        if (demoMode) return // Never overwrite real trip odometer with simulated Demo data!
        fuelMeterLastSave = nowTime()
        val o = JSONObject().apply {
            put("start_time", fuelMeterStartTime.ifBlank { nowDateTime() })
            put("last_save", fuelMeterLastSave)
            put("distance_km", fuelDistanceKm)
            put("fuel_liters", fuelBurnedLiters)
            put("total_run_sec", fuelTotalRunSec)
            put("moving_sec", fuelMovingSec)
            put("idle_sec", fuelIdleSec)
            put("ac_run_sec", fuelAcRunSec)
            put("ac_distance_km", fuelAcDistanceKm)
            put("max_speed", fuelMaxSpeed)
            put("max_coolant", fuelMaxCoolant)
            put("speed_sum", fuelSpeedSum)
            put("speed_samples", fuelSpeedSamples)
            put("runs_count", fuelRunsCount)
        }
        prefs.edit().putString(KEY_FUEL_METER, o.toString()).apply()
        lastPersistTsMs = SystemClock.elapsedRealtime()
    }

    private fun loadFuelHistoryFromPrefs(): List<FuelRunRecord> {
        val raw = prefs.getString(KEY_FUEL_HISTORY, "[]") ?: "[]"
        val list = mutableListOf<FuelRunRecord>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val rDate = o.optString("reset_date", "--")
                val rDist = o.optDouble("distance_km", 0.0)
                val rFuel = o.optDouble("fuel_liters", 0.0)
                val rId = o.optString("id", "").ifBlank { "${rDate}_${i}_${rDist}_${rFuel}" }
                list.add(
                    FuelRunRecord(
                        id = rId,
                        vehicle = o.optString("vehicle", "--"),
                        startDate = o.optString("start_date", "--"),
                        resetDate = o.optString("reset_date", "--"),
                        distanceKm = o.optDouble("distance_km", 0.0),
                        fuelLiters = o.optDouble("fuel_liters", 0.0),
                        avgKml = o.optDouble("avg_kml", 0.0),
                        costInr = o.optDouble("cost_inr", 0.0),
                        acMin = o.optDouble("ac_min", 0.0),
                        acPct = o.optDouble("ac_pct", 0.0),
                        runs = o.optInt("runs", 1),
                        fuelUnit = o.optString("fuel_unit", "L")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun saveFuelHistoryLocked(records: List<FuelRunRecord>) {
        fuelHistoryCache = records
        val arr = JSONArray()
        for (r in records) {
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("vehicle", r.vehicle)
                put("start_date", r.startDate)
                put("reset_date", r.resetDate)
                put("distance_km", r.distanceKm)
                put("fuel_liters", r.fuelLiters)
                put("avg_kml", r.avgKml)
                put("cost_inr", r.costInr)
                put("ac_min", r.acMin)
                put("ac_pct", r.acPct)
                put("runs", r.runs)
                put("fuel_unit", r.fuelUnit)
            })
        }
        prefs.edit().putString(KEY_FUEL_HISTORY, arr.toString()).apply()
    }

    fun resetFuelMeter(archivePrevious: Boolean = true) {
        synchronized(stateLock) {
            val v = selectedVehicle
            if (!demoMode && archivePrevious && (fuelDistanceKm >= 0.05 || fuelTotalRunSec >= 15.0)) {
                val avgKml = if (fuelBurnedLiters > 0.01 && fuelDistanceKm > 0.05) round1((fuelDistanceKm / fuelBurnedLiters).coerceIn(0.0, 120.0)) else 0.0
                val costInr = round2(fuelBurnedLiters * fuelPriceInr)
                val acPct = if (fuelTotalRunSec > 1.0 && (v?.hasAc != false)) round1((fuelAcRunSec / fuelTotalRunSec) * 100.0) else 0.0
                val rec = FuelRunRecord(
                    id = "trip_${System.currentTimeMillis()}",
                    vehicle = v?.displayTitle ?: "OBD2 Vehicle",
                    startDate = fuelMeterStartTime.ifBlank { nowDateTime() },
                    resetDate = nowDateTime(),
                    distanceKm = round2(fuelDistanceKm),
                    fuelLiters = round2(fuelBurnedLiters),
                    avgKml = avgKml,
                    costInr = costInr,
                    acMin = round1(fuelAcRunSec / 60.0),
                    acPct = acPct,
                    runs = max(1, fuelRunsCount),
                    fuelUnit = v?.fuelUnit ?: "L"
                )
                saveFuelHistoryLocked((listOf(rec) + fuelHistoryCache).take(100))
            }
            fuelMeterStartTime = nowDateTime()
            fuelDistanceKm = 0.0
            fuelBurnedLiters = 0.0
            fuelTotalRunSec = 0.0
            fuelMovingSec = 0.0
            fuelIdleSec = 0.0
            fuelAcRunSec = 0.0
            fuelAcDistanceKm = 0.0
            fuelMaxSpeed = 0.0
            fuelMaxCoolant = 0.0
            fuelSpeedSum = 0.0
            fuelSpeedSamples = 0
            fuelRunsCount = if (connected) 1 else 0
            lastSampleTsMs = SystemClock.elapsedRealtime()
            persistFuelMeterLocked()
            statusMessage = "Fuel consumption meter reset. Auto-saving fresh data now."
            markDirtyLocked()
        }
    }

    fun deleteFuelHistoryRecord(recordId: String) {
        synchronized(stateLock) {
            val updated = fuelHistoryCache.filterNot { it.id == recordId }
            if (updated.size != fuelHistoryCache.size) {
                saveFuelHistoryLocked(updated)
                statusMessage = "Archived trip deleted."
                markDirtyLocked()
            }
        }
    }

    fun clearFuelHistory() {
        synchronized(stateLock) {
            saveFuelHistoryLocked(emptyList())
            statusMessage = "Saved fuel run archive cleared."
            markDirtyLocked()
        }
    }

    fun updateFuelConfig(price: Double, calFactor: Double) {
        synchronized(stateLock) {
            if (price.isFinite() && price > 0.0) fuelPriceInr = round2(price.coerceIn(10.0, 500.0))
            if (calFactor.isFinite() && calFactor > 0.0) fuelCalFactor = round2(calFactor.coerceIn(0.50, 2.00))
            prefs.edit()
                .putFloat(KEY_FUEL_PRICE, fuelPriceInr.toFloat())
                .putFloat(KEY_CAL_FACTOR, fuelCalFactor.toFloat())
                .apply()
            statusMessage = "Fuel settings saved (₹${round2(fuelPriceInr)} • Cal ${round2(fuelCalFactor)}x)."
            markDirtyLocked()
        }
    }

    private fun appendTrace(cmd: String, resp: List<String>) {
        synchronized(stateLock) {
            val summary = resp.joinToString(" | ").ifBlank { "(no response)" }
            rawTraceLog.addFirst("[${nowTime()}] > $cmd  <=  $summary")
            while (rawTraceLog.size > 40) rawTraceLog.removeLast()
            markDirtyLocked()
        }
    }

    private fun getBluetoothAdapter(): BluetoothAdapter? {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    fun isBluetoothEnabled(): Boolean = getBluetoothAdapter()?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun getPairedDevices(hasPermission: Boolean): List<PairedBtDevice> {
        if (!hasPermission) return emptyList()
        val adapter = getBluetoothAdapter() ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        val devices = try {
            (adapter.bondedDevices?.toList() ?: emptyList()).filter { d ->
                // Classic SPP RFCOMM works on CLASSIC, DUAL-MODE, and UNKNOWN; skip strict BLE-only peripherals
                d.type != BluetoothDevice.DEVICE_TYPE_LE
            }
        } catch (_: Exception) { emptyList() }
        return devices.sortedByDescending { d ->
            val isLast = d.address.equals(lastMacAddress, ignoreCase = true)
            val n = (d.name ?: "").uppercase(Locale.US)
            val isObd = n.contains("OBD") || n.contains("ELM") || n.contains("V-LINK") || n.contains("KONNWEI") || n.contains("CAR")
            (if (isLast) 2 else 0) + (if (isObd) 1 else 0)
        }.map { PairedBtDevice(it.name ?: "Unknown Device", it.address) }
    }

    fun setAutoReconnect(enabled: Boolean) {
        synchronized(stateLock) {
            autoReconnect = enabled
            prefs.edit().putBoolean(KEY_AUTO_RECONNECT, enabled).apply()
            markDirtyLocked()
        }
    }

    fun setAutoConnectOnLaunch(enabled: Boolean) {
        synchronized(stateLock) {
            autoConnectOnLaunch = enabled
            prefs.edit().putBoolean(KEY_AUTO_CONNECT_LAUNCH, enabled).apply()
            markDirtyLocked()
        }
    }

    fun connectAsync(macAddress: String, demo: Boolean) {
        val gen = connectGen.incrementAndGet()
        userRequestedDisconnect = false
        monitoringRequested = !demo
        prefs.edit().putBoolean(KEY_MONITORING_ENABLED, !demo).apply()
        synchronized(stateLock) { markDirtyLocked() }
        running = false
        abortPendingConnectSocket()
        closeSocketQuietly()
        signalWake()
        actionExecutor.execute {
            if (connectGen.get() == gen) connectBlocking(macAddress, demo, gen)
        }
    }

    fun disconnectAsync() {
        connectGen.incrementAndGet()
        userRequestedDisconnect = true
        lastManualStopMonoMs = SystemClock.elapsedRealtime()
        monitoringRequested = false
        prefs.edit().putBoolean(KEY_MONITORING_ENABLED, false).apply()
        synchronized(stateLock) { markDirtyLocked() }
        running = false
        abortPendingConnectSocket()
        closeSocketQuietly()
        signalWake()
        actionExecutor.execute { disconnectBlocking(clearUserFlag = true) }
    }

    fun pauseForServiceTimeout() {
        connectGen.incrementAndGet()
        running = false
        monitoringRequested = false
        abortPendingConnectSocket()
        closeSocketQuietly()
        signalWake()
        actionExecutor.execute { disconnectBlocking(clearUserFlag = false) }
    }

    fun rescanHealthAsync() { actionExecutor.execute { scanHiddenAndHealth() } }
    fun probeInjectorsAsync() { actionExecutor.execute { probeInjectorPids() } }

    fun clearDtcsAsync(confirmToken: String) {
        actionExecutor.execute {
            if (confirmToken != "CLEAR_DTCS") {
                synchronized(stateLock) { statusMessage = "Missing explicit confirmation token."; markDirtyLocked() }
                return@execute
            }
            val msg = clearDtcsBlocking()
            synchronized(stateLock) { statusMessage = msg; markDirtyLocked() }
        }
    }

    fun resetVoltageMinMax() {
        synchronized(stateLock) {
            voltMinSession = null
            voltMaxSession = null
            statusMessage = "Session voltage min/max tracker reset."
            markDirtyLocked()
        }
    }

    fun buildTextReport(): String {
        synchronized(stateLock) {
            val v = selectedVehicle
            val avgKml = if (fuelBurnedLiters > 0.01 && fuelDistanceKm > 0.05) round1((fuelDistanceKm / fuelBurnedLiters).coerceIn(0.0, 120.0)) else 0.0
            val costInr = round2(fuelBurnedLiters * fuelPriceInr)
            val acPct = if (fuelTotalRunSec > 1.0 && (v?.hasAc != false)) round1((fuelAcRunSec / fuelTotalRunSec) * 100.0) else 0.0
            val cylCount = v?.cylinders ?: 4

            val sb = StringBuilder()
            sb.appendLine("=== eScanner Pro V1.0 — DIAGNOSTIC REPORT ===")
            sb.appendLine("Generated: ${nowDateTime()}")
            sb.appendLine("Vehicle: ${v?.displayTitle ?: "OBD2 Vehicle"} | ${v?.engine ?: "--"}")
            sb.appendLine("Config: ${v?.fuel ?: "--"} | $cylCount-Cyl (Firing ${v?.firingOrder ?: "--"}) | ${v?.injection ?: "--"}")
            sb.appendLine("Adapter: ${adapterPort ?: "--"} | ${adapterVersion ?: "--"} | ${adapterProtocol ?: "--"}")
            sb.appendLine("VIN: ${vin ?: "Unavailable"} | CAN ECUs: ${ecuHeaders.joinToString(", ").ifBlank { "--" }}")
            sb.appendLine()
            sb.appendLine("-- ENGINE & INJECTOR HEALTH --")
            sb.appendLine("RPM: ${liveRpm ?: "--"} rpm | Speed: ${liveSpeedKmh ?: "--"} km/h | Load: ${liveEngineLoadPct ?: "--"}%")
            sb.appendLine("Coolant: ${liveCoolantC ?: "--"} C ($thermalZone) | Intake Air: ${liveIntakeTempC ?: "--"} C")
            sb.appendLine("Cylinders ($cylCount): ${(1..cylCount).joinToString(" ") { "C$it=${cylStatus[it]}" }}")
            if (v?.isDieselOrGdi == true) {
                sb.appendLine("Fuel Rail: ${liveFuelRailBar ?: "--"} bar ($railStatus) | Rail Ripple: ${railRippleBar ?: "--"} bar")
            } else {
                sb.appendLine("STFT: ${liveStftPct ?: "--"}% | LTFT: ${liveLtftPct ?: "--"}% ($fuelTrimStatus) | O2: ${liveO2V ?: "--"} V | Timing: ${liveTimingDeg ?: "--"} deg")
            }
            sb.appendLine("Idle RPM Jitter: ${idleRpmJitter ?: "--"} rpm ($idleSmoothness)")
            sb.appendLine()
            sb.appendLine("-- AUTO-SAVING FUEL CONSUMPTION METER --")
            sb.appendLine("Meter Since: $fuelMeterStartTime (Runs: $fuelRunsCount)")
            sb.appendLine("Distance: ${round2(fuelDistanceKm)} km | Fuel Burned: ${round2(fuelBurnedLiters)} ${v?.fuelUnit ?: "L"} | Avg Economy: $avgKml km/${v?.fuelUnit ?: "L"}")
            sb.appendLine("Fuel Cost: Rs. $costInr (@ Rs. ${round2(fuelPriceInr)}/unit)")
            if (v?.hasAc != false) {
                sb.appendLine("A/C Run During Meter: ${round1(fuelAcRunSec / 60.0)} min ($acPct% of run, ${round2(fuelAcDistanceKm)} km)")
            }
            sb.appendLine()
            sb.appendLine("-- ELECTRICAL & CHARGING --")
            sb.appendLine("Voltage: ${parseVoltageNumber() ?: "--"} V (Min ${voltMinSession ?: "--"} V / Max ${voltMaxSession ?: "--"} V) | $chargingState")
            sb.appendLine()
            sb.appendLine("-- DIAGNOSTIC TROUBLE CODES --")
            sb.appendLine("MIL: ${if (milOn) "ON" else "OFF"} | DTC Count: $dtcCount | Last Scan: ${lastHealthScan ?: "--"}")
            if (storedDtcs.isEmpty() && pendingDtcs.isEmpty() && permanentDtcs.isEmpty()) {
                sb.appendLine("No DTCs detected.")
            } else {
                storedDtcs.forEach { sb.appendLine("[STORED] ${it.first}: ${it.second}") }
                pendingDtcs.forEach { sb.appendLine("[PENDING] ${it.first}: ${it.second}") }
                permanentDtcs.forEach { sb.appendLine("[PERMANENT] ${it.first}: ${it.second}") }
            }
            return sb.toString()
        }
    }

    private fun abortPendingConnectSocket() {
        try { pendingConnectSocket?.close() } catch (_: Exception) {}
        pendingConnectSocket = null
    }

    @SuppressLint("MissingPermission")
    private fun createSocketByMode(device: BluetoothDevice, mode: Int): BluetoothSocket {
        return when (mode) {
            1 -> device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
            2 -> {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 1) as BluetoothSocket
            }
            3 -> {
                val m = device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 1) as BluetoothSocket
            }
            4 -> {
                val m = device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 2) as BluetoothSocket
            }
            else -> device.createRfcommSocketToServiceRecord(SPP_UUID)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openReliableSocket(
        adapter: BluetoothAdapter,
        device: BluetoothDevice,
        fastSingleTry: Boolean,
        opGen: Int
    ): BluetoothSocket {
        try { if (adapter.isDiscovering) adapter.cancelDiscovery() } catch (_: Exception) {}
        val order = if (fastSingleTry) listOf(preferredSocketMode) else listOf(preferredSocketMode, 1, 0, 3, 2, 4).distinct()
        val timeoutMs = if (fastSingleTry) 3500L else 4800L
        var lastEx: Exception? = null

        for ((attemptIdx, mode) in order.withIndex()) {
            if (userRequestedDisconnect || connectGen.get() != opGen) throw IOException("Cancelled")
            if (attemptIdx > 0) {
                // Allow Android RFCOMM/L2CAP stack to finish tearing down failed channel before next mode
                try { Thread.sleep(180) } catch (_: InterruptedException) {}
                if (userRequestedDisconnect || connectGen.get() != opGen) throw IOException("Cancelled")
            }
            var candidate: BluetoothSocket? = null
            var watchdog: java.util.concurrent.ScheduledFuture<*>? = null
            val finished = AtomicBoolean(false)
            try {
                candidate = createSocketByMode(device, mode)
                pendingConnectSocket = candidate
                val toClose = candidate
                watchdog = connectWatchdog.schedule({
                    if (finished.compareAndSet(false, true)) {
                        try { toClose.close() } catch (_: Exception) {}
                    }
                }, timeoutMs, TimeUnit.MILLISECONDS)
                candidate.connect()
                if (!finished.compareAndSet(false, true)) {
                    throw IOException("Bluetooth RFCOMM connect timed out")
                }
                watchdog.cancel(false)
                pendingConnectSocket = null
                if (userRequestedDisconnect || connectGen.get() != opGen) {
                    try { candidate.close() } catch (_: Exception) {}
                    throw IOException("Cancelled")
                }
                if (mode != preferredSocketMode) {
                    preferredSocketMode = mode
                    prefs.edit().putInt(KEY_SOCKET_MODE, mode).apply()
                }
                return candidate
            } catch (e: Exception) {
                finished.set(true)
                watchdog?.cancel(false)
                lastEx = e
                pendingConnectSocket = null
                try { candidate?.close() } catch (_: Exception) {}
                if (userRequestedDisconnect || connectGen.get() != opGen) throw IOException("Cancelled")
            }
        }
        throw lastEx ?: IOException("Unable to open Bluetooth RFCOMM socket")
    }

    private fun rawCmdEx(
        cmd: String,
        allowClear: Boolean = false,
        timeoutMs: Long = 1500L,
        recordTrace: Boolean = false
    ): CmdResult {
        val clean = cmd.trim().uppercase(Locale.US).replace(" ", "")
        if (!allowClear) {
            val blocked = BLOCKED_PREFIXES.any { clean.startsWith(it) }
            val allowed = READ_ONLY_PREFIXES.any { clean.startsWith(it) }
            if (blocked || !allowed) throw IllegalArgumentException("Blocked non-read-only command: $clean")
        }
        val opGen = connectGen.get()
        val sock = socket ?: throw IOException("Bluetooth socket not open")
        if (!sock.isConnected) throw IOException("Bluetooth socket disconnected")
        val inStr = inputStream ?: throw IOException("Bluetooth input stream closed")
        val outStr = outputStream ?: throw IOException("Bluetooth output stream closed")

        var drainedBytes = 0
        val drainDeadline = SystemClock.elapsedRealtime() + 60L
        while (inStr.available() > 0 && drainedBytes < 2048 && SystemClock.elapsedRealtime() < drainDeadline) {
            val d = inStr.read(ioDrainBuf, 0, min(inStr.available(), ioDrainBuf.size))
            if (d < 0) throw IOException("Bluetooth socket closed by remote adapter")
            if (d == 0) break
            drainedBytes += d
        }

        outStr.write((clean + "\r").toByteArray(Charsets.US_ASCII))
        outStr.flush()

        ioRespSb.setLength(0)
        val startMs = SystemClock.elapsedRealtime()
        val deadline = startMs + timeoutMs
        var gotPrompt = false
        var gotAnyData = false

        while (SystemClock.elapsedRealtime() < deadline) {
            if (userRequestedDisconnect || connectGen.get() != opGen) throw IOException("Cancelled")
            val avail = inStr.available()
            if (avail > 0) {
                val n = inStr.read(ioReadBuf, 0, min(avail, ioReadBuf.size))
                if (n < 0) throw IOException("Bluetooth socket closed by remote adapter")
                if (n > 0) {
                    gotAnyData = true
                    for (idx in 0 until n) {
                        val c = (ioReadBuf[idx].toInt() and 0xFF).toChar()
                        ioRespSb.append(c)
                        if (c == '>') gotPrompt = true
                    }
                    if (gotPrompt || ioRespSb.length >= 4096) break
                }
            } else {
                if (!sock.isConnected) throw IOException("Bluetooth link lost")
                val elapsed = SystemClock.elapsedRealtime() - startMs
                when {
                    // Sub-millisecond wait during first 30ms when 95%+ of CAN frames arrive!
                    elapsed < 30L -> LockSupport.parkNanos(350_000L)
                    elapsed < 100L -> Thread.sleep(1L)
                    else -> Thread.sleep(4L)
                }
            }
        }

        // If ELM327 timed out mid-SEARCHING without '>', abort & drain prompt so next command stays in sync!
        // Let broken-pipe IOException & EOF propagate immediately so dead sockets drop cleanly.
        if (!gotPrompt && gotAnyData && !userRequestedDisconnect && connectGen.get() == opGen && sock.isConnected) {
            outStr.write("\r".toByteArray(Charsets.US_ASCII))
            outStr.flush()
            val resyncEnd = SystemClock.elapsedRealtime() + 260L
            while (SystemClock.elapsedRealtime() < resyncEnd) {
                if (userRequestedDisconnect || connectGen.get() != opGen) throw IOException("Cancelled")
                val av = inStr.available()
                if (av > 0) {
                    val n = inStr.read(ioReadBuf, 0, min(av, ioReadBuf.size))
                    if (n < 0) throw IOException("Bluetooth socket closed by remote adapter")
                    if (n == 0) break
                    var foundEnd = false
                    for (idx in 0 until n) {
                        if (ioReadBuf[idx] == '>'.code.toByte()) { foundEnd = true; break }
                    }
                    if (foundEnd) break
                } else {
                    try { Thread.sleep(4) } catch (_: InterruptedException) { break }
                }
            }
        }

        val lines = ioRespSb.toString()
            .replace("\u0000", "")
            .replace(">", "")
            .replace("\r", "\n")
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.uppercase(Locale.US) != clean }

        if (gotPrompt || gotAnyData) {
            consecutiveSilentReads = 0
        } else {
            consecutiveSilentReads += 1
            if (connected && consecutiveSilentReads >= 2) {
                throw IOException("ELM327 adapter silent / Bluetooth disconnected")
            }
        }
        if (recordTrace) appendTrace(clean, lines)
        return CmdResult(lines, gotPrompt, gotAnyData)
    }

    private fun rawCmd(cmd: String, allowClear: Boolean = false, timeoutMs: Long = 1500L, recordTrace: Boolean = false): List<String> =
        rawCmdEx(cmd, allowClear, timeoutMs, recordTrace).lines

    private fun queryAdapterVoltageAlive(): String? {
        val res = rawCmdEx("ATRV", timeoutMs = 1200L)
        if (!res.gotPrompt && !res.gotAnyData) {
            consecutiveAdapterSilent += 1
            if (consecutiveAdapterSilent >= 2) throw IOException("ELM327 adapter unresponsive")
            return null
        }
        consecutiveAdapterSilent = 0
        return res.lines.firstOrNull()
    }

    private fun joinIsoTpPayloadHex(lines: List<String>, headerPrefix: String): String? {
        val cleaned = StringBuilder()
        for (ln in lines) {
            val u = ln.uppercase(Locale.US).trim()
            if (u.contains("NO DATA") || u.contains("ERROR") || u.contains("UNABLE") ||
                u.contains("STOPPED") || u.contains("SEARCHING") || u.contains("BUS INIT") || u.contains("?")
            ) continue
            if (ISOTP_LEN_RE.matches(u)) continue
            val stripped = ISOTP_PREFIX_RE.replace(u, "")
            val hex = HEX_CLEAN_RE.replace(stripped, "")
            if (hex.isEmpty() || hex.startsWith("7F")) continue
            cleaned.append(hex)
        }
        val full = cleaned.toString()
        val idx = full.indexOf(headerPrefix)
        return if (idx != -1) full.substring(idx + headerPrefix.length) else null
    }

    private fun decodeAsciiFromHex(hexPayload: String, maxLen: Int, alnumOnly: Boolean = false): String? {
        val chars = StringBuilder()
        var i = 0
        while (i + 1 < hexPayload.length && chars.length < maxLen) {
            val c = hexPayload.substring(i, i + 2).toIntOrNull(16)
            i += 2
            if (c == null) continue
            if (c == 0 && chars.isNotEmpty()) break
            if (alnumOnly) {
                if ((c in 48..57) || (c in 65..90) || (c in 97..122)) chars.append(c.toChar().uppercaseChar())
            } else if (c in 32..126) {
                chars.append(c.toChar())
            }
        }
        return chars.toString().trim().ifBlank { null }
    }

    private fun extractHexBytes(lines: List<String>, expectedPrefix: String): List<Int>? {
        for (ln in lines) {
            val u = ln.uppercase(Locale.US)
            if (u.contains("NO DATA") || u.contains("ERROR") || u.contains("UNABLE") ||
                u.contains("STOPPED") || u.contains("SEARCHING") || u.contains("BUS INIT") ||
                u.contains("?") || u.contains("7F22") || u.contains("7F01")
            ) continue
            val hexOnly = HEX_CLEAN_RE.replace(ISOTP_PREFIX_RE.replace(u, ""), "")
            if (hexOnly.startsWith("7F") || hexOnly.contains("7F01") || hexOnly.contains("7F22") || hexOnly.contains("7F09")) continue
            val idx = hexOnly.indexOf(expectedPrefix)
            if (idx != -1) {
                val payload = hexOnly.substring(idx + expectedPrefix.length)
                if (payload.length >= 2) {
                    val evenLen = payload.length - (payload.length % 2)
                    val out = ArrayList<Int>(evenLen / 2)
                    var i = 0
                    while (i < evenLen) {
                        payload.substring(i, i + 2).toIntOrNull(16)?.let { out.add(it) }
                        i += 2
                    }
                    return out
                }
            }
        }
        return null
    }

    private fun isNegativeReply(lines: List<String>): Boolean =
        lines.any { ln ->
            val u = ln.uppercase(Locale.US)
            val compact = HEX_CLEAN_RE.replace(u, "")
            val isPending = compact.contains("7F0178") || compact.contains("7F2278")
            !isPending && (u.contains("NO DATA") || compact.contains("7F01") || compact.contains("7F22") || u == "?")
        }

    private fun queryMode01(pidCmd: String, expectedPrefix: String, allowFrameHint: Boolean = true): List<Int>? {
        val isCore = CORE_HEARTBEAT_PIDS.contains(pidCmd)
        if (!isCore && unsupportedPids.contains(pidCmd)) return null
        val sendCmd = if (useCanFrameHint && allowFrameHint) "${pidCmd}1" else pidCmd
        val fastTimeout = if (useCanFrameHint) 360L else 750L
        var res = rawCmdEx(sendCmd, timeoutMs = fastTimeout)
        if (useCanFrameHint && allowFrameHint && res.lines.any { it.trim() == "?" }) {
            useCanFrameHint = false
            res = rawCmdEx(pidCmd, timeoutMs = 750L)
        }
        val bytes = extractHexBytes(res.lines, expectedPrefix)
        if (bytes != null) {
            noDataCounts[pidCmd] = 0
            return bytes
        }
        if (!isCore && res.gotPrompt && isNegativeReply(res.lines)) {
            val misses = (noDataCounts[pidCmd] ?: 0) + 1
            noDataCounts[pidCmd] = misses
            if (misses >= 4) unsupportedPids.add(pidCmd)
        }
        return null
    }

    private fun queryMode22(pidCmd: String, expectedPrefix: String): List<Int>? {
        if (unsupportedPids.contains(pidCmd)) return null
        val res = rawCmdEx(pidCmd, timeoutMs = 850L)
        val bytes = extractHexBytes(res.lines, expectedPrefix)
        if (bytes != null) {
            noDataCounts[pidCmd] = 0
            return bytes
        }
        if (res.gotPrompt && isNegativeReply(res.lines)) {
            val misses = (noDataCounts[pidCmd] ?: 0) + 1
            noDataCounts[pidCmd] = misses
            if (misses >= 3) unsupportedPids.add(pidCmd)
        }
        return null
    }

    private fun decodeDtcBytes(hexStr: String): List<Pair<String, String>> {
        val codes = mutableListOf<Pair<String, String>>()
        val prefixMap = arrayOf("P", "C", "B", "U")
        var i = 0
        while (i + 3 < hexStr.length) {
            val word = hexStr.substring(i, i + 4)
            i += 4
            if (word == "0000") continue
            val b1 = word.substring(0, 2).toIntOrNull(16) ?: continue
            val firstChar = prefixMap[(b1 and 0xC0) shr 6]
            val secondDigit = (b1 and 0x30) shr 4
            val thirdDigit = (b1 and 0x0F).toString(16).uppercase(Locale.US)
            val code = "$firstChar$secondDigit$thirdDigit${word.substring(2, 4)}"
            val desc = DTC_LOOKUP[code] ?: "Manufacturer / Generic DTC — verify in workshop manual"
            codes.add(code to desc)
        }
        return codes
    }

    private fun extractAllHexBytes(lines: List<String>, expectedPrefix: String): List<List<Int>> {
        val results = mutableListOf<List<Int>>()
        for (ln in lines) {
            val u = ln.uppercase(Locale.US)
            if (u.contains("NO DATA") || u.contains("ERROR") || u.contains("UNABLE") ||
                u.contains("STOPPED") || u.contains("SEARCHING") || u.contains("BUS INIT") ||
                u.contains("?") || u.contains("7F22") || u.contains("7F01") || u.contains("7F09")
            ) continue
            val hexOnly = HEX_CLEAN_RE.replace(ISOTP_PREFIX_RE.replace(u, ""), "")
            if (hexOnly.startsWith("7F") || hexOnly.contains("7F01") || hexOnly.contains("7F22") || hexOnly.contains("7F09")) continue
            val idx = hexOnly.indexOf(expectedPrefix)
            if (idx != -1) {
                val payload = hexOnly.substring(idx + expectedPrefix.length)
                if (payload.length >= 2) {
                    val evenLen = payload.length - (payload.length % 2)
                    val out = ArrayList<Int>(evenLen / 2)
                    var i = 0
                    while (i < evenLen) {
                        payload.substring(i, i + 2).toIntOrNull(16)?.let { out.add(it) }
                        i += 2
                    }
                    results.add(out)
                }
            }
        }
        return results
    }

    private fun readDtcsMode(modeHex: String, respPrefix: String): List<Pair<String, String>> {
        val lines = rawCmd(modeHex, timeoutMs = 2800L, recordTrace = true)
        val valid = lines.map { it.uppercase(Locale.US).trim() }.filterNot { u ->
            u.isEmpty() || u.contains("NO DATA") || u.contains("ERROR") || u.contains("UNABLE") ||
                u.contains("STOPPED") || u.contains("SEARCHING") || u.contains("BUS INIT") ||
                u.contains("?") || u.startsWith("7F")
        }
        if (valid.isEmpty()) return emptyList()

        // Group into per-ECU blocks (handles both ISO-TP multi-frame 0:/1:/2: and separate single-frame ECU replies)
        val ecuBlocks = mutableListOf<StringBuilder>()
        var currentBlock: StringBuilder? = null
        for (u in valid) {
            if (ISOTP_LEN_RE.matches(u)) {
                currentBlock = StringBuilder()
                ecuBlocks.add(currentBlock)
                continue
            }
            val isContFrame = ISOTP_PREFIX_RE.containsMatchIn(u) && !u.startsWith("0:")
            val hexOnly = HEX_CLEAN_RE.replace(ISOTP_PREFIX_RE.replace(u, ""), "")
            if (hexOnly.isEmpty()) continue
            if (isContFrame && currentBlock != null) {
                currentBlock.append(hexOnly)
            } else if (u.startsWith("0:")) {
                currentBlock = StringBuilder(hexOnly)
                ecuBlocks.add(currentBlock)
            } else {
                // Standalone single-frame ECU response (e.g. ECM 43010133 followed by TCM 4300)
                val blk = StringBuilder(hexOnly)
                ecuBlocks.add(blk)
                currentBlock = blk
            }
        }

        val hadIsoTpFraming = valid.any { ISOTP_LEN_RE.matches(it) || ISOTP_PREFIX_RE.containsMatchIn(it) }
        val allCodes = linkedMapOf<String, String>()
        for (blk in ecuBlocks) {
            val full = blk.toString()
            val idx = full.indexOf(respPrefix)
            if (idx == -1) continue
            var hex = full.substring(idx + respPrefix.length)
            // On ISO 15765-4 CAN (both single-frame and padded multi-frame), byte 0 after 43/47/4A is ALWAYS the DTC count N!
            if (hex.length >= 2 && (isCanProtocol || hadIsoTpFraming || (hex.length % 4 == 2))) {
                val declaredCount = hex.substring(0, 2).toIntOrNull(16)
                hex = if (declaredCount != null && declaredCount in 0..64 && hex.length >= 2 + declaredCount * 4) {
                    hex.substring(2, 2 + declaredCount * 4)
                } else {
                    hex.substring(2)
                }
            }
            for ((code, desc) in decodeDtcBytes(hex)) {
                allCodes[code] = desc
            }
        }
        return allCodes.entries.map { it.key to it.value }
    }

    private fun refreshCylinderFaultMap() {
        val activeAll = (storedDtcs + permanentDtcs).map { it.first }.toSet()
        val pendingCodes = pendingDtcs.map { it.first }.toSet()
        for (cyl in 1..6) {
            val target = CYLINDER_DTC_MAP[cyl] ?: emptySet()
            val activeHits = (target intersect activeAll).sorted()
            val pendHits = (target intersect pendingCodes).sorted()
            when {
                activeHits.isNotEmpty() -> {
                    cylStatus[cyl] = "FAULT"
                    cylDtcs[cyl] = activeHits + pendHits.map { "$it (Pending)" }
                }
                pendHits.isNotEmpty() -> {
                    cylStatus[cyl] = "WARNING"
                    cylDtcs[cyl] = pendHits.map { "$it (Pending)" }
                }
                connected -> {
                    cylStatus[cyl] = "OK"
                    cylDtcs[cyl] = emptyList()
                }
                else -> {
                    cylStatus[cyl] = "UNKNOWN"
                    cylDtcs[cyl] = emptyList()
                }
            }
        }
    }

    private fun parseVoltageNumber(): Double? {
        liveEcuVoltage?.let { if (it > 5.0) return it }
        fordVpwrV?.let { if (it > 5.0) return it }
        val rv = liveAdapterVoltage ?: return null
        return VOLT_NUM_RE.find(rv)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    private fun updateDerivedDiagnostics() {
        val v = selectedVehicle
        val rpm = liveRpm
        val railBar = liveFuelRailBar
        val coolantC = liveCoolantC
        val spd = liveSpeedKmh ?: 0.0
        val idleLow = max(450, (v?.idleRpmMin ?: 650) - 200)
        val idleHigh = (v?.idleRpmMax ?: 1150) + 200
        val isBike = v?.isBike == true

        val nowChartMono = SystemClock.elapsedRealtime()
        val takeWindowSample = (lastChartSampleMonoMs == 0L) || (nowChartMono - lastChartSampleMonoMs >= 250L)

        if (rpm != null && rpm in idleLow..idleHigh && spd <= 2.0) {
            if (takeWindowSample) {
                rpmWindow.add(rpm)
                if (rpmWindow.size > 12) rpmWindow.removeAt(0)
                if (railBar != null) {
                    railWindow.add(railBar)
                    if (railWindow.size > 12) railWindow.removeAt(0)
                }
            }
        } else if (rpm != null && rpm > idleHigh) {
            rpmWindow.clear()
            railWindow.clear()
        }

        if (rpmWindow.size >= 4) {
            val jitter = (rpmWindow.maxOrNull() ?: 0) - (rpmWindow.minOrNull() ?: 0)
            idleRpmJitter = jitter
            val smoothLim = if (isBike) 75 else 45
            val warnLim = if (isBike) 130 else 90
            idleSmoothness = when {
                jitter <= smoothLim -> "SMOOTH"
                jitter <= warnLim -> "SLIGHTLY UNEVEN"
                else -> "ROUGH / IMBALANCE"
            }
        } else {
            idleRpmJitter = null
            idleSmoothness = "WAIT FOR IDLE"
        }

        railRippleBar = if (railWindow.size >= 4) {
            round1((railWindow.maxOrNull() ?: 0.0) - (railWindow.minOrNull() ?: 0.0))
        } else null

        railStatus = when {
            railBar == null -> "--"
            rpm != null && rpm == 0 -> "ENGINE OFF"
            rpm != null && rpm <= idleHigh -> {
                if (v?.fuel == "Diesel") {
                    when {
                        railBar < 200.0 -> "LOW (CHECK LEAK/PUMP)"
                        railBar <= 360.0 -> "HEALTHY IDLE (220-350)"
                        else -> "HIGH IDLE PRESSURE"
                    }
                } else {
                    if (railBar < 20.0) "LOW GDI RAIL" else "HEALTHY GDI IDLE"
                }
            }
            else -> "UNDER LOAD"
        }

        if (liveStftPct != null || liveLtftPct != null) {
            val combined = abs(liveStftPct ?: 0.0) + abs(liveLtftPct ?: 0.0)
            val maxTrim = max(abs(liveStftPct ?: 0.0), abs(liveLtftPct ?: 0.0))
            when {
                maxTrim <= 7.5 && combined <= 10.0 -> { fuelTrimStatus = "OPTIMAL AIR-FUEL TRIM"; fuelTrimTone = CardTone.OK }
                maxTrim <= 14.0 -> { fuelTrimStatus = "SLIGHT LEAN/RICH DRIFT"; fuelTrimTone = CardTone.WARN }
                else -> { fuelTrimStatus = "EXCESS TRIM (CHECK VACUUM/INJ)"; fuelTrimTone = CardTone.CRIT }
            }
        } else {
            fuelTrimStatus = "--"
            fuelTrimTone = CardTone.NEUTRAL
        }

        val volts = parseVoltageNumber()
        if (volts != null && volts in 6.0..18.0) {
            voltMinSession = if (voltMinSession == null) volts else min(voltMinSession!!, volts)
            voltMaxSession = if (voltMaxSession == null) volts else max(voltMaxSession!!, volts)
            val engineRunning = (rpm ?: 0) > 400
            if (engineRunning) {
                when {
                    volts < 13.0 -> { chargingState = if (isBike) "LOW STATOR/RR CHARGING" else "UNDERCHARGING (ALTERNATOR)"; chargingTone = CardTone.CRIT }
                    volts <= 14.7 -> { chargingState = "HEALTHY CHARGING (13.4-14.6V)"; chargingTone = CardTone.OK }
                    else -> { chargingState = "OVERCHARGING (REGULATOR)"; chargingTone = CardTone.CRIT }
                }
            } else {
                when {
                    volts < 12.1 -> { chargingState = "LOW BATTERY (RECHARGE/TEST)"; chargingTone = CardTone.CRIT }
                    volts < 12.4 -> { chargingState = "FAIR RESTING CHARGE"; chargingTone = CardTone.WARN }
                    else -> { chargingState = "HEALTHY BATTERY RESTING"; chargingTone = CardTone.OK }
                }
            }
        } else {
            chargingState = "--"
            chargingTone = CardTone.NEUTRAL
        }

        if (coolantC == null) {
            thermalZone = "--"
            thermalTone = CardTone.NEUTRAL
        } else {
            val critTemp = if (isBike) 112 else 102
            val fanTemp = if (isBike) 100 else 94
            when {
                coolantC < 50 -> { thermalZone = "COLD ENGINE"; thermalTone = CardTone.NEUTRAL }
                coolantC < 78 -> { thermalZone = "WARMING UP"; thermalTone = CardTone.INFO }
                coolantC <= fanTemp -> { thermalZone = "OPTIMAL OPERATING TEMP"; thermalTone = CardTone.OK }
                coolantC <= critTemp -> { thermalZone = "HIGH HEAT / FAN ZONE"; thermalTone = CardTone.WARN }
                else -> { thermalZone = "OVERHEAT WARNING (>$critTemp°C)"; thermalTone = CardTone.CRIT }
            }
        }

        fanLowMismatch = (fordFanLowCmd == "ON" && fordFanLowActual == "OFF")
        fanHighMismatch = (fordFanHighCmd == "ON" && fordFanHighActual == "OFF")

        if (connected && takeWindowSample) {
            lastChartSampleMonoMs = nowChartMono
            pushRing(rpmHist, rpm?.toFloat())
            pushRing(loadHist, liveEngineLoadPct?.toFloat())
            pushRing(railHist, railBar?.toFloat())
            pushRing(ectHist, coolantC?.toFloat())
            pushRing(voltHist, volts?.toFloat())
            pushRing(fuelHist, liveInstKml.toFloat())
            pushRing(stftHist, liveStftPct?.toFloat())
            pushRing(ltftHist, liveLtftPct?.toFloat())
            chartHistVersion += 1L
        }

        refreshCylinderFaultMap()
    }

    private fun updateAutoFuelMeter() {
        val nowMonoMs = SystemClock.elapsedRealtime()
        val prev = lastSampleTsMs
        lastSampleTsMs = nowMonoMs

        val engineRunning = (liveRpm != null && liveRpm!! > 300) || demoMode
        if (!engineRunning || prev == null) return

        val dtSec = (nowMonoMs - prev) / 1000.0
        if (dtSec <= 0.0 || dtSec > 20.0) return
        val dtHours = dtSec / 3600.0

        if (fuelMeterStartTime.isBlank()) fuelMeterStartTime = nowDateTime()
        fuelTotalRunSec += dtSec

        var deltaDistKm = 0.0
        val spd = liveSpeedKmh
        if (spd != null && spd in 0.0..240.0) {
            if (spd <= 1.5) fuelIdleSec += dtSec else fuelMovingSec += dtSec
            deltaDistKm = spd * dtHours
            fuelDistanceKm += deltaDistKm
            fuelMaxSpeed = max(fuelMaxSpeed, spd)
            fuelSpeedSum += spd
            fuelSpeedSamples += 1
        }
        val flh = liveFuelRateLh
        if (flh != null && flh in 0.0..60.0) {
            fuelBurnedLiters += (flh * fuelCalFactor) * dtHours
        }
        liveCoolantC?.let { fuelMaxCoolant = max(fuelMaxCoolant, it.toDouble()) }
        if (isAcCurrentlyRunning()) {
            fuelAcRunSec += dtSec
            fuelAcDistanceKm += deltaDistKm
        }
        if (nowMonoMs - lastPersistTsMs >= 5000L) persistFuelMeterLocked()
    }

    @SuppressLint("MissingPermission")
    private fun tryEstablishHardwareLink(macAddress: String, quietOnFail: Boolean, opGen: Int): String {
        val adapter = getBluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) {
            synchronized(stateLock) {
                if (!quietOnFail) lastError = "Bluetooth is turned OFF. Enable Bluetooth to connect."
                else statusMessage = "Bluetooth is OFF — waiting for Bluetooth to turn ON..."
                markDirtyLocked()
            }
            return "BT_FAILED"
        }
        val normalizedMac = macAddress.trim().uppercase(Locale.US)
        if (normalizedMac.isBlank() || !BluetoothAdapter.checkBluetoothAddress(normalizedMac)) {
            synchronized(stateLock) { lastError = "Select a valid paired ELM327 Bluetooth device first."; markDirtyLocked() }
            return "BT_FAILED"
        }

        synchronized(ioLock) {
            try {
                closeSocketQuietly()
                val device = adapter.getRemoteDevice(normalizedMac)
                if (device.type == BluetoothDevice.DEVICE_TYPE_LE) {
                    synchronized(stateLock) {
                        connected = false
                        lastError = "Selected adapter is Bluetooth LE only. Choose a Classic Bluetooth SPP ELM327."
                        markDirtyLocked()
                    }
                    return "BT_FATAL"
                }
                if (device.bondState == BluetoothDevice.BOND_NONE) {
                    if (!adapter.isEnabled) return "BT_FAILED"
                    synchronized(stateLock) {
                        connected = false
                        lastError = "ELM327 ($normalizedMac) is not paired. Pair it in Android Bluetooth Settings and tap Refresh."
                        markDirtyLocked()
                    }
                    return "BT_FATAL"
                }

                val fastSingle = quietOnFail && (standbyAttemptCount % 4 != 0)
                val s = openReliableSocket(adapter, device, fastSingleTry = fastSingle, opGen = opGen)
                socket = s
                inputStream = s.inputStream
                outputStream = s.outputStream
                // Flush any stale UART input buffer in the ELM327 before ATWS so leftover noise never produces '?'
                try {
                    outputStream?.write("\r".toByteArray(Charsets.US_ASCII))
                    outputStream?.flush()
                } catch (_: Exception) {}
                Thread.sleep(100)
                try {
                    val flushBuf = ByteArray(256)
                    var fl = 0
                    while ((inputStream?.available() ?: 0) > 0 && fl < 1024) {
                        val n = inputStream?.read(flushBuf) ?: break
                        if (n <= 0) break
                        fl += n
                    }
                } catch (_: Exception) {}

                // Fast Warm Start (~120ms); ALWAYS fall back to cold ATZ if a clone returns '?' or no prompt!
                fun isBadInit(r: CmdResult): Boolean =
                    !r.gotPrompt || r.lines.isEmpty() || r.lines.all { ln ->
                        val u = ln.trim().uppercase(Locale.US)
                        u == "?" || u == "ERROR" || u.contains("STOPPED")
                    }

                var initRes = rawCmdEx("ATWS", timeoutMs = 950L, recordTrace = true)
                if (isBadInit(initRes)) {
                    initRes = rawCmdEx("ATZ", timeoutMs = 2400L, recordTrace = true)
                    Thread.sleep(120)
                }
                if (isBadInit(initRes)) {
                    initRes = rawCmdEx("ATI", timeoutMs = 1100L, recordTrace = true)
                }
                if (!initRes.gotPrompt && initRes.lines.isEmpty()) {
                    throw IOException("Bluetooth device did not respond as an ELM327 OBD2 adapter")
                }
                var ver = initRes.lines
                if (ver.none { it.contains("ELM", true) || it.contains("OBD", true) || it.contains("STN", true) }) {
                    val atiLines = rawCmd("ATI", timeoutMs = 800L, recordTrace = true)
                    if (atiLines.isNotEmpty() && atiLines.none { it.trim() == "?" }) ver = atiLines
                }

                // ATD resets any leftover custom headers/filters for ALL protocols (11/29-bit CAN, KWP2000, ISO 9141-2, J1850)
                rawCmd("ATD", timeoutMs = 650L)
                rawCmd("ATE0", timeoutMs = 650L)
                rawCmd("ATL0", timeoutMs = 650L)
                rawCmd("ATS0", timeoutMs = 650L)
                rawCmd("ATH0", timeoutMs = 650L)
                rawCmd("ATAT1", timeoutMs = 650L)
                // Use safe 200ms timeout (ATST32) during discovery so KWP2000/ISO 9141-2/older Indian ECUs never time out!
                rawCmd("ATST32", timeoutMs = 650L)

                // Try last known working OBD protocol first (cuts ECU handshake from 4.5s -> ~250ms!)
                var wakeLines: List<String> = emptyList()
                var ecuAwake = false
                val savedProtoChar = lastProtoNum.lastOrNull { it in "123456789ABC" }
                if (savedProtoChar != null) {
                    rawCmd("ATTP$savedProtoChar", timeoutMs = 700L)
                    elmInAutoSearch = false
                    wakeLines = rawCmd("0100", timeoutMs = 1800L, recordTrace = true)
                    ecuAwake = extractHexBytes(wakeLines, "4100") != null
                }
                if (!ecuAwake) {
                    rawCmd("ATSP0", timeoutMs = 700L, recordTrace = true)
                    elmInAutoSearch = true
                    wakeLines = rawCmd("0100", timeoutMs = 4500L, recordTrace = true)
                    ecuAwake = extractHexBytes(wakeLines, "4100") != null
                }

                val proto = rawCmd("ATDP", timeoutMs = 700L, recordTrace = true)
                val protoNum = rawCmd("ATDPN", timeoutMs = 700L).joinToString("").uppercase(Locale.US)
                isCanProtocol = protoNum.any { it in listOf('6', '7', '8', '9', 'A', 'B', 'C') }
                useCanFrameHint = protoNum.any { it in listOf('6', '7', '8', '9') }
                ecuStandbyTick = 0
                if (ecuAwake) {
                    val detectedChar = protoNum.lastOrNull { it in "123456789ABC" }?.toString() ?: ""
                    if (detectedChar.isNotEmpty() && detectedChar != lastProtoNum) {
                        lastProtoNum = detectedChar
                        prefs.edit().putString(KEY_LAST_PROTO_NUM, detectedChar).apply()
                    }
                    // Tighten ECU timeout to 100ms ONLY on confirmed Fast CAN (ISO 15765-4 protocols 6..9)
                    if (useCanFrameHint) {
                        rawCmd("ATST10", timeoutMs = 500L)
                    }
                }
                val rv = queryAdapterVoltageAlive()

                val devName = device.name ?: "OBDII"
                prefs.edit()
                    .putString(KEY_LAST_MAC, normalizedMac)
                    .putString(KEY_LAST_DEV_NAME, devName)
                    .apply()

                synchronized(stateLock) {
                    lastDeviceName = devName
                    adapterVersion = ver.joinToString(" ").ifBlank { "ELM327" }
                    adapterProtocol = proto.joinToString(" ").ifBlank { "ISO 15765-4 CAN" }
                    adapterPort = "$devName ($normalizedMac)"
                    liveAdapterVoltage = rv
                    lastError = null
                    consecutiveEcuNoData = 0
                    consecutiveAdapterSilent = 0
                    consecutiveSilentReads = 0
                    unsupportedPids.clear()
                    noDataCounts.clear()
                    pollTick = 0
                    directFuelRateSupported = false
                    lastSampleTsMs = SystemClock.elapsedRealtime()
                    if (ecuAwake) {
                        connected = true
                        connectionState = "CONNECTED"
                        statusMessage = "Connected (${if (useCanFrameHint) "Fast CAN" else "Standard OBD2"})."
                    } else {
                        connected = false
                        connectionState = "ECU_STANDBY"
                        statusMessage = "ELM327 linked, ignition is OFF — waiting for key ON..."
                    }
                    markDirtyLocked()
                }
                return if (ecuAwake) "CONNECTED" else "ECU_STANDBY"
            } catch (se: SecurityException) {
                closeSocketQuietly()
                synchronized(stateLock) {
                    connected = false
                    lastError = "Bluetooth permission denied — allow Nearby Devices in Android Settings."
                    markDirtyLocked()
                }
                return "BT_FATAL"
            } catch (e: Exception) {
                closeSocketQuietly()
                val msg = e.message ?: "Adapter out of range or ignition OFF"
                appendTrace("BT_RETRY", listOf(msg))
                synchronized(stateLock) {
                    connected = false
                    if (!quietOnFail && !autoReconnect) {
                        lastError = "Connection failed: $msg"
                    } else {
                        lastError = null
                        statusMessage = "Ignition OFF or out of range — endless auto-connect standby active."
                    }
                    markDirtyLocked()
                }
                return "BT_FAILED"
            }
        }
    }

    private fun connectBlocking(macAddress: String, demo: Boolean, gen: Int) {
        disconnectBlocking(clearUserFlag = false)
        if (connectGen.get() != gen) return
        val targetMac = macAddress.ifBlank { lastMacAddress }.trim().uppercase(Locale.US)
        val v = selectedVehicle
        val resolvedName = if (!demo && targetMac.isNotBlank() && BluetoothAdapter.checkBluetoothAddress(targetMac)) {
            try { getBluetoothAdapter()?.getRemoteDevice(targetMac)?.name ?: "" } catch (_: Exception) { "" }
        } else ""
        if (resolvedName.isNotBlank()) {
            synchronized(stateLock) { lastDeviceName = resolvedName }
        }

        synchronized(stateLock) {
            val adapterChanged = !demo && targetMac.isNotBlank() && lastMacAddress.isNotBlank() && !targetMac.equals(lastMacAddress, ignoreCase = true)
            if (adapterChanged) {
                preferredSocketMode = 1
                lastProtoNum = ""
                prefs.edit().putInt(KEY_SOCKET_MODE, 1).remove(KEY_LAST_PROTO_NUM).apply()
            }
            demoMode = demo
            monitoringRequested = !demo
            lastMacAddress = targetMac
            lastError = null
            standbyAttemptCount = 0
            consecutiveEcuNoData = 0
            consecutiveAdapterSilent = 0
            unsupportedPids.clear()
            noDataCounts.clear()
            pollTick = 0
            rpmWindow.clear()
            railWindow.clear()
            voltMinSession = null
            voltMaxSession = null
            rawTraceLog.clear()
            lastSampleTsMs = SystemClock.elapsedRealtime()
            connectionState = if (demo) "CONNECTED" else "CONNECTING"
            statusMessage = if (demo) "Demo mode active for ${v?.displayTitle ?: "Vehicle"}." else "Connecting to ${lastDeviceName.ifBlank { targetMac }}..."
            markDirtyLocked()
        }

        if (demo) {
            synchronized(stateLock) {
                connected = true
                useCanFrameHint = true
                // Start Demo with fresh in-memory trip counters; real saved meter stays untouched in SharedPreferences!
                fuelMeterStartTime = nowDateTime()
                fuelDistanceKm = 0.0
                fuelBurnedLiters = 0.0
                fuelTotalRunSec = 0.0
                fuelMovingSec = 0.0
                fuelIdleSec = 0.0
                fuelAcRunSec = 0.0
                fuelAcDistanceKm = 0.0
                fuelMaxSpeed = 0.0
                fuelMaxCoolant = 0.0
                fuelSpeedSum = 0.0
                fuelSpeedSamples = 0
                fuelRunsCount = 1
                adapterPort = "DEMO_${(v?.brand ?: "OBD").uppercase(Locale.US).replace(" ", "_")}"
                adapterVersion = "ELM327 v1.5 (Simulated)"
                adapterProtocol = "ISO 15765-4 (CAN 11/500)"
                vin = if (v?.isBike == true) "ME4KC40DEMO000001" else "MAJ1XXMRJ1A000000"
                calId = "${v?.obdProfile ?: "OBD2"}-DEMO-CAL-01"
                ecuHeaders = listOf("7E8 (Primary ECM / PCM)")
                supportedPids01 = if (v?.isDiesel == true) {
                    listOf("04", "05", "0B", "0C", "0D", "0F", "10", "11", "1F", "21", "23", "2C", "31", "33", "42")
                } else {
                    listOf("04", "05", "06", "07", "0B", "0C", "0D", "0E", "0F", "10", "11", "14", "1F", "31", "42")
                }
                storedDtcs = emptyList()
                pendingDtcs = emptyList()
                permanentDtcs = emptyList()
                dtcCount = 0
                milOn = false
                lastHealthScan = nowTime()
                if (v?.isFordTdci == true) {
                    fipwMs = 0.79; mfdMg = 5.88; fuelTempC = 41
                } else {
                    fipwMs = null; mfdMg = null; fuelTempC = null
                }
                appendTrace("ATZ", listOf("ELM327 v1.5 (DEMO)"))
                appendTrace("ATDP", listOf("AUTO, ISO 15765-4 (CAN 11/500)"))
                refreshCylinderFaultMap()
                markDirtyLocked()
            }
            startSupervisionThread(gen)
            return
        }

        if (targetMac.isBlank()) {
            synchronized(stateLock) {
                monitoringRequested = false
                connectionState = "OFFLINE"
                lastError = "Select your paired ELM327 Bluetooth device first."
                markDirtyLocked()
            }
            return
        }

        prefs.edit().putString(KEY_LAST_MAC, targetMac).apply()

        val initialResult = tryEstablishHardwareLink(targetMac, quietOnFail = autoReconnect, opGen = gen)
        if (connectGen.get() != gen) return

        when (initialResult) {
            "CONNECTED" -> {
                synchronized(stateLock) {
                    fuelRunsCount += 1
                    persistFuelMeterLocked()
                }
                startSupervisionThread(gen)
                rescanHealthAsync()
            }
            "ECU_STANDBY" -> startSupervisionThread(gen)
            "BT_FATAL" -> {
                synchronized(stateLock) {
                    monitoringRequested = false
                    connectionState = "OFFLINE"
                    markDirtyLocked()
                }
            }
            else -> {
                if (autoReconnect) {
                    synchronized(stateLock) { connectionState = "BT_STANDBY"; markDirtyLocked() }
                    startSupervisionThread(gen)
                } else {
                    synchronized(stateLock) {
                        monitoringRequested = false
                        connectionState = "OFFLINE"
                        markDirtyLocked()
                    }
                }
            }
        }
    }

    private fun startSupervisionThread(gen: Int) {
        running = true
        val t = Thread({
            while (running && !userRequestedDisconnect && connectGen.get() == gen) {
                if (demoMode) {
                    try {
                        pollDemo()
                        synchronized(stateLock) { pollLatencyMs = 18L; totalPolls += 1; markDirtyLocked() }
                        sleepInterruptible(50L)
                    } catch (_: Exception) {
                        break
                    }
                    continue
                }

                when (connectionState) {
                    "CONNECTED" -> {
                        try {
                            val pollIoMs = pollOnceReal()

                            if (pollIoMs >= 0L) {
                                synchronized(stateLock) {
                                    consecutiveEcuNoData = 0
                                    pollLatencyMs = pollIoMs
                                    totalPolls += 1
                                    markDirtyLocked()
                                }
                                // Real-time zero-lag polling: run back-to-back with only a 3ms safety breather on sub-10ms replies
                                if (pollIoMs < 10L) sleepInterruptible(3L)
                            } else {
                                consecutiveEcuNoData += 1
                                if (consecutiveEcuNoData >= 3) {
                                    synchronized(stateLock) {
                                        persistFuelMeterLocked()
                                        connected = false
                                        connectionState = "ECU_STANDBY"
                                        liveRpm = 0
                                        liveSpeedKmh = 0.0
                                        liveEngineLoadPct = 0.0
                                        liveThrottlePct = null
                                        liveBoostBar = null
                                        liveFuelRateLh = 0.0
                                        liveInstKml = 0.0
                                        liveEcuVoltage = null
                                        fordVpwrV = null
                                        updateDerivedDiagnostics()
                                        statusMessage = "Ignition OFF — waiting silently for engine start (no timeout)."
                                        markDirtyLocked()
                                    }
                                    appendTrace("ECU_STATE", listOf("Key OFF -> ECU_STANDBY"))
                                } else {
                                    sleepInterruptible(280L)
                                }
                            }
                        } catch (e: Exception) {
                            closeSocketQuietly()
                            val errText = e.message ?: "Socket closed"
                            appendTrace("BT_DROP", listOf(errText))
                            synchronized(stateLock) {
                                persistFuelMeterLocked()
                                connected = false
                                dropCount += 1
                                liveRpm = null
                                liveSpeedKmh = null
                                liveEngineLoadPct = null
                                liveThrottlePct = null
                                liveBoostBar = null
                                liveFuelRailBar = null
                                liveStftPct = null
                                liveFuelRateLh = 0.0
                                liveInstKml = 0.0
                                liveEcuVoltage = null
                                liveAdapterVoltage = null
                                fordVpwrV = null
                                updateDerivedDiagnostics()
                                if (autoReconnect) {
                                    connectionState = "BT_STANDBY"
                                    lastError = null
                                    statusMessage = "Car ignition OFF or out of range — waiting to auto-connect (no timeout)."
                                } else {
                                    monitoringRequested = false
                                    connectionState = "OFFLINE"
                                    lastError = "Bluetooth link dropped: $errText"
                                    running = false
                                }
                                markDirtyLocked()
                            }
                        }
                    }

                    "ECU_STANDBY" -> {
                        try {
                            var awake = false
                            synchronized(ioLock) {
                                val rv = queryAdapterVoltageAlive()
                                val savedChar = lastProtoNum.lastOrNull { it in "123456789ABC" }
                                val doFullAuto = (savedChar == null) || (ecuStandbyTick % 6 == 5)
                                ecuStandbyTick += 1
                                if (doFullAuto) {
                                    if (!elmInAutoSearch) {
                                        try { rawCmd("ATSP0", timeoutMs = 650L) } catch (_: Exception) {}
                                        elmInAutoSearch = true
                                    }
                                } else if (elmInAutoSearch && savedChar != null) {
                                    try { rawCmd("ATTP$savedChar", timeoutMs = 650L) } catch (_: Exception) {}
                                    elmInAutoSearch = false
                                }
                                val wakeTimeout = if (elmInAutoSearch) 4500L else 2200L
                                val wakeLines = rawCmd("0100", timeoutMs = wakeTimeout)
                                awake = extractHexBytes(wakeLines, "4100") != null
                                // Clear latched CAN/BUS ERROR on ELM327 clones so Key-ON wakes cleanly
                                if (!awake && wakeLines.any { ln ->
                                    val u = ln.uppercase(Locale.US)
                                    u.contains("CAN ERROR") || u.contains("BUS ERROR") || u.contains("FB ERROR") || u.contains("UNABLE")
                                }) {
                                    try { rawCmd("ATPC", timeoutMs = 500L) } catch (_: Exception) {}
                                }
                                synchronized(stateLock) {
                                    if (rv != null) liveAdapterVoltage = rv
                                    liveTimestamp = nowTime()
                                    liveRpm = 0
                                    updateDerivedDiagnostics()
                                    markDirtyLocked()
                                }
                            }
                            if (awake) {
                                // ECU already replied 4100 on active protocol — read ATDP/ATDPN directly (~150ms!)
                                var wokeProto: String? = null
                                synchronized(ioLock) {
                                    ecuStandbyTick = 0
                                    wokeProto = rawCmd("ATDP", timeoutMs = 700L).joinToString(" ").ifBlank { null }
                                    val pNum = rawCmd("ATDPN", timeoutMs = 700L).joinToString("").uppercase(Locale.US)
                                    val detectedChar = pNum.lastOrNull { it in "123456789ABC" }?.toString() ?: ""
                                    if (detectedChar.isNotEmpty() && detectedChar != lastProtoNum) {
                                        lastProtoNum = detectedChar
                                        prefs.edit().putString(KEY_LAST_PROTO_NUM, detectedChar).apply()
                                    }
                                    isCanProtocol = pNum.any { it in listOf('6', '7', '8', '9', 'A', 'B', 'C') }
                                    useCanFrameHint = pNum.any { it in listOf('6', '7', '8', '9') }
                                    if (useCanFrameHint) {
                                        try { rawCmd("ATST10", timeoutMs = 500L) } catch (_: Exception) {}
                                    }
                                }
                                synchronized(stateLock) {
                                    connected = true
                                    connectionState = "CONNECTED"
                                    consecutiveEcuNoData = 0
                                    unsupportedPids.clear()
                                    noDataCounts.clear()
                                    pollTick = 0
                                    reconnectCount += 1
                                    fuelRunsCount += 1
                                    lastSampleTsMs = SystemClock.elapsedRealtime()
                                    lastError = null
                                    wokeProto?.let { adapterProtocol = it }
                                    statusMessage = "Ignition ON detected — reconnected (${if (useCanFrameHint) "Fast CAN" else "OBD2"})!"
                                    persistFuelMeterLocked()
                                    markDirtyLocked()
                                }
                                appendTrace("ECU_STATE", listOf("Key ON -> CONNECTED"))
                                rescanHealthAsync()
                            } else {
                                sleepInterruptible(2400L)
                            }
                        } catch (e: Exception) {
                            closeSocketQuietly()
                            appendTrace("BT_DROP_STANDBY", listOf(e.message ?: "Socket closed"))
                            synchronized(stateLock) {
                                persistFuelMeterLocked()
                                connected = false
                                if (autoReconnect) {
                                    connectionState = "BT_STANDBY"
                                    lastError = null
                                    statusMessage = "Adapter out of range — endless auto-connect standby active."
                                } else {
                                    monitoringRequested = false
                                    connectionState = "OFFLINE"
                                    running = false
                                }
                                markDirtyLocked()
                            }
                        }
                    }

                    "BT_STANDBY" -> {
                        if (!autoReconnect || lastMacAddress.isBlank()) {
                            synchronized(stateLock) {
                                monitoringRequested = false
                                connectionState = "OFFLINE"
                            }
                            running = false
                            break
                        }
                        if (!isBluetoothEnabled()) {
                            synchronized(stateLock) {
                                statusMessage = "Bluetooth is OFF — auto-connect paused until Bluetooth turns ON."
                                markDirtyLocked()
                            }
                            sleepInterruptible(60_000L)
                            continue
                        }
                        val waitMs = when { standbyAttemptCount < 12 -> 1500L; standbyAttemptCount < 30 -> 4500L; else -> 8000L }
                        sleepInterruptible(waitMs)
                        if (!running || userRequestedDisconnect || connectGen.get() != gen) break
                        if (!isBluetoothEnabled()) continue

                        synchronized(stateLock) { standbyAttemptCount += 1; markDirtyLocked() }
                        val res = tryEstablishHardwareLink(lastMacAddress, quietOnFail = true, opGen = gen)
                        if (res == "BT_FATAL") {
                            synchronized(stateLock) {
                                monitoringRequested = false
                                connectionState = "OFFLINE"
                                markDirtyLocked()
                            }
                            running = false
                            break
                        } else if (res == "CONNECTED") {
                            synchronized(stateLock) {
                                standbyAttemptCount = 0
                                reconnectCount += 1
                                fuelRunsCount += 1
                                lastSampleTsMs = SystemClock.elapsedRealtime()
                                statusMessage = "Car started — auto-connected cleanly!"
                                persistFuelMeterLocked()
                                markDirtyLocked()
                            }
                            rescanHealthAsync()
                        } else if (res == "ECU_STANDBY") {
                            synchronized(stateLock) { standbyAttemptCount = 0 }
                        }
                    }

                    else -> {
                        running = false
                        break
                    }
                }
            }
        }, "eScannerPro-NativeV1")
        t.isDaemon = true
        pollThread = t
        t.start()
    }

    private fun closeSocketQuietly() {
        try { inputStream?.close() } catch (_: Exception) {}
        try { outputStream?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        inputStream = null
        outputStream = null
        socket = null
    }

    fun disconnectBlocking(clearUserFlag: Boolean = true) {
        if (clearUserFlag) {
            userRequestedDisconnect = true
            lastManualStopMonoMs = SystemClock.elapsedRealtime()
            monitoringRequested = false
            prefs.edit().putBoolean(KEY_MONITORING_ENABLED, false).apply()
        }
        running = false
        abortPendingConnectSocket()
        closeSocketQuietly() // Immediately unblocks any stuck RFCOMM read/write!
        signalWake()
        try { pollThread?.join(1200) } catch (_: Exception) {}
        synchronized(ioLock) { closeSocketQuietly() }
        synchronized(stateLock) {
            val wasDemo = demoMode
            if (!wasDemo) {
                persistFuelMeterLocked()
            }
            connected = false
            demoMode = false
            if (wasDemo) {
                clearAllLiveFields()
                adapterPort = null
                adapterVersion = null
                adapterProtocol = null
                vin = null
                calId = null
                ecuHeaders = emptyList()
                supportedPids01 = emptyList()
                probeFound = emptyList()
                probeLastRun = null
                rawTraceLog.clear()
                loadFuelMeterFromPrefs()
            } else if (clearUserFlag) {
                liveRpm = null
                liveSpeedKmh = null
                liveEngineLoadPct = null
                liveThrottlePct = null
                liveBoostBar = null
                liveFuelRailBar = null
                liveStftPct = null
                liveFuelRateLh = 0.0
                liveInstKml = 0.0
                liveEcuVoltage = null
                liveAdapterVoltage = null
                fordVpwrV = null
            }
            updateDerivedDiagnostics()
            connectionState = "OFFLINE"
            if (clearUserFlag) statusMessage = "Monitoring stopped."
            markDirtyLocked()
        }
    }

    private fun scanHiddenAndHealth() {
        if (!connected) return
        val opGen = connectGen.get()
        if (demoMode) {
            synchronized(stateLock) {
                lastHealthScan = nowTime()
                refreshCylinderFaultMap()
                statusMessage = "Demo health scan refreshed."
                markDirtyLocked()
            }
            return
        }

        // Acquire ioLock per atomic OBD step so live millisecond RPM/Speed/Fuel polling NEVER freezes during a DTC/VIN scan!
        fun aborted() = !connected || userRequestedDisconnect || connectGen.get() != opGen
        fun yieldBus() { try { Thread.sleep(8) } catch (_: InterruptedException) {} }

        try {
            if (aborted()) return
            val b01List = synchronized(ioLock) {
                extractAllHexBytes(rawCmd("0101", recordTrace = true), "4101").filter { it.size >= 4 }
            }
            val newMil = b01List.any { (it[0] and 0x80) != 0 }
            yieldBus()

            if (aborted()) return
            val sDtcs = synchronized(ioLock) { readDtcsMode("03", "43") }
            yieldBus()
            if (aborted()) return
            val pDtcs = synchronized(ioLock) { readDtcsMode("07", "47") }
            yieldBus()
            if (aborted()) return
            val permDtcs = synchronized(ioLock) { readDtcsMode("0A", "4A") }
            val newCnt = max(b01List.sumOf { it[0] and 0x7F }, sDtcs.size)
            yieldBus()

            // SAE J1979 Mode 02 echoes frame number 00 (42 <PID> 00 <DATA>); fallback to 42<PID> on legacy ECUs
            val ffParts = mutableListOf<String>()
            if (aborted()) return
            val ff02Lines = synchronized(ioLock) { rawCmd("020200") }
            (extractHexBytes(ff02Lines, "420200") ?: extractHexBytes(ff02Lines, "4202"))?.takeIf { it.size >= 2 }?.let {
                val decoded = decodeDtcBytes(String.format(Locale.US, "%02X%02X", it[0], it[1]))
                if (decoded.isNotEmpty()) ffParts.add("Trigger DTC: ${decoded[0].first}")
            }
            yieldBus()
            if (aborted()) return
            val ff0cLines = synchronized(ioLock) { rawCmd("020C00") }
            (extractHexBytes(ff0cLines, "420C00") ?: extractHexBytes(ff0cLines, "420C"))?.takeIf { it.size >= 2 }?.let {
                ffParts.add("RPM: ${(((it[0] * 256) + it[1]) / 4.0).roundToInt()} rpm")
            }
            yieldBus()
            if (aborted()) return
            val ff05Lines = synchronized(ioLock) { rawCmd("020500") }
            (extractHexBytes(ff05Lines, "420500") ?: extractHexBytes(ff05Lines, "4205"))?.firstOrNull()?.let {
                ffParts.add("Coolant: ${it - 40} °C")
            }
            val ffSummary = if (ffParts.isEmpty()) "No freeze-frame snapshot stored." else ffParts.joinToString("  •  ")
            yieldBus()

            // OR-merge supported PID bitmaps across all responding ECUs; track confirmed ranges so a transient
            // timeout on 0120/0140 NEVER blacklists higher PIDs like 0123 (Rail) or 0142 (ECU Voltage)!
            val supported = mutableListOf<String>()
            val confirmedRanges = mutableSetOf<Int>()
            val rangeList = listOf("0100" to 0x01, "0120" to 0x21, "0140" to 0x41, "0160" to 0x61)
            for ((rIdx, pair) in rangeList.withIndex()) {
                val (cmd, baseNum) = pair
                if (aborted()) return
                val bmList = synchronized(ioLock) {
                    extractAllHexBytes(rawCmd(cmd, timeoutMs = 1100L), "41" + cmd.substring(2)).filter { it.size >= 4 }
                }
                yieldBus()
                if (bmList.isEmpty()) break
                confirmedRanges.add(baseNum)
                var merged = 0
                for (bm in bmList) {
                    merged = merged or ((bm[0] shl 24) or (bm[1] shl 16) or (bm[2] shl 8) or bm[3])
                }
                for (bit in 0 until 32) {
                    if ((merged and (1 shl (31 - bit))) != 0) {
                        supported.add(String.format(Locale.US, "%02X", baseNum + bit))
                    }
                }
                if ((merged and 1) == 0) {
                    for (rem in (rIdx + 1) until rangeList.size) confirmedRanges.add(rangeList[rem].second)
                    break
                }
            }
            if (supported.isNotEmpty() && confirmedRanges.isNotEmpty()) {
                val supSet = supported.toSet()
                for (p in listOf("0106", "0107", "010B", "010E", "010F", "0110", "0111", "0114", "011F", "0121", "0123", "0124", "012C", "0131", "0133", "0142", "015E")) {
                    val pidHex = p.substring(2)
                    val pidNum = pidHex.toIntOrNull(16) ?: continue
                    val rangeBase = ((pidNum - 1) / 0x20) * 0x20 + 1
                    if (confirmedRanges.contains(rangeBase) && !supSet.contains(pidHex)) {
                        unsupportedPids.add(p)
                    }
                }
            }

            if (aborted()) return
            val vinLines = synchronized(ioLock) { rawCmd("0902", timeoutMs = 2400L, recordTrace = true) }
            val vinPayload = joinIsoTpPayloadHex(vinLines, "490201")
                ?: joinIsoTpPayloadHex(vinLines, "4902")?.let { if (it.length > 2) it.substring(2) else it }
            val parsedVin = vinPayload?.let { decodeAsciiFromHex(it, 17, alnumOnly = true) }?.takeIf { it.length >= 10 }
            yieldBus()

            if (aborted()) return
            val calLines = synchronized(ioLock) { rawCmd("0904", timeoutMs = 2400L, recordTrace = true) }
            val calPayload = joinIsoTpPayloadHex(calLines, "490401")
                ?: joinIsoTpPayloadHex(calLines, "4904")?.let { if (it.length > 2) it.substring(2) else it }
            val cleanCalLines = calLines.filterNot { ln ->
                val u = ln.uppercase(Locale.US)
                u.contains("NO DATA") || u.contains("ERROR") || u.contains("UNABLE") ||
                    u.contains("SEARCHING") || u.contains("BUS INIT") ||
                    u.contains("?") || u.startsWith("7F") || u.contains("STOPPED")
            }
            val parsedCal = calPayload?.let { decodeAsciiFromHex(it, 48) }
                ?: cleanCalLines.joinToString(" | ").ifBlank { null }
            yieldBus()

            if (aborted()) return
            val hdrLines = synchronized(ioLock) {
                try {
                    rawCmd("ATH1", timeoutMs = 800L)
                    rawCmd("0100", timeoutMs = 1600L)
                } finally {
                    try { rawCmd("ATH0", timeoutMs = 800L) } catch (_: Exception) {}
                }
            }
            val ecus = hdrLines.mapNotNull { ln ->
                val hexOnly = HEX_CLEAN_RE.replace(ln.uppercase(Locale.US), "")
                val idx4100 = hexOnly.indexOf("4100")
                if (idx4100 < 3) null
                else {
                    val prefix = hexOnly.substring(0, idx4100)
                    when {
                        prefix.length == 5 -> prefix.take(3)          // 11-bit CAN: 7E8 + 06 (PCI)
                        prefix.length == 10 -> prefix.take(8)         // 29-bit CAN: 18DAF110 + 06 (PCI)
                        prefix.length >= 6 -> prefix.take(6)          // KWP2000 / ISO 9141-2: 486B10
                        else -> prefix
                    }
                }
            }.distinct().sorted()

            if (aborted()) return
            synchronized(stateLock) {
                milOn = newMil
                dtcCount = newCnt
                storedDtcs = sDtcs
                pendingDtcs = pDtcs
                permanentDtcs = permDtcs
                freezeFrameText = ffSummary
                lastHealthScan = nowTime()
                supportedPids01 = supported
                if (parsedVin != null) vin = parsedVin
                if (parsedCal != null) calId = parsedCal
                if (ecus.isNotEmpty()) ecuHeaders = ecus
                refreshCylinderFaultMap()
                statusMessage = "Health & DTC scan complete (${sDtcs.size} stored, ${pDtcs.size} pending)."
                markDirtyLocked()
            }
        } catch (e: Exception) {
            appendTrace("SCAN_WARN", listOf(e.message ?: "Scan interrupted"))
        }
    }

    private fun probeInjectorPids() {
        val opGen = connectGen.get()
        if (!connected) {
            synchronized(stateLock) { statusMessage = "Connect with ignition ON before probing."; markDirtyLocked() }
            return
        }
        if (demoMode) {
            synchronized(stateLock) {
                probeLastRun = nowTime()
                probeFound = listOf(
                    ProbeEntry("221410", "Fuel Injector Pulse Width (FIPW)", "00 63"),
                    ProbeEntry("221412", "Mass Fuel Desired (MFD)", "00 5E")
                )
                statusMessage = "Demo probe complete (2 simulated Mode 22 PIDs)."
                markDirtyLocked()
            }
            return
        }

        synchronized(stateLock) {
            probeRunning = true
            statusMessage = "Probing 28 Mode 22 injector/cylinder PIDs (read-only)..."
            markDirtyLocked()
        }

        val found = mutableListOf<ProbeEntry>()
        try {
            for (chunk in INJECTOR_PROBE_CANDIDATES.chunked(3)) {
                if (!connected || userRequestedDisconnect || connectGen.get() != opGen) break
                synchronized(ioLock) {
                    rawCmd("ATSH7E0", timeoutMs = 650L)
                    try {
                        for ((cmd, label) in chunk) {
                            if (userRequestedDisconnect || connectGen.get() != opGen) break
                            val mb = extractHexBytes(rawCmd(cmd, timeoutMs = 650L, recordTrace = true), "62" + cmd.substring(2))
                            if (mb != null && mb.isNotEmpty()) {
                                val hexStr = mb.joinToString(" ") { String.format(Locale.US, "%02X", it) }
                                found.add(ProbeEntry(cmd, label, hexStr))
                                synchronized(stateLock) { rawMode22Dump[cmd] = hexStr }
                            }
                        }
                    } finally {
                        try { rawCmd("ATSH7DF", timeoutMs = 650L) } catch (_: Exception) {}
                    }
                }
                try { Thread.sleep(10) } catch (_: InterruptedException) {}
            }
        } catch (e: Exception) {
            synchronized(stateLock) {
                probeRunning = false
                statusMessage = "Probe interrupted: ${e.message}"
                markDirtyLocked()
            }
            return
        }

        synchronized(stateLock) {
            probeRunning = false
            if (!userRequestedDisconnect && connectGen.get() == opGen) {
                probeFound = found
                probeLastRun = nowTime()
                statusMessage = "Probe complete: ${found.size} responsive Mode 22 PIDs found."
            }
            markDirtyLocked()
        }
    }

    private fun clearDtcsBlocking(): String {
        if (!connected) return "Not connected with ignition ON."
        if (demoMode) {
            synchronized(stateLock) {
                storedDtcs = emptyList(); pendingDtcs = emptyList(); milOn = false; dtcCount = 0
                refreshCylinderFaultMap()
            }
            return "Demo DTCs cleared."
        }
        val rawReply = synchronized(ioLock) {
            try {
                val r = rawCmd("04", allowClear = true, timeoutMs = 3000L, recordTrace = true)
                Thread.sleep(500)
                r
            } catch (e: Exception) {
                return "Clear failed: ${e.message}"
            }
        }
        val compact = rawReply.joinToString("") { HEX_CLEAN_RE.replace(it.uppercase(Locale.US), "") }
        val replyText = rawReply.joinToString(" ").ifBlank { "OK" }
        scanHiddenAndHealth()
        return when {
            compact.contains("7F04") -> "ECU rejected Mode 04 clear ($replyText) — switch ignition ON with engine OFF (KOEO)."
            rawReply.any { it.contains("NO DATA", true) || it.contains("ERROR", true) || it.contains("UNABLE", true) } ->
                "Mode 04 clear had no ECU confirmation ($replyText) — verify ignition ON (KOEO)."
            compact.contains("44") -> "DTCs cleared (ECU confirmed 44)."
            else -> "Clear command sent (ECU reply: $replyText)."
        }
    }

    private fun pollDemo() {
        val t = System.currentTimeMillis() / 1000.0
        val v = selectedVehicle
        val isBike = v?.isBike == true
        val isDiesel = v?.isDiesel == true
        val spd = round1(max(0.0, 46.0 + 18.0 * sin(t / 7.0)))
        val baseRpm = if (isBike) 3400 else if (isDiesel) 1650 else 2100
        val rpm = (baseRpm + 380 * sin(t / 5.0)).roundToInt()
        val load = round1(34.0 + 14.0 * sin(t / 5.0))
        val rail = if (v?.isDieselOrGdi == true) round1((if (isDiesel) 380.0 else 55.0) + 25.0 * sin(t / 3.0)) else null
        val volts = round2(14.12 + 0.06 * sin(t * 0.7))
        val coolant = if (isBike) 86 else 88
        val fuelLh = round2(
            when {
                isBike -> 0.95 + 0.25 * sin(t / 5.0)
                v?.fuel == "CNG" -> 1.65 + 0.30 * sin(t / 5.0)
                v?.fuel == "Hybrid" -> 1.85 + 0.35 * sin(t / 5.0)
                isDiesel -> 2.40 + 0.50 * sin(t / 5.0)
                else -> 3.10 + 0.60 * sin(t / 5.0)
            }
        )
        val maxKml = if (isBike || v?.fuel == "CNG") 120.0 else 99.9
        val instKml = if (spd > 1.0 && fuelLh > 0.05) round1((spd / (fuelLh * fuelCalFactor)).coerceIn(0.0, maxKml)) else 0.0

        synchronized(stateLock) {
            liveTimestamp = nowTime()
            liveRpm = rpm; liveSpeedKmh = spd; liveCoolantC = coolant; liveIntakeTempC = 34
            liveEngineLoadPct = load
            liveMapKpa = if (v?.isTurbo == true) 128 else 56
            liveBaroKpa = 100
            liveBoostBar = if (v?.isTurbo == true) 0.28 else -0.44
            liveMafGs = if (isBike) 4.2 else 14.5
            liveFuelRailBar = rail
            liveEgrCmdPct = if (isDiesel) 16.0 else null
            liveThrottlePct = round1(18.0 + 8.0 * sin(t / 5.0))
            liveStftPct = if (!isDiesel) round1(1.6 * sin(t / 2.0)) else null
            liveLtftPct = if (!isDiesel) 2.3 else null
            liveO2V = if (!isDiesel) round2(0.45 + 0.32 * sin(t * 2.0)) else null
            liveTimingDeg = if (!isDiesel) round1(14.5 + 4.0 * sin(t / 4.0)) else null
            liveRuntimeSec = (t.toInt() % 3600)
            liveDistMilKm = 0; liveDistClrKm = 215
            liveEcuVoltage = volts; liveAdapterVoltage = "${volts}V"
            liveFuelRateLh = fuelLh; liveInstKml = instKml

            if (v?.isFordMode22 == true) {
                fordVpwrV = volts; fordVrefV = 5.00; fordEctV = 0.92; fordIatV = 2.15
                fordAcSwitch = "ON"; fordAcHeadPressure = "NORMAL"; fordAcWotCutout = "OFF"
                fordFanLowCmd = "ON"; fordFanLowActual = "ON"; fordFanHighCmd = "OFF"; fordFanHighActual = "OFF"
                fordMisfireFlag = "NO"
            } else {
                fordAcSwitch = if (v?.hasAc == false) null else (if (manualAcToggle) "ON" else "OFF")
                fordMisfireFlag = "NO"
            }
            updateDerivedDiagnostics()
            updateAutoFuelMeter()
            markDirtyLocked()
        }
    }

    private fun estimateFuelFlowLh(directRate: Double?): Double? {
        if (directRate != null && directRate >= 0.0) return directRate
        val rpmVal = liveRpm?.toDouble() ?: 0.0
        val spdVal = liveSpeedKmh ?: 0.0
        val load = liveEngineLoadPct ?: 25.0
        val thr = liveThrottlePct
        val fuelType = selectedVehicle?.fuel

        // Realistic Deceleration Fuel Cut-Off (DFCO) during in-gear coasting so MAF/MAP airflow doesn't log phantom burn
        if (spdVal > 12.0 && rpmVal > 1200.0) {
            if (fuelType == "Diesel" && load <= 3.0) return 0.05
            if (fuelType != "Diesel" && load <= 10.0 && (thr == null || thr <= 12.0)) return 0.0
        }

        var maf = liveMafGs
        if (maf == null) {
            val mp = liveMapKpa?.toDouble()
            val iat = liveIntakeTempC?.toDouble() ?: 35.0
            if (rpmVal > 200.0 && mp != null && mp > 10.0) {
                val imap = rpmVal * mp / (iat + 273.15)
                maf = (imap / 120.0) * 0.80 * vehDisplacementL * (28.97 / 8.314)
            }
        }
        if (maf == null || maf <= 0.05) return null
        return when (fuelType) {
            "Diesel" -> {
                val estAfr = max(18.0, 44.0 - (load * 0.25))
                round2((maf * 3600.0) / (estAfr * 835.0))
            }
            // CNG is measured in kg (km/kg, kg/h): convert fuel mass flow g/h -> kg/h via 1000.0 g/kg!
            "CNG" -> round2((maf * 3600.0) / (17.2 * 1000.0))
            else -> round2((maf * 3600.0) / (14.7 * 745.0))
        }
    }

    private fun pollOnceReal(): Long {
        val v = selectedVehicle
        val runAll = (pollTick == 0)
        var ecuValidHits = 0

        var rRpm: Int? = null; var rSpd: Double? = null; var rLoad: Double? = null
        var rThr: Double? = null; var rMaf: Double? = null; var rMap: Int? = null
        var rRail: Double? = null; var rStft: Double? = null
        var rAdapV: String? = null; var rEct: Int? = null; var rIat: Int? = null
        var rEcuV: Double? = null; var rDirectFr: Double? = null; var rEgr: Double? = null
        var rLtft: Double? = null; var rTim: Double? = null; var rO2: Double? = null
        var rBaro: Int? = null; var rRun: Int? = null; var rMilKm: Int? = null; var rClrKm: Int? = null
        var rAcSw: String? = null; var rAcHp: String? = null; var rAcWot: String? = null
        var rFLoC: String? = null; var rFLoA: String? = null; var rFHiC: String? = null; var rFHiA: String? = null
        var rMisf: String? = null; var rVpwr: Double? = null; var rVref: Double? = null
        var rEctV: Double? = null; var rIatV: Double? = null
        var rFipw: Double? = null; var rMfd: Double? = null; var rFTemp: Int? = null
        val newM22 = mutableMapOf<String, String>()
        var ioElapsedMs = 0L

        synchronized(ioLock) {
            val ioStartMs = SystemClock.elapsedRealtime()

            // FAST CLUSTER 1: Single-frame CAN Multi-PID (010C0D = RPM + Speed in 1 round-trip!) with seamless fallback
            var gotMultiRpmSpd = false
            if (isCanProtocol && canMultiPidRpmSpd >= 0) {
                val cmd = if (useCanFrameHint) "010C0D1" else "010C0D"
                val mRes = rawCmdEx(cmd, timeoutMs = 360L)
                val mb = extractHexBytes(mRes.lines, "410C")
                if (mb != null && mb.size >= 4 && mb[2] == 0x0D) {
                    canMultiPidRpmSpd = 1
                    rRpm = (((mb[0] * 256) + mb[1]) / 4.0).roundToInt()
                    rSpd = mb[3].toDouble()
                    ecuValidHits += 2
                    gotMultiRpmSpd = true
                } else if (mRes.gotPrompt) {
                    // ECU or clone doesn't pack 010C+010D in a single frame -> fallback permanently to single-PID
                    canMultiPidRpmSpd = -1
                }
            }
            if (!gotMultiRpmSpd) {
                queryMode01("010C", "410C")?.takeIf { it.size >= 2 }?.let {
                    rRpm = (((it[0] * 256) + it[1]) / 4.0).roundToInt(); ecuValidHits++
                }
                queryMode01("010D", "410D")?.firstOrNull()?.let {
                    rSpd = it.toDouble(); ecuValidHits++
                }
            }

            // FAST CLUSTER 2: Single-frame CAN Multi-PID (010411 = Load + Throttle in 1 round-trip!) with seamless fallback
            var gotMultiLoadThr = false
            if (isCanProtocol && canMultiPidLoadThr >= 0 && !unsupportedPids.contains("0111")) {
                val cmd = if (useCanFrameHint) "0104111" else "010411"
                val mRes = rawCmdEx(cmd, timeoutMs = 360L)
                val mb = extractHexBytes(mRes.lines, "4104")
                if (mb != null && mb.size >= 3 && mb[1] == 0x11) {
                    canMultiPidLoadThr = 1
                    rLoad = round1(mb[0] * 100.0 / 255.0)
                    rThr = round1(mb[2] * 100.0 / 255.0)
                    ecuValidHits += 2
                    gotMultiLoadThr = true
                } else if (mRes.gotPrompt) {
                    canMultiPidLoadThr = -1
                }
            }
            if (!gotMultiLoadThr) {
                queryMode01("0104", "4104")?.firstOrNull()?.let {
                    rLoad = round1(it * 100.0 / 255.0); ecuValidHits++
                }
                if (ecuValidHits > 0) {
                    queryMode01("0111", "4111")?.firstOrNull()?.let { rThr = round1(it * 100.0 / 255.0) }
                }
            }

            if (ecuValidHits == 0) {
                val rv = queryAdapterVoltageAlive()
                synchronized(stateLock) {
                    if (rv != null) liveAdapterVoltage = rv
                    liveTimestamp = nowTime()
                    markDirtyLocked()
                }
                return -1L
            }
            pollTick++

            // FAST CLUSTER 3: Primary airflow / fuel-rate / rail / STFT sensors
            if (v?.fuel != "CNG" && (directFuelRateSupported || runAll)) {
                queryMode01("015E", "415E")?.takeIf { it.size >= 2 }?.let {
                    directFuelRateSupported = true
                    rDirectFr = round2(((it[0] * 256) + it[1]) * 0.05)
                }
            }
            if (!directFuelRateSupported || runAll) {
                queryMode01("0110", "4110")?.takeIf { it.size >= 2 }?.let { rMaf = round2(((it[0] * 256) + it[1]) / 100.0) }
            }
            if (unsupportedPids.contains("0110") || v?.isTurbo == true || runAll) {
                queryMode01("010B", "410B")?.firstOrNull()?.let { rMap = it }
            }
            if (v?.isDieselOrGdi == true) {
                queryMode01("0123", "4123")?.takeIf { it.size >= 2 }?.let { rRail = round1(((it[0] * 256) + it[1]) * 0.1) }
            }
            if (v?.isDiesel != true) {
                queryMode01("0106", "4106")?.firstOrNull()?.let { rStft = round1((it - 128) * 100.0 / 128.0) }
            }

            // SMOOTH 1-PID-PER-TICK SECONDARY SCHEDULER (eliminates 600-1200ms burst lag spikes!)
            val secondaryList = buildList {
                add("0105"); add("0142"); add("ATRV"); add("010F")
                if (v?.isDiesel == true) {
                    add("012C")
                } else {
                    add("0107"); add("010E"); add("O2_B1S1")
                }
                if (!unsupportedPids.contains("010B") && v?.isTurbo != true && !unsupportedPids.contains("0110")) {
                    add("010B")
                }
                if (v?.fuel != "CNG" && !directFuelRateSupported && !unsupportedPids.contains("015E")) {
                    add("015E")
                }
            }

            val slowList = buildList {
                if (v?.isDieselOrGdi == true || v?.isTurbo == true) add("0133")
                add("011F"); add("0121"); add("0131")
            }

            fun pollSecondaryItem(item: String) {
                when (item) {
                    "ATRV" -> rAdapV = queryAdapterVoltageAlive()
                    "0105" -> queryMode01("0105", "4105")?.firstOrNull()?.let { rEct = it - 40 }
                    "010F" -> queryMode01("010F", "410F")?.firstOrNull()?.let { rIat = it - 40 }
                    "0142" -> queryMode01("0142", "4142")?.takeIf { it.size >= 2 }?.let { rEcuV = round2(((it[0] * 256) + it[1]) / 1000.0) }
                    "012C" -> queryMode01("012C", "412C")?.firstOrNull()?.let { rEgr = round1(it * 100.0 / 255.0) }
                    "0107" -> queryMode01("0107", "4107")?.firstOrNull()?.let { rLtft = round1((it - 128) * 100.0 / 128.0) }
                    "010E" -> queryMode01("010E", "410E")?.firstOrNull()?.let { rTim = round1((it / 2.0) - 64.0) }
                    "O2_B1S1" -> {
                        val nb = queryMode01("0114", "4114")?.firstOrNull()
                        if (nb != null) {
                            rO2 = round2(nb / 200.0)
                        } else if (unsupportedPids.contains("0114")) {
                            // Modern BS6 wideband AFR sensor fallback (PID 0124: bytes C,D -> 0..8V)
                            queryMode01("0124", "4124")?.takeIf { it.size >= 4 }?.let {
                                rO2 = round2((((it[2] * 256) + it[3]) * 8.0) / 65536.0)
                            }
                        }
                    }
                    "010B" -> queryMode01("010B", "410B")?.firstOrNull()?.let { rMap = it }
                    "015E" -> queryMode01("015E", "415E")?.takeIf { it.size >= 2 }?.let {
                        directFuelRateSupported = true
                        rDirectFr = round2(((it[0] * 256) + it[1]) * 0.05)
                    }
                    "0133" -> queryMode01("0133", "4133")?.firstOrNull()?.let { rBaro = it }
                    "011F" -> queryMode01("011F", "411F")?.takeIf { it.size >= 2 }?.let { rRun = (it[0] * 256) + it[1] }
                    "0121" -> queryMode01("0121", "4121")?.takeIf { it.size >= 2 }?.let { rMilKm = (it[0] * 256) + it[1] }
                    "0131" -> queryMode01("0131", "4131")?.takeIf { it.size >= 2 }?.let { rClrKm = (it[0] * 256) + it[1] }
                }
            }

            if (runAll) {
                for (item in secondaryList) pollSecondaryItem(item)
                for (item in slowList) pollSecondaryItem(item)
            } else {
                // Exactly 1 secondary PID per fast tick (every 5th tick picks 1 slow PID instead) -> flat <60ms cycle!
                if (pollTick % 5 == 0 && slowList.isNotEmpty()) {
                    pollSecondaryItem(slowList[slowCursor % slowList.size])
                    slowCursor++
                } else if (secondaryList.isNotEmpty()) {
                    pollSecondaryItem(secondaryList[secondaryCursor % secondaryList.size])
                    secondaryCursor++
                }
            }

            if (v?.isFordMode22 == true && (runAll || pollTick % 4 == 0)) {
                val allM22 = buildList {
                    add("221101" to "621101"); add("221102" to "621102")
                    add("221103" to "621103"); add("22110E" to "62110E")
                    if (v.isFordTdci) { add("221410" to "621410"); add("221412" to "621412") }
                    add("221104" to "621104"); add("221172" to "621172")
                    add("221155" to "621155"); add("22114D" to "62114D"); add("22114A" to "62114A")
                    if (v.isFordTdci) add("22114F" to "62114F")
                }.filterNot { unsupportedPids.contains(it.first) }

                val batch = if (runAll) allM22 else if (allM22.isNotEmpty()) {
                    // Poll 2 Mode 22 PIDs per 4th tick instead of all 12 at once -> zero gauge freeze!
                    val idx1 = fordM22Cursor % allM22.size
                    val idx2 = (fordM22Cursor + 1) % allM22.size
                    fordM22Cursor += 2
                    if (idx1 == idx2) listOf(allM22[idx1]) else listOf(allM22[idx1], allM22[idx2])
                } else emptyList()

                if (batch.isNotEmpty()) {
                    rawCmd("ATSH7E0", timeoutMs = 550L)
                    try {
                        for ((req, pref) in batch) {
                            val mb = queryMode22(req, pref) ?: continue
                            if (mb.isEmpty()) continue
                            newM22[req] = mb.joinToString(" ") { String.format(Locale.US, "%02X", it) }
                            when (req) {
                                "221101" -> rAcSw = if ((mb[0] and 0x01) != 0) "ON" else "OFF"
                                "221102" -> {
                                    rAcHp = if ((mb[0] and 0x01) != 0) "HIGH/OPEN" else "NORMAL"
                                    rMisf = if ((mb[0] and 0x20) != 0) "YES" else "NO"
                                }
                                "221103" -> {
                                    rFLoC = if ((mb[0] and 0x04) != 0) "ON" else "OFF"
                                    rFHiC = if ((mb[0] and 0x08) != 0) "ON" else "OFF"
                                }
                                "221104" -> rAcWot = if ((mb[0] and 0x01) != 0) "CUTOUT" else "OFF"
                                "22110E" -> {
                                    rFLoA = if ((mb[0] and 0x04) != 0) "ON" else "OFF"
                                    rFHiA = if ((mb[0] and 0x08) != 0) "ON" else "OFF"
                                }
                                "221172" -> rVpwr = round2(mb[0] / 16.0)
                                "221155" -> rVref = round2(mb[0] * 5.0 / 255.0)
                                "22114D" -> rEctV = round2(mb[0] * 5.0 / 255.0)
                                "22114A" -> rIatV = round2(mb[0] * 5.0 / 255.0)
                                "221410" -> if (mb.size >= 2) rFipw = round2(((mb[0] * 256) + mb[1]) * 0.008)
                                "221412" -> if (mb.size >= 2) rMfd = round2(((mb[0] * 256) + mb[1]) * 0.0625)
                                "22114F" -> rFTemp = mb[0] - 40
                            }
                        }
                    } finally {
                        try { rawCmd("ATSH7DF", timeoutMs = 550L) } catch (_: Exception) {}
                    }
                }
            }
            ioElapsedMs = max(1L, SystemClock.elapsedRealtime() - ioStartMs)
        }

        synchronized(stateLock) {
            rRpm?.let { liveRpm = it }; rSpd?.let { liveSpeedKmh = it }; rLoad?.let { liveEngineLoadPct = it }
            rThr?.let { liveThrottlePct = it }; rMaf?.let { liveMafGs = it }; rMap?.let { liveMapKpa = it }
            rRail?.let { liveFuelRailBar = it }; rStft?.let { liveStftPct = it }
            rAdapV?.let { liveAdapterVoltage = it }; rEct?.let { liveCoolantC = it }; rIat?.let { liveIntakeTempC = it }
            rEcuV?.let { liveEcuVoltage = it }; rEgr?.let { liveEgrCmdPct = it }
            rLtft?.let { liveLtftPct = it }; rTim?.let { liveTimingDeg = it }; rO2?.let { liveO2V = it }
            rBaro?.let { liveBaroKpa = it }; rRun?.let { liveRuntimeSec = it }
            rMilKm?.let { liveDistMilKm = it }; rClrKm?.let { liveDistClrKm = it }
            rAcSw?.let { fordAcSwitch = it }; rAcHp?.let { fordAcHeadPressure = it }; rAcWot?.let { fordAcWotCutout = it }
            rFLoC?.let { fordFanLowCmd = it }; rFLoA?.let { fordFanLowActual = it }
            rFHiC?.let { fordFanHighCmd = it }; rFHiA?.let { fordFanHighActual = it }
            rMisf?.let { fordMisfireFlag = it }; rVpwr?.let { fordVpwrV = it }; rVref?.let { fordVrefV = it }
            rEctV?.let { fordEctV = it }; rIatV?.let { fordIatV = it }
            rFipw?.let { fipwMs = it }; rMfd?.let { mfdMg = it }; rFTemp?.let { fuelTempC = it }
            rawMode22Dump.putAll(newM22)

            liveMapKpa?.let { mp ->
                val baro = (liveBaroKpa ?: 101).toDouble()
                liveBoostBar = round2((mp - baro) / 100.0)
            }
            if ((liveRpm ?: 0) <= 150) {
                liveFuelRateLh = 0.0
            } else {
                estimateFuelFlowLh(rDirectFr)?.let { liveFuelRateLh = it }
            }
            val spd = liveSpeedKmh
            val flh = liveFuelRateLh
            val maxKml = if (v?.isBike == true || v?.fuel == "CNG") 120.0 else 99.9
            liveInstKml = if (spd != null && spd > 1.0 && flh != null && flh > 0.05) {
                round1((spd / (flh * fuelCalFactor)).coerceIn(0.0, maxKml))
            } else 0.0
            liveTimestamp = nowTime()

            updateDerivedDiagnostics()
            updateAutoFuelMeter()
            markDirtyLocked()
        }
        return ioElapsedMs
    }

    fun getSnapshot(): UiSnapshot {
        synchronized(stateLock) {
            cachedSnapshot?.let { if (cachedSnapshotVersion == stateVersion) return it }
            val v = selectedVehicle
            val cylCount = v?.cylinders ?: 4
            val cylList = (1..cylCount).map { c ->
                CylinderState(c, cylStatus[c] ?: "UNKNOWN", cylDtcs[c] ?: emptyList())
            }
            val allDtcs = buildList {
                storedDtcs.forEach { add(DtcEntry("Stored (03)", it.first, it.second)) }
                pendingDtcs.forEach { add(DtcEntry("Pending (07)", it.first, it.second)) }
                permanentDtcs.forEach { add(DtcEntry("Permanent (0A)", it.first, it.second)) }
            }
            val avgKml = if (fuelBurnedLiters > 0.01 && fuelDistanceKm > 0.05) round1((fuelDistanceKm / fuelBurnedLiters).coerceIn(0.0, 120.0)) else 0.0
            val costInr = round2(fuelBurnedLiters * fuelPriceInr)
            val costPerKm = if (fuelDistanceKm > 0.05) round2(costInr / fuelDistanceKm) else 0.0
            val avgSpeed = when {
                fuelTotalRunSec >= 2.0 && fuelDistanceKm > 0.0 -> round1((fuelDistanceKm / (fuelTotalRunSec / 3600.0)).coerceIn(0.0, 240.0))
                fuelSpeedSamples > 0 -> round1(fuelSpeedSum / fuelSpeedSamples)
                else -> 0.0
            }
            val acPct = if (fuelTotalRunSec > 1.0 && (v?.hasAc != false)) round1((fuelAcRunSec / fuelTotalRunSec) * 100.0) else 0.0

            val m22Text = if (rawMode22Dump.isEmpty()) "No Mode 22 responses yet."
            else rawMode22Dump.entries.joinToString("\n") { "${it.key}  ->  ${it.value}" }

            val traceText = if (rawTraceLog.isEmpty()) "No command trace yet."
            else rawTraceLog.joinToString("\n")

            if (cachedChartHistVersion != chartHistVersion) {
                cachedChartHistVersion = chartHistVersion
                cRpmHist = rpmHist.toFloatArray()
                cLoadHist = loadHist.toFloatArray()
                cRailHist = railHist.toFloatArray()
                cEctHist = ectHist.toFloatArray()
                cVoltHist = voltHist.toFloatArray()
                cFuelHist = fuelHist.toFloatArray()
                cStftHist = stftHist.toFloatArray()
                cLtftHist = ltftHist.toFloatArray()
            }
            val built = UiSnapshot(
                version = stateVersion,
                vehicle = v,
                connected = connected,
                demoMode = demoMode,
                connectionState = connectionState,
                autoReconnect = autoReconnect,
                autoConnectLaunch = autoConnectOnLaunch,
                autoWakeOnCar = autoWakeOnCar,
                autoWakeOnPower = autoWakeOnPower,
                triggerMac = triggerMacAddress,
                triggerName = triggerDeviceName,
                lastMac = lastMacAddress,
                lastDeviceName = lastDeviceName,
                standbyAttempts = standbyAttemptCount,
                lastError = lastError,
                statusMessage = statusMessage,
                adapterVersion = adapterVersion,
                adapterProtocol = adapterProtocol,
                adapterPort = adapterPort,
                pollLatencyMs = pollLatencyMs,
                totalPolls = totalPolls,
                dropCount = dropCount,
                reconnectCount = reconnectCount,
                fastCanMode = useCanFrameHint,
                skippedPids = unsupportedPids.size,
                timestamp = liveTimestamp,
                rpm = liveRpm,
                speedKmh = liveSpeedKmh,
                coolantC = liveCoolantC,
                intakeTempC = liveIntakeTempC,
                engineLoadPct = liveEngineLoadPct,
                mapKpa = liveMapKpa,
                baroKpa = liveBaroKpa,
                boostBar = liveBoostBar,
                mafGs = liveMafGs,
                fuelRailBar = liveFuelRailBar,
                egrCmdPct = liveEgrCmdPct,
                throttlePct = liveThrottlePct,
                stftPct = liveStftPct,
                ltftPct = liveLtftPct,
                o2V = liveO2V,
                timingDeg = liveTimingDeg,
                runtimeSec = liveRuntimeSec,
                distMilKm = liveDistMilKm,
                distClrKm = liveDistClrKm,
                ecuVoltage = liveEcuVoltage,
                adapterVoltage = liveAdapterVoltage,
                fuelRateLh = liveFuelRateLh?.let { round2(it * fuelCalFactor) },
                instKml = liveInstKml,
                fordVpwrV = fordVpwrV,
                fordVrefV = fordVrefV,
                fordEctV = fordEctV,
                fordIatV = fordIatV,
                fordAcSwitch = fordAcSwitch,
                fordAcHeadPressure = fordAcHeadPressure,
                fordAcWotCutout = fordAcWotCutout,
                fordFanLowCmd = fordFanLowCmd,
                fordFanLowActual = fordFanLowActual,
                fordFanHighCmd = fordFanHighCmd,
                fordFanHighActual = fordFanHighActual,
                fordMisfireFlag = fordMisfireFlag,
                voltageNum = parseVoltageNumber(),
                voltMinSession = voltMinSession,
                voltMaxSession = voltMaxSession,
                chargingState = chargingState,
                chargingTone = chargingTone,
                thermalZone = thermalZone,
                thermalTone = thermalTone,
                fanLowMismatch = fanLowMismatch,
                fanHighMismatch = fanHighMismatch,
                cylinders = cylList,
                railStatus = railStatus,
                railRippleBar = railRippleBar,
                idleRpmJitter = idleRpmJitter,
                idleSmoothness = idleSmoothness,
                fuelTrimStatus = fuelTrimStatus,
                fuelTrimTone = fuelTrimTone,
                fipwMs = fipwMs,
                mfdMg = mfdMg,
                fuelTempC = fuelTempC,
                probeRunning = probeRunning,
                probeLastRun = probeLastRun,
                probeFound = probeFound,
                fuelStartTime = fuelMeterStartTime.ifBlank { nowDateTime() },
                fuelLastSave = fuelMeterLastSave.ifBlank { "--" },
                avgKml = avgKml,
                distanceKm = round2(fuelDistanceKm),
                fuelBurnedLiters = round2(fuelBurnedLiters),
                costInr = costInr,
                costPerKm = costPerKm,
                movingSec = fuelMovingSec.roundToInt(),
                idleSec = fuelIdleSec.roundToInt(),
                acRunSec = fuelAcRunSec.roundToInt(),
                acPct = acPct,
                acDistanceKm = round2(fuelAcDistanceKm),
                acRunningNow = isAcCurrentlyRunning(),
                acSourceMode = acSourceMode,
                manualAcToggle = manualAcToggle,
                avgSpeed = avgSpeed,
                maxSpeed = round1(fuelMaxSpeed),
                maxCoolant = round1(fuelMaxCoolant),
                runsCount = fuelRunsCount,
                fuelPriceInr = fuelPriceInr,
                fuelCalFactor = fuelCalFactor,
                fuelHistory = fuelHistoryCache,
                milOn = milOn,
                dtcCount = dtcCount,
                dtcs = allDtcs,
                freezeFrameText = freezeFrameText,
                lastHealthScan = lastHealthScan,
                vin = vin,
                calId = calId,
                supportedPids01 = supportedPids01,
                ecuHeaders = ecuHeaders,
                rawMode22Text = m22Text,
                rawTraceText = traceText,
                rpmHist = cRpmHist,
                loadHist = cLoadHist,
                railHist = cRailHist,
                ectHist = cEctHist,
                voltHist = cVoltHist,
                fuelHist = cFuelHist,
                stftHist = cStftHist,
                ltftHist = cLtftHist
            )
            cachedSnapshot = built
            cachedSnapshotVersion = stateVersion
            return built
        }
    }
}
