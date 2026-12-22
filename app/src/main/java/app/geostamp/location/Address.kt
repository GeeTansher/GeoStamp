package app.geostamp.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import app.geostamp.editor.Point
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// Turns coordinates into a readable address; null means none was found (offline, no service, open water).
fun interface AddressLookup {
    suspend fun find(point: Point): String?
}

// Uses the phone's own Geocoder: free, no key and no server of ours, and the address stays in English like the stamp.
class DeviceGeocoder(private val context: Context) : AddressLookup {
    override suspend fun find(point: Point): String? {
        val latitude = point.latitude.toDoubleOrNull() ?: return null
        val longitude = point.longitude.toDoubleOrNull() ?: return null
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.ENGLISH)
        val found = withTimeoutOrNull(LOOKUP_MS) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine<List<Address>> { result ->
                    geocoder.getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) = result.resume(addresses)
                        override fun onError(errorMessage: String?) = result.resume(emptyList())
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    try {
                        @Suppress("DEPRECATION")
                        geocoder.getFromLocation(latitude, longitude, 1).orEmpty()
                    } catch (_: IOException) {
                        emptyList()
                    } catch (_: IllegalArgumentException) {
                        emptyList()
                    }
                }
            }
        }
        return found?.firstOrNull()?.let { tidyAddress(it.readable(), ADDRESS_LIMIT) }
    }

    private companion object {
        const val LOOKUP_MS = 12_000L
        const val ADDRESS_LIMIT = 160
    }
}

internal fun Address.readable(): String {
    val line = getAddressLine(0)
    if (!line.isNullOrBlank()) return line
    return listOf(featureName, thoroughfare, subLocality, locality, adminArea, postalCode, countryName)
        .filter { !it.isNullOrBlank() }.distinct().joinToString(", ")
}

// An Open Location Code such as "5PQ8+X9" is useless on a stamp, and the stamp's note holds only a few short lines.
private val plusCode = Regex("^[23456789CFGHJMPQRVWX]{2,8}\\+[23456789CFGHJMPQRVWX]{2,}\\s*,?\\s*")

internal fun tidyAddress(raw: String, limit: Int): String? {
    var text = raw.replace(Regex("\\s+"), " ").trim()
    plusCode.replace(text, "").trim().takeIf { it.isNotEmpty() }?.let { text = it }
    if (text.length > limit) {
        val cut = text.lastIndexOf(", ", limit).takeIf { it > 0 } ?: limit
        text = text.take(cut).trimEnd(',', ' ')
    }
    return text.takeIf { it.isNotEmpty() }
}
