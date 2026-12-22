package app.maxus9.dash

import android.content.Context
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import app.maxus9.dash.core.AdMode
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration

/**
 * The one banner of the app, kept across page rebuilds so a page change never
 * loads a new ad. [show] gets its size from [app.maxus9.dash.core.AdRule].
 * The small banner is paused as soon as it has loaded: no new ad while moving.
 */
internal class AdSlot(context: Context) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private var started = false
    private var wanted = AdMode.NONE
    private var view: AdView? = null
    private var shownMode = AdMode.NONE
    private var loaded = false
    private var hostPaused = false
    /** Screen size the current AdView was made for: a new one after rotation or split screen. */
    private var madeFor = ""
    /** Review renders only: show an empty box this many dp high in place of an ad. */
    internal var previewDp = 0
        set(v) { field = v; preview() }
    private val placeholder = View(context).apply { setBackgroundColor(Palette.PANEL) }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = GONE
        setPadding(0, 0, 0, (8 * dp).toInt())          // keep taps for the tabs off the ad
        addView(View(context).apply { setBackgroundColor(Palette.LINE) },
            LayoutParams(-1, maxOf(1, dp.toInt())).apply { bottomMargin = (4 * dp).toInt() })
    }

    /** Call once consent allows ads. Never in Robolectric renders. */
    fun start() {
        if (!ENABLED || started) return
        started = true
        MobileAds.setRequestConfiguration(RequestConfiguration.Builder()
            .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_PG).build())
        MobileAds.initialize(context) {}
        apply()
    }

    fun show(mode: AdMode) {
        if (mode == wanted && (view == null || madeFor == screen())) return
        wanted = mode
        apply()
    }

    private fun preview() {
        removeView(placeholder)
        if (previewDp > 0) addView(placeholder, LayoutParams(-1, (previewDp * dp).toInt()))
        visibility = if (previewDp > 0) VISIBLE else GONE
    }

    private fun screen() = resources.configuration.let { "${it.screenWidthDp}x${it.screenHeightDp}" }

    private fun apply() {
        if (previewDp > 0) return
        val mode = if (started) wanted else AdMode.NONE
        visibility = if (mode == AdMode.NONE) GONE else VISIBLE
        val v = view
        when {
            mode == AdMode.NONE -> v?.pause()
            v == null || shownMode != mode || madeFor != screen() -> replace(mode)
            mode == AdMode.LARGE && !hostPaused -> v.resume()
        }
    }

    private fun replace(mode: AdMode) {
        view?.let { removeView(it); it.destroy() }
        loaded = false
        val metrics = resources.displayMetrics
        val v = AdView(context)
        v.adUnitId = if (mode == AdMode.LARGE) BuildConfig.AD_PARKED else BuildConfig.AD_MOVING
        v.setAdSize(if (mode == AdMode.SMALL) AdSize.BANNER else {
            val widthDp = (metrics.widthPixels / dp).toInt()
            val heightDp = (metrics.heightPixels / dp).toInt()
            // Large, but never more than 120 dp or a quarter of the screen (0.20.1, seen on a phone).
            AdSize.getInlineAdaptiveBannerAdSize(widthDp, minOf(LARGE_MAX_DP, heightDp / 4))
        })
        v.adListener = object : AdListener() {
            override fun onAdLoaded() {
                loaded = true
                if (shownMode == AdMode.SMALL && view === v) v.pause()
            }
        }
        addView(v, LayoutParams(-2, -2))
        view = v
        shownMode = mode
        madeFor = screen()
        v.loadAd(AdRequest.Builder().build())
    }

    fun pause() { hostPaused = true; view?.pause() }

    fun resume() {
        hostPaused = false
        if (visibility != VISIBLE) return
        if (shownMode == AdMode.LARGE || !loaded) view?.resume()
    }

    fun destroy() { view?.destroy(); view = null; shownMode = AdMode.NONE }

    companion object {
        const val LARGE_MAX_DP = 120
        /** Off under Robolectric, so renders and tests never start the ads SDK. */
        val ENABLED = Build.FINGERPRINT != "robolectric"
    }
}
