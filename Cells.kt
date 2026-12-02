package com.example.locationlab

import android.annotation.SuppressLint
import android.os.Build
import android.telephony.CellIdentityGsm
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellIdentityWcdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi

data class CellRec(
    val type: String,
    val registered: Boolean,
    val mcc: String,
    val mnc: String,
    val area: Long,   // TAC أو LAC
    val id: Long,     // CI أو CID أو NCI
    val dbm: Int
) {
    /** يصلح للبحث في OpenCellID (البرج المتصل به، وليس 5G) */
    val lookupable: Boolean
        get() = registered && type != "5G" && area >= 0 && id >= 0 &&
            mcc.toIntOrNull() != null && mnc.toIntOrNull() != null

    fun plain(): String {
        val sig = if (dbm == Int.MAX_VALUE) "؟" else "$dbm dBm"
        return "$type $mcc-$mnc area=$area id=$id $sig"
    }

    fun text(): String = (if (registered) "★ " else "· ") + plain()
}

private fun num(v: Int): Long = if (v == Int.MAX_VALUE) -1L else v.toLong()
private fun str(v: Int): String = if (v == Int.MAX_VALUE) "?" else v.toString()

@Suppress("DEPRECATION")
private fun mcc(i: CellIdentityLte) = if (Build.VERSION.SDK_INT >= 28) i.mccString ?: "?" else str(i.mcc)
@Suppress("DEPRECATION")
private fun mnc(i: CellIdentityLte) = if (Build.VERSION.SDK_INT >= 28) i.mncString ?: "?" else str(i.mnc)
@Suppress("DEPRECATION")
private fun mcc(i: CellIdentityGsm) = if (Build.VERSION.SDK_INT >= 28) i.mccString ?: "?" else str(i.mcc)
@Suppress("DEPRECATION")
private fun mnc(i: CellIdentityGsm) = if (Build.VERSION.SDK_INT >= 28) i.mncString ?: "?" else str(i.mnc)
@Suppress("DEPRECATION")
private fun mcc(i: CellIdentityWcdma) = if (Build.VERSION.SDK_INT >= 28) i.mccString ?: "?" else str(i.mcc)
@Suppress("DEPRECATION")
private fun mnc(i: CellIdentityWcdma) = if (Build.VERSION.SDK_INT >= 28) i.mncString ?: "?" else str(i.mnc)

@RequiresApi(29)
private fun nr(c: CellInfoNr): CellRec {
    val i = c.cellIdentity as CellIdentityNr
    val s = c.cellSignalStrength as CellSignalStrengthNr
    val nci = if (i.nci == Long.MAX_VALUE) -1L else i.nci
    return CellRec("5G", c.isRegistered, i.mccString ?: "?", i.mncString ?: "?", num(i.tac), nci, s.dbm)
}

@SuppressLint("MissingPermission")
fun readCells(tm: TelephonyManager): List<CellRec> {
    val list = tm.allCellInfo ?: return emptyList()
    return list.mapNotNull { c ->
        when {
            c is CellInfoLte -> {
                val i = c.cellIdentity
                CellRec("LTE", c.isRegistered, mcc(i), mnc(i), num(i.tac), num(i.ci), c.cellSignalStrength.dbm)
            }
            c is CellInfoGsm -> {
                val i = c.cellIdentity
                CellRec("GSM", c.isRegistered, mcc(i), mnc(i), num(i.lac), num(i.cid), c.cellSignalStrength.dbm)
            }
            c is CellInfoWcdma -> {
                val i = c.cellIdentity
                CellRec("3G", c.isRegistered, mcc(i), mnc(i), num(i.lac), num(i.cid), c.cellSignalStrength.dbm)
            }
            Build.VERSION.SDK_INT >= 29 && c is CellInfoNr -> nr(c)
            else -> null
        }
    }
}
