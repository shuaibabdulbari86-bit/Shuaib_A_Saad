package com.example.locationlab

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlin.math.abs

data class Row(
    val ts: Long, val session: Long,
    val gpsLat: Double?, val gpsLng: Double?, val gpsAcc: Float?,
    val netLat: Double?, val netLng: Double?, val netAcc: Float?,
    val sats: Int, val cell: String, val ip: String,
    val ipLat: Double?, val ipLng: Double?,
    val towerLat: Double?, val towerLng: Double?, val towerRange: Int?,
    val speed: Float?,
    val alt: Double?,
    val mock: Boolean
) {
    val isGps: Boolean get() = gpsLat != null && gpsLng != null

    val best: BestFix?
        get() = when {
            gpsLat != null && gpsLng != null -> BestFix(gpsLat, gpsLng, gpsAcc ?: 0f)
            netLat != null && netLng != null -> BestFix(netLat, netLng, netAcc ?: 0f)
            else -> null
        }
}

data class SessionInfo(
    val id: Long, val start: Long, val end: Long,
    val count: Int, val gpsCount: Int, val dist: Float,
    val maxKmh: Float, val avgKmh: Float, val ascent: Float,
    val movingMs: Long, val stoppedMs: Long, val stopsCount: Int, val activity: String
)

fun speedsOf(rows: List<Row>): List<Float> {
    val raw = FloatArray(rows.size)
    var prev: Row? = null
    for ((i, r) in rows.withIndex()) {
        val b = r.best ?: continue
        val p = prev
        var v = 0f
        if (r.speed != null) {
            v = r.speed
        } else if (p != null && p.isGps == r.isGps) {
            val pb = p.best
            val dt = (r.ts - p.ts) / 1000f
            if (pb != null && dt > 0f && dt <= 300f) {
                val d = meters(pb.lat, pb.lng, b.lat, b.lng)
                val noise = maxOf(5f, 0.25f * (pb.acc + b.acc))
                v = if (d >= noise) d / dt else 0f
            }
        }
        raw[i] = v
        prev = r
    }
    return List(rows.size) { i ->
        val lo = maxOf(0, i - 1)
        val hi = minOf(rows.size - 1, i + 1)
        var s = 0f
        for (k in lo..hi) s += raw[k]
        s / (hi - lo + 1)
    }
}

fun ascentOf(rows: List<Row>): Float {
    var ref: Double? = null
    var up = 0.0
    for (r in rows) {
        if (!r.isGps) continue
        val a = r.alt ?: continue
        val rf = ref
        if (rf == null) {
            ref = a
            continue
        }
        val diff = a - rf
        if (abs(diff) > 25.0) {
            ref = a
            continue
        }
        if (diff >= 3.0) {
            up += diff
            ref = a
        } else if (diff <= -3.0) {
            ref = a
        }
    }
    return up.toFloat()
}

fun summarize(rows: List<Row>): List<SessionInfo> =
    rows.groupBy { it.session }.map { (id, rs) ->
        var dist = 0f
        var anchor: BestFix? = null
        var anchorGps = false
        for (r in rs) {
            val b = r.best ?: continue
            val a = anchor
            if (a == null || anchorGps != r.isGps) {
                anchor = b
                anchorGps = r.isGps
            } else {
                val d = stepDist(a, b)
                if (d > 0f) {
                    dist += d
                    anchor = b
                }
            }
        }

        val sp = speedsOf(rs)
        var maxS = 0f
        var sum = 0f
        var n = 0
        val movingSpeeds = ArrayList<Float>()
        for (v in sp) {
            if (v < 90f) {
                if (v > maxS) maxS = v
                if (v > 0.5f) {
                    sum += v
                    n++
                    movingSpeeds.add(v * 3.6f)
                }
            }
        }

        var movingMs = 0L
        var stoppedMs = 0L
        var stopsCount = 0
        var stopRunMs = 0L
        var inStop = false
        for (i in 1 until rs.size) {
            val dt = (rs[i].ts - rs[i - 1].ts).coerceIn(0L, 300_000L)
            val moving = sp[i] >= 0.5f
            if (moving) {
                movingMs += dt
                stopRunMs = 0L
                inStop = false
            } else {
                stoppedMs += dt
                stopRunMs += dt
                if (!inStop && stopRunMs >= 60_000L) {
                    stopsCount++
                    inStop = true
                }
            }
        }

        val avgKmh = if (n > 0) sum / n * 3.6f else 0f
        val p90 = if (movingSpeeds.isNotEmpty()) {
            movingSpeeds.sort()
            movingSpeeds[((movingSpeeds.size - 1) * 0.9f).toInt()]
        } else 0f

        val activity = when {
            dist < 25f || movingMs < 15_000L -> "ثبات"
            p90 >= 25f || avgKmh >= 18f -> "مركبة"
            avgKmh >= 7.5f -> "جري / دراجة"
            else -> "مشي"
        }

        SessionInfo(
            id, rs.first().ts, rs.last().ts, rs.size, rs.count { it.isGps }, dist,
            maxS * 3.6f, avgKmh, ascentOf(rs),
            movingMs, stoppedMs, stopsCount, activity
        )
    }.sortedByDescending { it.id }

class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "history.db", null, 3) {

    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context): Db =
            inst ?: synchronized(this) { inst ?: Db(ctx.applicationContext).also { inst = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE fixes(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, " +
                "session INTEGER DEFAULT 0, " +
                "gps_lat REAL, gps_lng REAL, gps_acc REAL, net_lat REAL, net_lng REAL, net_acc REAL, " +
                "sats INTEGER, cell TEXT, ip TEXT, ip_lat REAL, ip_lng REAL, " +
                "tower_lat REAL, tower_lng REAL, tower_range INTEGER, " +
                "speed REAL, alt REAL, mock INTEGER DEFAULT 0)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE fixes ADD COLUMN session INTEGER DEFAULT 0")
            db.execSQL("ALTER TABLE fixes ADD COLUMN tower_lat REAL")
            db.execSQL("ALTER TABLE fixes ADD COLUMN tower_lng REAL")
            db.execSQL("ALTER TABLE fixes ADD COLUMN tower_range INTEGER")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE fixes ADD COLUMN speed REAL")
            db.execSQL("ALTER TABLE fixes ADD COLUMN alt REAL")
            db.execSQL("ALTER TABLE fixes ADD COLUMN mock INTEGER DEFAULT 0")
        }
    }

    fun insert(r: Row) {
        val v = ContentValues()
        v.put("ts", r.ts)
        v.put("session", r.session)
        v.put("gps_lat", r.gpsLat)
        v.put("gps_lng", r.gpsLng)
        v.put("gps_acc", r.gpsAcc)
        v.put("net_lat", r.netLat)
        v.put("net_lng", r.netLng)
        v.put("net_acc", r.netAcc)
        v.put("sats", r.sats)
        v.put("cell", r.cell)
        v.put("ip", r.ip)
        v.put("ip_lat", r.ipLat)
        v.put("ip_lng", r.ipLng)
        v.put("tower_lat", r.towerLat)
        v.put("tower_lng", r.towerLng)
        v.put("tower_range", r.towerRange)
        v.put("speed", r.speed)
        v.put("alt", r.alt)
        v.put("mock", if (r.mock) 1 else 0)
        writableDatabase.insert("fixes", null, v)
    }

    fun all(session: Long = -1L): List<Row> {
        val out = ArrayList<Row>()
        val sql = "SELECT ts,session,gps_lat,gps_lng,gps_acc,net_lat,net_lng,net_acc,sats,cell,ip," +
            "ip_lat,ip_lng,tower_lat,tower_lng,tower_range,speed,alt,mock FROM fixes" +
            (if (session >= 0) " WHERE session=?" else "") + " ORDER BY ts"
        val args = if (session >= 0) arrayOf(session.toString()) else null
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val d = { i: Int -> if (c.isNull(i)) null else c.getDouble(i) }
                val f = { i: Int -> if (c.isNull(i)) null else c.getFloat(i) }
                val n = { i: Int -> if (c.isNull(i)) null else c.getInt(i) }
                out.add(
                    Row(
                        c.getLong(0), c.getLong(1),
                        d(2), d(3), f(4), d(5), d(6), f(7),
                        c.getInt(8), c.getString(9) ?: "", c.getString(10) ?: "",
                        d(11), d(12), d(13), d(14), n(15),
                        f(16), d(17), !c.isNull(18) && c.getInt(18) == 1
                    )
                )
            }
        }
        return out
    }

    fun count(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM fixes", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun nextSession(): Long {
        readableDatabase.rawQuery("SELECT COALESCE(MAX(session),0)+1 FROM fixes", null).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 1L
        }
    }

    fun deleteSession(id: Long) {
        writableDatabase.delete("fixes", "session=?", arrayOf(id.toString()))
    }

    fun clear() {
        writableDatabase.execSQL("DELETE FROM fixes")
    }
}
