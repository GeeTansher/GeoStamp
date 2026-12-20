package app.geostamp.location

import android.content.Context
import androidx.room.*
import app.geostamp.editor.CoordinateSource
import app.geostamp.editor.StampDetails
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "places")
data class Place(
    @PrimaryKey @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    val address: String,
    val latitude: String,
    val longitude: String,
) {
    fun applyTo(details: StampDetails) = details.copy(
        title = name, note = address, latitude = latitude, longitude = longitude,
        showCoordinates = true, coordinateSource = CoordinateSource.SAVED,
    )

    companion object {
        fun from(details: StampDetails): Place {
            require(details.title.isNotBlank() && details.showCoordinates && details.validLatitude && details.validLongitude)
            return Place(details.title.trim(), details.note.trim(), details.latitude.trim(), details.longitude.trim())
        }
    }
}

@Dao
interface Places {
    @Query("SELECT * FROM places ORDER BY name COLLATE NOCASE")
    fun observe(): Flow<List<Place>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(place: Place)

    @Delete
    suspend fun delete(place: Place)
}

@Database(entities = [Place::class], version = 1)
abstract class PlacesDatabase : RoomDatabase() {
    abstract fun places(): Places

    companion object {
        @Volatile private var instance: PlacesDatabase? = null

        fun get(context: Context): PlacesDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, PlacesDatabase::class.java, "places.db")
                .build().also { instance = it }
        }
    }
}
