package com.nexus.gamehub.data.repo

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.nexus.gamehub.core.CoreStatus
import com.nexus.gamehub.data.db.GameDao
import com.nexus.gamehub.data.db.GameEntity
import com.nexus.gamehub.data.db.SaveStateDao
import com.nexus.gamehub.data.db.SaveStateEntity
import com.nexus.gamehub.data.scanner.RomScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.CRC32

class GameRepository(
    private val context: Context,
    private val gameDao: GameDao,
    private val saveStateDao: SaveStateDao,
) {
    val romsDir = File(context.filesDir, "roms").apply { mkdirs() }
    val coversDir = File(context.filesDir, "covers").apply { mkdirs() }
    val savesDir = File(context.filesDir, "saves").apply { mkdirs() }
    val screenshotsDir = File(context.filesDir, "screenshots").apply { mkdirs() }
    val biosDir = File(context.filesDir, "bios").apply { mkdirs() }

    data class ImportOutcome(
        val imported: GameEntity?,
        val duplicate: Boolean,
        val detection: RomScanner.ScanResult,
        val error: String? = null,
    )

    fun observeAll(): Flow<List<GameEntity>> = gameDao.observeAll()
    fun observeById(id: Long): Flow<GameEntity?> = gameDao.observeById(id)
    fun observeFavorites(): Flow<List<GameEntity>> = gameDao.observeFavorites()
    fun observeRecent(limit: Int = 10): Flow<List<GameEntity>> = gameDao.observeRecent(limit)
    fun observeSaveStates(gameId: Long): Flow<List<SaveStateEntity>> = saveStateDao.observeForGame(gameId)

    /**
     * Imports a content URI (SAF). Files stream straight to disk with an incremental CRC — only
     * the first 64 KB is held in memory for detection — so large Windows executables import fine.
     * ZIP archives are the exception: they are parsed in memory (bounded by [MAX_ZIP_BYTES]).
     */
    suspend fun importFromUri(uri: Uri): ImportOutcome = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(uri) ?: "unnamed_${System.currentTimeMillis()}"
        val failed = RomScanner.ScanResult("unknown", "UNSUPPORTED", "NONE", "", displayName, ByteArray(0))
        try {
            val resolver = context.contentResolver
            val size = querySize(uri)
            resolver.openInputStream(uri)
                ?: return@withContext ImportOutcome(null, false, failed, "Could not open the selected file.")

            // Read a small header for format detection (all magic bytes sit in the first 64 KB).
            val header = resolver.openInputStream(uri)!!.use { inp ->
                val buf = ByteArray(64 * 1024)
                var n = 0
                while (n < buf.size) {
                    val r = inp.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                }
                buf.copyOf(n)
            }

            // ZIPs need full parsing — handle them in memory (bounded).
            if (header.size >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) {
                if (size != null && size > MAX_ZIP_BYTES) {
                    return@withContext ImportOutcome(
                        null, false, failed,
                        "ZIP archive is ${size / (1024 * 1024)} MB (cap ${MAX_ZIP_BYTES / (1024 * 1024)} MB). " +
                            "Game ZIPs: extract and import the game file directly. " +
                            "A runtime pack (Nexus*Pack.zip) does NOT go here — use PC Compatibility -> Import pack (ZIP).",
                    )
                }
                val bytes = resolver.openInputStream(uri)!!.use { it.readBytes() }
                return@withContext importRomBytes(bytes, displayName)
            }

            val scan = RomScanner.scanHeader(header, displayName, size)
            if (scan.platformId == "unknown") {
                return@withContext ImportOutcome(null, false, scan, scan.message)
            }

            val platformDir = File(romsDir, scan.platformId).apply { mkdirs() }
            val dest = File(platformDir, RomScanner.sanitizeFileName(displayName))
            val crc = CRC32()
            var total = 0L
            var overCap = false
            resolver.openInputStream(uri)!!.use { inp ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val r = inp.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > MAX_IMPORT_BYTES) {
                            overCap = true
                            break
                        }
                        out.write(buf, 0, r)
                        crc.update(buf, 0, r)
                    }
                }
            }
            if (overCap) {
                dest.delete()
                return@withContext ImportOutcome(
                    null, false, scan,
                    "File exceeds the ${MAX_IMPORT_BYTES / (1024 * 1024)} MB import cap (${total / (1024 * 1024)} MB so far).",
                )
            }

            val duplicate = duplicateWithLiveFile(dest.name, total)
            if (duplicate) {
                dest.delete()
                return@withContext ImportOutcome(null, true, scan, "Duplicate of an already-imported file.")
            }

            val entity = GameEntity(
                title = RomScanner.titleFromFileName(displayName),
                platformId = scan.platformId,
                filePath = dest.absolutePath,
                fileName = dest.name,
                fileSize = total,
                crc32 = crc.value,
                coreStatus = scan.coreStatus,
                coverPath = null,
                addedAtMs = System.currentTimeMillis(),
            )
            val id = gameDao.insert(entity)
            ImportOutcome(entity.copy(id = id), false, scan, null)
        } catch (e: Exception) {
            ImportOutcome(null, false, failed, "Import failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    suspend fun importRomBytes(data: ByteArray, displayName: String): ImportOutcome = withContext(Dispatchers.IO) {
        val scan = RomScanner.scanBytes(data, displayName)
        if (scan.platformId == "unknown") {
            return@withContext ImportOutcome(null, false, scan, scan.message)
        }
        val duplicate = duplicateWithLiveFile(scan.effectiveName, scan.effectiveBytes.size.toLong())
        if (duplicate) return@withContext ImportOutcome(null, true, scan, "Duplicate of an already-imported file.")

        val platformDir = File(romsDir, scan.platformId).apply { mkdirs() }
        val dest = File(platformDir, RomScanner.sanitizeFileName(scan.effectiveName))
        dest.writeBytes(scan.effectiveBytes)

        val entity = GameEntity(
            title = RomScanner.titleFromFileName(scan.effectiveName),
            platformId = scan.platformId,
            filePath = dest.absolutePath,
            fileName = scan.effectiveName,
            fileSize = scan.effectiveBytes.size.toLong(),
            crc32 = crc32Of(scan.effectiveBytes),
            coreStatus = scan.coreStatus,
            coverPath = null,
            addedAtMs = System.currentTimeMillis(),
        )
        val id = gameDao.insert(entity)
        ImportOutcome(entity.copy(id = id), false, scan, null)
    }


    /**
     * Round-36 dedupe-with-repair: a DB row alone is NOT a duplicate — the backing
     * file must still exist with the recorded size (device 141715/141839: rows
     * survived while files/ was wiped, so re-imports were flagged "Duplicate" and
     * the library pointed at missing files). Live duplicate -> true. Every row
     * whose file is missing is deleted here (repair), so a fresh import proceeds.
     */
    private suspend fun duplicateWithLiveFile(fileName: String, size: Long): Boolean {
        val rows = gameDao.findDuplicates(fileName, size)
        if (rows.isEmpty()) return false
        var live = false
        for (row in rows) {
            val f = File(row.filePath)
            if (f.isFile && f.length() == row.fileSize) {
                live = true
            } else {
                gameDao.delete(row)
            }
        }
        return live
    }

    suspend fun getById(id: Long): GameEntity? = gameDao.getById(id)

    suspend fun delete(game: GameEntity) = withContext(Dispatchers.IO) {
        runCatching { File(game.filePath).delete() }
        game.coverPath?.let { runCatching { File(it).delete() } }
        saveStateDao.all().filter { it.gameId == game.id }.forEach {
            runCatching { File(it.filePath).delete() }
            it.screenshotPath?.let { p -> runCatching { File(p).delete() } }
        }
        gameDao.delete(game)
    }

    suspend fun setFavorite(id: Long, fav: Boolean) = gameDao.setFavorite(id, fav)
    suspend fun setNotes(id: Long, notes: String) = gameDao.setNotes(id, notes)
    suspend fun setCyclesOverride(id: Long, cycles: Int?) = gameDao.setCyclesOverride(id, cycles)

    suspend fun setTouchLayout(id: Long, layout: String) = gameDao.setTouchLayout(id, layout)

    suspend fun setCoverFromUri(id: Long, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
            val dest = File(coversDir, "cover_${id}_${System.currentTimeMillis()}.img")
            dest.writeBytes(bytes)
            gameDao.setCover(id, dest.absolutePath)
            dest.absolutePath
        }.getOrNull()
    }

    suspend fun recordSession(id: Long, deltaMs: Long) {
        if (deltaMs > 0) gameDao.recordSession(id, deltaMs, System.currentTimeMillis())
    }

    /** Saves a core state blob + screenshot for the given slot. */
    suspend fun writeSaveState(
        gameId: Long,
        slot: Int,
        state: ByteArray,
        screenshot: ByteArray?,
    ): SaveStateEntity = withContext(Dispatchers.IO) {
        val file = File(savesDir, "${gameId}_slot$slot.state")
        file.writeBytes(state)
        val shotPath = screenshot?.let {
            val shot = File(screenshotsDir, "${gameId}_slot$slot.png")
            shot.writeBytes(it)
            shot.absolutePath
        }
        val entity = SaveStateEntity(
            gameId = gameId,
            slot = slot,
            createdAtMs = System.currentTimeMillis(),
            screenshotPath = shotPath,
            filePath = file.absolutePath,
            stateSize = state.size.toLong(),
        )
        saveStateDao.upsert(entity)
        entity
    }

    suspend fun readSaveState(gameId: Long, slot: Int): ByteArray? = withContext(Dispatchers.IO) {
        val entity = saveStateDao.get(gameId, slot) ?: return@withContext null
        val file = File(entity.filePath)
        if (!file.exists()) return@withContext null
        runCatching { file.readBytes() }.getOrNull()
    }

    suspend fun deleteSaveState(entity: SaveStateEntity) = withContext(Dispatchers.IO) {
        runCatching { File(entity.filePath).delete() }
        entity.screenshotPath?.let { p -> runCatching { File(p).delete() } }
        saveStateDao.delete(entity)
    }

    /** Copies the Room database to a user-chosen URI (backup). */
    suspend fun exportBackup(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val dbFile = context.getDatabasePath("nexus_hub.db")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                dbFile.inputStream().use { it.copyTo(out) }
            } ?: return@runCatching false
            true
        }.getOrDefault(false)
    }

    suspend fun integrityCheck(): List<GameEntity> = withContext(Dispatchers.IO) {
        gameDao.all().filter { !File(it.filePath).exists() }
    }

    /** Persists a PNG screenshot for a game session. */
    suspend fun saveScreenshot(gameId: Long, bytes: ByteArray): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dest = File(screenshotsDir, "shot_${gameId}_${System.currentTimeMillis()}.png")
            dest.writeBytes(bytes)
            dest.absolutePath
        }.getOrNull()
    }

    fun importBios(uri: Uri): String? {
        return runCatching {
            val name = queryDisplayName(uri) ?: "bios_${System.currentTimeMillis()}.bin"
            val dest = File(biosDir, RomScanner.sanitizeFileName(name))
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { input.copyTo(it) }
            }
            dest.name
        }.getOrNull()
    }

    fun listBiosFiles(): List<File> = biosDir.listFiles()?.sortedBy { it.name } ?: emptyList()

    fun dirSizes(): Map<String, Long> = mapOf(
        "roms" to romsDir.walkBytes(),
        "covers" to coversDir.walkBytes(),
        "saves" to savesDir.walkBytes(),
        "screenshots" to screenshotsDir.walkBytes(),
    )

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        gameDao.clear()
        saveStateDao.clear()
        romsDir.deleteRecursively()
        savesDir.deleteRecursively()
        screenshotsDir.deleteRecursively()
        romsDir.mkdirs()
        savesDir.mkdirs()
        screenshotsDir.mkdirs()
    }

    private fun File.walkBytes(): Long =
        walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()

    private fun querySize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getLong(idx) else null
        }
    }.getOrNull()

    private fun crc32Of(data: ByteArray): Long {
        val crc = CRC32()
        crc.update(data)
        return crc.value
    }

    companion object {
        /** Streaming import cap for single files (large Windows executables must fit). */
        const val MAX_IMPORT_BYTES: Long = 512L * 1024 * 1024

        /** In-memory cap for ZIP archives (they are parsed fully in RAM). */
        const val MAX_ZIP_BYTES: Long = 128L * 1024 * 1024

        fun isPlayableNow(coreStatus: String): Boolean = coreStatus == CoreStatus.WORKING.name
    }
}
