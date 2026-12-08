package dev.jett.lmuschedule.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.data.ScheduleRepository
import dev.jett.lmuschedule.model.Race

class TierFragment : Fragment() {

    private lateinit var tier: String
    private lateinit var adapter: RaceAdapter
    private lateinit var emptyLabel: TextView

    // What the page currently shows, so the per-second ticker can tell
    // when a start boundary has passed (a session crossing its
    // start+5 s cutoff changes a card's headline start and/or the sort
    // order) and the list must roll forward — re-sort + rebind — rather
    // than just re-render countdown text.
    private var shownOrder: List<Race> = emptyList()
    private var shownHeads: Map<Race, Long?> = emptyMap()

    // One-second ticker for the cards' countdown lines; runs only while
    // this page is resumed (visible). Each tick either updates the time
    // text in place or, at a start boundary, reloads the whole list so
    // the flipped card lands in its new position within ~1 s.
    private val tickerHandler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            // v1.5: Results is a header page shown OVER the pager, so a
            // tier fragment can be resumed while fully covered. Only do
            // ticker work while the page is actually on screen.
            if (::adapter.isInitialized && view?.isShown == true) {
                if (rollForwardDue()) reload() else adapter.tick()
            }
            tickerHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tier = requireArguments().getString(ARG_TIER) ?: "Bronze"
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_tier, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = RaceAdapter()
        val list = view.findViewById<RecyclerView>(R.id.race_list)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter
        emptyLabel = view.findViewById(R.id.empty_label)
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) reload()
        tickerHandler.removeCallbacks(ticker)
        tickerHandler.post(ticker)
    }

    override fun onPause() {
        tickerHandler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun reload() {
        val now = System.currentTimeMillis()
        val races = ScheduleRepository.load(requireContext())
            .racesForTier(tier)
            .sortedBy { r -> r.enterableStart(now) ?: Long.MAX_VALUE }
        shownOrder = races
        shownHeads = races.associateWith { r -> r.enterableStart(now) }
        adapter.submit(races)
        emptyLabel.visibility = if (races.isEmpty()) View.VISIBLE else View.GONE
        emptyLabel.text = if (tier == "Special") {
            "No special events in the public preview right now.\n\n" +
                "The signed-out homepage shows only the next few events; " +
                "seeded events appear here too."
        } else {
            "No $tier races in the public preview right now.\n\n" +
                "RaceControl's signed-out homepage shows only the next " +
                "few races — refresh in a bit and this tier may appear."
        }
    }

    /** True when the page must roll forward: any series' nearest
     *  enterable start has moved since the last reload (its previous
     *  headline session crossed the start+5 s cutoff), or the sort
     *  order those starts produce has changed. ScheduleRepository is
     *  in-memory cached, so this per-second check is cheap. */
    private fun rollForwardDue(): Boolean {
        val now = System.currentTimeMillis()
        val fresh = ScheduleRepository.load(requireContext())
            .racesForTier(tier)
            .sortedBy { r -> r.enterableStart(now) ?: Long.MAX_VALUE }
        if (fresh != shownOrder) return true
        return fresh.any { r -> r.enterableStart(now) != shownHeads[r] }
    }

    companion object {
        private const val ARG_TIER = "tier"
        fun newInstance(tier: String): TierFragment = TierFragment().apply {
            arguments = Bundle().apply { putString(ARG_TIER, tier) }
        }
    }
}
