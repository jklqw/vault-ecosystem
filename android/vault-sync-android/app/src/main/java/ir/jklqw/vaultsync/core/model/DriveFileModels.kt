package ir.jklqw.vaultsync.core.model

enum class DriveViewMode(val label: String) {
    LIST("List"),
    GRID("Grid")
}

enum class DriveSortField(val label: String) {
    NAME("Name"),
    DATE("Date"),
    SIZE("Size"),
    TYPE("Type")
}

enum class DriveFileFilter(val label: String) {
    ALL("All"),
    DOCS("Docs"),
    SHEETS("Sheets"),
    MARKDOWN("Markdown"),
    FILES("Binaries")
}

data class DriveBreadcrumb(
    val label: String,
    val path: String
)

/**
 * Pure Kotlin Drive File Manager helpers (JUnit testable):
 * - Path normalization & folder sanitization
 * - Breadcrumb trail builder
 * - Filtering & sorting for folders + encrypted files
 */
object DriveFileManagerLogic {

    fun normalizePath(raw: String?): String {
        if (raw.isNullOrBlank()) return "/"
        val segments = raw.replace("\\", "/")
            .split("/")
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
        return if (segments.isEmpty()) "/" else "/" + segments.joinToString("/")
    }

    fun sanitizeFolderName(name: String): String =
        name.trim()
            .replace("/", "_")
            .replace("\\", "_")
            .replace("..", "_")
            .trim()

    fun parentOf(path: String): String {
        val norm = normalizePath(path)
        if (norm == "/") return "/"
        val idx = norm.lastIndexOf('/')
        return if (idx <= 0) "/" else norm.substring(0, idx)
    }

    fun buildBreadcrumbs(currentPath: String): List<DriveBreadcrumb> {
        val norm = normalizePath(currentPath)
        val out = mutableListOf(DriveBreadcrumb(label = "Drive", path = "/"))
        if (norm == "/") return out
        var acc = ""
        norm.removePrefix("/").split("/").forEach { seg ->
            acc = "$acc/$seg"
            out.add(DriveBreadcrumb(label = seg, path = acc))
        }
        return out
    }

    fun foldersInPath(
        allFolders: List<VaultDriveFolder>,
        currentPath: String,
        query: String
    ): List<VaultDriveFolder> {
        val norm = normalizePath(currentPath)
        val q = query.trim()
        return allFolders
            .filter { folder ->
                if (q.isNotEmpty()) {
                    folder.name.contains(q, ignoreCase = true) ||
                        folder.fullPath.contains(q, ignoreCase = true)
                } else {
                    normalizePath(folder.parentPath) == norm
                }
            }
            .sortedBy { it.name.lowercase() }
    }

    fun filesInPath(
        allFiles: List<SyncBoardDocument>,
        currentPath: String,
        query: String,
        filter: DriveFileFilter,
        sortBy: DriveSortField,
        ascending: Boolean
    ): List<SyncBoardDocument> {
        val norm = normalizePath(currentPath)
        val q = query.trim()

        val filtered = allFiles.filter { doc ->
            val inScope = if (q.isNotEmpty()) {
                doc.title.contains(q, ignoreCase = true) ||
                    doc.mimeType.contains(q, ignoreCase = true) ||
                    doc.folderPath.contains(q, ignoreCase = true)
            } else {
                normalizePath(doc.folderPath) == norm
            }
            val matchesFilter = when (filter) {
                DriveFileFilter.ALL -> true
                DriveFileFilter.DOCS -> doc.type == SyncBoardDocType.DOC
                DriveFileFilter.SHEETS -> doc.type == SyncBoardDocType.SHEET
                DriveFileFilter.MARKDOWN -> doc.type == SyncBoardDocType.MARKDOWN
                DriveFileFilter.FILES -> doc.type == SyncBoardDocType.IMPORTED_FILE
            }
            inScope && matchesFilter
        }

        val sorted = when (sortBy) {
            DriveSortField.NAME -> filtered.sortedBy { it.title.lowercase() }
            DriveSortField.DATE -> filtered.sortedBy { it.updatedAt }
            DriveSortField.SIZE -> filtered.sortedBy { estimateSizeBytes(it) }
            DriveSortField.TYPE -> filtered.sortedBy { "${it.type.name}_${it.title.lowercase()}" }
        }
        return if (ascending) sorted else sorted.reversed()
    }

    fun estimateSizeBytes(doc: SyncBoardDocument): Long {
        if (doc.sizeBytes > 0L) return doc.sizeBytes
        return if (doc.content.startsWith("base64:")) {
            ((doc.content.length - 7) * 3L) / 4L
        } else {
            doc.content.toByteArray(Charsets.UTF_8).size.toLong()
        }
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b < 1024L -> "$b B"
            b < 1024L * 1024L -> "${"%.1f".format(b / 1024.0)} KB"
            b < 1024L * 1024L * 1024L -> "${"%.2f".format(b / (1024.0 * 1024.0))} MB"
            else -> "${"%.2f".format(b / (1024.0 * 1024.0 * 1024.0))} GB"
        }
    }

    fun allAvailableFolderPaths(allFolders: List<VaultDriveFolder>): List<String> {
        val set = LinkedHashSet<String>()
        set.add("/")
        allFolders.map { normalizePath(it.fullPath) }.sorted().forEach { set.add(it) }
        return set.toList()
    }
}
