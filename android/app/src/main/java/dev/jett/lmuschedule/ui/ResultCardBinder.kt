package dev.jett.lmuschedule.ui

import android.content.Context
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.data.ResultsStore
import dev.jett.lmuschedule.model.ResultEntry
import dev.jett.lmuschedule.util.ClassImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Binds one result into the DETAIL card layout (item_result.xml) —
 * the RaceControl-preview anatomy: header (event + date), photo
 * visual, footer (big ordinal finish + DR/SR badges with arrows).
 */
object ResultCardBinder {

    private val dateFmt = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())

    fun bind(root: View, e: ResultEntry) {
        val ctx = root.context
        root.findViewById<TextView>(R.id.result_event).text = e.eventName

        val dateText = dateFmt.format(Date(e.dateMs))
        root.findViewById<TextView>(R.id.result_date).text =
            if (e.gridPos != null) "$dateText  ·  Grid P${e.gridPos}" else dateText

        val subParts = listOf(e.track, e.carClass, e.car).filter { it.isNotBlank() }
        root.findViewById<TextView>(R.id.result_sub).text = subParts.joinToString(" · ")

        val photo = root.findViewById<ImageView>(R.id.result_photo)
        val bmp = e.photoFile?.let { ResultsStore.decodePhoto(ctx, it) }
        if (bmp != null) {
            photo.setImageBitmap(bmp)
        } else {
            photo.setImageResource(ClassImage.forClassText("${e.carClass} ${e.car} ${e.eventName}"))
        }

        root.findViewById<TextView>(R.id.result_pos).text = ResultEntry.ordinal(e.finishPos)
        bindBadge(root.findViewById(R.id.result_badge_dr), "DR", e.drValue, e.drDir, e.drMag)
        bindBadge(root.findViewById(R.id.result_badge_sr), "SR", e.srValue, e.srDir, e.srMag)
    }

    private fun bindBadge(
        view: TextView, label: String, value: String, dir: String, mag: Int
    ) {
        if (value.isBlank()) {
            view.visibility = View.GONE
        } else {
            view.visibility = View.VISIBLE
            view.text = badgeText(view.context, label, value, dir, mag)
        }
    }

    /**
     * "DR S1 ▲▲" — the badge line shared by the detail card and the
     * list rows (v1.5): the movement renders as LMU's stacked racing
     * chevrons, 1–3 of them, coloured green up / red down; FLAT keeps
     * the plain dash in the badge's own ink.
     */
    fun badgeText(
        ctx: Context, label: String, value: String, dir: String, mag: Int
    ): CharSequence {
        val chevrons = ResultEntry.dirChevrons(dir, mag)
        val out = SpannableStringBuilder("$label $value ")
        val start = out.length
        out.append(chevrons)
        val colorRes = when (dir) {
            ResultEntry.DIR_UP -> R.color.gain_green
            ResultEntry.DIR_DOWN -> R.color.live_red
            else -> null
        }
        if (colorRes != null) {
            out.setSpan(
                ForegroundColorSpan(ContextCompat.getColor(ctx, colorRes)),
                start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return out
    }
}
