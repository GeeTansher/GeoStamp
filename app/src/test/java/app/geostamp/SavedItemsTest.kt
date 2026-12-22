package app.geostamp

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import app.geostamp.location.MapQuota
import app.geostamp.location.Place
import app.geostamp.location.PlacesDatabase
import app.geostamp.stamp.PresetStore
import app.geostamp.stamp.StampDesign
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedItemsTest {
    @get:Rule val folder = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun placesFromTheFirstDatabaseVersionKeepTheirDataAndGainFavourites() = runBlocking(Dispatchers.IO) {
        val schema = JSONObject(File("schemas/app.geostamp.location.PlacesDatabase/1.json").readText()).getJSONObject("database")
        val create = schema.getJSONArray("entities").getJSONObject(0).getString("createSql").replace("\${TABLE_NAME}", "places")
        val name = "version-one-places.db"
        val path = app.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            old.execSQL(create)
            old.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            old.execSQL("INSERT INTO room_master_table (id, identity_hash) VALUES (42, '${schema.getString("identityHash")}')")
            old.execSQL("INSERT INTO places (name, address, latitude, longitude) VALUES ('Office', 'Gate 2', '1', '2')")
            old.version = 1
        }
        val db = Room.databaseBuilder(app, PlacesDatabase::class.java, name).addMigrations(PlacesDatabase.ADD_FAVORITE).build()
        try {
            val places = db.places()
            assertEquals(listOf(Place("Office", "Gate 2", "1", "2")), places.observe().first())
            places.add(Place("Annex", "", "3", "4"))
            places.setFavorite("Office", true)
            assertEquals(listOf("Office", "Annex"), places.observe().first().map { it.name })
        } finally {
            db.close()
            app.deleteDatabase(name)
        }
    }

    @Test fun favouritePresetsComeFirstSurviveReopeningAndGoWithTheirPreset() {
        val store = PresetStore(folder.root)
        listOf("Beta", "alpha", "Gamma").forEach { store.save(it, StampDesign()) }
        assertEquals(listOf("alpha", "Beta", "Gamma"), store.listing().names)

        store.setFavorite("Gamma", true)
        store.setFavorite("Beta", true)
        val reopened = PresetStore(folder.root).listing()
        assertEquals(listOf("Beta", "Gamma", "alpha"), reopened.names)
        assertEquals(setOf("Beta", "Gamma"), reopened.favorites)

        store.delete("Beta")
        assertEquals(listOf("Gamma", "alpha"), store.listing().names)
        assertFalse("Beta" in store.favorites())
        store.setFavorite("Gamma", false)
        assertEquals(listOf("alpha", "Gamma"), store.listing().names)
        assertEquals(2, store.names().size)
    }

    @Test fun mapQuotaCountsPerDayStartsOverTomorrowAndIgnoresADamagedFile() {
        var day = LocalDate.of(2026, 12, 22)
        val file = File(folder.root, "map-quota.txt")
        val quota = MapQuota(file) { day }
        assertEquals(0, quota.used())
        quota.record()
        quota.record()
        assertEquals(2, quota.used())
        assertEquals(2, MapQuota(file) { day }.used())
        day = day.plusDays(1)
        assertEquals(0, quota.used())
        quota.record()
        assertEquals(1, quota.used())

        file.writeText("garbage")
        assertEquals(0, quota.used())
        quota.record()
        assertEquals(1, quota.used())
    }
}
