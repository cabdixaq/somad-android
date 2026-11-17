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
 * Two ways to connect:
 *  - App key (simplest, from SomAd → Connect → Add app): no secret; SomAd accepts it only together
 *    with this app's package name, which the SDK sends for you.
 *        SomAd.init(context, SomAd.Config(appKey = "pk_app_…", language = "so"))
 *  - Your own backend proxy (most secure, see @somad/sdk/server): it holds the API secret and signs
 *    requests to SomAd. Never put a SomAd API secret in an app.
 *        SomAd.init(context, SomAd.Config(proxyUrl = "https://api.yourapp.so/somad", language = "so"))
 *
 *     bannerView.load("PLACEMENT_ID")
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

    data class Creative(val type: String, val url: String, val width: Int, val height: Int, val durationMs: Long?)
    data class Ad(val requestId: String, val creative: Creative, val clickUrl: String, val trackingToken: String, val format: String, val sandbox: Boolean)

    private var config: Config? = null
    private var deviceId: String = ""
    private var packageName: String = ""
    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun init(context: Context, config: Config) {
        require(config.appKey != null || config.proxyUrl.isNotBlank()) { "Set appKey (from SomAd → Connect) or proxyUrl" }
        this.config = config
        packageName = context.applicationContext.packageName
        // A random install id: anonymous, reset by reinstalling, never shared across apps.
        val prefs = context.applicationContext.getSharedPreferences("somad", Context.MODE_PRIVATE)
        deviceId = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }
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
                val (status, text) = post(cfg, "/serve", body)
                if (status != 200) null else parseAd(JSONObject(text))
            }.getOrNull()
            main.post { callback(ad) }
        }
    }

    /** Report an event for a served ad (the banner view does this for impressions). */
    fun report(ad: Ad, type: String) {
        val cfg = config ?: return
        io.execute { runCatching { post(cfg, "/events", JSONObject().put("trackingToken", ad.trackingToken).put("type", type)) } }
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

    private fun post(cfg: Config, path: String, body: JSONObject): Pair<Int, String> {
        val base = if (cfg.appKey != null) cfg.apiUrl.trimEnd('/') + "/v1/app" else cfg.proxyUrl.trimEnd('/')
        val conn = URL(base + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = cfg.timeoutMs
            conn.readTimeout = cfg.timeoutMs
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json")
            cfg.appKey?.let {
                conn.setRequestProperty("X-SomAd-App-Key", it)
                conn.setRequestProperty("X-SomAd-App-Id", packageName)
            }
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = conn.responseCode
            val text = if (status in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
            return status to text
        } finally {
            conn.disconnect()
        }
    }
}
