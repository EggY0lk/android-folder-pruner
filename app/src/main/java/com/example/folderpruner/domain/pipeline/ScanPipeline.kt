package com.example.folderpruner.domain.pipeline

import com.example.folderpruner.domain.model.DuplicateGroup
import com.example.folderpruner.domain.model.FileEntry
import com.example.folderpruner.domain.model.FileDecision
import com.example.folderpruner.domain.model.GroupType
import com.example.folderpruner.domain.model.NormalizedName
import com.example.folderpruner.domain.model.RankedFile
import com.example.folderpruner.domain.model.SemanticVersion
import com.example.folderpruner.domain.model.ScanResult

/**
 * Pluggable pipeline that runs ordered [AnalyzerStage]s.
 * Stages are pure functions over [ScanResult]; each stage sees the output of the previous one.
 */
class ScanPipeline(private val stages: List<AnalyzerStage>) {
    fun run(entries: List<FileEntry>, currentFolder: String?): ScanResult {
        var result = ScanResult(
            filesScanned = entries.size,
            currentFolder = currentFolder,
            totalRecoverableBytes = 0L,
            groups = emptyList(),
        )
        stages.forEach { stage ->
            result = stage.analyze(entries, result)
        }
        return result
    }
}

private val copySuffix = Regex("""(\s*\(\d{1,3}\)|[ _-]+copy( ?\d{1,2})?)$""", RegexOption.IGNORE_CASE)

private fun hasCopyMarker(name: String): Boolean {
    val base = name.substringBeforeLast('.')
    return copySuffix.containsMatchIn(base) || base.startsWith("copy of ", ignoreCase = true)
}

/**
 * Orders a group best-first. The first file is the suggested keeper, the rest are suggested removals.
 * Exact duplicates: clean name, then newest. Versions: APK version code or filename version
 * (only when every file has one), then newest.
 */
fun rankGroup(
    files: List<FileEntry>,
    groupType: GroupType,
    normalizedName: NormalizedName,
    directory: String,
    versionCodes: Map<String, Long> = emptyMap(),
): DuplicateGroup {
    val versions = files.associate { it.uri to NameNormalizerStage.extractVersion(it.displayName) }
    val newest = compareByDescending<FileEntry> { it.lastModified }
        .thenBy { it.displayName.length }
        .thenBy { it.displayName }
    val order: Comparator<FileEntry> = when {
        groupType == GroupType.EXACT_DUPLICATE ->
            compareBy<FileEntry> { if (hasCopyMarker(it.displayName)) 1 else 0 }.then(newest)
        files.all { versionCodes[it.uri] != null } ->
            compareByDescending<FileEntry> { versionCodes.getValue(it.uri) }.then(newest)
        files.all { versions[it.uri] != null } ->
            compareByDescending<FileEntry> { versions.getValue(it.uri)!! }.then(newest)
        else -> newest
    }
    val ranked = files.sortedWith(order).mapIndexed { index, entry ->
        RankedFile(
            entry = entry,
            semanticVersion = versions[entry.uri],
            longVersionCode = versionCodes[entry.uri],
            decision = if (index == 0) FileDecision.KEEP else FileDecision.DELETE,
        )
    }
    return DuplicateGroup(
        groupId = "$groupType|$directory|${ranked.first().entry.uri}",
        groupType = groupType,
        normalizedName = normalizedName,
        directory = directory,
        rankedFiles = ranked,
        totalRecoverableBytes = ranked.drop(1).sumOf { it.entry.sizeBytes },
    )
}

private fun ScanResult.plusGroups(more: List<DuplicateGroup>) = copy(
    groups = groups + more,
    totalRecoverableBytes = totalRecoverableBytes + more.sumOf { it.totalRecoverableBytes },
)

/** Stage 1: files with identical size and SHA-256. */
class Sha256DuplicateStage(private val hasher: (FileEntry) -> String?) : AnalyzerStage {
    override val name: String = "Exact duplicate detection (SHA-256)"

    override fun analyze(entries: List<FileEntry>, prior: ScanResult): ScanResult {
        val groups = entries.filter { it.isReadable && it.sizeBytes > 0 }
            .groupBy { it.sizeBytes }.values.filter { it.size > 1 }
            .flatMap { sameSize ->
                sameSize.mapNotNull { e -> hasher(e)?.let { it to e } }
                    .groupBy({ it.first }, { it.second }).values
            }
            .filter { it.size > 1 }
            .map { members ->
                // Identical files in different folders are still duplicates.
                rankGroup(members, GroupType.EXACT_DUPLICATE, NameNormalizerStage.normalize(members[0].displayName), members[0].directory)
            }
        return prior.plusGroups(groups)
    }
}

/**
 * Stage 2: versions of one file in one folder. APKs with readable metadata group by package name,
 * everything else by normalized filename. Extra copies already found by stage 1 are skipped.
 */
class NameNormalizerStage(
    private val apkMetadata: (FileEntry) -> Pair<String, Long>? = { null },
) : AnalyzerStage {
    override val name: String = "Version grouping"

    override fun analyze(entries: List<FileEntry>, prior: ScanResult): ScanResult {
        val extraCopies = prior.groups.flatMap { g -> g.rankedFiles.drop(1).map { it.entry.uri } }.toSet()
        val codes = mutableMapOf<String, Long>()
        val groups = entries.filter { it.isReadable && it.sizeBytes > 0 && it.uri !in extraCopies }
            .groupBy { entry ->
                val meta = if (entry.extension.lowercase() in appTypes) apkMetadata(entry) else null
                if (meta != null) {
                    codes[entry.uri] = meta.second
                    Triple(entry.directory, "app", NormalizedName(meta.first, entry.extension.lowercase()))
                } else {
                    Triple(entry.directory, "name", normalize(entry.displayName))
                }
            }
            .filter { it.value.size > 1 }
            .map { (key, members) ->
                rankGroup(members, GroupType.OLDER_VERSION, key.third, key.first, codes)
            }
        return prior.plusGroups(groups)
    }

    companion object {
        private val appTypes = setOf("apk", "apkm", "xapk")
        private val mediaTypes = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "bmp", "mp4", "mkv", "mov", "avi", "webm", "3gp", "mp3", "m4a", "wav", "ogg", "opus", "flac", "aac", "amr")
        // Names where a date tells apart different documents, not versions.
        private val datedNames = setOf("scan", "document", "doc", "invoice", "receipt", "statement", "bill", "payslip", "screenshot", "img")
        private val markers = listOf(
            copySuffix,
            Regex("""[ _-]+(final|draft)$"""),
            Regex("""[ _-]+v\d+(\.\d+)*$"""),
        )
        private val dottedVersion = Regex("""[ _-]+\d+\.\d+(\.\d+)?$""")
        private val dateSuffix = Regex("""[ _-]+(19|20)\d{2}([-_]?(0[1-9]|1[0-2])[-_]?(0[1-9]|[12]\d|3[01]))?$""")
        private val versionRegex = Regex("""[ _-](?:v(\d+)(?:\.(\d+))?(?:\.(\d+))?|(\d+)\.(\d+)(?:\.(\d+))?)$""", RegexOption.IGNORE_CASE)

        private val releaseTypes = setOf("apk", "apkm", "xapk", "apks", "ipa", "exe", "msi", "dmg", "pkg", "deb", "rpm", "appimage", "jar", "zip", "rar", "7z", "tar", "gz", "xz", "bz2", "tgz")
        // name, version, optional build number, then platform words that must stay part of the name.
        private val release = Regex("""^(.+?)[ _-]v?(\d+)([._])(\d+)(?:\3(\d+))?(?:\3\d+)?(?:-\d+)?((?:[ _-](?:arm64|armv7|arm|x86_64|x86|x64|amd64|i386|win64|win32|windows|win|linux|macos|mac|osx|universal|release|setup|installer|portable))*)$""", RegexOption.IGNORE_CASE)

        private fun releaseMatch(displayName: String): MatchResult? =
            if (displayName.substringAfterLast('.', "").lowercase() !in releaseTypes) null
            else release.find(baseOf(displayName).removeSuffix(".tar").replace(copySuffix, ""))

        private fun baseOf(name: String) = if (name.lastIndexOf('.') > 0) name.substringBeforeLast('.') else name

        fun normalize(displayName: String): NormalizedName {
            val ext = if (displayName.lastIndexOf('.') > 0) displayName.substringAfterLast('.').lowercase() else ""
            var s = baseOf(displayName).lowercase().removePrefix("copy of ")
            releaseMatch(displayName)?.let { s = (it.groupValues[1] + it.groupValues[6]).lowercase() }
            while (true) {
                var next = s
                markers.forEach { next = next.replace(it, "") }
                if (ext !in mediaTypes) {
                    next = next.replace(dottedVersion, "")
                    val undated = next.replace(dateSuffix, "")
                    if (undated !in datedNames) next = undated
                }
                if (next == s || next.isBlank()) break
                s = next
            }
            return NormalizedName(s.replace(Regex("""[ _-]+"""), "_").trim('_'), ext)
        }

        fun extractVersion(displayName: String): SemanticVersion? {
            releaseMatch(displayName)?.let {
                val v = it.groupValues
                return SemanticVersion(v[2].toIntOrNull() ?: return null, v[4].toIntOrNull() ?: return null, v[5].toIntOrNull() ?: 0)
            }
            val base = baseOf(displayName).replace(copySuffix, "")
            val g = versionRegex.find(base)?.groupValues ?: return null
            fun part(a: Int, b: Int) = g[a].ifEmpty { g[b] }.toIntOrNull()
            return SemanticVersion(part(1, 4) ?: return null, part(2, 5) ?: 0, part(3, 6) ?: 0)
        }
    }
}

class DuplicateEngine(private val pipeline: ScanPipeline) {
    fun scan(entries: List<FileEntry>, currentFolder: String?): ScanResult = pipeline.run(entries, currentFolder)

    companion object {
        fun defaultPipeline(hasher: (FileEntry) -> String?, apkMetadata: (FileEntry) -> Pair<String, Long>?) =
            DuplicateEngine(ScanPipeline(listOf(Sha256DuplicateStage(hasher), NameNormalizerStage(apkMetadata))))
    }
}

/** Selection rule: at least one file in every group always stays unselected. */
fun toggleSelection(selected: Set<String>, uri: String, groups: List<DuplicateGroup>): Set<String> {
    if (uri in selected) return selected - uri
    val next = selected + uri
    val wipesGroup = groups.any { g -> g.rankedFiles.all { it.entry.uri in next } }
    return if (wipesGroup) selected else next
}
