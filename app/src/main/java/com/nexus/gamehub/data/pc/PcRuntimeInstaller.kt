package com.nexus.gamehub.data.pc

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Installs / removes / inspects user-supplied PC runtime packs (Box64 + Wine + optional rootfs
 * and proot) from a ZIP chosen via SAF. Extraction streams to app-private storage with hard
 * caps and Zip-Slip protection. No component is ever bundled or downloaded by Nexus itself.
 */
class PcRuntimeInstaller(private val context: Context) {

    val packDir: File = File(context.filesDir, "pcruntime/pack").apply { mkdirs() }
    /** Host-side proot scratch (PROOT_TMP_DIR) — proot-only; the wine prefix lives
     *  INSIDE the rootfs (created at launch) to avoid bind-related fs op failures. */
    val prootTmpDir: File = File(context.filesDir, "pcruntime/proottmp").apply { mkdirs() }
    private val metaFile = File(context.filesDir, "pcruntime/pack.json")

    data class InstallResult(
        val success: Boolean,
        val components: PcRuntimePack.Components,
        val error: String?,
        val extractedBytes: Long,
        val fileCount: Int,
        // true when the ZIP fully extracted; !success + extracted = pack is fine but
        // not launchable (missing components) — a warning state, not a failure.
        val extracted: Boolean = false,
    )

    sealed class Progress {
        data class Extracting(val fileCount: Int, val bytes: Long) : Progress()
        data class Done(val result: InstallResult) : Progress()
    }

    suspend fun installFromUri(uri: Uri, onProgress: (Progress) -> Unit = {}): InstallResult =
        withContext(Dispatchers.IO) {
            // Fresh install: clear previous pack first. The metadata marker is invalidated
            // up-front so a partial extraction can never be reported as an installed pack.
            packDir.deleteRecursively()
            packDir.mkdirs()
            metaFile.delete()

            var totalBytes = 0L
            var fileCount = 0
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext InstallResult(
                        false, notLaunchable(),
                        "Could not open the selected file (${describeUri(uri)}). Pick the runtime pack ZIP you downloaded.",
                        0, 0,
                    )

                ZipInputStream(input.buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val name = entry.name
                        if (!PcRuntimePack.isSafeZipEntryName(name)) {
                            zip.closeEntry()
                            continue
                        }
                        if (entry.isDirectory) {
                            File(packDir, name).mkdirs()
                            zip.closeEntry()
                            continue
                        }
                        val dest = File(packDir, name)
                        if (!dest.canonicalPath.startsWith(packDir.canonicalPath)) {
                            zip.closeEntry()
                            continue
                        }
                        dest.parentFile?.mkdirs()
                        var fileBytes = 0L
                        dest.outputStream().use { out ->
                            val buf = ByteArray(256 * 1024)
                            while (true) {
                                val r = zip.read(buf)
                                if (r < 0) break
                                fileBytes += r
                                totalBytes += r
                                if (fileBytes > MAX_FILE_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                                    return@withContext InstallResult(
                                        false, notLaunchable(),
                                        "Runtime pack exceeds the size caps (per-file " +
                                            "${MAX_FILE_BYTES / (1024 * 1024)} MB, total ${MAX_TOTAL_BYTES / (1024 * 1024)} MB).",
                                        totalBytes, fileCount,
                                    )
                                }
                                out.write(buf, 0, r)
                            }
                        }
                        fileCount++
                        if (fileCount % 25 == 0) onProgress(Progress.Extracting(fileCount, totalBytes))
                        zip.closeEntry()
                    }
                }

                if (totalBytes == 0L) {
                    return@withContext InstallResult(false, notLaunchable(), "The ZIP appears to be empty or unreadable.", 0, 0)
                }

                // Restore the executable bit for ELF binaries: java.util.zip loses unix
                // permissions, and without +x ProcessBuilder exec fails (Permission denied).
                packDir.walkBottomUp().forEach { f ->
                    if (f.isFile) runCatching {
                        f.inputStream().use { ins ->
                            val magic = ByteArray(4)
                            val n = ins.read(magic)
                            if (n == 4 && magic[0] == 0x7F.toByte() && magic[1] == 'E'.code.toByte() &&
                                magic[2] == 'L'.code.toByte() && magic[3] == 'F'.code.toByte()
                            ) {
                                f.setExecutable(true, false)
                            }
                        }
                    }
                }

                val meta = PcRuntimePack.parseLaunchJson(
                    File(packDir, "launch.json").takeIf { it.isFile }?.readText(),
                )
                val components = PcRuntimePack.validate(packDir.absolutePath, meta)
                persistMeta(totalBytes, fileCount, components)
                val result = InstallResult(
                    success = components.isLaunchable,
                    components = components,
                    error = if (components.isLaunchable) null else
                        "Pack installed: $fileCount files, ${totalBytes / (1024 * 1024)} MB.",
                    extractedBytes = totalBytes,
                    fileCount = fileCount,
                    extracted = true,
                )
                onProgress(Progress.Done(result))
                result
            } catch (e: Exception) {
                val raw = e.message ?: e.javaClass.simpleName
                val hint = if (raw.contains("literal/length") || raw.contains("CRC", true) || raw.contains("stored", true)) {
                    "The ZIP data is corrupted — usually an interrupted download. Re-download the pack and import it again."
                } else {
                    "Check the file and try again."
                }
                InstallResult(false, notLaunchable(), "Extraction failed: $raw. $hint", totalBytes, fileCount)
            }
        }

        fun installed(): PcRuntimePack.Components {
            if (!packDir.isDirectory || !metaFile.isFile) return notLaunchable()
            val meta = PcRuntimePack.parseLaunchJson(
                File(packDir, "launch.json").takeIf { it.isFile }?.readText(),
            )
            return PcRuntimePack.validate(packDir.absolutePath, meta)
        }

        fun packStats(): Pair<Long, Int>? {
            if (!packDir.isDirectory || !metaFile.isFile) return null
        var bytes = 0L
        var count = 0
        packDir.walkBottomUp().forEach {
            if (it.isFile) {
                bytes += it.length()
                count++
            }
        }
        return bytes to count
    }

    suspend fun remove() = withContext(Dispatchers.IO) {
        packDir.deleteRecursively()
        metaFile.delete()
        // Prefix survives removal? No — wipe it too; games cannot run without the pack anyway.
        prootTmpDir.deleteRecursively()
        prootTmpDir.mkdirs()
    }

    private fun persistMeta(bytes: Long, count: Int, components: PcRuntimePack.Components) {
        runCatching {
            metaFile.writeText(
                buildString {
                    appendLine("{")
                    appendLine("  \"installedAtMs\": ${System.currentTimeMillis()},")
                    appendLine("  \"extractedBytes\": $bytes,")
                    appendLine("  \"fileCount\": $count,")
                    appendLine("  \"strategy\": \"${components.strategy}\"")
                    appendLine("}")
                },
            )
        }
    }

    private fun notLaunchable() = PcRuntimePack.Components(null, null, null, null, null, "none")

    /** Human-readable "name, size" description of a SAF document for error messages. */
    private fun describeUri(uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "selected file"
        val size = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (idx >= 0 && c.moveToFirst() && !c.isNull(idx)) c.getLong(idx) else null
            }
        }.getOrNull()
        return if (size != null) "\"$name\", ${size / (1024 * 1024)} MB" else "\"$name\""
    }

    companion object {
        const val MAX_FILE_BYTES: Long = 768L * 1024 * 1024
        const val MAX_TOTAL_BYTES: Long = 4L * 1024 * 1024 * 1024
    }
}
