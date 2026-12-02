package com.example.locationlab

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    private const val REPO = "shuaibabdulbari86-bit/Shuaib_A_Saad"
    private const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"

    data class ReleaseInfo(val version: String, val apkUrl: String, val notes: String)

    @Suppress("DEPRECATION")
    fun currentVersion(activity: Activity): String = try {
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "0.0"
    } catch (e: Exception) {
        "0.0"
    }

    private fun isNewer(remote: String, local: String): Boolean {
        val r = remote.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val l = local.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val n = maxOf(r.size, l.size)
        for (i in 0 until n) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    fun check(activity: Activity, silentIfUpToDate: Boolean) {
        val localVer = currentVersion(activity)
        Thread {
            val result = fetchLatest()
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result == null) {
                    if (!silentIfUpToDate) {
                        Toast.makeText(activity, "تعذّر التحقق من التحديث. تأكد من الإنترنت.", Toast.LENGTH_LONG).show()
                    }
                    return@runOnUiThread
                }
                if (isNewer(result.version, localVer)) {
                    showPrompt(activity, localVer, result)
                } else if (!silentIfUpToDate) {
                    Toast.makeText(activity, "أنت تستخدم أحدث إصدار (${localVer}).", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun fetchLatest(): ReleaseInfo? = try {
        val c = URL(LATEST_URL).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "LocationLab-Updater")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode !in 200..299) null
            else {
                val body = c.inputStream.bufferedReader().use { it.readText() }
                val j = JSONObject(body)
                val tag = j.optString("tag_name", "").removePrefix("v").removePrefix("V")
                val notes = j.optString("body", "").trim()
                val assets = j.optJSONArray("assets")
                var apkUrl = ""
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = a.optString("browser_download_url", "")
                            break
                        }
                    }
                }
                if (tag.isNotEmpty() && apkUrl.isNotEmpty()) ReleaseInfo(tag, apkUrl, notes) else null
            }
        } finally {
            c.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    private fun showPrompt(activity: Activity, localVer: String, rel: ReleaseInfo) {
        val msg = StringBuilder()
        msg.append("يتوفر إصدار جديد: ${rel.version} (الحالي: ${localVer})\n")
        if (rel.notes.isNotEmpty()) msg.append("\n${rel.notes.take(300)}")
        AlertDialog.Builder(activity)
            .setTitle("تحديث متاح للتطبيق")
            .setMessage(msg.toString())
            .setPositiveButton("تحديث الآن") { _, _ -> downloadAndInstall(activity, rel) }
            .setNegativeButton("لاحقًا", null)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, rel: ReleaseInfo) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(activity)
                .setMessage("لتثبيت التحديث من داخل التطبيق، اسمح لـ Location Lab بتثبيت التطبيقات ثم أعد الضغط على «تحديث».")
                .setPositiveButton("فتح الإعدادات") { _, _ ->
                    try {
                        activity.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                        )
                    } catch (e: Exception) { }
                }
                .setNegativeButton("إلغاء", null)
                .show()
            return
        }

        Toast.makeText(activity, "جارٍ تنزيل الإصدار ${rel.version}...", Toast.LENGTH_SHORT).show()
        Thread {
            val file = try {
                val dir = File(activity.cacheDir, "updates")
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, "location-lab-update.apk")
                val c = URL(rel.apkUrl).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = true
                c.connectTimeout = 15000
                c.readTimeout = 30000
                c.setRequestProperty("User-Agent", "LocationLab-Updater")
                try {
                    if (c.responseCode !in 200..299) null
                    else {
                        c.inputStream.use { input ->
                            FileOutputStream(outFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                        outFile
                    }
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                null
            }

            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (file == null || !file.exists()) {
                    Toast.makeText(activity, "تعذّر تنزيل ملف التحديث.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                try {
                    val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(activity, "تعذّر فتح التحديث: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }
}
