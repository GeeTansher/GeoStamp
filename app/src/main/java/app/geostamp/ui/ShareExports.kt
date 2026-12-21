package app.geostamp.ui

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import app.geostamp.R

internal fun shareIntent(copies: List<Uri>, pdf: Boolean = false): Intent {
    require(copies.isNotEmpty() && copies.all { it.scheme == ContentResolver.SCHEME_CONTENT })
    require(!pdf || copies.size == 1)
    val mime = if (pdf) "application/pdf" else "image/jpeg"
    val multiple = copies.size > 1
    return Intent(if (multiple) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
        type = mime
        if (multiple) putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(copies))
        else putExtra(Intent.EXTRA_STREAM, copies.first())
        clipData = ClipData(null, arrayOf(mime), ClipData.Item(copies.first())).apply {
            for (i in 1 until copies.size) addItem(ClipData.Item(copies[i]))
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

internal fun Context.shareCopies(copies: List<Uri>, pdf: Boolean = false) = launchExport {
    Intent.createChooser(shareIntent(copies, pdf), null)
}

internal fun Context.openReport(document: Uri) = launchExport {
    require(document.scheme == ContentResolver.SCHEME_CONTENT)
    Intent(Intent.ACTION_VIEW).setDataAndType(document, "application/pdf")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private fun Context.launchExport(intent: () -> Intent) {
    try {
        startActivity(intent())
    } catch (_: RuntimeException) {
        Toast.makeText(this, R.string.open_export_failed, Toast.LENGTH_LONG).show()
    }
}
