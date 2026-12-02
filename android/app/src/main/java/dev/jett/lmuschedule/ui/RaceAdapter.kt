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

    fun submit(list: List<Race>) {
        races = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_race, parent, false)
        return Holder(v)
    }

    override fun getItemCount(): Int = races.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(races[position])
    }

    class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val photo: ImageView = itemView.findViewById(R.id.card_photo)
        private val tier: TextView = itemView.findViewById(R.id.card_tier)
        private val duration: TextView = itemView.findViewById(R.id.card_duration)
        private val series: TextView = itemView.findViewById(R.id.card_series)
        private val track: TextView = itemView.findViewById(R.id.card_track)
        private val next: TextView = itemView.findViewById(R.id.card_next)
        private val slots: TextView = itemView.findViewById(R.id.card_slots)

        fun bind(race: Race) {
            val now = System.currentTimeMillis()
            val ctx = itemView.context
            photo.setImageResource(ClassImage.forRace(race))
            tier.text = race.tier.uppercase()
            duration.text = "${race.durationMin} min"
            series.text = race.series
            track.text = race.track

            val live = race.liveStart(now)
            val upcoming = race.nextStart(now)
            when {
                live != null -> {
                    val end = race.endOf(live)
                    next.text = "LIVE NOW · ends ${TimeFmt.time(end)} · " +
                        "${TimeFmt.spanText(end - now)} left"
                    next.setTextColor(ContextCompat.getColor(ctx, R.color.live_red))
                }
                upcoming != null -> {
                    next.text = "Next · ${TimeFmt.dayTime(upcoming)} · " +
                        TimeFmt.untilText(upcoming, now)
                    next.setTextColor(
                        ContextCompat.getColor(ctx, R.color.text_primary)
                    )
                }
                else -> {
                    next.text = "No upcoming starts in current data"
                    next.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                }
            }

            val relevant = race.relevantStarts(now).take(4)
            slots.text = if (relevant.isEmpty()) {
                ""
            } else {
                "UPCOMING (LOCAL)\n" + relevant.joinToString("\n") { TimeFmt.dayTime(it) }
            }
        }
    }
}
