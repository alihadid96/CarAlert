package com.caralert.app.ui

import android.content.Context
import com.caralert.app.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

object Fmt {
    fun dateTime(iso: String?): String = runCatching {
        val i = Instant.parse(iso)
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(Locale.getDefault()).withZone(ZoneId.systemDefault()).format(i)
    }.getOrDefault(iso ?: "")

    fun seconds(ctx: Context, s: Int?): String = if (s == null) "—"
        else if (s < 120) ctx.getString(R.string.seconds_fmt, s) else "${s / 60}:${"%02d".format(s % 60)}"

    fun escalation(ctx: Context, state: String) = ctx.getString(when (state) {
        "scheduled" -> R.string.esc_scheduled
        "cancelled" -> R.string.esc_cancelled
        "running" -> R.string.esc_running
        else -> R.string.esc_done
    })
}
