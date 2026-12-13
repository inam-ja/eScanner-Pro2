package com.escanner.pro

import android.content.Context
import android.os.SystemClock
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Dynamic, strictly flat high-contrast automotive diagnostic palette.
 * Supports 6 crisp automotive accent themes (Steel Blue, Emerald, Crimson, Amber, Cyan, Graphite)
 * plus Light Cockpit / Dark Night Cockpit surface modes. Zero gradients.
 */
object Palette {
    private const val PREFS_NAME = "escanner_pro_v1_prefs"
    private const val KEY_THEME_ACCENT = "theme_accent_id"
    private const val KEY_THEME_DARK = "theme_dark_mode"
    private const val KEY_DAY_BG = "theme_day_bg_id"
    private const val KEY_NIGHT_BG = "theme_night_bg_id"

    val ACCENTS: List<ThemeAccent> = listOf(
        ThemeAccent(
            id = "blue", label = "Steel Blue",
            primary = Color.parseColor("#0284C7"), lightText = Color.parseColor("#7DD3FC"),
            tintBgLight = Color.parseColor("#EFF6FF"), tintBorderLight = Color.parseColor("#BFDBFE"),
            tintBgDark = Color.parseColor("#0C2538"), tintBorderDark = Color.parseColor("#0369A1")
        ),
        ThemeAccent(
            id = "emerald", label = "Emerald",
            primary = Color.parseColor("#059669"), lightText = Color.parseColor("#6EE7B7"),
            tintBgLight = Color.parseColor("#ECFDF5"), tintBorderLight = Color.parseColor("#A7F3D0"),
            tintBgDark = Color.parseColor("#0B2A20"), tintBorderDark = Color.parseColor("#047857")
        ),
        ThemeAccent(
            id = "crimson", label = "Racing Red",
            primary = Color.parseColor("#DC2626"), lightText = Color.parseColor("#FCA5A5"),
            tintBgLight = Color.parseColor("#FEF2F2"), tintBorderLight = Color.parseColor("#FECACA"),
            tintBgDark = Color.parseColor("#2F1215"), tintBorderDark = Color.parseColor("#B91C1C")
        ),
        ThemeAccent(
            id = "amber", label = "Amber Gold",
            primary = Color.parseColor("#D97706"), lightText = Color.parseColor("#FCD34D"),
            tintBgLight = Color.parseColor("#FFFBEB"), tintBorderLight = Color.parseColor("#FDE68A"),
            tintBgDark = Color.parseColor("#2E2009"), tintBorderDark = Color.parseColor("#B45309")
        ),
        ThemeAccent(
            id = "cyan", label = "Tech Cyan",
            primary = Color.parseColor("#0891B2"), lightText = Color.parseColor("#67E8F9"),
            tintBgLight = Color.parseColor("#ECFEFF"), tintBorderLight = Color.parseColor("#A5F3FC"),
            tintBgDark = Color.parseColor("#0A2830"), tintBorderDark = Color.parseColor("#0E7490")
        ),
        ThemeAccent(
            id = "slate", label = "Graphite",
            primary = Color.parseColor("#334155"), lightText = Color.parseColor("#CBD5E1"),
            tintBgLight = Color.parseColor("#F8FAFC"), tintBorderLight = Color.parseColor("#CBD5E1"),
            tintBgDark = Color.parseColor("#1E293B"), tintBorderDark = Color.parseColor("#475569")
        )
    )

    val DAY_BACKGROUNDS: List<BackgroundStyle> = listOf(
        BackgroundStyle(
            id = "blue_white", label = "Blue & White", isNight = false,
            bg = Color.parseColor("#EBF3FC"), surface = Color.parseColor("#FFFFFF"),
            track = Color.parseColor("#DBEAFE"), border = Color.parseColor("#BFDBFE"),
            headerBg = Color.parseColor("#0B3B75"), headerBar = Color.parseColor("#124E96"),
            headerBorder = Color.parseColor("#2563EB"), swatchPreview = Color.parseColor("#1D4ED8")
        ),
        BackgroundStyle(
            id = "pure_white", label = "Pure White", isNight = false,
            bg = Color.parseColor("#FFFFFF"), surface = Color.parseColor("#F8FAFC"),
            track = Color.parseColor("#E2E8F0"), border = Color.parseColor("#CBD5E1"),
            headerBg = Color.parseColor("#0D2B52"), headerBar = Color.parseColor("#153B6E"),
            headerBorder = Color.parseColor("#1E4E8C"), swatchPreview = Color.parseColor("#F8FAFC")
        ),
        BackgroundStyle(
            id = "cool_slate", label = "Cool Slate", isNight = false,
            bg = Color.parseColor("#F1F5F9"), surface = Color.parseColor("#FFFFFF"),
            track = Color.parseColor("#E2E8F0"), border = Color.parseColor("#CBD5E1"),
            headerBg = Color.parseColor("#0D131D"), headerBar = Color.parseColor("#131C2B"),
            headerBorder = Color.parseColor("#334155"), swatchPreview = Color.parseColor("#CBD5E1")
        )
    )

    val NIGHT_BACKGROUNDS: List<BackgroundStyle> = listOf(
        BackgroundStyle(
            id = "deep_blue", label = "Deep Blue", isNight = true,
            bg = Color.parseColor("#071426"), surface = Color.parseColor("#0E223D"),
            track = Color.parseColor("#1B365D"), border = Color.parseColor("#22426E"),
            headerBg = Color.parseColor("#050E1C"), headerBar = Color.parseColor("#0A1A30"),
            headerBorder = Color.parseColor("#1E3A5F"), swatchPreview = Color.parseColor("#0B2A54")
        ),
        BackgroundStyle(
            id = "midnight_navy", label = "Ocean Navy", isNight = true,
            bg = Color.parseColor("#0B1F3A"), surface = Color.parseColor("#132F54"),
            track = Color.parseColor("#1E4273"), border = Color.parseColor("#28518A"),
            headerBg = Color.parseColor("#071529"), headerBar = Color.parseColor("#0F2747"),
            headerBorder = Color.parseColor("#254D82"), swatchPreview = Color.parseColor("#163D70")
        ),
        BackgroundStyle(
            id = "carbon_dark", label = "Carbon Dark", isNight = true,
            bg = Color.parseColor("#0A0D12"), surface = Color.parseColor("#131C2B"),
            track = Color.parseColor("#243247"), border = Color.parseColor("#2A3950"),
            headerBg = Color.parseColor("#070A0E"), headerBar = Color.parseColor("#101724"),
            headerBorder = Color.parseColor("#334155"), swatchPreview = Color.parseColor("#1E293B")
        )
    )

    @Volatile var currentAccentId: String = "blue"
        private set
    @Volatile var isDark: Boolean = false
        private set
    @Volatile var currentDayBgId: String = "blue_white"
        private set
    @Volatile var currentNightBgId: String = "deep_blue"
        private set

    val activeBgId: String get() = if (isDark) currentNightBgId else currentDayBgId
    val activeBgOptions: List<BackgroundStyle> get() = if (isDark) NIGHT_BACKGROUNDS else DAY_BACKGROUNDS

    // Base dark console / button chrome colors
    val CARBON = Color.parseColor("#0A0D12")
    val TEXT_LIGHT = Color.parseColor("#FFFFFF")
    val TEXT_LIGHT_SUB = Color.parseColor("#CBD5E1")
    val SLATE_BTN = Color.parseColor("#334155")

    // Dynamic top chrome & borders (switches smoothly between Day Royal Blue and Night Deep Blue!)
    @Volatile var HEADER_BG = Color.parseColor("#0B3B75")
        private set
    @Volatile var HEADER_BAR = Color.parseColor("#124E96")
        private set
    @Volatile var DARK_BORDER = Color.parseColor("#2563EB")
        private set

    // Semantic status colors (always consistent for automotive safety)
    val OK = Color.parseColor("#047857")
    val OK_BG = Color.parseColor("#ECFDF5")
    val WARN = Color.parseColor("#B45309")
    val CRIT = Color.parseColor("#B91C1C")

    // Dynamic surface & typography colors
    @Volatile var SURFACE = Color.parseColor("#FFFFFF")
        private set
    @Volatile var BG = Color.parseColor("#EBF3FC")
        private set
    @Volatile var TRACK = Color.parseColor("#DBEAFE")
        private set
    @Volatile var BORDER = Color.parseColor("#BFDBFE")
        private set
    @Volatile var TEXT_DARK = Color.parseColor("#0F172A")
        private set
    @Volatile var TEXT_MUTED = Color.parseColor("#334155")
        private set
    @Volatile var TEXT_SUB = Color.parseColor("#64748B")
        private set
    @Volatile var WARN_BG = Color.parseColor("#FFFBEB")
        private set
    @Volatile var WARN_BORDER = Color.parseColor("#FDE68A")
        private set
    @Volatile var CRIT_BG = Color.parseColor("#FEF2F2")
        private set
    @Volatile var CRIT_BORDER = Color.parseColor("#FECACA")
        private set
    @Volatile var INFO_TEXT = Color.parseColor("#0B3B75")
        private set
    @Volatile var WARN_TEXT = Color.parseColor("#B45309")
        private set
    @Volatile var CRIT_TEXT = Color.parseColor("#B91C1C")
        private set

    // Dynamic primary theme accent
    @Volatile var BLUE = Color.parseColor("#0284C7")
        private set
    @Volatile var BLUE_LIGHT = Color.parseColor("#7DD3FC")
        private set
    @Volatile var BLUE_BG = Color.parseColor("#EFF6FF")
        private set
    @Volatile var BLUE_BORDER = Color.parseColor("#BFDBFE")
        private set

    val dialogThemeRes: Int
        get() = if (isDark) {
            androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
        } else {
            androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert
        }

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedAccent = prefs.getString(KEY_THEME_ACCENT, "blue") ?: "blue"
        val savedDark = prefs.getBoolean(KEY_THEME_DARK, false)
        val savedDayBg = prefs.getString(KEY_DAY_BG, "blue_white") ?: "blue_white"
        val savedNightBg = prefs.getString(KEY_NIGHT_BG, "deep_blue") ?: "deep_blue"
        applyInMemory(savedAccent, savedDark, savedDayBg, savedNightBg)
    }

    fun saveAndApply(
        context: Context,
        accentId: String = currentAccentId,
        darkMode: Boolean = isDark,
        dayBgId: String = currentDayBgId,
        nightBgId: String = currentNightBgId
    ) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME_ACCENT, accentId)
            .putBoolean(KEY_THEME_DARK, darkMode)
            .putString(KEY_DAY_BG, dayBgId)
            .putString(KEY_NIGHT_BG, nightBgId)
            .apply()
        applyInMemory(accentId, darkMode, dayBgId, nightBgId)
    }

    private fun applyInMemory(accentId: String, darkMode: Boolean, dayBgId: String, nightBgId: String) {
        val accent = ACCENTS.firstOrNull { it.id == accentId } ?: ACCENTS.first()
        val dayStyle = DAY_BACKGROUNDS.firstOrNull { it.id == dayBgId } ?: DAY_BACKGROUNDS.first()
        val nightStyle = NIGHT_BACKGROUNDS.firstOrNull { it.id == nightBgId } ?: NIGHT_BACKGROUNDS.first()
        val activeStyle = if (darkMode) nightStyle else dayStyle

        currentAccentId = accent.id
        isDark = darkMode
        currentDayBgId = dayStyle.id
        currentNightBgId = nightStyle.id

        BLUE = accent.primary
        BLUE_LIGHT = accent.lightText
        BG = activeStyle.bg
        SURFACE = activeStyle.surface
        TRACK = activeStyle.track
        BORDER = activeStyle.border
        HEADER_BG = activeStyle.headerBg
        HEADER_BAR = activeStyle.headerBar
        DARK_BORDER = activeStyle.headerBorder

        if (darkMode) {
            TEXT_DARK = Color.parseColor("#F8FAFC")
            TEXT_MUTED = Color.parseColor("#CBD5E1")
            TEXT_SUB = Color.parseColor("#94A3B8")
            BLUE_BG = accent.tintBgDark
            BLUE_BORDER = accent.tintBorderDark
            WARN_BG = Color.parseColor("#2A1D08")
            WARN_BORDER = Color.parseColor("#B45309")
            CRIT_BG = Color.parseColor("#2C1115")
            CRIT_BORDER = Color.parseColor("#B91C1C")
            INFO_TEXT = accent.lightText
            WARN_TEXT = Color.parseColor("#FCD34D")
            CRIT_TEXT = Color.parseColor("#FCA5A5")
        } else {
            TEXT_DARK = Color.parseColor("#0F172A")
            TEXT_MUTED = Color.parseColor("#334155")
            TEXT_SUB = Color.parseColor("#64748B")
            BLUE_BG = accent.tintBgLight
            BLUE_BORDER = accent.tintBorderLight
            WARN_BG = Color.parseColor("#FFFBEB")
            WARN_BORDER = Color.parseColor("#FDE68A")
            CRIT_BG = Color.parseColor("#FEF2F2")
            CRIT_BORDER = Color.parseColor("#FECACA")
            INFO_TEXT = Color.parseColor("#0B3B75")
            WARN_TEXT = Color.parseColor("#B45309")
            CRIT_TEXT = Color.parseColor("#B91C1C")
        }
    }
}

object UiKit {
    fun dp(ctx: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun dpF(ctx: Context, v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics)

    fun flatBox(
        ctx: Context,
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeDp: Int = 0,
        radiusDp: Int = 8
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fillColor)
        cornerRadius = dpF(ctx, radiusDp.toFloat())
        if (strokeDp > 0 && strokeColor != Color.TRANSPARENT) {
            setStroke(dp(ctx, strokeDp), strokeColor)
        }
    }

    fun accentCardDrawable(
        ctx: Context,
        fillColor: Int,
        borderColor: Int,
        accentColor: Int?,
        radiusDp: Int = 8
    ): Drawable {
        val base = flatBox(ctx, fillColor, borderColor, 1, radiusDp)
        if (accentColor == null) return base
        val stripe = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(accentColor)
            val r = dpF(ctx, radiusDp.toFloat())
            cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        }
        val ld = LayerDrawable(arrayOf(base, stripe))
        val w = dp(ctx, 4)
        ld.setLayerWidth(1, w)
        ld.setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
        return ld
    }

    fun styleSwitch(sw: SwitchCompat) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val thumbColors = intArrayOf(Palette.BLUE, if (Palette.isDark) Color.parseColor("#94A3B8") else Color.parseColor("#CBD5E1"))
        val trackColors = intArrayOf(
            Color.argb(120, Color.red(Palette.BLUE), Color.green(Palette.BLUE), Color.blue(Palette.BLUE)),
            Palette.TRACK
        )
        sw.thumbTintList = ColorStateList(states, thumbColors)
        sw.trackTintList = ColorStateList(states, trackColors)
    }

    fun rippleButton(
        ctx: Context,
        label: String,
        bgColor: Int,
        textColor: Int = Palette.TEXT_LIGHT,
        borderColor: Int = Color.TRANSPARENT,
        radiusDp: Int = 6,
        padH: Int = 12,
        padV: Int = 8,
        textSp: Float = 12f,
        onClick: () -> Unit
    ): TextView {
        val content = flatBox(ctx, bgColor, borderColor, if (borderColor != Color.TRANSPARENT) 1 else 0, radiusDp)
        val rippleColor = if (bgColor == Palette.SURFACE) Color.parseColor("#4494A3B8") else Color.parseColor("#44FFFFFF")
        return TextView(ctx).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            background = RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)
            setPadding(dp(ctx, padH), dp(ctx, padV), dp(ctx, padH), dp(ctx, padV))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    fun pillBadge(
        ctx: Context,
        textStr: String,
        bgColor: Int,
        textColor: Int = Palette.TEXT_LIGHT,
        borderColor: Int = Color.TRANSPARENT
    ): TextView = TextView(ctx).apply {
        text = textStr
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        isSingleLine = true
        background = flatBox(ctx, bgColor, borderColor, if (borderColor != Color.TRANSPARENT) 1 else 0, 4)
        setPadding(dp(ctx, 7), dp(ctx, 3), dp(ctx, 7), dp(ctx, 3))
    }

    fun sectionHeader(ctx: Context, title: String, rightText: String = ""): Pair<LinearLayout, TextView> {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 12), 0, dp(ctx, 6))
        }
        val left = TextView(ctx).apply {
            text = title.uppercase(Locale.US)
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.05f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val right = TextView(ctx).apply {
            text = rightText
            setTextColor(Palette.TEXT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        row.addView(left)
        row.addView(right)
        return row to right
    }

    fun rowContainer(ctx: Context, gapDp: Int = 8, bottomMarginDp: Int = 8): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(ctx, bottomMarginDp) }
    }

    fun addWeighted(parent: LinearLayout, child: View, weight: Float = 1f, startMarginDp: Int = 0) {
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight)
        if (startMarginDp > 0) lp.marginStart = dp(parent.context, startMarginDp)
        parent.addView(child, lp)
    }

    fun addRowWeightedWrap(parent: LinearLayout, child: View, weight: Float = 1f, startMarginDp: Int = 0) {
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
        if (startMarginDp > 0) lp.marginStart = dp(parent.context, startMarginDp)
        parent.addView(child, lp)
    }

    fun setTextIfChanged(tv: TextView, newText: String) {
        if (tv.text?.toString() != newText) tv.text = newText
    }

    /** Mutates existing flat pill color in-place ONLY on change (0 allocations per tick). */
    fun updatePillBg(tv: TextView, bgColor: Int) {
        if (tv.tag == bgColor) return
        tv.tag = bgColor
        val bg = tv.background
        if (bg is GradientDrawable) {
            bg.mutate()
            bg.setColor(bgColor)
        } else {
            tv.background = flatBox(tv.context, bgColor, radiusDp = 4)
        }
    }

    /** Mutates fill & border inside RippleDrawable ONLY on change — preserves native touch ripple! */
    fun updateButtonBg(tv: TextView, bgColor: Int, borderColor: Int = Color.TRANSPARENT) {
        val sig = bgColor.toLong() * 31L + borderColor.toLong()
        if (tv.tag == sig) return
        tv.tag = sig
        val bg = tv.background
        val inner = when (bg) {
            is RippleDrawable -> bg.getDrawable(0) as? GradientDrawable
            is GradientDrawable -> bg
            else -> null
        }
        if (inner != null) {
            inner.mutate()
            inner.setColor(bgColor)
            if (borderColor != Color.TRANSPARENT) {
                inner.setStroke(dp(tv.context, 1), borderColor)
            } else {
                inner.setStroke(0, Color.TRANSPARENT)
            }
        } else {
            tv.background = flatBox(tv.context, bgColor, borderColor, if (borderColor != Color.TRANSPARENT) 1 else 0, 6)
        }
    }

    /** Native dark rounded Spinner box with crisp right-aligned dropdown chevron arrow. */
    fun darkSpinnerBg(ctx: Context): Drawable {
        val box = flatBox(ctx, Palette.HEADER_BG, Palette.DARK_BORDER, 1, 6)
        val chevron = ContextCompat.getDrawable(ctx, R.drawable.ic_arrow_drop_down)?.mutate()?.apply {
            setTint(Palette.TEXT_LIGHT)
        } ?: return box
        val ld = LayerDrawable(arrayOf(box, chevron))
        val iconSz = dp(ctx, 20)
        ld.setLayerSize(1, iconSz, iconSz)
        ld.setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
        ld.setLayerInsetEnd(1, dp(ctx, 8))
        return ld
    }

    /** Native theme-aware surface Spinner box for Setup screen controls. */
    fun surfaceSpinnerBg(ctx: Context): Drawable {
        val box = flatBox(ctx, Palette.BG, Palette.BORDER, 1, 6)
        val chevron = ContextCompat.getDrawable(ctx, R.drawable.ic_arrow_drop_down)?.mutate()?.apply {
            setTint(Palette.TEXT_MUTED)
        } ?: return box
        val ld = LayerDrawable(arrayOf(box, chevron))
        val iconSz = dp(ctx, 20)
        ld.setLayerSize(1, iconSz, iconSz)
        ld.setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
        ld.setLayerInsetEnd(1, dp(ctx, 8))
        return ld
    }
}

/**
 * Reusable flat native diagnostic card with left status stripe & zero-allocation diff updates.
 */
class ToneCard(
    context: Context,
    title: String,
    valueSizeSp: Float = 20f,
    private val monoValue: Boolean = false
) : LinearLayout(context) {

    val titleView: TextView
    val valueView: TextView
    val subView: TextView
    private var currentTone: CardTone? = null

    init {
        orientation = VERTICAL
        setPadding(UiKit.dp(context, 12), UiKit.dp(context, 10), UiKit.dp(context, 10), UiKit.dp(context, 10))

        titleView = TextView(context).apply {
            text = title
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        valueView = TextView(context).apply {
            text = "--"
            setTextColor(Palette.TEXT_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, valueSizeSp)
            typeface = if (monoValue) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setPadding(0, UiKit.dp(context, 2), 0, 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        subView = TextView(context).apply {
            text = ""
            setTextColor(Palette.TEXT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, UiKit.dp(context, 3), 0, 0)
            visibility = GONE
        }
        addView(titleView)
        addView(valueView)
        addView(subView)
        applyTone(CardTone.NEUTRAL)
    }

    fun setTitle(title: String) {
        UiKit.setTextIfChanged(titleView, title)
    }

    fun update(value: String, sub: String? = null, tone: CardTone = CardTone.NEUTRAL) {
        UiKit.setTextIfChanged(valueView, value)
        if (sub.isNullOrBlank()) {
            if (subView.visibility != GONE) subView.visibility = GONE
        } else {
            if (subView.visibility != VISIBLE) subView.visibility = VISIBLE
            UiKit.setTextIfChanged(subView, sub)
        }
        if (currentTone != tone) applyTone(tone)
    }

    private fun applyTone(tone: CardTone) {
        currentTone = tone
        val (bg, border, accent) = when (tone) {
            CardTone.OK -> Triple(Palette.SURFACE, Palette.BORDER, Palette.OK)
            CardTone.INFO -> Triple(Palette.SURFACE, Palette.BORDER, Palette.BLUE)
            CardTone.WARN -> Triple(Palette.WARN_BG, Palette.WARN_BORDER, Palette.WARN)
            CardTone.CRIT -> Triple(Palette.CRIT_BG, Palette.CRIT_BORDER, Palette.CRIT)
            CardTone.NEUTRAL -> Triple(Palette.SURFACE, Palette.BORDER, null)
        }
        background = UiKit.accentCardDrawable(context, bg, border, accent, 8)
    }
}

/**
 * Compact status chip for the Vehicle Subsystem Health Strip.
 */
class HealthChipView(context: Context, label: String) : LinearLayout(context) {
    private val lblView: TextView
    private val valView: TextView
    private var currentTone: CardTone? = null

    init {
        orientation = VERTICAL
        setPadding(UiKit.dp(context, 8), UiKit.dp(context, 7), UiKit.dp(context, 8), UiKit.dp(context, 7))
        lblView = TextView(context).apply {
            text = label.uppercase(Locale.US)
            setTextColor(Palette.TEXT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        valView = TextView(context).apply {
            text = "--"
            setTextColor(Palette.TEXT_DARK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, UiKit.dp(context, 2), 0, 0)
        }
        addView(lblView)
        addView(valView)
        applyTone(CardTone.NEUTRAL)
    }

    fun update(value: String, tone: CardTone) {
        UiKit.setTextIfChanged(valView, value)
        if (currentTone != tone) applyTone(tone)
    }

    private fun applyTone(tone: CardTone) {
        currentTone = tone
        val (bg, border, accent) = when (tone) {
            CardTone.OK -> Triple(Palette.SURFACE, Palette.BORDER, Palette.OK)
            CardTone.INFO -> Triple(Palette.SURFACE, Palette.BORDER, Palette.BLUE)
            CardTone.WARN -> Triple(Palette.WARN_BG, Palette.WARN_BORDER, Palette.WARN)
            CardTone.CRIT -> Triple(Palette.CRIT_BG, Palette.CRIT_BORDER, Palette.CRIT)
            CardTone.NEUTRAL -> Triple(Palette.SURFACE, Palette.BORDER, null)
        }
        background = UiKit.accentCardDrawable(context, bg, border, accent, 6)
    }
}

/**
 * 100% Native Hardware-Accelerated 210-degree Instrument Dial with smooth needle interpolation.
 */
class ArcGaugeView(context: Context) : View(context) {
    private var titleText: String = ""
    private var unitText: String = ""
    private var displayText: String = "--"
    private var targetRatio: Float = 0f
    private var currentRatio: Float = 0f
    private var lastDrawMonoMs: Long = 0L
    private var arcColor: Int = Palette.BLUE

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Palette.TRACK
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Palette.BLUE
    }
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT_DARK
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        fontFeatureSettings = "tnum"
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT_SUB
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT_MUTED
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val arcRect = RectF()

    init {
        background = UiKit.flatBox(context, Palette.SURFACE, Palette.BORDER, 1, 8)
    }

    fun configure(title: String, unit: String) {
        val upT = title.uppercase(Locale.US)
        val upU = unit.uppercase(Locale.US)
        if (titleText != upT || unitText != upU) {
            titleText = upT
            unitText = upU
            invalidate()
        }
    }

    fun setReading(value: Double?, minVal: Double, maxVal: Double, formatted: String, color: Int) {
        val ratio = if (value == null || value.isNaN() || maxVal <= minVal) 0f
        else ((value - minVal) / (maxVal - minVal)).toFloat().coerceIn(0f, 1f)
        val changed = (displayText != formatted) || (arcColor != color) || abs(targetRatio - ratio) > 0.004f
        displayText = formatted
        arcColor = color
        targetRatio = ratio
        if (changed && isShown) postInvalidateOnAnimation()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && abs(targetRatio - currentRatio) > 0.005f) {
            postInvalidateOnAnimation()
        }
    }

    override fun onDetachedFromWindow() {
        currentRatio = targetRatio
        lastDrawMonoMs = 0L
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val desiredH = UiKit.dp(context, 128)
        setMeasuredDimension(w, resolveSize(desiredH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 20f || h < 20f) return

        val nowMs = SystemClock.elapsedRealtime()
        val dtMs = if (lastDrawMonoMs == 0L) 16L else (nowMs - lastDrawMonoMs).coerceIn(4L, 80L)
        lastDrawMonoMs = nowMs

        val diff = targetRatio - currentRatio
        if (abs(diff) > 0.003f) {
            // Frame-rate-independent real-time smoothing (~35ms time constant: crisp & identical at 60/90/120Hz!)
            val alpha = (1.0 - exp(-dtMs / 35.0)).toFloat().coerceIn(0.18f, 0.85f)
            currentRatio += diff * alpha
            postInvalidateOnAnimation()
        } else {
            currentRatio = targetRatio
            lastDrawMonoMs = 0L
        }

        val stroke = UiKit.dpF(context, 9f)
        trackPaint.strokeWidth = stroke
        valuePaint.strokeWidth = stroke
        valuePaint.color = arcColor

        val radius = min(w * 0.36f, h * 0.44f)
        val cx = w / 2f
        val cy = h * 0.56f
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        val startAngle = 165f
        val sweepMax = 210f
        canvas.drawArc(arcRect, startAngle, sweepMax, false, trackPaint)
        if (currentRatio > 0.002f) {
            canvas.drawArc(arcRect, startAngle, sweepMax * currentRatio, false, valuePaint)
        }

        numPaint.textSize = UiKit.dpF(context, if (displayText.length >= 5) 18f else 21f)
        canvas.drawText(displayText, cx, cy + UiKit.dpF(context, 6f), numPaint)

        unitPaint.textSize = UiKit.dpF(context, 9.5f)
        canvas.drawText(unitText, cx, cy + UiKit.dpF(context, 21f), unitPaint)

        titlePaint.textSize = UiKit.dpF(context, 10.5f)
        canvas.drawText(titleText, cx, h - UiKit.dpF(context, 10f), titlePaint)
    }
}

/**
 * 100% Native Hardware-Accelerated Multi-Series Telemetry Chart with gridlines & live-value legend.
 */
class SparklineChartView(context: Context) : View(context) {
    data class Series(
        val label: String,
        val color: Int,
        val data: FloatArray,
        val fixedMin: Float? = null,
        val fixedMax: Float? = null
    )

    private var chartTitle: String = ""
    private var seriesList: List<Series> = emptyList()
    private var lastDataVersion: Long = -1L

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TRACK
        strokeWidth = UiKit.dpF(context, 1f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = UiKit.dpF(context, 2.2f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT_DARK
        typeface = Typeface.DEFAULT_BOLD
        textSize = UiKit.dpF(context, 11.5f)
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT_SUB
        typeface = Typeface.DEFAULT_BOLD
        textSize = UiKit.dpF(context, 9.5f)
    }
    private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textSize = UiKit.dpF(context, 10f)
        textAlign = Paint.Align.RIGHT
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val fillPath = Path()

    init {
        background = UiKit.flatBox(context, Palette.SURFACE, Palette.BORDER, 1, 8)
    }

    fun setChart(title: String, series: List<Series>, dataVersion: Long = -2L) {
        if (dataVersion != -2L && dataVersion == lastDataVersion && chartTitle == title) return
        lastDataVersion = dataVersion
        chartTitle = title
        seriesList = series
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = UiKit.dp(context, 148)
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val padL = UiKit.dpF(context, 12f)
        val padR = UiKit.dpF(context, 12f)
        val topArea = UiKit.dpF(context, 26f)
        val padB = UiKit.dpF(context, 12f)
        val plotH = h - topArea - padB
        val plotW = w - padL - padR
        if (plotW <= 20f || plotH <= 20f) return

        // Live-Value Legend (right-aligned) + Ellipsized Title (left-aligned, never overlaps on compact screens!)
        var legX = w - padR
        for (s in seriesList.reversed()) {
            val latest = s.data.lastOrNull()
            val legText = if (latest != null) {
                val numStr = if (abs(latest) >= 100f) latest.toInt().toString()
                else String.format(Locale.US, "%.1f", latest)
                "${s.label} $numStr"
            } else s.label
            legendPaint.color = s.color
            canvas.drawText(legText, legX, UiKit.dpF(context, 17f), legendPaint)
            legX -= legendPaint.measureText(legText) + UiKit.dpF(context, 10f)
        }
        val maxTitleW = (legX - padL).coerceAtLeast(UiKit.dpF(context, 48f))
        val safeTitle = TextUtils.ellipsize(chartTitle, titlePaint, maxTitleW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(safeTitle, padL, UiKit.dpF(context, 17f), titlePaint)

        // Gridlines
        for (i in 0..3) {
            val y = topArea + (plotH / 3f) * i
            canvas.drawLine(padL, y, w - padR, y, gridPaint)
        }

        var yMinLabel: Float? = null
        var yMaxLabel: Float? = null

        for ((sIdx, s) in seriesList.withIndex()) {
            if (s.data.isEmpty()) continue
            var mn = s.fixedMin ?: (s.data.minOrNull() ?: 0f) - 5f
            var mx = s.fixedMax ?: (s.data.maxOrNull() ?: 10f) + 5f
            if (mx - mn < 1f) mx = mn + 1f
            if (sIdx == 0) {
                yMinLabel = mn
                yMaxLabel = mx
            }
            if (s.data.size == 1) {
                val norm = ((s.data[0] - mn) / (mx - mn)).coerceIn(0f, 1f)
                val y = topArea + plotH - (norm * plotH)
                fillPaint.color = s.color
                canvas.drawCircle(padL + plotW * 0.5f, y, UiKit.dpF(context, 3.5f), fillPaint)
                continue
            }

            path.reset()
            val denom = max(1, s.data.size - 1).toFloat()
            for (i in s.data.indices) {
                val x = padL + (i / denom) * plotW
                val norm = ((s.data[i] - mn) / (mx - mn)).coerceIn(0f, 1f)
                val y = topArea + plotH - (norm * plotH)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            if (seriesList.size == 1) {
                fillPath.set(path)
                fillPath.lineTo(padL + plotW, topArea + plotH)
                fillPath.lineTo(padL, topArea + plotH)
                fillPath.close()
                fillPaint.color = Color.argb(26, Color.red(s.color), Color.green(s.color), Color.blue(s.color))
                canvas.drawPath(fillPath, fillPaint)
            }
            linePaint.color = s.color
            canvas.drawPath(path, linePaint)
        }

        if (yMaxLabel != null && yMinLabel != null) {
            val useDec = (yMaxLabel - yMinLabel) <= 20f
            val maxStr = if (useDec) String.format(Locale.US, "%.1f", yMaxLabel) else yMaxLabel.toInt().toString()
            val minStr = if (useDec) String.format(Locale.US, "%.1f", yMinLabel) else yMinLabel.toInt().toString()
            canvas.drawText(maxStr, padL + UiKit.dpF(context, 2f), topArea + UiKit.dpF(context, 11f), axisPaint)
            canvas.drawText(minStr, padL + UiKit.dpF(context, 2f), topArea + plotH - UiKit.dpF(context, 3f), axisPaint)
        } else {
            axisPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("Waiting for live telemetry...", w / 2f, topArea + plotH / 2f, axisPaint)
            axisPaint.textAlign = Paint.Align.LEFT
        }
    }
}
