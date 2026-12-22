package so.somad.sdk

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.VideoView
import java.net.URL
import java.util.concurrent.Executors

/**
 * The full-screen app-open pop-up: the ad centred on a dark backdrop with an "Ad" badge and a Skip
 * button that unlocks after [skipAfterSeconds] ("Ka gudub 5s" … then "Ka gudub · Skip ›"). Back and a
 * tap outside the ad close it only after that. Opens only once the media has loaded (never an empty
 * pop-up). The impression is reported once the ad has been on screen for 1 second (2 for video);
 * video also reports its quartiles. A tap on the ad opens its click URL.
 */
internal object SomAdPopup {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** [done] runs on the main thread: true if the pop-up was shown, false if nothing could be shown. */
    fun show(activity: Activity, ad: SomAd.Ad, skipAfterSeconds: Int, done: (Boolean) -> Unit) {
        if (ad.creative.type == "video") {
            main.post { open(activity, ad, null, skipAfterSeconds, done) }
            return
        }
        io.execute {
            val bitmap = runCatching { URL(ad.creative.url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
            main.post {
                if (bitmap == null || activity.isFinishing || activity.isDestroyed) done(false) else open(activity, ad, bitmap, skipAfterSeconds, done)
            }
        }
    }

    private fun dp(activity: Activity, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    private fun open(activity: Activity, ad: SomAd.Ad, bitmap: Bitmap?, skipAfterSeconds: Int, done: (Boolean) -> Unit) {
        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(0xE6000000.toInt()))
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        dialog.setCancelable(false)

        val metrics = activity.resources.displayMetrics
        val maxW = (metrics.widthPixels * 0.92f).toInt()
        val maxH = (metrics.heightPixels * 0.80f).toInt()
        val root = FrameLayout(activity)
        val openClick = View.OnClickListener {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ad.clickUrl))) }
        }

        val media: View = if (bitmap != null) {
            ImageView(activity).apply {
                setImageBitmap(bitmap)
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                maxWidth = maxW
                maxHeight = maxH
                contentDescription = "Advertisement"
                setOnClickListener(openClick)
            }
        } else {
            VideoView(activity).apply {
                setVideoURI(Uri.parse(ad.creative.url))
                contentDescription = "Advertisement"
                setOnClickListener(openClick)
            }
        }
        val mediaSize = fit(ad.creative.width, ad.creative.height, maxW, maxH)
        root.addView(media, FrameLayout.LayoutParams(mediaSize.first, mediaSize.second, Gravity.CENTER))

        val badge = TextView(activity).apply {
            text = if (ad.sandbox) "Test ad" else "Ad"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.WHITE)
            setPadding(dp(activity, 8f), dp(activity, 3f), dp(activity, 8f), dp(activity, 3f))
            background = GradientDrawable().apply { setColor(0x99000000.toInt()); cornerRadius = dp(activity, 6f).toFloat() }
        }
        root.addView(badge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(activity, 16f), dp(activity, 24f), 0, 0)
        })

        val skip = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Color.WHITE)
            setPadding(dp(activity, 14f), dp(activity, 8f), dp(activity, 14f), dp(activity, 8f))
            background = GradientDrawable().apply { setColor(0xB3000000.toInt()); cornerRadius = dp(activity, 18f).toFloat(); setStroke(dp(activity, 1f), 0x66FFFFFF) }
            contentDescription = "Skip ad"
        }
        root.addView(skip, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(activity, 20f), dp(activity, 16f), 0)
        })

        val opened = SystemClock.elapsedRealtime()
        val skipMs = skipAfterSeconds.coerceIn(0, 30) * 1000L
        val viewableMs = if (bitmap != null) 1_000L else 2_000L
        var counted = false
        val quartiles = mutableSetOf<String>()
        var finished = false

        fun close() {
            if (finished) return
            finished = true
            (media as? VideoView)?.stopPlayback()
            runCatching { dialog.dismiss() }
            done(true)
        }
        skip.setOnClickListener { if (SystemClock.elapsedRealtime() - opened >= skipMs) close() }
        root.setOnClickListener { if (SystemClock.elapsedRealtime() - opened >= skipMs) close() }

        val ticker = object : Runnable {
            override fun run() {
                if (finished) return
                val elapsed = SystemClock.elapsedRealtime() - opened
                val left = ((skipMs - elapsed + 999) / 1000).coerceAtLeast(0)
                skip.text = if (left > 0) "Ka gudub ${left}s" else "Ka gudub · Skip ›"
                if (left == 0L) dialog.setCancelable(true)
                val video = media as? VideoView
                val playing = video?.isPlaying ?: true
                if (!counted && playing && dialog.isShowing && elapsed >= viewableMs) {
                    counted = true
                    SomAd.report(ad, "impression")
                }
                if (counted && video != null && video.duration > 0) {
                    val p = video.currentPosition.toFloat() / video.duration
                    for ((at, type) in listOf(0.25f to "video_q25", 0.5f to "video_q50", 0.75f to "video_q75")) {
                        if (p >= at && quartiles.add(type)) SomAd.report(ad, type)
                    }
                }
                main.postDelayed(this, 200)
            }
        }

        (media as? VideoView)?.apply {
            setOnPreparedListener { it.isLooping = false; start() }
            setOnCompletionListener { if (counted && quartiles.add("video_complete")) SomAd.report(ad, "video_complete") }
            setOnErrorListener { _, _, _ ->
                if (!counted) {
                    finished = true
                    runCatching { dialog.dismiss() }
                    done(false)
                }
                true
            }
        }

        dialog.setOnCancelListener { close() }
        dialog.setContentView(root)
        runCatching { dialog.show() }.onFailure {
            done(false)
            return
        }
        main.post(ticker)
    }

    /** Largest size with the ad's aspect ratio inside the box. */
    private fun fit(width: Int, height: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return maxW to maxH
        val scale = minOf(maxW.toFloat() / width, maxH.toFloat() / height)
        return (width * scale).toInt() to (height * scale).toInt()
    }
}
