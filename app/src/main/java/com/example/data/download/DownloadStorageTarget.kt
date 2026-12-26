package com.example.data.download

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.system.Os
import com.example.domain.download.OrganizedDownloadPath
import com.example.domain.model.StorageSpaceInfo
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

data class FinalizedFileInfo(
    val destinationUri: String,
    val actualSizeBytes: Long
)

interface DownloadStorageTarget {
    val displayLabel: String
    val isExternalSaf: Boolean

    fun getStorageSpaceInfo(): StorageSpaceInfo
    fun existingFinalFileSize(path: OrganizedDownloadPath): Long?
    fun existingPartFileSize(path: OrganizedDownloadPath): Long
    fun openPartOutputStream(path: OrganizedDownloadPath, append: Boolean): OutputStream
    fun finalizeDownload(path: OrganizedDownloadPath, overwriteFinal: Boolean): FinalizedFileInfo
    fun deletePartFile(path: OrganizedDownloadPath)
}

/**
 * Local filesystem storage target (used for app external media storage and JVM/Robolectric tests).
 * Strictly enforces canonical path confinement inside rootDir.
 */
class LocalDirectoryStorageTarget(
    private val rootDir: File,
    override val displayLabel: String = rootDir.absolutePath,
    override val isExternalSaf: Boolean = false
) : DownloadStorageTarget {

    private val canonicalRoot: File by lazy {
        rootDir.mkdirs()
        rootDir.canonicalFile
    }

    override fun getStorageSpaceInfo(): StorageSpaceInfo {
        canonicalRoot.mkdirs()
        val (available, total) = runCatching {
            val stat = StatFs(canonicalRoot.absolutePath)
            stat.availableBytes to stat.totalBytes
        }.getOrElse {
            canonicalRoot.usableSpace to canonicalRoot.totalSpace
        }
        return StorageSpaceInfo(
            displayPath = displayLabel,
            availableBytes = available.coerceAtLeast(0L),
            totalBytes = total.coerceAtLeast(0L),
            isExternalSaf = isExternalSaf
        )
    }

    override fun existingFinalFileSize(path: OrganizedDownloadPath): Long? {
        val finalFile = resolveConfinedFile(path.directories, path.fileName)
        return if (finalFile.exists() && finalFile.isFile) finalFile.length() else null
    }

    override fun existingPartFileSize(path: OrganizedDownloadPath): Long {
        val partFile = resolveConfinedFile(path.directories, path.partFileName)
        return if (partFile.exists() && partFile.isFile) partFile.length() else 0L
    }

    override fun openPartOutputStream(path: OrganizedDownloadPath, append: Boolean): OutputStream {
        val partFile = resolveConfinedFile(path.directories, path.partFileName)
        partFile.parentFile?.mkdirs()
        return FileOutputStream(partFile, append)
    }

    override fun finalizeDownload(path: OrganizedDownloadPath, overwriteFinal: Boolean): FinalizedFileInfo {
        val partFile = resolveConfinedFile(path.directories, path.partFileName)
        val finalFile = resolveConfinedFile(path.directories, path.fileName)
        if (!partFile.exists()) {
            throw IOException("الملف المؤقت للتنزيل غير موجود.")
        }
        if (finalFile.exists()) {
            if (!overwriteFinal) {
                throw IOException("الملف موجود مسبقاً ولم يتم تأكيد الاستبدال.")
            }
            if (!finalFile.delete()) {
                throw IOException("تعذر استبدال الملف الموجود.")
            }
        }
        val renamed = partFile.renameTo(finalFile)
        if (!renamed) {
            partFile.inputStream().use { input ->
                FileOutputStream(finalFile, false).use { output ->
                    input.copyTo(output)
                }
            }
            partFile.delete()
        }
        return FinalizedFileInfo(
            destinationUri = finalFile.absolutePath,
            actualSizeBytes = finalFile.length()
        )
    }

    override fun deletePartFile(path: OrganizedDownloadPath) {
        val partFile = resolveConfinedFile(path.directories, path.partFileName)
        if (partFile.exists()) {
            partFile.delete()
        }
    }

    private fun resolveConfinedFile(directories: List<String>, fileName: String): File {
        var current = canonicalRoot
        for (dir in directories) {
            current = File(current, dir)
        }
        val target = File(current, fileName).canonicalFile
        val rootPrefix = canonicalRoot.path + File.separator
        if (!target.path.startsWith(rootPrefix)) {
            throw SecurityException("تم رفض مسار ملف غير آمن خارج مجلد التنزيل.")
        }
        return target
    }
}

/**
 * Zero-permission Storage Access Framework (SAF) target supporting user-selected internal folders,
 * SD cards, and external USB drives via ActivityResultContracts.OpenDocumentTree.
 */
class SafTreeStorageTarget(
    private val context: Context,
    private val treeUri: Uri,
    override val displayLabel: String
) : DownloadStorageTarget {

    override val isExternalSaf: Boolean = true
    private val resolver = context.contentResolver

    override fun getStorageSpaceInfo(): StorageSpaceInfo {
        val (available, total) = querySafSpace() ?: queryFallbackExternalSpace()
        return StorageSpaceInfo(
            displayPath = displayLabel,
            availableBytes = available.coerceAtLeast(0L),
            totalBytes = total.coerceAtLeast(0L),
            isExternalSaf = true
        )
    }

    override fun existingFinalFileSize(path: OrganizedDownloadPath): Long? {
        val dirDocId = findDirectoryDocId(path.directories, createIfMissing = false) ?: return null
        val found = findChild(dirDocId, path.fileName) ?: return null
        return found.sizeBytes
    }

    override fun existingPartFileSize(path: OrganizedDownloadPath): Long {
        val dirDocId = findDirectoryDocId(path.directories, createIfMissing = false) ?: return 0L
        val found = findChild(dirDocId, path.partFileName) ?: return 0L
        return found.sizeBytes.coerceAtLeast(0L)
    }

    override fun openPartOutputStream(path: OrganizedDownloadPath, append: Boolean): OutputStream {
        val dirDocId = findDirectoryDocId(path.directories, createIfMissing = true)
            ?: throw IOException("تعذر إنشاء مجلدات التنزيل على القرص المحدد.")
        val existing = findChild(dirDocId, path.partFileName)
        val docUri = if (existing != null) {
            existing.uri
        } else {
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dirDocId)
            DocumentsContract.createDocument(
                resolver,
                parentUri,
                "application/octet-stream",
                path.partFileName
            ) ?: throw IOException("تعذر إنشاء ملف التنزيل المؤقت.")
        }
        val mode = if (append) "wa" else "wt"
        return resolver.openOutputStream(docUri, mode)
            ?: throw IOException("تعذر فتح ملف التنزيل للكتابة.")
    }

    override fun finalizeDownload(path: OrganizedDownloadPath, overwriteFinal: Boolean): FinalizedFileInfo {
        val dirDocId = findDirectoryDocId(path.directories, createIfMissing = false)
            ?: throw IOException("مجلد التنزيل غير موجود.")
        val partDoc = findChild(dirDocId, path.partFileName)
            ?: throw IOException("الملف المؤقت للتنزيل غير موجود.")
        val existingFinal = findChild(dirDocId, path.fileName)
        if (existingFinal != null) {
            if (!overwriteFinal) {
                throw IOException("الملف موجود مسبقاً ولم يتم تأكيد الاستبدال.")
            }
            DocumentsContract.deleteDocument(resolver, existingFinal.uri)
        }

        val renamedUri = runCatching {
            DocumentsContract.renameDocument(resolver, partDoc.uri, path.fileName)
        }.getOrNull() ?: partDoc.uri

        val finalDoc = findChild(dirDocId, path.fileName) ?: findChild(dirDocId, path.partFileName)
        val finalSize = finalDoc?.sizeBytes ?: partDoc.sizeBytes
        return FinalizedFileInfo(
            destinationUri = (finalDoc?.uri ?: renamedUri).toString(),
            actualSizeBytes = finalSize
        )
    }

    override fun deletePartFile(path: OrganizedDownloadPath) {
        val dirDocId = findDirectoryDocId(path.directories, createIfMissing = false) ?: return
        val partDoc = findChild(dirDocId, path.partFileName) ?: return
        runCatching { DocumentsContract.deleteDocument(resolver, partDoc.uri) }
    }

    private data class ChildDoc(
        val docId: String,
        val uri: Uri,
        val isDir: Boolean,
        val sizeBytes: Long
    )

    private fun findDirectoryDocId(directories: List<String>, createIfMissing: Boolean): String? {
        var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        for (dirName in directories) {
            val child = findChild(currentDocId, dirName)
            if (child != null && child.isDir) {
                currentDocId = child.docId
            } else if (createIfMissing) {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
                val createdUri = DocumentsContract.createDocument(
                    resolver,
                    parentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    dirName
                ) ?: return null
                currentDocId = DocumentsContract.getDocumentId(createdUri)
            } else {
                return null
            }
        }
        return currentDocId
    }

    private fun findChild(parentDocId: String, displayName: String): ChildDoc? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2) ?: ""
                val size = if (!cursor.isNull(3)) cursor.getLong(3) else 0L
                if (name == displayName) {
                    return ChildDoc(
                        docId = docId,
                        uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                        isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        sizeBytes = size
                    )
                }
            }
        }
        return null
    }

    private fun querySafSpace(): Pair<Long, Long>? {
        return runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            resolver.openFileDescriptor(rootDocUri, "r")?.use { pfd ->
                val stat = Os.fstatvfs(pfd.fileDescriptor)
                val available = stat.f_bavail * stat.f_frsize
                val total = stat.f_blocks * stat.f_frsize
                if (total > 0L) available to total else null
            }
        }.getOrNull()
    }

    private fun queryFallbackExternalSpace(): Pair<Long, Long> {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes to stat.totalBytes
        }.getOrElse {
            dir.usableSpace to dir.totalSpace
        }
    }
}

class StorageTargetFactory(private val context: Context) {

    fun defaultTarget(): DownloadStorageTarget {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: File(context.filesDir, "EstirahaDownloads")
        return LocalDirectoryStorageTarget(
            rootDir = dir,
            displayLabel = "ذاكرة الجهاز / EstirahaLibrary",
            isExternalSaf = false
        )
    }

    fun resolveTarget(savedTreeUri: String, savedDisplayPath: String): DownloadStorageTarget {
        if (savedTreeUri.isBlank()) return defaultTarget()
        val parsedUri = runCatching { Uri.parse(savedTreeUri) }.getOrNull() ?: return defaultTarget()
        val hasPersistedGrant = context.contentResolver.persistedUriPermissions.any {
            it.uri == parsedUri && it.isWritePermission
        }
        if (!hasPersistedGrant) return defaultTarget()
        val label = savedDisplayPath.ifBlank { extractFriendlyLabel(parsedUri) }
        return SafTreeStorageTarget(context, parsedUri, label)
    }

    fun extractFriendlyLabel(treeUri: Uri): String {
        val rawDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (rawDocId.isNullOrBlank()) return "مجلد / قرص خارجي محدد"
        return when {
            rawDocId.startsWith("primary:") -> {
                val sub = rawDocId.removePrefix("primary:").ifBlank { "الجذر" }
                "التخزين الداخلي / $sub"
            }
            rawDocId.contains(":") -> {
                val parts = rawDocId.split(":", limit = 2)
                val volume = parts[0]
                val sub = parts.getOrElse(1) { "" }.ifBlank { "الجذر" }
                "قرص خارجي ($volume) / $sub"
            }
            else -> rawDocId
        }
    }
}
