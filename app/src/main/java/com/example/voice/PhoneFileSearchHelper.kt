package com.example.voice

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

data class FoundPhoneFile(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sourceLabel: String
) {
    val isImage: Boolean
        get() = mimeType.startsWith("image/")
    val isVideo: Boolean
        get() = mimeType.startsWith("video/")
    val isPdfOrDoc: Boolean
        get() = mimeType.contains("pdf") ||
            mimeType.contains("document") ||
            mimeType.contains("word") ||
            mimeType.contains("text") ||
            mimeType.contains("presentation") ||
            mimeType.contains("spreadsheet")

    val formattedSize: String
        get() = when {
            sizeBytes <= 0L -> "File"
            sizeBytes < 1024L -> "$sizeBytes B"
            sizeBytes < 1024L * 1024L -> "${sizeBytes / 1024L} KB"
            else -> String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
        }
}

object PhoneFileSearchHelper {
    private const val TAG = "PhoneFileSearch"

    fun getStudioMediaDir(context: Context): File =
        File(context.filesDir, "studio_media").apply { mkdirs() }

    fun getProviderUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun persistFolderGrant(context: Context, treeUri: Uri): Boolean {
        return try {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
            SystemAssistantHelper.addFileSearchFolderUri(context, treeUri.toString())
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed persisting folder grant for $treeUri", e)
            false
        }
    }

    fun hasLinkedFolders(context: Context): Boolean =
        SystemAssistantHelper.getFileSearchFolderUris(context).isNotEmpty()

    fun searchFiles(
        context: Context,
        rawQuery: String,
        limit: Int = 25
    ): List<FoundPhoneFile> {
        val query = rawQuery.trim().lowercase(Locale.US)
        val tokens = query
            .replace(Regex("""\b(?:find|search|look for|show|my|the|file|files|document|documents|doc|please)\b"""), " ")
            .trim()
            .split(Regex("""\s+"""))
            .filter { it.isNotBlank() }

        val wantsPdf = query.contains("pdf")
        val wantsDoc = query.contains("doc") || query.contains("document") || query.contains("word")
        val wantsImage = query.contains("image") || query.contains("photo") || query.contains("picture")
        val wantsVideo = query.contains("video") || query.contains("reel") || query.contains("clip")

        val allCandidates = mutableListOf<FoundPhoneFile>()

        // 1. Always include Levi Studio generated images/videos in app-private filesDir
        val studioDir = getStudioMediaDir(context)
        studioDir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.forEach { file ->
                if (file.isFile) {
                    val mime = guessMimeType(file.name)
                    allCandidates.add(
                        FoundPhoneFile(
                            uri = getProviderUri(context, file),
                            displayName = file.name,
                            mimeType = mime,
                            sizeBytes = file.length(),
                            sourceLabel = "Levi Studio"
                        )
                    )
                }
            }

        // 2. Recursively search SAF folders granted by user (zero broad storage permissions!)
        val folderUris = SystemAssistantHelper.getFileSearchFolderUris(context)
        val scannedLimit = 700
        var scannedCount = 0

        for (uriStr in folderUris) {
            if (scannedCount >= scannedLimit) break
            val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: continue
            val queue = ArrayDeque<Pair<String, Int>>()
            queue.add(rootDocId to 0)

            while (queue.isNotEmpty() && scannedCount < scannedLimit) {
                val (docId, depth) = queue.removeFirst()
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                try {
                    context.contentResolver.query(
                        childrenUri,
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                            DocumentsContract.Document.COLUMN_SIZE
                        ),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                        while (cursor.moveToNext() && scannedCount < scannedLimit) {
                            scannedCount++
                            val childId = if (idIdx >= 0) cursor.getString(idIdx) ?: continue else continue
                            val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                            val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                            val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L

                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                if (depth < 4) {
                                    queue.add(childId to depth + 1)
                                }
                            } else if (name.isNotBlank()) {
                                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                                val resolvedMime = mime.ifBlank { guessMimeType(name) }
                                allCandidates.add(
                                    FoundPhoneFile(
                                        uri = docUri,
                                        displayName = name,
                                        mimeType = resolvedMime,
                                        sizeBytes = size,
                                        sourceLabel = "Phone Folder"
                                    )
                                )
                            }
                        }
                    }
                } catch (se: SecurityException) {
                    Log.w(TAG, "Folder permission lost for $uriStr", se)
                } catch (e: Exception) {
                    Log.w(TAG, "SAF folder scan warning: ${e.message}")
                }
            }
        }

        if (tokens.isEmpty() && !wantsPdf && !wantsDoc && !wantsImage && !wantsVideo) {
            return allCandidates.take(limit)
        }

        return allCandidates
            .mapNotNull { file ->
                val lowerName = file.displayName.lowercase(Locale.US)
                var score = 0
                for (t in tokens) {
                    if (lowerName == t) score += 100
                    else if (lowerName.contains(t)) score += 45
                }
                if (wantsPdf && file.mimeType.contains("pdf")) score += 30
                if (wantsDoc && file.isPdfOrDoc) score += 25
                if (wantsImage && file.isImage) score += 25
                if (wantsVideo && file.isVideo) score += 25
                if (score > 0) file to score else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(limit)
    }

    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return when (ext) {
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "mp4" -> "video/mp4"
            else -> "*/*"
        }
    }
}
