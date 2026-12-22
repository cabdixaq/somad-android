package so.somad.sdk

import android.content.SharedPreferences

/** Pop-ups per device per day and minutes between two, kept on the device (no server round trip). */
internal class FrequencyCap(private val prefs: SharedPreferences, private val now: () -> Long = System::currentTimeMillis) {
    private fun shown(): List<Long> {
        val dayAgo = now() - DAY_MS
        return prefs.getString(KEY, "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }.filter { it > dayAgo }
    }

    fun allows(maxPerDay: Int, minMinutesBetween: Int): Boolean {
        val times = shown()
        if (times.size >= maxPerDay) return false
        val last = times.maxOrNull() ?: return true
        return now() - last >= minMinutesBetween * 60_000L
    }

    fun record() {
        prefs.edit().putString(KEY, (shown() + now()).takeLast(48).joinToString(",")).apply()
    }

    private companion object {
        const val KEY = "popup_shown_at"
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
