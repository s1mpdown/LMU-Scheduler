package dev.jett.lmuschedule.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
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

class MainActivity : FragmentActivity() {

    private lateinit var pager: ViewPager2
    private lateinit var updatedLabel: TextView
    private lateinit var profileName: TextView
    private lateinit var badgeDr: TextView
    private lateinit var badgeSr: TextView
    private val tabViews = ArrayList<TextView>()
    private var refreshRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        pager = findViewById(R.id.pager)
        updatedLabel = findViewById(R.id.updated_label)
        profileName = findViewById(R.id.profile_name)
        badgeDr = findViewById(R.id.badge_dr)
        badgeSr = findViewById(R.id.badge_sr)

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
            override fun onPageSelected(position: Int) = styleTabs(position)
        })
        styleTabs(0)

        findViewById<TextView>(R.id.refresh_button).setOnClickListener {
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

        // Gentle background cadence + a catch-up pull if the data is old.
        RefreshWorker.schedulePeriodic(this)
        observeRefreshResults()
        if (ScheduleRepository.isStale(this, STALE_MS)) requestRefresh()
        updateUpdatedLabel()

        // App update check (throttled inside UpdateChecker, ~6 h cadence).
        UpdateChecker.checkIfDue(this) { update ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                showUpdateDialog(update)
            }
        }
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
            textSize = 11f
            setTextColor(ContextCompat.getColor(context, R.color.text_muted))
            setPadding(0, 14, 0, 0)
        })
        val nameField = android.widget.EditText(this).apply {
            setText(ProfileStore.loadName(this@MainActivity))
            setSelection(text.length)
            isSingleLine = true
            textSize = 16f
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
            textSize = 11f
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
                textSize = 14f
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
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(8, 14, 8, 14)
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
                setOnClickListener { pager.setCurrentItem(index, true) }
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

    // ---- schedule refresh ---------------------------------------------------

    private fun requestRefresh() {
        refreshRequested = true
        updatedLabel.text = "Refreshing…"
        RefreshWorker.refreshNow(this)
    }

    private fun observeRefreshResults() {
        WorkManager.getInstance(this)
            .getWorkInfosForUniqueWorkLiveData(RefreshWorker.ONETIME_NAME)
            .observe(this) { infos ->
                if (!refreshRequested) return@observe
                val info = infos.firstOrNull() ?: return@observe
                if (info.state == WorkInfo.State.SUCCEEDED) {
                    refreshRequested = false
                    val page = pager.currentItem
                    pager.adapter = TierPagerAdapter(this)
                    pager.setCurrentItem(page, false)
                    updateUpdatedLabel()
                } else if (info.state == WorkInfo.State.FAILED) {
                    refreshRequested = false
                    updateUpdatedLabel()
                }
            }
    }

    private fun updateUpdatedLabel() {
        val s = ScheduleRepository.load(this)
        updatedLabel.text = if (s.generatedAtMs > 0) {
            "Schedule as of ${TimeFmt.dayTime(s.generatedAtMs)}"
        } else {
            "Bundled sample data"
        }
    }

    companion object {
        private const val STALE_MS = 3 * 60 * 60 * 1000L
        private const val RACECONTROL_URL = "https://racecontrol.gg/"
    }
}
