package app.geostamp.location

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.geostamp.editor.CoordinateSource
import app.geostamp.editor.StampDetails
import app.geostamp.editor.isCoordinate
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "places")
data class Place(
    @PrimaryKey @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    val address: String,
    val latitude: String,
    val longitude: String,
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
) {
    fun applyTo(details: StampDetails) = details.copy(
        title = name, note = address, latitude = latitude, longitude = longitude,
        showCoordinates = true, coordinateSource = CoordinateSource.SAVED, place = name,
    )

    val valid get() = name.isNotBlank() && name.length <= NAME_LIMIT && address.length <= ADDRESS_LIMIT &&
        latitude.isCoordinate(90) && longitude.isCoordinate(180)

    fun trimmed() = copy(name = name.trim(), address = address.trim(), latitude = latitude.trim(), longitude = longitude.trim())

    companion object {
        const val NAME_LIMIT = 64
        const val ADDRESS_LIMIT = 160

        // A saved place has its own name; the stamp title is only the default suggestion.
        fun from(details: StampDetails, name: String = details.title): Place {
            require(details.showCoordinates)
            return Place(name, details.note, details.latitude, details.longitude).trimmed().also { require(it.valid) }
        }
    }
}

@Dao
interface Places {
    @Query("SELECT * FROM places ORDER BY favorite DESC, name COLLATE NOCASE")
    fun observe(): Flow<List<Place>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(place: Place)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun add(place: Place)

    @Query("UPDATE places SET name = :name, address = :address, latitude = :latitude, longitude = :longitude WHERE name = :previous")
    suspend fun update(previous: String, name: String, address: String, latitude: String, longitude: String): Int

    @Query("SELECT COUNT(*) FROM places")
    suspend fun count(): Int

    @Query("UPDATE places SET favorite = :favorite WHERE name = :name")
    suspend fun setFavorite(name: String, favorite: Boolean)

    @Delete
    suspend fun delete(place: Place)
}

@Database(entities = [Place::class], version = 2)
abstract class PlacesDatabase : RoomDatabase() {
    abstract fun places(): Places

    companion object {
        val ADD_FAVORITE = object : Migration(1, 2) {
            override fun migrate(connection: SupportSQLiteDatabase) {
                connection.execSQL("ALTER TABLE places ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile private var instance: PlacesDatabase? = null

        fun get(context: Context): PlacesDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, PlacesDatabase::class.java, "places.db")
                // One self-contained file, so Auto Backup never copies a database without its write-ahead log.
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .addMigrations(ADD_FAVORITE).build().also { instance = it }
        }
    }
}
