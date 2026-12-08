package dev.jett.lmuschedule.ui

import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.model.Race
import dev.jett.lmuschedule.model.Schedule
import dev.jett.lmuschedule.util.ClassImage
import dev.jett.lmuschedule.util.SplitPhoto
import dev.jett.lmuschedule.util.TimeFmt
import dev.jett.lmuschedule.util.TrackLayout
import dev.jett.lmuschedule.util.TrackOutlines
import dev.jett.lmuschedule.util.Tracker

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
     *  countdown text ticks. Called by the fragment's ticker while the
     *  page is visible; when a start boundary passes, the fragment
     *  reloads (re-sort + rebind) instead of calling this. */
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
        private val tracker: TrackerView = itemView.findViewById(R.id.card_tracker)
        private val tier: TextView = itemView.findViewById(R.id.card_tier)
        private val duration: TextView = itemView.findViewById(R.id.card_duration)
        private val series: TextView = itemView.findViewById(R.id.card_series)
        private val track: TextView = itemView.findViewById(R.id.card_track)
        private val dlc: TextView = itemView.findViewById(R.id.card_dlc)
        private val open: TextView = itemView.findViewById(R.id.card_open)
        private val next: TextView = itemView.findViewById(R.id.card_next)
        private val slots: TextView = itemView.findViewById(R.id.card_slots)

        private var race: Race? = null

        fun bind(race: Race, photoRes: Int) {
            this.race = race
            val now = System.currentTimeMillis()
            // v1.7 split-photo: when the race's track has a bundled
            // layout, the photo area becomes car | "/" | layout.
            // No layout for the track → the full car photo, as before.
            val layoutRes = TrackLayout.forTrack(race.track)
            val split = if (layoutRes != 0) {
                SplitPhoto.compose(itemView.context, photoRes, layoutRes)
            } else {
                null
            }
            if (split != null) {
                photo.setImageBitmap(split)
            } else {
                photo.setImageResource(photoRes)
            }
            // v1.8: the Special Event tracker strip — only on a
            // Special card whose track has a bundled outline and
            // which has an anchor start to lap against.
            val outline = if (race.tier == Schedule.TIER_SPECIAL) {
                TrackOutlines.load(itemView.context, race.track)
            } else {
                null
            }
            if (outline != null && Tracker.anchorStart(race, now) != null) {
                tracker.visibility = View.VISIBLE
                tracker.bind(race, outline)
            } else {
                tracker.visibility = View.GONE
                tracker.bind(null, null)
            }
            tier.text = race.tier.uppercase()
            duration.text = TimeFmt.durationText(race.durationMin)
            dlc.visibility = if (race.dlcRequired) View.VISIBLE else View.GONE
            if (race.url.isNotEmpty()) {
                open.visibility = View.VISIBLE
                open.setOnClickListener {
                    itemView.context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(race.url))
                    )
                }
            } else {
                open.visibility = View.GONE
                open.setOnClickListener(null)
            }
            series.text = race.series
            track.text = race.track

            // The list starts at the nearest ENTERABLE start — a session
            // that has begun (past its start+5 s cutoff) never appears.
            val upcoming = race.enterableStarts(now).take(4)
            slots.text = if (upcoming.isEmpty()) {
                ""
            } else {
                "UPCOMING · LOCAL TIME\n" +
                    upcoming.joinToString("\n") { "• " + TimeFmt.dayTime(it) }
            }
            updateTimes(now)
        }

        /** Time-sensitive text only — safe to call every second.
         *  The headline is ALWAYS the nearest enterable start with its
         *  ticking countdown (v1.3): elapsed/remaining for a running
         *  session is gone entirely, in every styling — once a session
         *  passes its start+5 s cutoff the fragment reloads and this
         *  card shows the next round instead. */
        fun updateTimes(now: Long) {
            val race = this.race ?: return
            val ctx = itemView.context
            val upcoming = race.enterableStart(now)
            when {
                upcoming != null -> {
                    next.text = "Next · ${TimeFmt.dayTime(upcoming)} · " +
                        TimeFmt.untilPrecise(upcoming, now)
                    next.setTextColor(
                        ContextCompat.getColor(ctx, R.color.text_primary)
                    )
                }
                else -> {
                    // Honest empty state: the public preview shows
                    // only the next few races, so a dried-up daily
                    // series says why. Specials keep plain wording.
                    next.text = if (race.tier == Schedule.TIER_SPECIAL) {
                        "No upcoming starts in current data"
                    } else {
                        TimeFmt.noMoreStartsText(now)
                    }
                    next.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                }
            }
        }
    }
}
