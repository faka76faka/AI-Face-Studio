package com.example.aifacestudio

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Builds a read-only share intent for a photo already published in MediaStore. */
internal fun createPhotoShareIntent(context: Context, uri: Uri): Intent =
    Intent(Intent.ACTION_SEND).apply {
        type = context.contentResolver.getType(uri) ?: "image/*"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = android.content.ClipData.newUri(
            context.contentResolver,
            "Отредактированное фото",
            uri
        )
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
