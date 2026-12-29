package com.harley.offline

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * الأبديتر: بيشتغل بس لو فيه نت فعلاً. لو مفيش نت بيسكت خالص — مفيش رسالة ولا سبينر.
 * المحتاج يتستضاف: ملف JSON فيه versionCode و versionName و apk و notes، والـ APK نفسه.
 */
object Updater {

    // سيبه فاضي لحد ما يبقى فيه لينك مستضاف. لو فاضي، الأبديتر مش بيعمل أي حاجة.
    const val MANIFEST_URL = "https://vxendgwnvowcsajuwdyh.supabase.co/storage/v1/object/public/app-releases/harley-offline/manifest.json"

    fun hasNetwork(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: Exception) {
            false
        }
    }

    fun checkQuietly(ctx: Context, onUpdate: (String, String) -> Unit) {
        if (MANIFEST_URL.isEmpty()) return
        if (!hasNetwork(ctx)) return
        Thread {
            try {
                val conn = URL(MANIFEST_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 6000
                conn.readTimeout = 6000
                conn.requestMethod = "GET"
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val o = JSONObject(text)
                val code = o.optInt("versionCode", 0)
                val name = o.optString("versionName", "")
                val apk = o.optString("apk", "")
                val current = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
                if (code > current && apk.isNotEmpty()) {
                    onUpdate(name, apk)
                }
            } catch (e: Exception) {
                // سكوت تام: مفيش نت أو السيرفر مش راد
            }
        }.start()
    }

    fun downloadAndInstall(ctx: Context, url: String) {
        Thread {
            try {
                val dir = File(ctx.cacheDir, "updates")
                dir.mkdirs()
                val out = File(dir, "update.apk")
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 20000
                conn.inputStream.use { input ->
                    out.outputStream().use { o -> input.copyTo(o) }
                }
                conn.disconnect()
                val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out)
                val intent = Intent(Intent.ACTION_VIEW)
                intent.setDataAndType(uri, "application/vnd.android.package-archive")
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            } catch (e: Exception) {
            }
        }.start()
    }
}
