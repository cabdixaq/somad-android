package so.somad.sdk

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.startup.Initializer

/**
 * Starts SomAd by itself when the app starts (androidx.startup, declared in this library's manifest),
 * so the app needs no code. It reads, from the app's AndroidManifest.xml <application>:
 *
 *     <meta-data android:name="so.somad.APP_KEY" android:value="pk_app_…" />   (required)
 *     <meta-data android:name="so.somad.LANGUAGE" android:value="so" />        (optional)
 *     <meta-data android:name="so.somad.AUTO_POPUP" android:value="false" />   (optional: no app-open pop-up)
 *     <meta-data android:name="so.somad.API_URL" android:value="https://…" />  (optional, testing only)
 *
 * Without APP_KEY it does nothing, so apps that call SomAd.init() themselves keep working.
 */
class SomAdInitializer : Initializer<SomAd> {
    override fun create(context: Context): SomAd {
        val app = context.applicationContext
        val meta = metaData(app)
        val key = meta?.getString("so.somad.APP_KEY")?.trim()
        if (key.isNullOrEmpty() || SomAd.isInitialized) return SomAd
        if (!key.startsWith("pk_app_")) {
            Log.e(TAG, "so.somad.APP_KEY must be the app key from SomAd → Connect (pk_app_…). Never put a secret key (sk_…) in an app. SomAd is off.")
            return SomAd
        }
        SomAd.init(
            app,
            SomAd.Config(
                appKey = key,
                apiUrl = meta.getString("so.somad.API_URL")?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: SomAd.Config().apiUrl,
                language = meta.getString("so.somad.LANGUAGE")?.trim()?.takeIf { it.isNotEmpty() },
            ),
        )
        if (meta.getBoolean("so.somad.AUTO_POPUP", true) && app is Application) AppOpenAds.install(app)
        return SomAd
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()

    private fun metaData(context: Context): Bundle? = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getApplicationInfo(context.packageName, PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        }
        info.metaData
    }.getOrNull()

    private companion object {
        const val TAG = "SomAd"
    }
}
