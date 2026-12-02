package dev.jett.lmuschedule.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.model.Race
import dev.jett.lmuschedule.util.ClassImage
import dev.jett.lmuschedule.util.TimeFmt

class RaceAdapter : RecyclerView.Adapter<RaceAdapter.Holder>() {

    private var races: List<Race> = emptyList()
    private var lastPhotoRes: Int = 0
    private val attachedHolders = HashSet<Holder>()

    fun submit(list: List<Race>) {
        races = list
        lastPhotoRes = 0
        notifyDataSetChanged()
    }

    /** Per-second refresh of the visible cards' time lines only — the
     *  list is NOT rebound, so scrolling and photos stay put while the
     *  countdown/stopwatch text ticks. Called by the fragment's ticker
     *  while the page is visible. */
    fun tick() {
        val now = System.currentTimeMillis()
        attachedHolders.forEach { it.updateTimes(now) }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_race, parent, false)
        return Holder(v)
    }

    override fun getItemCount(): Int = races.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        // Neighbouring cards never share a photo: each bind avoids the
        // photo the previous card took (pool rotation in ClassImage).
        val res = ClassImage.forRace(races[position], avoid = lastPhotoRes)
        lastPhotoRes = res
        holder.bind(races[position], res)
    }

    override fun onViewAttachedToWindow(holder: Holder) {
        attachedHolders.add(holder)
    }

    override fun onViewDetachedFromWindow(holder: Holder) {
        attachedHolders.remove(holder)
    }

    class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val photo: ImageView = itemView.findViewById(R.id.card_photo)
        private val tier: TextView = itemView.findViewById(R.id.card_tier)
        private val duration: TextView = itemView.findViewById(R.id.card_duration)
        private val series: TextView = itemView.findViewById(R.id.card_series)
        private val track: TextView = itemView.findViewById(R.id.card_track)
        private val next: TextView = itemView.findViewById(R.id.card_next)
        private val slots: TextView = itemView.findViewById(R.id.card_slots)

        private var race: Race? = null

        fun bind(race: Race, photoRes: Int) {
            this.race = race
            val now = System.currentTimeMillis()
            photo.setImageResource(photoRes)
            tier.text = race.tier.uppercase()
            duration.text = "${race.durationMin} min"
            series.text = race.series
            track.text = race.track

            val relevant = race.relevantStarts(now).take(4)
            slots.text = if (relevant.isEmpty()) {
                ""
            } else {
                "UPCOMING (LOCAL)\n" + relevant.joinToString("\n") { TimeFmt.dayTime(it) }
            }
            updateTimes(now)
        }

        /** Time-sensitive text only — safe to call every second. */
        fun updateTimes(now: Long) {
            val race = this.race ?: return
            val ctx = itemView.context
            val live = race.liveStart(now)
            val upcoming = race.nextStart(now)
            when {
                live != null -> {
                    val end = race.endOf(live)
                    next.text = "LIVE NOW · ${TimeFmt.spanPrecise(now - live)} elapsed · " +
                        "${TimeFmt.spanPrecise(end - now)} left"
                    next.setTextColor(ContextCompat.getColor(ctx, R.color.live_red))
                }
                upcoming != null -> {
                    next.text = "Next · ${TimeFmt.dayTime(upcoming)} · " +
                        TimeFmt.untilPrecise(upcoming, now)
                    next.setTextColor(
                        ContextCompat.getColor(ctx, R.color.text_primary)
                    )
                }
                else -> {
                    next.text = "No upcoming starts in current data"
                    next.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                }
            }
        }
    }
}
