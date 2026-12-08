package dev.jett.lmuschedule.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Observer
import androidx.viewpager2.widget.ViewPager2
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.data.ProfileStore
import dev.jett.lmuschedule.data.RefreshWorker
import dev.jett.lmuschedule.data.ScheduleRepository
import dev.jett.lmuschedule.data.UpdateChecker
import dev.jett.lmuschedule.model.Schedule
import dev.jett.lmuschedule.util.TimeFmt
import dev.jett.lmuschedule.widget.ScheduleWidgetProvider
import java.util.UUID

class MainActivity : FragmentActivity() {

    private lateinit var pager: ViewPager2
    private lateinit var updatedLabel: TextView
    private lateinit var profileName: TextView
    private lateinit var badgeDr: TextView
    private lateinit var badgeSr: TextView
    private lateinit var refreshButton: TextView
    private lateinit var resultsButton: TextView
    private lateinit var resultsContainer: View
    private val tabViews = ArrayList<TextView>()

    // Past Results as a header page (v1.5): hosted in its own container
    // over the pager, toggled by the header RESULTS button. The pager
    // stays alive underneath, so leaving Results restores the tier and
    // scroll position exactly as they were.
    private var showingResults = false

    // Refresh plumbing (reworked in v1.4 — see requestRefresh/onResume):
    // refreshInFlight guards duplicate pulls; currentRefreshId ties the
    // WorkInfo observer to the exact request it is waiting on;
    // renderedGeneratedAtMs is the schedule stamp the UI last rendered,
    // so a background fetch landing under a resumed app is detected.
    private var refreshInFlight = false
    private var currentRefreshId: UUID? = null
    private var renderedGeneratedAtMs = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        pager = findViewById(R.id.pager)
        updatedLabel = findViewById(R.id.updated_label)
        profileName = findViewById(R.id.profile_name)
        badgeDr = findViewById(R.id.badge_dr)
        badgeSr = findViewById(R.id.badge_sr)
        refreshButton = findViewById(R.id.refresh_button)
        resultsButton = findViewById(R.id.results_button)
        resultsContainer = findViewById(R.id.results_container)

        // Header territories (v1.2 fix): ONLY the name opens the official
        // RaceControl site in the browser (the user views his own
        // profile, logged in as himself — the app itself never requests
        // profile data). The whole tile used to be the link, so taps
        // aiming at the small EDIT text landed on the tile and bounced
        // him to the browser. Now the name is the link, the badges and
        // the EDIT button open the local self-set ratings dialog, and
        // EDIT is a real 48dp button — no overlapping targets.
        profileName.setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RACECONTROL_URL)))
        }
        val editListener = { _: android.view.View -> showBadgeDialog() }
        findViewById<TextView>(R.id.badge_edit).setOnClickListener(editListener)
        badgeDr.setOnClickListener(editListener)
        badgeSr.setOnClickListener(editListener)
        renderBadges()

        buildTabs()
        pager.adapter = TierPagerAdapter(this)
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if (!showingResults) styleTabs(position)
            }
        })
        styleTabs(0)

        // Header RESULTS button (v1.5): toggles the Results page.
        resultsButton.setOnClickListener {
            if (showingResults) hideResults() else showResults()
        }
        if (savedInstanceState?.getBoolean(STATE_SHOWING_RESULTS) == true) {
            showResults()
        }

        refreshButton.setOnClickListener {
            requestRefresh()
        }

        // UPDATE button (v1.2, JETT-Garage style): manual check that
        // bypasses the ~6h auto-check throttle and ALWAYS answers —
        // update prompt, "you're on the latest", or "couldn't check".
        findViewById<TextView>(R.id.update_button).setOnClickListener {
            Toast.makeText(this, "Checking for updates…", Toast.LENGTH_SHORT).show()
            UpdateChecker.checkNow(this) { result ->
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    when (result) {
                        is UpdateChecker.CheckResult.Available ->
                            showUpdateDialog(result.update)
                        UpdateChecker.CheckResult.Current -> Toast.makeText(
                            this,
                            "You're on the latest version " +
                                "(v${UpdateChecker.installedVersion(this)})",
                            Toast.LENGTH_LONG
                        ).show()
                        UpdateChecker.CheckResult.Failed -> Toast.makeText(
                            this,
                            "Couldn't check for updates — " +
                                "check your connection and try again.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

        // Polite background cadence: hourly periodic matching the
        // public preview's ~1 h horizon (also cancels any legacy
        // boundary job). The stale-data catch-up pull lives in
        // onResume, which also fires right after this.
        RefreshWorker.schedulePeriodic(this)
        updateUpdatedLabel()

        // App update check (throttled inside UpdateChecker, ~6 h cadence).
        UpdateChecker.checkIfDue(this) { update ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                showUpdateDialog(update)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Re-render if the cached data moved while we were away — a
        // background fetch (hourly periodic)
        // landing under a backgrounded app swaps the repository cache,
        // and a resumed activity would otherwise keep showing the old
        // stamp forever.
        if (renderedGeneratedAtMs >= 0 &&
            ScheduleRepository.load(this).generatedAtMs != renderedGeneratedAtMs
        ) {
            rebuildPager()
            updateUpdatedLabel()
        }
        // THE v1.4 FIX for "opened the app, nothing refreshed": the
        // stale check used to live only in onCreate. Bringing the app
        // forward from recents never reruns onCreate, so a resumed app
        // never re-checked — on 2026-12-03 the phone sat on a 04:08
        // fetch at 08:44 (4½ h old, past the then-3 h rule) with the Gold
        // page bleeding out, and nothing fired. The check lives here
        // now, so EVERY foregrounding re-evaluates it.
        if (!refreshInFlight && ScheduleRepository.isStale(this, STALE_MS)) {
            requestRefresh()
        }
        // v1.9: opening the app re-renders the widget and re-arms
        // its rotation chain. The chain's only re-arm paths used to
        // be its own ticks, the 30-minute system backstop and a
        // completed refresh — a chain killed or drifted while the
        // app was away (an update landing on it, One UI deferring
        // its inexact alarms) could leave the widget stepping
        // late or not at all, which is how the v1.8 widget tracker
        // froze on Ari's phone while the in-app one ran. updateAll
        // renders with advance=false, so the slide position and
        // the Special dwell count are untouched; it just puts a
        // fresh frame up and a fresh tick on the clock.
        ScheduleWidgetProvider.updateAll(this)
    }

    /** Shared by the automatic launch check and the UPDATE button. */
    private fun showUpdateDialog(update: UpdateChecker.Update) {
        AlertDialog.Builder(this)
            .setTitle("Update available")
            .setMessage(
                "LMU Scheduler v${update.version} is ready " +
                    "(you have v${UpdateChecker.installedVersion(this)})."
            )
            .setPositiveButton("Download & install") { _, _ ->
                UpdateChecker.downloadAndInstall(this, update) { msg ->
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Later", null)
            .show()
    }

    // ---- self-set rating badges -------------------------------------------

    private fun renderBadges() {
        profileName.text = ProfileStore.loadName(this)
        val r = ProfileStore.load(this)
        badgeDr.text = r.drDisplay()
        badgeSr.text = r.srDisplay()
    }

    private fun showBadgeDialog() {
        val current = ProfileStore.load(this)
        var drTier = current.drTier
        var drNum = current.drNum
        var srTier = current.srTier
        var srNum = current.srNum

        val container = LayoutInflater.from(this)
            .inflate(R.layout.dialog_badges, null) as LinearLayout

        // Display name — same dialog, same Save (Ari's rule: EDIT edits
        // the name too, not just the badges).
        container.addView(TextView(this).apply {
            text = "DISPLAY NAME"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.text_muted))
            setPadding(0, 14, 0, 0)
        })
        val nameField = android.widget.EditText(this).apply {
            setText(ProfileStore.loadName(this@MainActivity))
            setSelection(text.length)
            isSingleLine = true
            textSize = 17f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(nameField)

        container.addView(pickerRow("DR · tier", ProfileStore.TIERS, drTier) { drTier = it })
        container.addView(pickerRow("DR · level", ProfileStore.NUMS, drNum) { drNum = it })
        container.addView(pickerRow("SR · tier", ProfileStore.TIERS, srTier) { srTier = it })
        container.addView(pickerRow("SR · level", ProfileStore.NUMS, srNum) { srNum = it })

        AlertDialog.Builder(this)
            .setTitle("Your profile (self-set)")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                ProfileStore.saveName(this, nameField.text.toString())
                ProfileStore.save(
                    this,
                    ProfileStore.Ratings(drTier, drNum, srTier, srNum)
                )
                renderBadges()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** A label + a row of selectable chips; "" renders as "—". */
    private fun pickerRow(
        label: String,
        options: List<String>,
        initial: String,
        onSelect: (String) -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 14, 0, 0)
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.text_muted))
        })
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 6, 0, 0)
        }
        val chipViews = ArrayList<TextView>()
        var selected = initial
        fun restyle() {
            chipViews.forEachIndexed { i, chip ->
                val isSel = options[i] == selected
                chip.background = ContextCompat.getDrawable(
                    this, if (isSel) R.drawable.bg_badge_sr else R.drawable.bg_chip
                )
                chip.setTextColor(
                    ContextCompat.getColor(
                        this,
                        if (isSel) android.R.color.black else R.color.text_primary
                    )
                )
                chip.setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        options.forEach { opt ->
            val chip = TextView(this).apply {
                text = if (opt.isEmpty()) "—" else opt
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(20, 10, 20, 10)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                setOnClickListener {
                    selected = opt
                    onSelect(opt)
                    restyle()
                }
            }
            chipViews.add(chip)
            chips.addView(chip)
        }
        restyle()
        row.addView(chips)
        return row
    }

    // ---- tabs ---------------------------------------------------------------

    private fun buildTabs() {
        val strip = findViewById<LinearLayout>(R.id.tab_strip)
        TierPagerAdapter.TABS.forEachIndexed { index, tier ->
            val tv = TextView(this).apply {
                text = tier.uppercase()
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(8, 14, 8, 14)
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
                setOnClickListener {
                    if (showingResults) hideResults()
                    pager.setCurrentItem(index, true)
                }
            }
            tabViews.add(tv)
            strip.addView(tv)
        }
    }

    private fun styleTabs(selected: Int) {
        tabViews.forEachIndexed { i, tv ->
            val selectedNow = i == selected
            tv.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (selectedNow) tierColor(TierPagerAdapter.TABS[i]) else R.color.text_muted
                )
            )
            tv.setTypeface(null, if (selectedNow) Typeface.BOLD else Typeface.NORMAL)
            tv.background = if (selectedNow) {
                ContextCompat.getDrawable(this, R.drawable.bg_chip)
            } else null
        }
    }

    private fun tierColor(tier: String): Int = when (tier) {
        "Bronze" -> R.color.bronze
        "Silver" -> R.color.silver
        "Gold" -> R.color.gold
        else -> R.color.special
    }

    // ---- results page (header destination since v1.5) ---------------------

    private fun showResults() {
        showingResults = true
        if (supportFragmentManager.findFragmentByTag(TAG_RESULTS) == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.results_container, ResultsFragment(), TAG_RESULTS)
                .commit()
        }
        resultsContainer.visibility = View.VISIBLE
        styleResultsButton()
        styleTabs(-1) // no tier is "current" while Results covers the pager
    }

    private fun hideResults() {
        showingResults = false
        resultsContainer.visibility = View.GONE
        styleResultsButton()
        styleTabs(pager.currentItem)
    }

    /** Selected RESULTS button (in the profile card since v1.6) =
     *  the gold badge treatment, like the selected chips elsewhere
     *  in the app; idle = plain chip. */
    private fun styleResultsButton() {
        resultsButton.background = ContextCompat.getDrawable(
            this, if (showingResults) R.drawable.bg_badge_sr else R.drawable.bg_chip
        )
        resultsButton.setTextColor(
            ContextCompat.getColor(
                this,
                if (showingResults) android.R.color.black else R.color.text_primary
            )
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHOWING_RESULTS, showingResults)
    }

    // ---- schedule refresh ---------------------------------------------------

    /**
     * Fire a one-time refresh and watch THAT request — by id — to its
     * end. The pre-v1.4 code observed the unique-work LiveData and took
     * `infos.firstOrNull()`, which can be a PREVIOUS run's WorkInfo:
     * its SUCCEEDED state could satisfy the observer before the new
     * fetch landed (clearing the flag, so the real completion was then
     * ignored and nothing re-rendered), and a worker in retry backoff
     * never produced a terminal state for the UI at all. Observing the
     * exact request id removes the ambiguity.
     */
    private fun requestRefresh() {
        if (refreshInFlight) return
        refreshInFlight = true
        setRefreshBusy(true)
        updatedLabel.text = "Refreshing public preview…"
        val id = RefreshWorker.refreshNow(this)
        currentRefreshId = id
        val wm = WorkManager.getInstance(this)
        var sawRunning = false
        lateinit var observer: Observer<WorkInfo?>
        observer = Observer { info ->
            if (info == null) return@Observer
            when {
                info.state == WorkInfo.State.RUNNING -> sawRunning = true
                info.state == WorkInfo.State.SUCCEEDED -> {
                    wm.getWorkInfoByIdLiveData(id).removeObserver(observer)
                    if (currentRefreshId == id) {
                        refreshInFlight = false
                        setRefreshBusy(false)
                        rebuildPager()
                        updateUpdatedLabel()
                    }
                }
                info.state.isFinished -> { // FAILED or CANCELLED
                    wm.getWorkInfoByIdLiveData(id).removeObserver(observer)
                    if (currentRefreshId == id) {
                        refreshInFlight = false
                        setRefreshBusy(false)
                        updateUpdatedLabel()
                        if (info.state == WorkInfo.State.FAILED) {
                            Toast.makeText(
                                this,
                                info.outputData.getString("error")
                                    ?: "Refresh failed — keeping last schedule",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
                info.state == WorkInfo.State.ENQUEUED && sawRunning -> {
                    // Retry backoff: the worker stays alive in the
                    // background, but the UI settles instead of sitting
                    // on "Refreshing…" — when a retry eventually lands,
                    // onResume's data-changed check re-renders.
                    wm.getWorkInfoByIdLiveData(id).removeObserver(observer)
                    if (currentRefreshId == id) {
                        refreshInFlight = false
                        setRefreshBusy(false)
                        updateUpdatedLabel()
                    }
                }
            }
        }
        wm.getWorkInfoByIdLiveData(id).observe(this, observer)
    }

    /** REFRESH busy state: label swap + dimmed, taps already guarded
     *  by refreshInFlight. */
    private fun setRefreshBusy(busy: Boolean) {
        refreshButton.text = if (busy) "REFRESHING…" else "REFRESH"
        refreshButton.alpha = if (busy) 0.55f else 1f
        refreshButton.isEnabled = !busy
    }

    private fun rebuildPager() {
        val page = pager.currentItem
        pager.adapter = TierPagerAdapter(this)
        pager.setCurrentItem(page, false)
        renderedGeneratedAtMs = ScheduleRepository.load(this).generatedAtMs
    }

    private fun updateUpdatedLabel() {
        val s = ScheduleRepository.load(this)
        renderedGeneratedAtMs = s.generatedAtMs
        updatedLabel.text = if (s.generatedAtMs > 0) {
            val stale = System.currentTimeMillis() - s.generatedAtMs > STALE_MS
            "Public preview · next races only · " +
                TimeFmt.dayTime(s.generatedAtMs) +
                if (stale) " · stale" else ""
        } else {
            "Bundled sample · refresh for public preview"
        }
    }

    companion object {
        private const val STALE_MS = 15 * 60 * 1000L
        private const val RACECONTROL_URL = "https://racecontrol.gg/"
        private const val TAG_RESULTS = "results"
        private const val STATE_SHOWING_RESULTS = "showing_results"
    }
}
