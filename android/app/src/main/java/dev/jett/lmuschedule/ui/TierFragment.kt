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

class TierFragment : Fragment() {

    private lateinit var tier: String
    private lateinit var adapter: RaceAdapter
    private lateinit var emptyLabel: TextView

    // One-second ticker for the cards' countdown/stopwatch lines; runs
    // only while this page is resumed (visible), updates text in place.
    private val tickerHandler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (::adapter.isInitialized) adapter.tick()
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
            .sortedBy { r -> r.liveStart(now) ?: r.nextStart(now) ?: Long.MAX_VALUE }
        adapter.submit(races)
        emptyLabel.visibility = if (races.isEmpty()) View.VISIBLE else View.GONE
        emptyLabel.text = if (tier == "Special") {
            "No special events in the feed right now.\n\n" +
                "Studio 397 publishes official Special Events in-game only; " +
                "seeded events appear here."
        } else {
            "No $tier races in the current schedule data."
        }
    }

    companion object {
        private const val ARG_TIER = "tier"
        fun newInstance(tier: String): TierFragment = TierFragment().apply {
            arguments = Bundle().apply { putString(ARG_TIER, tier) }
        }
    }
}
