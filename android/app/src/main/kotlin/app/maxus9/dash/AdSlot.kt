package app.maxus9.dash

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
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
 * A visible header follows the Activity lifecycle so the SDK can render its creative.
 * Keep the existing small portrait banner's refresh behaviour.
 */
internal class AdSlot(context: Context) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private var started = false
    private var wanted = AdMode.NONE
    private var reserveHeader = false
    private var view: AdView? = null
    private var shownMode = AdMode.NONE
    private var loaded = false
    private var header = false
    private var hostPaused = false
    /** Screen size the current AdView was made for: a new one after rotation or split screen. */
    private var madeForWidth = 0
    private var madeForHeight = 0
    private val edge = Paint().apply { color = Palette.LINE }
    private val separator = View(context).apply { setBackgroundColor(Palette.LINE) }
    private val gutter = (16 * dp).toInt()
    val headerWidth = kotlin.math.ceil(320 * dp).toInt() + 2 * gutter
    val headerHeight = kotlin.math.ceil(50 * dp).toInt()
    /** Review renders only: show an empty box this many dp high in place of an ad. */
    internal var previewDp = 0
        set(v) { field = v; preview() }
    private val placeholder = View(context).apply { setBackgroundColor(Palette.PANEL) }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = GONE
        setPadding(0, 0, 0, (8 * dp).toInt())          // keep taps for the tabs off the ad
        addView(separator,
            LayoutParams(-1, maxOf(1, dp.toInt())).apply { bottomMargin = (4 * dp).toInt() })
    }

    /** Same AdView in either host. Only the portrait row needs space above the tabs. */
    fun inHeader(header: Boolean) {
        this.header = header
        separator.visibility = if (header) GONE else VISIBLE
        setWillNotDraw(!header)
        if (header) setPadding(gutter, 0, gutter, 0)
        else setPadding(0, 0, 0, (8 * dp).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (header) {
            canvas.drawRect(0f, 0f, dp, height.toFloat(), edge)
            canvas.drawRect(width - dp, 0f, width.toFloat(), height.toFloat(), edge)
        }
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

    fun show(mode: AdMode, reserveHeader: Boolean = false) {
        if (mode == wanted && reserveHeader == this.reserveHeader && (view == null || sameScreen())) return
        this.reserveHeader = reserveHeader
        wanted = mode
        apply()
    }

    private fun preview() {
        removeView(placeholder)
        if (previewDp > 0) addView(placeholder, LayoutParams(-1, (previewDp * dp).toInt()))
        visibility = if (previewDp > 0) VISIBLE else GONE
    }

    private fun sameScreen() = resources.configuration.let {
        it.screenWidthDp == madeForWidth && it.screenHeightDp == madeForHeight
    }

    private fun apply() {
        val mode = if (started || previewDp > 0) wanted else AdMode.NONE
        // A dropped link can alternate between moving and offline. Keep Drive's
        // controls in place without displaying or accepting taps on the hidden ad.
        visibility = when {
            mode != AdMode.NONE -> VISIBLE
            reserveHeader && (started || previewDp > 0) -> INVISIBLE
            else -> GONE
        }
        if (previewDp > 0) return
        val v = view
        when {
            mode == AdMode.NONE -> v?.pause()
            v == null || shownMode != mode || !sameScreen() -> replace(mode)
            (header || mode == AdMode.LARGE || !loaded) && !hostPaused -> v.resume()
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
                // onAdLoaded may precede the first rendered frame of the banner.
                if (!header && shownMode == AdMode.SMALL && view === v) v.pause()
            }
        }
        addView(v, LayoutParams(-2, -2))
        view = v
        shownMode = mode
        madeForWidth = resources.configuration.screenWidthDp
        madeForHeight = resources.configuration.screenHeightDp
        v.loadAd(AdRequest.Builder().build())
    }

    fun pause() { hostPaused = true; view?.pause() }

    fun resume() {
        hostPaused = false
        if (visibility != VISIBLE) return
        if (header || shownMode == AdMode.LARGE || !loaded) view?.resume()
    }

    fun destroy() { view?.destroy(); view = null; shownMode = AdMode.NONE }

    companion object {
        const val LARGE_MAX_DP = 120
        /** Off under Robolectric, so renders and tests never start the ads SDK. */
        val ENABLED = Build.FINGERPRINT != "robolectric"
    }
}
