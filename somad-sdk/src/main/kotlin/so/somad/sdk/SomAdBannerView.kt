package so.somad.sdk

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import java.net.URL
import java.util.concurrent.Executors

/**
 * An image ad (banner or interstitial). Counts the impression only once it is viewable (IAB/MRC:
 * at least 50% on screen for 1 continuous second) and opens the click URL on tap. Video creatives
 * are treated as no fill here: play them in your own player and call SomAd.report() for quartiles.
 */
class SomAdBannerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    private val image = ImageView(context).apply {
        adjustViewBounds = true
        contentDescription = "Advertisement"
    }
    private val badge = TextView(context).apply {
        text = "Ad"
        textSize = 10f
        setPadding(8, 2, 8, 2)
        setBackgroundColor(0x8C000000.toInt())
        setTextColor(0xFFFFFFFF.toInt())
    }
    private val ticker = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var ad: SomAd.Ad? = null
    private var visibleSince = -1L
    private var counted = false

    init {
        addView(image, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(badge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        visibility = GONE
    }

    /** Load and show an ad for [placementId]. The view stays hidden on no fill. */
    fun load(placementId: String, onResult: ((Boolean) -> Unit)? = null) {
        SomAd.loadAd(placementId) { result ->
            if (result == null || result.creative.type != "image") {
                onResult?.invoke(false)
                return@loadAd
            }
            io.execute {
                val bitmap = runCatching { URL(result.creative.url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
                post { show(result, bitmap, onResult) }
            }
        }
    }

    private fun show(result: SomAd.Ad, bitmap: android.graphics.Bitmap?, onResult: ((Boolean) -> Unit)?) {
        if (bitmap == null) {
            onResult?.invoke(false)
            return
        }
        ad = result
        counted = false
        visibleSince = -1L
        image.setImageBitmap(bitmap)
        image.setOnClickListener {
            // SomAd records the click and redirects to the advertiser.
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(result.clickUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        visibility = VISIBLE
        ticker.removeCallbacks(check)
        ticker.post(check)
        onResult?.invoke(true)
    }

    /** Fraction of the view currently on screen (0–1). */
    private fun visibleRatio(): Float {
        if (!isShown || width == 0 || height == 0 || !hasWindowFocus()) return 0f
        val r = Rect()
        if (!getGlobalVisibleRect(r)) return 0f
        return (r.width().toFloat() * r.height()) / (width.toFloat() * height)
    }

    private val check = object : Runnable {
        override fun run() {
            val current = ad ?: return
            if (counted) return
            val now = SystemClock.elapsedRealtime()
            if (visibleRatio() >= 0.5f) {
                if (visibleSince < 0) visibleSince = now
                if (now - visibleSince >= 1_000) {
                    counted = true
                    SomAd.report(current, "impression")
                    return
                }
            } else {
                visibleSince = -1L
            }
            ticker.postDelayed(this, 200)
        }
    }

    override fun onDetachedFromWindow() {
        ticker.removeCallbacks(check)
        super.onDetachedFromWindow()
    }
}
