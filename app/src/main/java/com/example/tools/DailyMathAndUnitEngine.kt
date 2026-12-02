package com.example.tools

import kotlin.math.*

enum class UnitCategory(val labelVi: String, val labelEn: String) {
  LENGTH("Độ dài", "Length"),
  WEIGHT("Khối lượng", "Weight"),
  TEMPERATURE("Nhiệt độ", "Temperature"),
  DATA("Dữ liệu", "Data Size"),
  SPEED("Tốc độ", "Speed"),
  TIME("Thời gian", "Time"),
  AREA("Diện tích", "Area"),
}

data class UnitOption(val id: String, val label: String, val factorToBase: Double)

object DailyMathAndUnitEngine {

  fun evaluateExpression(raw: String, useDegrees: Boolean = true): Result<Double> = runCatching {
    val expr = raw.trim().replace("×", "*").replace("÷", "/").replace("−", "-").replace(",", "")
    require(expr.isNotBlank()) { "Empty expression" }
    val parser = Parser(expr, useDegrees)
    val value = parser.parseExpression()
    require(parser.isAtEnd()) { "Unexpected token near '${parser.peekRemaining()}'" }
    require(!value.isNaN() && !value.isInfinite()) { "Math undefined (div by zero or domain error)" }
    value
  }

  fun formatNumber(value: Double): String {
    if (value == value.toLong().toDouble() && abs(value) < 1e14) {
      return value.toLong().toString()
    }
    return "%.8f".format(java.util.Locale.US, value).trimEnd('0').trimEnd('.')
  }

  private class Parser(private val s: String, private val deg: Boolean) {
    private var pos = 0

    fun isAtEnd(): Boolean {
      skipWhitespace()
      return pos >= s.length
    }

    fun peekRemaining(): String = s.substring(pos.coerceAtMost(s.length))

    private fun skipWhitespace() {
      while (pos < s.length && s[pos].isWhitespace()) pos++
    }

    private fun eat(ch: Char): Boolean {
      skipWhitespace()
      if (pos < s.length && s[pos] == ch) {
        pos++
        return true
      }
      return false
    }

    fun parseExpression(): Double {
      var x = parseTerm()
      while (true) {
        x = when {
          eat('+') -> x + parseTerm()
          eat('-') -> x - parseTerm()
          else -> return x
        }
      }
    }

    private fun parseTerm(): Double {
      var x = parsePower()
      while (true) {
        x = when {
          eat('*') -> x * parsePower()
          eat('/') -> {
            val d = parsePower()
            if (d == 0.0) throw ArithmeticException("Division by zero")
            x / d
          }
          eat('%') -> {
            val d = parsePower()
            if (d == 0.0) throw ArithmeticException("Modulo by zero")
            x % d
          }
          else -> return x
        }
      }
    }

    private fun parsePower(): Double {
      val base = parseFactor()
      return if (eat('^')) base.pow(parsePower()) else base
    }

    private fun parseFactor(): Double {
      if (eat('+')) return parseFactor()
      if (eat('-')) return -parseFactor()
      skipWhitespace()
      val start = pos
      if (eat('(')) {
        val v = parseExpression()
        require(eat(')')) { "Missing ')'" }
        return v
      }
      if (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) {
        while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
        return s.substring(start, pos).toDouble()
      }
      if (pos < s.length && s[pos].isLetter()) {
        while (pos < s.length && s[pos].isLetterOrDigit()) pos++
        val name = s.substring(start, pos).lowercase()
        if (name == "pi") return PI
        if (name == "e") return E
        val arg = parseFactor()
        val angle = if (deg) Math.toRadians(arg) else arg
        return when (name) {
          "sqrt" -> {
            require(arg >= 0) { "sqrt of negative" }
            sqrt(arg)
          }
          "abs" -> abs(arg)
          "sin" -> sin(angle)
          "cos" -> cos(angle)
          "tan" -> tan(angle)
          "log" -> {
            require(arg > 0) { "log domain > 0" }
            log10(arg)
          }
          "ln" -> {
            require(arg > 0) { "ln domain > 0" }
            ln(arg)
          }
          else -> throw IllegalArgumentException("Unknown function: $name")
        }
      }
      throw IllegalArgumentException("Unexpected character at index $pos")
    }
  }

  fun unitsFor(cat: UnitCategory): List<UnitOption> = when (cat) {
    UnitCategory.LENGTH -> listOf(
      UnitOption("mm", "mm", 0.001),
      UnitOption("cm", "cm", 0.01),
      UnitOption("m", "m", 1.0),
      UnitOption("km", "km", 1000.0),
      UnitOption("in", "inch", 0.0254),
      UnitOption("ft", "ft", 0.3048),
      UnitOption("yd", "yd", 0.9144),
      UnitOption("mi", "mile", 1609.344),
    )
    UnitCategory.WEIGHT -> listOf(
      UnitOption("mg", "mg", 0.001),
      UnitOption("g", "g", 1.0),
      UnitOption("kg", "kg", 1000.0),
      UnitOption("t", "Tấn (t)", 1_000_000.0),
      UnitOption("oz", "oz", 28.349523125),
      UnitOption("lb", "lb", 453.59237),
    )
    UnitCategory.TEMPERATURE -> listOf(
      UnitOption("c", "°C", 1.0),
      UnitOption("f", "°F", 1.0),
      UnitOption("k", "K", 1.0),
    )
    UnitCategory.DATA -> listOf(
      UnitOption("b", "Byte", 1.0),
      UnitOption("kb", "KB (1000)", 1_000.0),
      UnitOption("mb", "MB", 1_000_000.0),
      UnitOption("gb", "GB", 1_000_000_000.0),
      UnitOption("tb", "TB", 1_000_000_000_000.0),
      UnitOption("kib", "KiB (1024)", 1024.0),
      UnitOption("mib", "MiB", 1024.0 * 1024.0),
      UnitOption("gib", "GiB", 1024.0 * 1024.0 * 1024.0),
    )
    UnitCategory.SPEED -> listOf(
      UnitOption("ms", "m/s", 1.0),
      UnitOption("kmh", "km/h", 1.0 / 3.6),
      UnitOption("mph", "mph", 0.44704),
      UnitOption("kn", "knot", 0.514444),
    )
    UnitCategory.TIME -> listOf(
      UnitOption("ms", "ms", 0.001),
      UnitOption("s", "giây (s)", 1.0),
      UnitOption("min", "phút", 60.0),
      UnitOption("hr", "giờ", 3600.0),
      UnitOption("day", "ngày", 86400.0),
    )
    UnitCategory.AREA -> listOf(
      UnitOption("m2", "m²", 1.0),
      UnitOption("km2", "km²", 1_000_000.0),
      UnitOption("ha", "ha", 10_000.0),
      UnitOption("ft2", "ft²", 0.09290304),
      UnitOption("acre", "acre", 4046.8564224),
    )
  }

  fun convertUnit(cat: UnitCategory, value: Double, fromId: String, toId: String): Double {
    if (cat == UnitCategory.TEMPERATURE) {
      val celsius = when (fromId) {
        "c" -> value
        "f" -> (value - 32.0) * 5.0 / 9.0
        "k" -> value - 273.15
        else -> value
      }
      return when (toId) {
        "c" -> celsius
        "f" -> celsius * 9.0 / 5.0 + 32.0
        "k" -> celsius + 273.15
        else -> celsius
      }
    }
    val opts = unitsFor(cat)
    val from = opts.firstOrNull { it.id == fromId } ?: opts.first()
    val to = opts.firstOrNull { it.id == toId } ?: opts.last()
    val base = value * from.factorToBase
    return base / to.factorToBase
  }
}
