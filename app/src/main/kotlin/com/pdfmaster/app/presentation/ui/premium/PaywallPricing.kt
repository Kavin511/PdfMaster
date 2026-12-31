package com.pdfmaster.app.presentation.ui.premium

import com.pdfmaster.app.billing.PlanPrice
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

private const val WEEKS_PER_YEAR = 52
private const val MONTHS_PER_YEAR = 12

fun freeTrialLabel(isoPeriod: String?): String? {
    val match = isoPeriod?.let { Regex("^P(\\d+)([DWM])$").find(it) } ?: return null
    val count = match.groupValues[1].toInt()
    val unit = when (match.groupValues[2]) {
        "D" -> "day"
        "W" -> "week"
        else -> "month"
    }
    return "$count-$unit free trial"
}

fun annualPlanNote(weekly: PlanPrice?, annual: PlanPrice?, locale: Locale = Locale.getDefault()): String? {
    annual ?: return null
    val perMonth = formatMicros(annual.amountMicros / MONTHS_PER_YEAR, annual.currencyCode, locale) + "/mo"
    if (weekly == null || weekly.currencyCode != annual.currencyCode) return perMonth
    val yearOfWeekly = weekly.amountMicros * WEEKS_PER_YEAR
    if (yearOfWeekly <= annual.amountMicros) return perMonth
    val savedPercent = (yearOfWeekly - annual.amountMicros) * 100 / yearOfWeekly
    return "Save $savedPercent% vs weekly · $perMonth"
}

private fun formatMicros(micros: Long, currencyCode: String, locale: Locale): String {
    val format = NumberFormat.getCurrencyInstance(locale)
    format.currency = Currency.getInstance(currencyCode)
    val amount = BigDecimal.valueOf(micros).movePointLeft(6)
        .setScale(format.currency!!.defaultFractionDigits.coerceAtLeast(0), RoundingMode.DOWN)
    return format.format(amount)
}
