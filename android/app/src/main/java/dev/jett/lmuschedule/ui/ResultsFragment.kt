package dev.jett.lmuschedule.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.data.ResultsStore
import dev.jett.lmuschedule.model.ResultEntry

/**
 * Past Results page: history-table list with category tabs (All /
 * Daily / Special Events / Championship, mirroring the in-game screen;
 * the Daily tab also carries Weekly entries). Tap a row for the
 * detail card. 100% manual entries, stored on-device.
 */
class ResultsFragment : Fragment() {

    private lateinit var adapter: ResultsAdapter
    private lateinit var emptyView: TextView
    private var filter: String = FILTER_ALL
    private val tabViews = ArrayList<TextView>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.fragment_results, container, false)
        emptyView = root.findViewById(R.id.results_empty)
        buildTabs(root.findViewById(R.id.result_tabs))
        adapter = ResultsAdapter(
            emptyList(),
            onTap = { entry -> showDetail(entry) },
            onLongPress = { entry -> confirmDelete(entry) }
        )
        root.findViewById<RecyclerView>(R.id.results_list).apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@ResultsFragment.adapter
        }
        root.findViewById<TextView>(R.id.add_result_button).setOnClickListener {
            startActivity(Intent(requireContext(), AddResultActivity::class.java))
        }
        return root
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    // ---- category tabs ----------------------------------------------------

    private fun buildTabs(strip: LinearLayout) {
        val labels = listOf(
            FILTER_ALL to "All",
            ResultEntry.CAT_DAILY to "Daily",
            ResultEntry.CAT_SPECIAL to "Special Events",
            ResultEntry.CAT_CHAMPIONSHIP to "Championship"
        )
        labels.forEach { (key, label) ->
            val tv = TextView(requireContext()).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(14, 8, 14, 8)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                setOnClickListener {
                    filter = key
                    styleTabs()
                    reload()
                }
            }
            tabViews.add(tv)
            strip.addView(tv)
        }
        styleTabs()
    }

    private fun styleTabs() {
        val keys = listOf(
            FILTER_ALL, ResultEntry.CAT_DAILY,
            ResultEntry.CAT_SPECIAL, ResultEntry.CAT_CHAMPIONSHIP
        )
        tabViews.forEachIndexed { i, tv ->
            val isSel = keys[i] == filter
            tv.background = ContextCompat.getDrawable(
                requireContext(), if (isSel) R.drawable.bg_badge_sr else R.drawable.bg_chip
            )
            tv.setTextColor(
                ContextCompat.getColor(
                    requireContext(),
                    if (isSel) android.R.color.black else R.color.text_primary
                )
            )
            tv.setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    // ---- data ---------------------------------------------------------------

    private fun matches(e: ResultEntry): Boolean = when (filter) {
        FILTER_ALL -> true
        // Weekly entries ride along with the Daily tab (both are the
        // regular rotation; the game's tabs have no Weekly slot).
        ResultEntry.CAT_DAILY ->
            e.category == ResultEntry.CAT_DAILY || e.category == ResultEntry.CAT_WEEKLY
        else -> e.category == filter
    }

    private fun reload() {
        if (!::adapter.isInitialized) return
        val entries = ResultsStore.load(requireContext()).filter { matches(it) }
        adapter.submit(entries)
        emptyView.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
    }

    // ---- detail card + delete -------------------------------------------------

    private fun showDetail(entry: ResultEntry) {
        val card = LayoutInflater.from(requireContext())
            .inflate(R.layout.item_result, null)
        ResultCardBinder.bind(card, entry)
        AlertDialog.Builder(requireContext())
            .setView(card)
            .setPositiveButton("Close", null)
            .setNegativeButton("Delete") { _, _ ->
                ResultsStore.delete(requireContext(), entry.id)
                reload()
            }
            .show()
    }

    private fun confirmDelete(entry: ResultEntry) {
        AlertDialog.Builder(requireContext())
            .setTitle("Delete this result?")
            .setMessage(entry.eventName)
            .setPositiveButton("Delete") { _, _ ->
                ResultsStore.delete(requireContext(), entry.id)
                reload()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        private const val FILTER_ALL = "All"
    }
}
