package so.somad.sdk

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

/**
 * SomAd Network SDK for Android.
 *
 * Simplest (no code): add the dependency and one line to AndroidManifest.xml, inside <application>:
 *     <meta-data android:name="so.somad.APP_KEY" android:value="pk_app_…" />
 * SomAd then starts by itself (androidx.startup, see [SomAdInitializer]), fetches this app's ad
 * settings from SomAd and shows the app-open pop-up (Skip after 5 seconds) as they say. A banner is
 * optional: put a [SomAdBannerView] in a layout and call load().
 *
 * By hand, instead of the manifest line:
 *  - App key: no secret; SomAd accepts it only together with this app's package name, which the
 *    SDK sends for you.  SomAd.init(context, SomAd.Config(appKey = "pk_app_…", language = "so"))
 *  - Your own backend proxy (see @somad/sdk/server): it holds the API secret and signs requests.
 *        SomAd.init(context, SomAd.Config(proxyUrl = "https://api.yourapp.so/somad", language = "so"))
 * Never put a SomAd secret key (sk_…) in an app: init refuses it.
 */
object SomAd {
    data class Config(
        /** Your backend proxy base URL; the SDK POSTs to `$proxyUrl/serve` and `$proxyUrl/events`. Leave empty when using [appKey]. */
        val proxyUrl: String = "",
        /** App key from SomAd → Connect (pk_app_…). No secret: SomAd checks it against this app's package name. */
        val appKey: String? = null,
        /** SomAd's public API, used with [appKey]. */
        val apiUrl: String = "https://api.somad.so",
        val language: String? = null,
        /** Coarse region code (e.g. "banaadir") if your app knows it. Never a precise location. */
        val region: String? = null,
        val timeoutMs: Int = 2_000,
    )

    /** The app's ad settings from SomAd (Connect → Ad settings), fetched with the app key. */
    data class RemoteConfig(
        val enabled: Boolean,
        /** "app_open", "banner" or "both". */
        val format: String,
        val maxPerDay: Int,
        val minMinutesBetween: Int,
        /** Activity names the pop-up may show on; empty = any. */
        val screens: List<String>,
        val skipAfterSeconds: Int,
        val popupSpotId: String?,
        val bannerSpotId: String?,
        val sandbox: Boolean,
        val refreshSeconds: Int,
    ) {
        val showsPopup get() = enabled && popupSpotId != null && format != "banner"
        val showsBanners get() = enabled && format != "app_open"

        companion object {
            /** Before the first fetch, and with a proxy (no app key): banners on, no automatic pop-up. */
            val DEFAULT = RemoteConfig(true, "banner", 3, 30, emptyList(), 5, null, null, false, 300)
        }
    }

    data class Creative(val type: String, val url: String, val width: Int, val height: Int, val durationMs: Long?)
    data class Ad(val requestId: String, val creative: Creative, val clickUrl: String, val trackingToken: String, val format: String, val sandbox: Boolean)

    private var config: Config? = null
    private var deviceId: String = ""
    private var packageName: String = ""
    @Volatile private var remote: RemoteConfig? = null
    @Volatile private var remoteAt = 0L
    private val waiting = mutableListOf<(RemoteConfig) -> Unit>()
    private var fetching = false

    /** True once init() (or the manifest key) has set SomAd up. */
    val isInitialized: Boolean get() = config != null
    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun init(context: Context, config: Config) {
        require(config.appKey != null || config.proxyUrl.isNotBlank()) { "Set appKey (from SomAd → Connect) or proxyUrl" }
        require(config.appKey?.startsWith("sk_") != true) { "Never put a SomAd secret key (sk_…) in an app. Use the app key (pk_app_…) from SomAd → Connect." }
        this.config = config
        packageName = context.applicationContext.packageName
        // A random install id: anonymous, reset by reinstalling, never shared across apps.
        val prefs = context.applicationContext.getSharedPreferences("somad", Context.MODE_PRIVATE)
        deviceId = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }
    }

    /**
     * This app's ad settings. Fetched from SomAd at most every refreshSeconds; [callback] runs on the
     * main thread. Without an app key (proxy mode), or when SomAd can't be reached, the defaults apply.
     */
    fun remoteConfig(callback: (RemoteConfig) -> Unit) {
        val cfg = config ?: return callback(RemoteConfig.DEFAULT)
        val cached = remote
        if (cached != null && System.currentTimeMillis() - remoteAt < cached.refreshSeconds * 1000L) return callback(cached)
        if (cfg.appKey == null) return callback(RemoteConfig.DEFAULT)
        synchronized(waiting) {
            waiting.add(callback)
            if (fetching) return
            fetching = true
        }
        io.execute {
            val fresh = runCatching {
                val (status, text) = request(cfg, "GET", "/config", null)
                if (status == 200) parseConfig(JSONObject(text)) else null
            }.getOrNull()
            if (fresh != null) {
                remote = fresh
                remoteAt = System.currentTimeMillis()
            }
            val result = fresh ?: cached ?: RemoteConfig.DEFAULT
            val callbacks = synchronized(waiting) {
                fetching = false
                waiting.toList().also { waiting.clear() }
            }
            main.post { callbacks.forEach { it(result) } }
        }
    }

    /** Request an ad. [callback] runs on the main thread with null for no fill or any error. */
    fun loadAd(placementId: String, callback: (Ad?) -> Unit) {
        val cfg = config ?: error("Call SomAd.init() first")
        io.execute {
            val ad = runCatching {
                val body = JSONObject()
                    .put("placementId", placementId)
                    .put("deviceId", deviceId)
                    .put("platform", "android")
                cfg.language?.let { body.put("language", it) }
                cfg.region?.let { body.put("region", it) }
                val (status, text) = request(cfg, "POST", "/serve", body)
                if (status != 200) null else parseAd(JSONObject(text))
            }.getOrNull()
            main.post { callback(ad) }
        }
    }

    /** Report an event for a served ad (the banner view does this for impressions). */
    fun report(ad: Ad, type: String) {
        val cfg = config ?: return
        io.execute { runCatching { request(cfg, "POST", "/events", JSONObject().put("trackingToken", ad.trackingToken).put("type", type)) } }
    }

    private fun parseConfig(json: JSONObject): RemoteConfig {
        val screens = json.optJSONArray("screens")
        return RemoteConfig(
            enabled = json.optBoolean("enabled", true),
            format = json.optString("format", "app_open"),
            maxPerDay = json.optInt("maxPerDay", 3),
            minMinutesBetween = json.optInt("minMinutesBetween", 30),
            screens = if (screens == null) emptyList() else List(screens.length()) { screens.getString(it) },
            skipAfterSeconds = json.optInt("skipAfterSeconds", 5),
            popupSpotId = if (json.isNull("popupSpotId")) null else json.optString("popupSpotId"),
            bannerSpotId = if (json.isNull("bannerSpotId")) null else json.optString("bannerSpotId"),
            sandbox = json.optBoolean("sandbox", false),
            refreshSeconds = json.optInt("refreshSeconds", 300).coerceAtLeast(30),
        )
    }

    private fun parseAd(json: JSONObject): Ad {
        val a = json.getJSONObject("ad")
        val c = a.getJSONObject("creative")
        return Ad(
            requestId = json.getString("requestId"),
            creative = Creative(
                type = c.getString("type"),
                url = c.getString("url"),
                width = c.getInt("width"),
                height = c.getInt("height"),
                durationMs = if (c.isNull("durationMs")) null else c.getLong("durationMs"),
            ),
            clickUrl = a.getString("clickUrl"),
            trackingToken = a.getString("trackingToken"),
            format = a.getString("format"),
            sandbox = json.optBoolean("sandbox", false),
        )
    }

    private fun request(cfg: Config, method: String, path: String, body: JSONObject?): Pair<Int, String> {
        val base = if (cfg.appKey != null) cfg.apiUrl.trimEnd('/') + "/v1/app" else cfg.proxyUrl.trimEnd('/')
        val conn = URL(base + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = cfg.timeoutMs
            conn.readTimeout = cfg.timeoutMs
            cfg.appKey?.let {
                conn.setRequestProperty("X-SomAd-App-Key", it)
                conn.setRequestProperty("X-SomAd-App-Id", packageName)
            }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("content-type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = conn.responseCode
            val text = if (status in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
            return status to text
        } finally {
            conn.disconnect()
        }
    }
}
