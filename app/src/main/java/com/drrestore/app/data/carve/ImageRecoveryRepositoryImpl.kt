package com.drrestore.app.data.carve

import com.drrestore.app.domain.model.CarvedImageRef
import com.drrestore.app.domain.model.ImageCarveResult
import com.drrestore.app.domain.model.ImageEvidence
import com.drrestore.app.domain.repository.ImageRecoveryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runs the byte carver over the files the file scan selected and turns what it finds into domain rows.
 *
 * Two things matter here and both are about honesty rather than recall:
 *
 *  - a file is read only when its size is inside the limit, so a 2 GB video is skipped instead of
 *    being loaded into memory and killing the app mid-scan;
 *  - images are deduplicated by SHA-256 *across files*, because the same JPEG sitting in a trash bin
 *    and in a thumbnail cache is one recovered photo, not two.
 */
class ImageRecoveryRepositoryImpl(
    private val carver: ImageCarver = ImageCarver(),
    private val limits: CarveLimits = CarveLimits(),
    private val readBytes: (String) -> ByteArray? = { path ->
        val file = File(path)
        if (file.isFile) runCatching { file.readBytes() }.getOrNull() else null
    },
    private val lengthOf: (String) -> Long = { path ->
        runCatching { File(path).length() }.getOrDefault(-1L)
    },
) : ImageRecoveryRepository {

    override suspend fun carve(paths: List<String>): ImageCarveResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val images = LinkedHashMap<String, CarvedImageRef>()
        var scanned = 0
        var skipped = 0
        var bytesScanned = 0L
        var limitReached = false

        for (path in paths) {
            if (images.size >= limits.maxTotalImages) {
                limitReached = true
                break
            }
            val length = lengthOf(path)
            if (length > limits.maxFileBytes) {
                skipped++
                continue
            }
            val bytes = readBytes(path)
            if (bytes == null || bytes.isEmpty()) {
                skipped++
                continue
            }
            if (bytes.size > limits.maxFileBytes) {
                skipped++
                continue
            }
            scanned++
            bytesScanned += bytes.size
            for (image in carver.carve(bytes, path, limits)) {
                if (images.size >= limits.maxTotalImages) {
                    limitReached = true
                    break
                }
                images.putIfAbsent(image.sha256, image.toRef(path))
            }
        }

        ImageCarveResult(
            images = images.values.toList(),
            filesScanned = scanned,
            filesSkipped = skipped,
            bytesScanned = bytesScanned,
            limitReached = limitReached,
            durationMs = System.currentTimeMillis() - startedAt,
        )
    }

    private fun CarvedImage.toRef(path: String) = CarvedImageRef(
        sourcePath = path,
        evidence = when (kind) {
            CarvedImageKind.JPEG -> ImageEvidence.CARVED_JPEG
            CarvedImageKind.PNG -> ImageEvidence.CARVED_PNG
            CarvedImageKind.JPEG_THUMBNAIL -> ImageEvidence.EXIF_THUMBNAIL
        },
        offset = offset,
        lengthBytes = lengthBytes,
        width = width,
        height = height,
        sha256 = sha256,
    )
}
