package app.geostamp.location

import android.graphics.Bitmap
import android.graphics.Color
import app.geostamp.editor.Point
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

data class LocationMedia(val point: Point, val map: Bitmap? = null, val qr: Bitmap? = null)

fun Point.mapLink(): String {
    val lat = latitude.toBigDecimal().stripTrailingZeros().toPlainString()
    val lon = longitude.toBigDecimal().stripTrailingZeros().toPlainString()
    return "https://www.google.com/maps/search/?api=1&query=$lat%2C$lon"
}

fun Point.qrCode(): Bitmap {
    val code = QRCodeWriter().encode(mapLink(), BarcodeFormat.QR_CODE, 1, 1)
    val pixels = IntArray(code.width * code.height) { index ->
        if (code[index % code.width, index / code.width]) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(pixels, code.width, code.height, Bitmap.Config.ARGB_8888)
}
