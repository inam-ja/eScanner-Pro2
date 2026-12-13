package com.escanner.pro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ThemeAccent(
    val id: String,
    val label: String,
    val primary: Int,
    val lightText: Int,
    val tintBgLight: Int,
    val tintBorderLight: Int,
    val tintBgDark: Int,
    val tintBorderDark: Int
)

data class BackgroundStyle(
    val id: String,
    val label: String,
    val isNight: Boolean,
    val bg: Int,
    val surface: Int,
    val track: Int,
    val border: Int,
    val headerBg: Int,
    val headerBar: Int,
    val headerBorder: Int,
    val swatchPreview: Int
)

data class VehicleProfile(
    val id: String,
    val category: String,
    val brand: String,
    val model: String,
    val engine: String,
    val years: String,
    val fuel: String,
    val cylinders: Int,
    val firingOrder: String,
    val aspiration: String,
    val injection: String,
    val protocol: String,
    val obdProfile: String,
    val hasAc: Boolean,
    val maxRpm: Int,
    val idleRpmMin: Int,
    val idleRpmMax: Int,
    val defaultFuelPrice: Double,
    val connector: String,
    val features: List<String>
) {
    val isBike: Boolean get() = category == "bike"
    val isFordMode22: Boolean get() = obdProfile == "FORD_TDCI_M22" || obdProfile == "FORD_PETROL_M22"
    val isFordTdci: Boolean get() = obdProfile == "FORD_TDCI_M22"
    val isDiesel: Boolean get() = fuel == "Diesel" || injection == "CRDI"
    val isDieselOrGdi: Boolean get() = isDiesel || injection == "GDI"
    val isTurbo: Boolean get() = aspiration == "Turbo"
    val fuelUnit: String get() = if (fuel == "CNG") "kg" else "L"
    val displayTitle: String get() = "$brand $model"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("category", category)
        put("brand", brand)
        put("model", model)
        put("engine", engine)
        put("years", years)
        put("fuel", fuel)
        put("cylinders", cylinders)
        put("firingOrder", firingOrder)
        put("aspiration", aspiration)
        put("injection", injection)
        put("protocol", protocol)
        put("obdProfile", obdProfile)
        put("hasAc", hasAc)
        put("maxRpm", maxRpm)
        put("idleRpmMin", idleRpmMin)
        put("idleRpmMax", idleRpmMax)
        put("defaultFuelPrice", defaultFuelPrice)
        put("connector", connector)
        put("features", JSONArray().apply { features.forEach { put(it) } })
    }

    companion object {
        fun fromJson(o: JSONObject): VehicleProfile {
            val cat = o.optString("category", "car")
            val fuel = o.optString("fuel", "Petrol")
            val cyl = o.optInt("cylinders", 4).coerceIn(1, 6)
            val defFire = when (cyl) {
                1 -> "1"
                2 -> "1-2"
                3 -> "1-2-3"
                6 -> "1-5-3-6-2-4"
                else -> "1-3-4-2"
            }
            val featsArr = o.optJSONArray("features")
            val feats = mutableListOf<String>()
            if (featsArr != null) {
                for (i in 0 until featsArr.length()) {
                    feats.add(featsArr.optString(i))
                }
            }
            return VehicleProfile(
                id = o.optString("id", "generic"),
                category = cat,
                brand = o.optString("brand", "Generic"),
                model = o.optString("model", "OBD2 Vehicle"),
                engine = o.optString("engine", "Standard OBD-II"),
                years = o.optString("years", "OBD2"),
                fuel = fuel,
                cylinders = cyl,
                firingOrder = o.optString("firingOrder", defFire),
                aspiration = o.optString("aspiration", "NA"),
                injection = o.optString("injection", if (fuel == "Diesel") "CRDI" else if (cat == "bike") "FI" else "MPFI"),
                protocol = o.optString("protocol", "ISO 15765-4 CAN / Auto"),
                obdProfile = o.optString("obdProfile", if (cat == "bike") "BIKE_FI" else if (fuel == "Diesel") "DIESEL_CRDI" else "PETROL_NA"),
                hasAc = o.optBoolean("hasAc", cat != "bike"),
                maxRpm = o.optInt("maxRpm", if (cat == "bike") 10500 else if (fuel == "Diesel") 5000 else 7000),
                idleRpmMin = o.optInt("idleRpmMin", if (cat == "bike") 1100 else 650),
                idleRpmMax = o.optInt("idleRpmMax", if (cat == "bike") 1650 else 1150),
                defaultFuelPrice = o.optDouble("defaultFuelPrice", if (fuel == "Diesel") 90.5 else if (fuel == "CNG") 82.0 else 98.5),
                connector = o.optString("connector", if (cat == "bike") "6-Pin Euro5 OBD2" else "16-Pin Standard OBD-II"),
                features = feats
            )
        }
    }
}

object VehicleCatalog {
    @Volatile
    private var cached: List<VehicleProfile>? = null

    fun load(context: Context): List<VehicleProfile> {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val out = mutableListOf<VehicleProfile>()
            try {
                val raw = context.assets.open("vehicles.json").bufferedReader().use { it.readText() }
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    out.add(VehicleProfile.fromJson(arr.getJSONObject(i)))
                }
            } catch (_: Exception) {
            }
            if (out.isNotEmpty()) cached = out
            return out
        }
    }
}

data class PairedBtDevice(val name: String, val address: String) {
    override fun toString(): String = "$name ($address)"
}

data class DtcEntry(val category: String, val code: String, val desc: String)

data class ProbeEntry(val pid: String, val label: String, val rawHex: String)

data class CylinderState(val index: Int, val status: String, val dtcs: List<String>)

data class FuelRunRecord(
    val id: String,
    val vehicle: String,
    val startDate: String,
    val resetDate: String,
    val distanceKm: Double,
    val fuelLiters: Double,
    val avgKml: Double,
    val costInr: Double,
    val acMin: Double,
    val acPct: Double,
    val runs: Int,
    val fuelUnit: String = "L"
)

enum class CardTone { NEUTRAL, INFO, OK, WARN, CRIT }

data class UiSnapshot(
    val version: Long,
    val vehicle: VehicleProfile?,
    val connected: Boolean,
    val demoMode: Boolean,
    val connectionState: String,
    val autoReconnect: Boolean,
    val autoConnectLaunch: Boolean,
    val autoWakeOnCar: Boolean,
    val autoWakeOnPower: Boolean,
    val triggerMac: String,
    val triggerName: String,
    val lastMac: String,
    val lastDeviceName: String,
    val standbyAttempts: Int,
    val lastError: String?,
    val statusMessage: String?,

    // Adapter & speed
    val adapterVersion: String?,
    val adapterProtocol: String?,
    val adapterPort: String?,
    val pollLatencyMs: Long,
    val totalPolls: Int,
    val dropCount: Int,
    val reconnectCount: Int,
    val fastCanMode: Boolean,
    val skippedPids: Int,

    // Live readings
    val timestamp: String?,
    val rpm: Int?,
    val speedKmh: Double?,
    val coolantC: Int?,
    val intakeTempC: Int?,
    val engineLoadPct: Double?,
    val mapKpa: Int?,
    val baroKpa: Int?,
    val boostBar: Double?,
    val mafGs: Double?,
    val fuelRailBar: Double?,
    val egrCmdPct: Double?,
    val throttlePct: Double?,
    val stftPct: Double?,
    val ltftPct: Double?,
    val o2V: Double?,
    val timingDeg: Double?,
    val runtimeSec: Int?,
    val distMilKm: Int?,
    val distClrKm: Int?,
    val ecuVoltage: Double?,
    val adapterVoltage: String?,
    val fuelRateLh: Double?,
    val instKml: Double,

    // Ford Mode 22
    val fordVpwrV: Double?,
    val fordVrefV: Double?,
    val fordEctV: Double?,
    val fordIatV: Double?,
    val fordAcSwitch: String?,
    val fordAcHeadPressure: String?,
    val fordAcWotCutout: String?,
    val fordFanLowCmd: String?,
    val fordFanLowActual: String?,
    val fordFanHighCmd: String?,
    val fordFanHighActual: String?,
    val fordMisfireFlag: String?,

    // Derived electrical & thermal
    val voltageNum: Double?,
    val voltMinSession: Double?,
    val voltMaxSession: Double?,
    val chargingState: String,
    val chargingTone: CardTone,
    val thermalZone: String,
    val thermalTone: CardTone,
    val fanLowMismatch: Boolean,
    val fanHighMismatch: Boolean,

    // Injectors & cylinders
    val cylinders: List<CylinderState>,
    val railStatus: String,
    val railRippleBar: Double?,
    val idleRpmJitter: Int?,
    val idleSmoothness: String,
    val fuelTrimStatus: String,
    val fuelTrimTone: CardTone,
    val fipwMs: Double?,
    val mfdMg: Double?,
    val fuelTempC: Int?,
    val probeRunning: Boolean,
    val probeLastRun: String?,
    val probeFound: List<ProbeEntry>,

    // Auto-saving fuel meter
    val fuelStartTime: String,
    val fuelLastSave: String,
    val avgKml: Double,
    val distanceKm: Double,
    val fuelBurnedLiters: Double,
    val costInr: Double,
    val costPerKm: Double,
    val movingSec: Int,
    val idleSec: Int,
    val acRunSec: Int,
    val acPct: Double,
    val acDistanceKm: Double,
    val acRunningNow: Boolean,
    val acSourceMode: String,
    val manualAcToggle: Boolean,
    val avgSpeed: Double,
    val maxSpeed: Double,
    val maxCoolant: Double,
    val runsCount: Int,
    val fuelPriceInr: Double,
    val fuelCalFactor: Double,
    val fuelHistory: List<FuelRunRecord>,

    // Health & ECU
    val milOn: Boolean,
    val dtcCount: Int,
    val dtcs: List<DtcEntry>,
    val freezeFrameText: String,
    val lastHealthScan: String?,
    val vin: String?,
    val calId: String?,
    val supportedPids01: List<String>,
    val ecuHeaders: List<String>,
    val rawMode22Text: String,
    val rawTraceText: String,

    // Chart histories (persisted across screen rotation & theme switches!)
    val rpmHist: FloatArray,
    val loadHist: FloatArray,
    val railHist: FloatArray,
    val ectHist: FloatArray,
    val voltHist: FloatArray,
    val fuelHist: FloatArray,
    val stftHist: FloatArray,
    val ltftHist: FloatArray
)
