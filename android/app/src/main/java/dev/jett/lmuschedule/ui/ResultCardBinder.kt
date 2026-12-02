package dev.jett.lmuschedule.ui

import android.view.View
import android.widget.ImageView
import android.widget.TextView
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
        bindBadge(root.findViewById(R.id.result_badge_dr), "DR", e.drValue, e.drDir)
        bindBadge(root.findViewById(R.id.result_badge_sr), "SR", e.srValue, e.srDir)
    }

    private fun bindBadge(view: TextView, label: String, value: String, dir: String) {
        if (value.isBlank()) {
            view.visibility = View.GONE
        } else {
            view.visibility = View.VISIBLE
            view.text = "$label $value ${ResultEntry.dirArrow(dir)}"
        }
    }
}
