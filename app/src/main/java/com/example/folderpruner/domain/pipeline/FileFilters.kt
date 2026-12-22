package com.example.folderpruner.domain.pipeline

import com.example.folderpruner.domain.model.DuplicateGroup
import com.example.folderpruner.domain.model.GroupType

enum class FileCategory(val label: String, private val extensions: String) {
    IMAGES("Images", "jpg jpeg png gif webp heic heif bmp svg tif tiff raw dng"),
    VIDEOS("Videos", "mp4 mkv mov avi webm 3gp wmv flv m4v ts"),
    AUDIO("Audio", "mp3 m4a wav ogg opus flac aac amr wma mid"),
    DOCUMENTS("Documents", "pdf doc docx xls xlsx ppt pptx txt md rtf csv odt ods odp epub mobi html json xml"),
    APPS("Apps", "apk apkm xapk apks ipa exe msi dmg pkg deb rpm appimage jar"),
    ARCHIVES("Archives", "zip rar 7z tar gz bz2 xz tgz zst iso img"),
    OTHER("Other", "");

    companion object {
        fun of(extension: String): FileCategory {
            val ext = extension.lowercase()
            return values().firstOrNull { ext in it.extensions.split(" ") && ext.isNotEmpty() } ?: OTHER
        }
    }
}

enum class SortOrder(val label: String) { BIGGEST("Most space"), NEWEST("Newest"), NAME("Name") }

/** Null [type] or [category] means "all". Search matches any file or folder name in the group. */
fun filterGroups(
    groups: List<DuplicateGroup>,
    type: GroupType?,
    category: FileCategory?,
    query: String,
    sort: SortOrder,
): List<DuplicateGroup> {
    val q = query.trim()
    val shown = groups.filter { g ->
        (type == null || g.groupType == type) &&
            (category == null || g.rankedFiles.any { FileCategory.of(it.entry.extension) == category }) &&
            (q.isEmpty() || g.rankedFiles.any {
                it.entry.displayName.contains(q, ignoreCase = true) || it.entry.directory.contains(q, ignoreCase = true)
            })
    }
    return when (sort) {
        SortOrder.BIGGEST -> shown.sortedByDescending { g -> g.rankedFiles.drop(1).sumOf { it.entry.sizeBytes } }
        SortOrder.NEWEST -> shown.sortedByDescending { g -> g.rankedFiles.maxOf { it.entry.lastModified } }
        SortOrder.NAME -> shown.sortedBy { it.rankedFiles.first().entry.displayName.lowercase() }
    }
}
