package dev.jett.lmuschedule.ui

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.data.ResultsStore
import dev.jett.lmuschedule.model.ResultEntry
import dev.jett.lmuschedule.util.ClassImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * History-table rows (in-game event-history style): thumbnail (the
 * entry's own screenshot, or the class photo — v1.5), event, date ·
 * track, class chip + car, finish with computed places gained/lost
 * (green up / red down), DR/SR badges with LMU's stacked chevrons at
 * right. Tap opens the detail card; long-press deletes.
 */
class ResultsAdapter(
    private var entries: List<ResultEntry>,
    private val onTap: (ResultEntry) -> Unit,
    private val onLongPress: (ResultEntry) -> Unit
) : RecyclerView.Adapter<ResultsAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.row_thumb)
        val event: TextView = view.findViewById(R.id.row_event)
        val dateTrack: TextView = view.findViewById(R.id.row_date_track)
        val classChip: TextView = view.findViewById(R.id.row_class_chip)
        val car: TextView = view.findViewById(R.id.row_car)
        val pos: TextView = view.findViewById(R.id.row_pos)
        val delta: TextView = view.findViewById(R.id.row_delta)
        val badgeDr: TextView = view.findViewById(R.id.row_badge_dr)
        val badgeSr: TextView = view.findViewById(R.id.row_badge_sr)
    }

    fun submit(list: List<ResultEntry>) {
        entries = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_result_row, parent, false)
        return VH(v)
    }

    // Decoded list thumbnails, keyed by stored filename. Thumbs are
    // ~112 px wide, so the whole cache is a few hundred KB at most;
    // entries are hand-added, so the list stays short.
    private val thumbCache = HashMap<String, Bitmap>()

    override fun onBindViewHolder(holder: VH, position: Int) {
        val e = entries[position]
        val ctx = holder.itemView.context

        bindThumb(holder.thumb, e)
        holder.event.text = e.eventName
        holder.dateTrack.text = "${dateFmt.format(Date(e.dateMs))} · ${e.track}"
        holder.classChip.text = ResultEntry.classBadge(e.carClass)
        holder.car.text = e.car
        holder.pos.text = "P${e.finishPos}"

        val delta = e.placesDelta
        when {
            delta == null -> holder.delta.visibility = View.GONE
            delta > 0 -> {
                holder.delta.visibility = View.VISIBLE
                holder.delta.text = "▲ $delta"
                holder.delta.setTextColor(ContextCompat.getColor(ctx, R.color.gain_green))
            }
            delta < 0 -> {
                holder.delta.visibility = View.VISIBLE
                holder.delta.text = "▼ ${-delta}"
                holder.delta.setTextColor(ContextCompat.getColor(ctx, R.color.live_red))
            }
            else -> {
                holder.delta.visibility = View.VISIBLE
                holder.delta.text = "— 0"
                holder.delta.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
            }
        }

        bindBadge(holder.badgeDr, "DR", e.drValue, e.drDir, e.drMag)
        bindBadge(holder.badgeSr, "SR", e.srValue, e.srDir, e.srMag)

        holder.itemView.setOnClickListener { onTap(e) }
        holder.itemView.setOnLongClickListener {
            onLongPress(e)
            true
        }
    }

    /**
     * Row thumbnail: the entry's own screenshot when one is attached
     * (decoded through the store's downsampling path at list size —
     * never a full-size decode), else the bundled class photo, the
     * same fallback law as the detail card.
     */
    private fun bindThumb(view: ImageView, e: ResultEntry) {
        val bmp = e.photoFile?.let { name ->
            thumbCache[name]
                ?: ResultsStore.decodePhoto(view.context, name, targetW = THUMB_W)
                    ?.also { thumbCache[name] = it }
        }
        if (bmp != null) {
            view.setImageBitmap(bmp)
        } else {
            view.setImageResource(
                ClassImage.forClassText("${e.carClass} ${e.car} ${e.eventName}")
            )
        }
    }

    private fun bindBadge(
        view: TextView, label: String, value: String, dir: String, mag: Int
    ) {
        if (value.isBlank()) {
            view.visibility = View.GONE
        } else {
            view.visibility = View.VISIBLE
            view.text = ResultCardBinder.badgeText(view.context, label, value, dir, mag)
        }
    }

    override fun getItemCount(): Int = entries.size

    companion object {
        private val dateFmt = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())

        /** List thumbnails decode at ~this width (the view is 56dp). */
        private const val THUMB_W = 112
    }
}
