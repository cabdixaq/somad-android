package so.somad.sdk

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock

/**
 * The app-open pop-up: when the app starts, or comes back after at least [RETURN_AFTER_MS] in the
 * background, SomAd shows one full-screen ad on the first screen that may show it, following the
 * app's ad settings (on/off, format, pop-ups per day, minutes between pop-ups, screens).
 */
internal object AppOpenAds : Application.ActivityLifecycleCallbacks {
    /** Coming back sooner than this (e.g. after a quick look at another app) is not a new "open". */
    private const val RETURN_AFTER_MS = 30_000L

    private var installed = false
    private var started = 0
    private var backgroundSince = -1L
    /** An open happened and no pop-up was shown for it yet. */
    private var pending = false
    private var showing = false
    private lateinit var cap: FrequencyCap

    fun install(app: Application) {
        if (installed) return
        installed = true
        cap = FrequencyCap(app.getSharedPreferences("somad", Context.MODE_PRIVATE))
        pending = true // the process just started: that's an app open
        app.registerActivityLifecycleCallbacks(this)
        SomAd.remoteConfig { } // warm the settings while the first screen draws
    }

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0 && backgroundSince >= 0 && SystemClock.elapsedRealtime() - backgroundSince >= RETURN_AFTER_MS) pending = true
    }

    override fun onActivityStopped(activity: Activity) {
        if (--started <= 0) {
            started = 0
            backgroundSince = SystemClock.elapsedRealtime()
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (!pending || showing) return
        SomAd.remoteConfig { config -> maybeShow(activity, config) }
    }

    private fun maybeShow(activity: Activity, config: SomAd.RemoteConfig) {
        if (!pending || showing || activity.isFinishing || activity.isDestroyed) return
        if (!config.showsPopup) {
            pending = false
            return
        }
        // Not one of the chosen screens: wait for one in this visit.
        if (config.screens.isNotEmpty() && activity.javaClass.simpleName !in config.screens) return
        if (!cap.allows(config.maxPerDay, config.minMinutesBetween)) {
            pending = false
            return
        }
        showing = true
        SomAd.loadAd(config.popupSpotId!!) { ad ->
            if (ad == null || activity.isFinishing || activity.isDestroyed) {
                showing = false
                pending = false
                return@loadAd
            }
            SomAdPopup.show(activity, ad, config.skipAfterSeconds) { shown ->
                showing = false
                pending = false
                if (shown) cap.record()
            }
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
