package com.local.randomringtone

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object MediaStoreCopier {
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    data class AddResult(
        val success: Boolean,
        val item: RingtoneItem? = null,
        val message: String
    )

    fun importFromUriAsync(
        context: Context,
        sourceUri: Uri,
        isNotification: Boolean = false,
        onComplete: (AddResult) -> Unit
    ) {
        val appContext = context.applicationContext
        executor.execute {
            val result = importFromUriInternal(appContext, sourceUri, isNotification)
            mainHandler.post { onComplete(result) }
        }
    }

    fun runOnWorker(block: () -> Unit) {
        executor.execute(block)
    }

    fun postToMain(block: () -> Unit) {
        mainHandler.post(block)
    }

    private fun importFromUriInternal(
        context: Context,
        sourceUri: Uri,
        isNotification: Boolean
    ): AddResult {
        val resolver = context.contentResolver
        val originalName = queryDisplayName(context, sourceUri)
            ?: if (isNotification) "notifica" else "suoneria"
        val rawMime = resolver.getType(sourceUri)
        val ext = resolveExtension(originalName, rawMime)
        val mimeType = resolveMimeType(rawMime, ext)
        val targetFileName = buildSafeFileName(originalName, ext, suffix = "")

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, targetFileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_RINGTONES)
            put(MediaStore.Audio.Media.IS_RINGTONE, 1)
            put(MediaStore.Audio.Media.IS_NOTIFICATION, 1)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        var insertedUri: Uri? = null
        return try {
            insertedUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: return AddResult(false, message = "Errore MediaStore: impossibile creare il file.")

            resolver.openInputStream(sourceUri).use { input ->
                if (input == null) throw IllegalStateException("Impossibile leggere il file selezionato.")
                resolver.openOutputStream(insertedUri).use { output ->
                    if (output == null) throw IllegalStateException("Impossibile scrivere in Ringtones.")
                    input.copyTo(output)
                }
            }

            resolver.update(
                insertedUri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null
            )

            val durationMs = queryDurationMs(context, insertedUri)
            val newItem = RingtoneItem(
                id = UUID.randomUUID().toString(),
                uri = insertedUri.toString(),
                name = originalName,
                mimeType = mimeType,
                durationMs = durationMs,
                enabled = true,
                isTrimmed = false
            )
            if (isNotification) {
                val items = RingtonePrefs.getNotifItems(context).toMutableList()
                items.add(newItem)
                RingtonePrefs.saveNotifItemsCommit(context, items)
            } else {
                val items = RingtonePrefs.getItems(context).toMutableList()
                items.add(newItem)
                RingtonePrefs.saveItemsCommit(context, items)
            }

            val label = if (isNotification) "Notifica aggiunta" else "Aggiunta"
            val msg = "$label: $originalName"
            RingtonePrefs.appendLogCommit(context, msg)
            AddResult(true, newItem, msg)
        } catch (e: Exception) {
            insertedUri?.let { runCatching { resolver.delete(it, null, null) } }
            val msg = "Errore importazione: ${e.message ?: "errore sconosciuto"}"
            RingtonePrefs.appendLogCommit(context, msg)
            AddResult(false, message = msg)
        }
    }

    fun saveTrimmedFileToRingtones(
        context: Context,
        localFile: File,
        displayBaseName: String,
        extension: String,
        mimeType: String
    ): Pair<Uri, String> {
        val resolver = context.contentResolver
        val targetFileName = buildSafeFileName(displayBaseName, extension, suffix = "_cut")

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, targetFileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_RINGTONES)
            put(MediaStore.Audio.Media.IS_RINGTONE, 1)
            put(MediaStore.Audio.Media.IS_NOTIFICATION, 1)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val insertedUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Impossibile salvare il taglio in Ringtones.")

        try {
            FileInputStream(localFile).use { input ->
                resolver.openOutputStream(insertedUri).use { output ->
                    if (output == null) throw IllegalStateException("Impossibile aprire il flusso di scrittura.")
                    input.copyTo(output)
                }
            }
            resolver.update(
                insertedUri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null
            )
            return insertedUri to mimeType
        } catch (e: Exception) {
            runCatching { resolver.delete(insertedUri, null, null) }
            throw e
        }
    }

    fun deleteUriIfUnused(context: Context, uriString: String) {
        val usedInRingtones = RingtonePrefs.getItems(context).any { it.uri == uriString }
        val usedInNotifs = RingtonePrefs.getNotifItems(context).any { it.uri == uriString }
        if (usedInRingtones || usedInNotifs) return
        runCatching {
            context.contentResolver.delete(Uri.parse(uriString), null, null)
        }
    }

    fun queryDurationMs(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun resolveExtension(displayName: String, mimeType: String?): String {
        val fromName = displayName.substringAfterLast('.', "")
            .lowercase(Locale.ROOT)
            .takeIf { displayName.contains('.') && it.length in 1..6 && it.all(Char::isLetterOrDigit) }
        if (!fromName.isNullOrBlank()) return fromName

        val normalizedMime = mimeType?.lowercase(Locale.ROOT) ?: return ""
        return when (normalizedMime) {
            "audio/mp4", "audio/x-m4a", "audio/m4a", "audio/mp4a-latm" -> "m4a"
            "audio/ogg", "application/ogg" -> "ogg"
            "audio/opus" -> "opus"
            "audio/mpeg" -> "mp3"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/flac" -> "flac"
            "audio/aac" -> "aac"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(normalizedMime).orEmpty()
        }
    }

    fun resolveMimeType(rawMime: String?, ext: String): String {
        val cleanMime = rawMime?.lowercase(Locale.ROOT)?.trim()
        if (!cleanMime.isNullOrBlank() && cleanMime != "application/octet-stream" && cleanMime != "audio/*") {
            return cleanMime
        }
        return when (ext.lowercase(Locale.ROOT)) {
            "m4a", "mp4" -> "audio/mp4"
            "ogg", "oga" -> "audio/ogg"
            "opus" -> "audio/opus"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "aac" -> "audio/aac"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "audio/mpeg"
        }
    }

    private fun buildSafeFileName(originalName: String, ext: String, suffix: String): String {
        val base = originalName.substringBeforeLast('.', originalName)
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(36)
            .ifBlank { "suoneria" }
        val ts = System.currentTimeMillis()
        return if (ext.isNotBlank()) "${base}${suffix}_$ts.$ext" else "${base}${suffix}_$ts"
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0) cursor.getString(col) else null
                } else null
            }
        }.getOrNull()
    }
}