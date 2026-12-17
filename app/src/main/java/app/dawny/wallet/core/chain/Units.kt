package app.dawny.wallet.core.chain

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

object Units {

    fun toDecimal(raw: BigInteger, decimals: Int): BigDecimal = BigDecimal(raw, decimals)

    /** Parses user input like "1.25" into base units; null if invalid or too precise. */
    fun parse(text: String, decimals: Int): BigInteger? {
        val clean = text.trim().replace(",", "")
        if (clean.isEmpty() || clean == ".") return null
        if (!clean.matches(Regex("^\\d*\\.?\\d*$"))) return null
        val value = runCatching { BigDecimal(clean) }.getOrNull() ?: return null
        if (value.signum() < 0) return null
        val scaled = value.movePointRight(decimals)
        return runCatching { scaled.toBigIntegerExact() }.getOrNull()
    }

    /** Plain decimal string with no grouping, for text fields. */
    fun plain(raw: BigInteger, decimals: Int): String =
        toDecimal(raw, decimals).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString()

    private val symbols = DecimalFormatSymbols(Locale.US)

    /** Token amount for display: grouped, with precision that adapts to the magnitude. */
    fun amount(value: BigDecimal): String {
        if (value.signum() == 0) return "0"
        val abs = value.abs()
        val fraction = when {
            abs >= BigDecimal(1_000_000) -> 0
            abs >= BigDecimal(1_000) -> 2
            abs >= BigDecimal.ONE -> 4
            abs >= BigDecimal("0.0001") -> 6
            abs < BigDecimal("0.00000001") -> return "<0.00000001"
            else -> 8
        }
        val pattern = if (fraction == 0) "#,##0" else "#,##0." + "#".repeat(fraction)
        return DecimalFormat(pattern, symbols).apply { roundingMode = RoundingMode.DOWN }.format(value)
    }

    fun amount(raw: BigInteger, decimals: Int): String = amount(toDecimal(raw, decimals))

    /** US dollar value: "$1,234.56", "<$0.01" for dust. */
    fun usd(value: BigDecimal): String {
        if (value.signum() == 0) return "$0.00"
        if (value.abs() < BigDecimal("0.01")) return "<$0.01"
        return "$" + DecimalFormat("#,##0.00", symbols).apply { roundingMode = RoundingMode.HALF_UP }.format(value)
    }

    /** Price with extra precision for cheap tokens. */
    fun price(value: BigDecimal): String {
        val abs = value.abs()
        val pattern = when {
            abs >= BigDecimal.ONE -> "#,##0.00"
            abs >= BigDecimal("0.01") -> "0.0000"
            else -> "0.00000000"
        }
        return "$" + DecimalFormat(pattern, symbols).format(value)
    }

    fun percent(value: Double): String {
        if (kotlin.math.abs(value) < 0.005) return "0.00%"
        val sign = if (value > 0) "+" else ""
        return sign + String.format(Locale.US, "%.2f%%", value)
    }

    fun gwei(wei: BigInteger): String =
        BigDecimal(wei, 9).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + " gwei"
}
