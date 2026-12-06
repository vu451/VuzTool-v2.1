package com.example.ui.components

import com.example.data.model.AppLanguage
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object VuzFormatters {
  private val viLocale: Locale = Locale.forLanguageTag("vi-VN")
  private val enLocale: Locale = Locale.US

  fun formatVnd(amountVnd: Long): String {
    val nf = NumberFormat.getIntegerInstance(viLocale)
    return "${nf.format(amountVnd)} ₫"
  }

  fun formatCompactVnd(amountVnd: Long, lang: AppLanguage): String {
    val abs = kotlin.math.abs(amountVnd)
    val sign = if (amountVnd < 0) "-" else ""
    return when {
      abs >= 1_000_000L -> {
        val m = abs / 1_000_000.0
        val str = if (abs % 1_000_000L == 0L) "${abs / 1_000_000L}" else String.format(viLocale, "%.1f", m)
        if (lang == AppLanguage.VI) "${sign}${str} tr ₫" else "${sign}${str}M ₫"
      }
      else -> formatVnd(amountVnd)
    }
  }

  fun formatDate(epochMs: Long, lang: AppLanguage): String {
    val pattern = if (lang == AppLanguage.VI) "dd/MM/yyyy" else "MMM d, yyyy"
    val locale = if (lang == AppLanguage.VI) viLocale else enLocale
    return SimpleDateFormat(pattern, locale).format(Date(epochMs))
  }

  fun formatDateTime(epochMs: Long, lang: AppLanguage): String {
    val pattern = if (lang == AppLanguage.VI) "dd/MM/yyyy HH:mm" else "MMM d, HH:mm"
    val locale = if (lang == AppLanguage.VI) viLocale else enLocale
    return SimpleDateFormat(pattern, locale).format(Date(epochMs))
  }

  fun formatSyncTime(epochMs: Long, isOnline: Boolean, lang: AppLanguage): String {
    if (!isOnline) {
      return if (lang == AppLanguage.VI) "Ngoại tuyến" else "Offline"
    }
    if (epochMs <= 0L) {
      return if (lang == AppLanguage.VI) "Sẵn sàng đồng bộ" else "Ready to sync"
    }
    val timeStr = SimpleDateFormat("HH:mm", if (lang == AppLanguage.VI) viLocale else enLocale).format(Date(epochMs))
    return if (lang == AppLanguage.VI) "Đã đồng bộ lúc $timeStr" else "Synced at $timeStr"
  }

  fun greetingForNow(name: String, lang: AppLanguage, hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): String {
    val cleanName = name.ifBlank { if (lang == AppLanguage.VI) "bạn" else "there" }
    return if (lang == AppLanguage.VI) {
      val salutation = when (hourOfDay) {
        in 5..11 -> "Chào buổi sáng"
        in 12..17 -> "Chào buổi chiều"
        else -> "Chào buổi tối"
      }
      "$salutation, $cleanName"
    } else {
      val salutation = when (hourOfDay) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
      }
      "$salutation, $cleanName"
    }
  }
}
