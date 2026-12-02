package dev.jett.lmuschedule.ui

import android.app.DatePickerDialog
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.jett.lmuschedule.R
import dev.jett.lmuschedule.data.ProfileStore
import dev.jett.lmuschedule.data.ResultsStore
import dev.jett.lmuschedule.data.Rosters
import dev.jett.lmuschedule.data.ScheduleRepository
import dev.jett.lmuschedule.model.ResultEntry
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID

/**
 * Manual result entry — dropdown-driven, ~30 seconds of tapping.
 * Series come from the app's own fetched schedule; track and car are
 * bundled LMU rosters; DR/SR are tier+number pickers defaulting to the
 * user's self-set header badges; the date is a real date picker
 * (default today) so older races can be back-filled. Places gained /
 * lost is computed from grid vs finish. 100% local, no network.
 */
class AddResultActivity : FragmentActivity() {

    private var pickedPhoto: Uri? = null
    private var drDir: String = ResultEntry.DIR_FLAT
    private var srDir: String = ResultEntry.DIR_FLAT
    private var category: String = ResultEntry.CAT_DAILY
    private var selectedDate: Calendar = Calendar.getInstance()

    private val pickPhoto =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                pickedPhoto = uri
                findViewById<ImageView>(R.id.form_photo).setImageURI(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_add_result)

        setupSeriesSpinner()
        setupCategoryChips()
        setupTrackSpinner()
        setupCarSpinner()
        setupRatingSpinner(R.id.form_dr_tier, R.id.form_dr_num, isDr = true)
        setupRatingSpinner(R.id.form_sr_tier, R.id.form_sr_num, isDr = false)
        wireDirChips(
            listOf(
                ResultEntry.DIR_UP to R.id.dr_dir_up,
                ResultEntry.DIR_DOWN to R.id.dr_dir_down,
                ResultEntry.DIR_FLAT to R.id.dr_dir_flat
            ),
            selectedBadge = R.drawable.bg_badge_dr
        ) { drDir = it }
        wireDirChips(
            listOf(
                ResultEntry.DIR_UP to R.id.sr_dir_up,
                ResultEntry.DIR_DOWN to R.id.sr_dir_down,
                ResultEntry.DIR_FLAT to R.id.sr_dir_flat
            ),
            selectedBadge = R.drawable.bg_badge_sr
        ) { srDir = it }
        setupDatePicker()

        findViewById<TextView>(R.id.attach_button).setOnClickListener {
            pickPhoto.launch(arrayOf("image/*"))
        }
        findViewById<TextView>(R.id.save_button).setOnClickListener { save() }
    }

    // ---- series: from the fetched schedule + Custom… -----------------------

    private fun setupSeriesSpinner() {
        val fromSchedule = ScheduleRepository.load(this).races
            .map { it.series }
            .distinct()
            .sorted()
        val items = fromSchedule + Rosters.CUSTOM
        val spinner = findViewById<Spinner>(R.id.form_series)
        spinner.adapter = spinnerAdapter(items)
        val custom = findViewById<EditText>(R.id.form_series_custom)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                custom.visibility =
                    if (items[pos] == Rosters.CUSTOM) View.VISIBLE else View.GONE
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    // ---- category chips ------------------------------------------------------

    private fun setupCategoryChips() {
        val container = findViewById<LinearLayout>(R.id.form_category_container)
        val chips = ArrayList<TextView>()
        fun restyle() {
            chips.forEachIndexed { i, chip ->
                val isSel = ResultEntry.CATEGORIES[i] == category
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
        ResultEntry.CATEGORIES.forEach { cat ->
            val chip = TextView(this).apply {
                text = cat
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(16, 9, 16, 9)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                setOnClickListener {
                    category = cat
                    restyle()
                }
            }
            chips.add(chip)
            container.addView(chip)
        }
        restyle()
    }

    // ---- track: bundled roster + Custom… -------------------------------------

    private fun setupTrackSpinner() {
        val items = Rosters.TRACKS + Rosters.CUSTOM
        val spinner = findViewById<Spinner>(R.id.form_track)
        spinner.adapter = spinnerAdapter(items)
        val custom = findViewById<EditText>(R.id.form_track_custom)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                custom.visibility =
                    if (items[pos] == Rosters.CUSTOM) View.VISIBLE else View.GONE
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    // ---- car: bundled roster, sets the class ---------------------------------

    private fun setupCarSpinner() {
        val spinner = findViewById<Spinner>(R.id.form_car)
        spinner.adapter = spinnerAdapter(Rosters.CARS.map { it.label })
        val label = findViewById<TextView>(R.id.form_class_label)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val car = Rosters.CARS[pos]
                label.text = "Class: ${car.carClass} · badge ${ResultEntry.classBadge(car.carClass)}"
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    // ---- DR / SR tier+number pickers ------------------------------------------

    private fun setupRatingSpinner(tierId: Int, numId: Int, isDr: Boolean) {
        val tier = findViewById<Spinner>(tierId)
        val num = findViewById<Spinner>(numId)
        tier.adapter = spinnerAdapter(Rosters.RATING_TIERS)
        num.adapter = spinnerAdapter(Rosters.RATING_NUMS)

        // Defaults: the user's own self-set header badges.
        val ratings = ProfileStore.load(this)
        val tierLetter = if (isDr) ratings.drTier else ratings.srTier
        val numValue = if (isDr) ratings.drNum else ratings.srNum
        val tierIdx = Rosters.RATING_TIERS.indexOfFirst {
            Rosters.tierLetter(it) == tierLetter
        }
        if (tierIdx >= 0) tier.setSelection(tierIdx)
        val numIdx = Rosters.RATING_NUMS.indexOf(numValue)
        if (numIdx >= 0) num.setSelection(numIdx)
    }

    private fun ratingValue(tierId: Int, numId: Int): String {
        val tierName = findViewById<Spinner>(tierId).selectedItem as String
        val numValue = findViewById<Spinner>(numId).selectedItem as String
        return Rosters.tierLetter(tierName) + numValue
    }

    // ---- direction chips -------------------------------------------------------

    private fun wireDirChips(
        chips: List<Pair<String, Int>>,
        selectedBadge: Int,
        onSelect: (String) -> Unit
    ) {
        val views = chips.map { (dir, id) -> dir to findViewById<TextView>(id) }
        fun restyle(selected: String) {
            views.forEach { (dir, chip) ->
                val isSel = dir == selected
                chip.background = ContextCompat.getDrawable(
                    this, if (isSel) selectedBadge else R.drawable.bg_chip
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
        views.forEach { (dir, chip) ->
            chip.setOnClickListener {
                onSelect(dir)
                restyle(dir)
            }
        }
        restyle(ResultEntry.DIR_FLAT)
    }

    // ---- date picker -------------------------------------------------------------

    private fun setupDatePicker() {
        val button = findViewById<TextView>(R.id.form_date_button)
        fun render() {
            button.text = displayFmt.format(selectedDate.time)
        }
        render()
        button.setOnClickListener {
            DatePickerDialog(
                this,
                { _, year, month, day ->
                    selectedDate = Calendar.getInstance().apply {
                        set(year, month, day, 12, 0, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    render()
                },
                selectedDate.get(Calendar.YEAR),
                selectedDate.get(Calendar.MONTH),
                selectedDate.get(Calendar.DAY_OF_MONTH)
            ).show()
        }
    }

    // ---- save ----------------------------------------------------------------------

    private fun save() {
        val seriesSpinner = findViewById<Spinner>(R.id.form_series)
        val series = if (seriesSpinner.selectedItem as String == Rosters.CUSTOM) {
            text(R.id.form_series_custom)
        } else {
            seriesSpinner.selectedItem as String
        }
        val trackSpinner = findViewById<Spinner>(R.id.form_track)
        val track = if (trackSpinner.selectedItem as String == Rosters.CUSTOM) {
            text(R.id.form_track_custom)
        } else {
            trackSpinner.selectedItem as String
        }
        val car = Rosters.CARS[findViewById<Spinner>(R.id.form_car).selectedItemPosition]
        val grid = text(R.id.form_grid).toIntOrNull()
        val finish = text(R.id.form_finish).toIntOrNull()

        val error = when {
            series.isBlank() -> "Pick a series, or choose Custom… and name the event."
            track.isBlank() -> "Pick a track, or choose Custom… and name it."
            grid == null || grid < 1 -> "Grid position is required (places gained/lost is worked out from it)."
            finish == null || finish < 1 -> "Finish position is required."
            else -> null
        }
        if (error != null) {
            val v = findViewById<TextView>(R.id.form_error)
            v.text = error
            v.visibility = View.VISIBLE
            return
        }

        val photoName = pickedPhoto?.let { ResultsStore.importPhoto(this, it) }

        ResultsStore.add(
            this,
            ResultEntry(
                id = UUID.randomUUID().toString(),
                eventName = series,
                dateMs = selectedDate.timeInMillis,
                category = category,
                track = track,
                car = car.name,
                carClass = car.carClass,
                gridPos = grid,
                finishPos = finish!!,
                drValue = ratingValue(R.id.form_dr_tier, R.id.form_dr_num),
                drDir = drDir,
                srValue = ratingValue(R.id.form_sr_tier, R.id.form_sr_num),
                srDir = srDir,
                photoFile = photoName
            )
        )
        finish()
    }

    private fun spinnerAdapter(items: List<String>): ArrayAdapter<String> {
        val adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, items
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return adapter
    }

    private fun text(id: Int): String =
        findViewById<EditText>(id).text.toString().trim()

    companion object {
        private val displayFmt = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
    }
}
