package io.github.meokey.librebridge

import java.util.Locale

/**
 * Display unit follows the user's locale measurement system — no
 * permission needed. Canada and most of the world read glucose in
 * mmol/L; the US (and Liberia/Myanmar) use mg/dL. Storage and the
 * LibreLinkUp payload stay mg/dL internally.
 */
object GlucoseUnits {

    enum class Unit { MMOL_PER_L, MG_PER_DL }

    private val MG_PER_DL_COUNTRIES = setOf("US", "LR", "MM")

    fun forLocale(locale: Locale): Unit =
        if (locale.country.uppercase() in MG_PER_DL_COUNTRIES) {
            Unit.MG_PER_DL
        } else {
            Unit.MMOL_PER_L
        }

    /** Primary in the user's unit, the other unit as a secondary note. */
    fun format(mgPerDl: Double, locale: Locale): String {
        val mmol = mgPerDl / 18.016
        return when (forLocale(locale)) {
            Unit.MMOL_PER_L ->
                "%.1f mmol/L  (%.0f mg/dL)".format(Locale.US, mmol, mgPerDl)
            Unit.MG_PER_DL ->
                "%.0f mg/dL  (%.1f mmol/L)".format(Locale.US, mgPerDl, mmol)
        }
    }
}
