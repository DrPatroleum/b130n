package pl.drpatroleum.gdzie

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellIdentityNr
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

/** Jedna komórka sieci (antena na maszcie), już „przetłumaczona” na czytelne pola. */
data class Cell(
    val tech: String,          // np. „4G (LTE)”
    val radio: String,         // GSM / UMTS / LTE / NR (dla OpenCellID)
    val registered: Boolean,
    val mcc: String?,
    val mnc: String?,
    val operatorName: String?,
    val area: Int?,            // LAC albo TAC
    val cellId: Long?,         // pełny identyfikator komórki
    val station: Long?,        // numer stacji (eNB / RNC)
    val sector: Int?,          // numer anteny na stacji
    val pci: Int?,             // fizyczny identyfikator anteny (PCI / PSC / BSIC)
    val band: String?,
    val freqMhz: Double?,
    val dbm: Int?,             // siła sygnału (RSRP dla LTE/5G)
    val rsrq: Int?,
    val sinr: Int?,
    val distanceM: Int?,       // z Timing Advance
) {
    val key: String get() = "$radio-$mcc-$mnc-$area-$cellId-$pci"
}

private fun ok(v: Int) = v != CellInfo.UNAVAILABLE && v != Int.MIN_VALUE
private fun okOrNull(v: Int) = if (ok(v)) v else null

object Cells {
    suspend fun read(ctx: Context): List<Cell> {
        if (!Perms.fine(ctx)) return emptyList()
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return emptyList()
        val raw = runCatching {
            (if (Build.VERSION.SDK_INT >= 29) fresh(ctx, tm) else null) ?: allCells(tm)
        }.getOrNull() ?: return emptyList()
        return raw.mapNotNull { runCatching { parse(it) }.getOrNull() }
            .sortedWith(compareBy<Cell>({ !it.registered }, { -(it.dbm ?: -200) }))
    }

    @SuppressLint("MissingPermission")
    private fun allCells(tm: TelephonyManager): List<CellInfo>? = tm.allCellInfo

    @SuppressLint("MissingPermission")
    @RequiresApi(29)
    private suspend fun fresh(ctx: Context, tm: TelephonyManager): List<CellInfo>? = withTimeoutOrNull(2500) {
        suspendCancellableCoroutine { cont ->
            tm.requestCellInfoUpdate(ctx.mainExecutor, object : TelephonyManager.CellInfoCallback() {
                override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                    if (cont.isActive) cont.resume(cellInfo)
                }

                override fun onError(errorCode: Int, detail: Throwable?) {
                    if (cont.isActive) cont.resume(null)
                }
            })
        }
    }

    private fun mccMnc(id: android.telephony.CellIdentity, legacyMcc: Int, legacyMnc: Int): Pair<String?, String?> =
        if (Build.VERSION.SDK_INT >= 28) when (id) {
            is android.telephony.CellIdentityLte -> id.mccString to id.mncString
            is android.telephony.CellIdentityWcdma -> id.mccString to id.mncString
            is android.telephony.CellIdentityGsm -> id.mccString to id.mncString
            else -> null to null
        } else (okOrNull(legacyMcc)?.toString() to okOrNull(legacyMnc)?.let { String.format("%02d", it) })

    private fun opName(id: android.telephony.CellIdentity, mcc: String?, mnc: String?): String? =
        Fmt.operator(mcc, mnc) ?: if (Build.VERSION.SDK_INT >= 28) id.operatorAlphaLong?.toString()?.takeIf { it.isNotBlank() } else null

    @Suppress("DEPRECATION")
    private fun parse(info: CellInfo): Cell? {
        if (Build.VERSION.SDK_INT >= 29) parseNr(info)?.let { return it }
        return when (info) {
            is CellInfoLte -> {
                val id = info.cellIdentity
                val ss = info.cellSignalStrength
                val (mcc, mnc) = mccMnc(id, id.mcc, id.mnc)
                val ci = okOrNull(id.ci)
                val earfcn = okOrNull(id.earfcn)
                val band = earfcn?.let { Fmt.lteBand(it) }
                val bandFromApi = if (Build.VERSION.SDK_INT >= 30) id.bands.firstOrNull()?.let { "B$it" } else null
                val ta = okOrNull(ss.timingAdvance)?.takeIf { it in 0..1282 }
                Cell(
                    tech = "4G (LTE)", radio = "LTE", registered = info.isRegistered,
                    mcc = mcc, mnc = mnc, operatorName = opName(id, mcc, mnc),
                    area = okOrNull(id.tac), cellId = ci?.toLong(),
                    station = ci?.let { (it shr 8).toLong() }, sector = ci?.let { it and 0xFF },
                    pci = okOrNull(id.pci), band = bandFromApi ?: band?.first, freqMhz = band?.second,
                    dbm = okOrNull(ss.rsrp), rsrq = okOrNull(ss.rsrq), sinr = okOrNull(ss.rssnr),
                    distanceM = ta?.let { it * 78 },
                )
            }
            is CellInfoWcdma -> {
                val id = info.cellIdentity
                val ss = info.cellSignalStrength
                val (mcc, mnc) = mccMnc(id, id.mcc, id.mnc)
                val cid = okOrNull(id.cid)
                val uarfcn = okOrNull(id.uarfcn)
                Cell(
                    tech = "3G (UMTS)", radio = "UMTS", registered = info.isRegistered,
                    mcc = mcc, mnc = mnc, operatorName = opName(id, mcc, mnc),
                    area = okOrNull(id.lac), cellId = cid?.toLong(),
                    station = cid?.let { (it shr 16).toLong() }, sector = cid?.let { it and 0xFFFF },
                    pci = okOrNull(id.psc), band = uarfcn?.let { Fmt.umtsBand(it) }, freqMhz = uarfcn?.let { it / 5.0 },
                    dbm = okOrNull(ss.dbm), rsrq = null, sinr = null, distanceM = null,
                )
            }
            is CellInfoGsm -> {
                val id = info.cellIdentity
                val ss = info.cellSignalStrength
                val (mcc, mnc) = mccMnc(id, id.mcc, id.mnc)
                val ta = okOrNull(ss.timingAdvance)?.takeIf { it in 0..63 }
                Cell(
                    tech = "2G (GSM)", radio = "GSM", registered = info.isRegistered,
                    mcc = mcc, mnc = mnc, operatorName = opName(id, mcc, mnc),
                    area = okOrNull(id.lac), cellId = okOrNull(id.cid)?.toLong(), station = null, sector = null,
                    pci = okOrNull(id.bsic), band = okOrNull(id.arfcn)?.let { Fmt.gsmBand(it) }, freqMhz = null,
                    dbm = okOrNull(ss.dbm), rsrq = null, sinr = null, distanceM = ta?.let { it * 550 },
                )
            }
            else -> null
        }
    }

    @RequiresApi(29)
    private fun parseNr(info: CellInfo): Cell? {
        if (info !is CellInfoNr) return null
        val id = info.cellIdentity as? CellIdentityNr ?: return null
        val ss = info.cellSignalStrength as? CellSignalStrengthNr ?: return null
        val mcc = id.mccString
        val mnc = id.mncString
        val nci = id.nci.takeIf { it != CellInfo.UNAVAILABLE_LONG && it >= 0 }
        val freq = okOrNull(id.nrarfcn)?.let { Fmt.nrFreq(it) }
        val bandApi = if (Build.VERSION.SDK_INT >= 30) id.bands.firstOrNull()?.let { "n$it" } else null
        return Cell(
            tech = "5G (NR)", radio = "NR", registered = info.isRegistered,
            mcc = mcc, mnc = mnc, operatorName = Fmt.operator(mcc, mnc) ?: id.operatorAlphaLong?.toString(),
            area = okOrNull(id.tac), cellId = nci, station = null, sector = null,
            pci = okOrNull(id.pci), band = bandApi ?: freq?.let { Fmt.nrBand(it) }, freqMhz = freq,
            dbm = okOrNull(ss.ssRsrp), rsrq = okOrNull(ss.ssRsrq), sinr = okOrNull(ss.ssSinr), distanceM = null,
        )
    }

    /** Położenie komórki z bazy OpenCellID (szacowane z pomiarów użytkowników). */
    data class Mast(val lat: Double, val lon: Double, val rangeM: Int?)

    suspend fun locate(key: String, c: Cell): Result<Mast> = withContext(Dispatchers.IO) {
        runCatching {
            require(c.mcc != null && c.mnc != null && c.area != null && c.cellId != null) { "Brak pełnego numeru komórki." }
            val url = URL("https://opencellid.org/cell/get?key=${key.trim()}&mcc=${c.mcc}&mnc=${c.mnc.trimStart('0').ifEmpty { "0" }}" +
                "&lac=${c.area}&cellid=${c.cellId}&radio=${c.radio}&format=json")
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            val body = try {
                (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText() ?: ""
            } finally { conn.disconnect() }
            val j = JSONObject(body)
            if (j.has("error")) error(
                if (j.optInt("code") == 1) "Tej komórki nie ma w bazie OpenCellID." else "OpenCellID: ${j.optString("error")}"
            )
            Mast(j.getDouble("lat"), j.getDouble("lon"), j.optInt("range", 0).takeIf { it > 0 })
        }
    }
}
