package dev.jett.lmuschedule.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import dev.jett.lmuschedule.model.ResultEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Local-only storage for manually entered past results: a JSON file in
 * internal storage plus a photos folder for user-attached screenshots.
 * No network, no database — deliberately simple and robust.
 */
object ResultsStore {

    private const val FILE_NAME = "past_results.json"
    private const val PHOTO_DIR = "result_photos"

    fun load(context: Context): List<ResultEntry> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            val out = ArrayList<ResultEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    ResultEntry(
                        id = o.getString("id"),
                        eventName = o.getString("event"),
                        dateMs = o.getLong("date"),
                        category = o.optString("cat", ResultEntry.CAT_DAILY),
                        track = o.getString("track"),
                        car = o.optString("car", ""),
                        carClass = o.getString("class"),
                        gridPos = when {
                            o.has("grid") -> o.getInt("grid")
                            o.has("quali") -> o.getInt("quali")
                            else -> null
                        },
                        finishPos = o.getInt("finish"),
                        drValue = o.optString("drv", o.optString("dr", "")),
                        drDir = o.optString("drd", ResultEntry.DIR_FLAT),
                        // v1.5 chevron magnitude; entries saved before
                        // v1.5 have no drm/srm and migrate as magnitude 1.
                        drMag = o.optInt("drm", 1).coerceIn(1, 3),
                        srValue = o.optString("srv", o.optString("sr", "")),
                        srDir = o.optString("srd", ResultEntry.DIR_FLAT),
                        srMag = o.optInt("srm", 1).coerceIn(1, 3),
                        photoFile = if (o.has("photo")) o.getString("photo") else null
                    )
                )
            }
            out.sortedByDescending { it.dateMs }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun add(context: Context, entry: ResultEntry) {
        val all = load(context).toMutableList()
        all.add(entry)
        persist(context, all)
    }

    fun delete(context: Context, id: String) {
        val all = load(context).toMutableList()
        val victim = all.firstOrNull { it.id == id }
        victim?.photoFile?.let { photoFile(context, it).delete() }
        all.removeAll { it.id == id }
        persist(context, all)
    }

    private fun persist(context: Context, entries: List<ResultEntry>) {
        val arr = JSONArray()
        for (e in entries) {
            val o = JSONObject()
            o.put("id", e.id)
            o.put("event", e.eventName)
            o.put("date", e.dateMs)
            o.put("cat", e.category)
            o.put("track", e.track)
            o.put("car", e.car)
            o.put("class", e.carClass)
            if (e.gridPos != null) o.put("grid", e.gridPos)
            o.put("finish", e.finishPos)
            o.put("drv", e.drValue)
            o.put("drd", e.drDir)
            o.put("drm", e.drMag)
            o.put("srv", e.srValue)
            o.put("srd", e.srDir)
            o.put("srm", e.srMag)
            if (e.photoFile != null) o.put("photo", e.photoFile)
            arr.put(o)
        }
        File(context.filesDir, FILE_NAME).writeText(arr.toString())
    }

    /** Copies a gallery image into app-private storage; returns its filename. */
    fun importPhoto(context: Context, uri: Uri): String? {
        return try {
            val dir = File(context.filesDir, PHOTO_DIR).apply { mkdirs() }
            val name = "result_${UUID.randomUUID()}.jpg"
            val out = File(dir, name)
            context.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { input.copyTo(it) }
            } ?: return null
            name
        } catch (e: Exception) {
            null
        }
    }

    fun photoFile(context: Context, name: String): File =
        File(File(context.filesDir, PHOTO_DIR), name)

    /** Decodes a stored photo downsampled to roughly [targetW] px wide. */
    fun decodePhoto(context: Context, name: String, targetW: Int = 1024): android.graphics.Bitmap? {
        val f = photoFile(context, name)
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > targetW * 2) sample *= 2
        return BitmapFactory.decodeFile(
            f.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )
    }
}
