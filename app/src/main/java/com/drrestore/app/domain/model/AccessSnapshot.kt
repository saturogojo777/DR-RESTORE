package com.drrestore.app.domain.model

/**
 * What the OS currently allows this app to see. Every probe run is stamped with one of
 * these so a report can never be read out of context (the whole point of Phase 1 Q1/Q2
 * is comparing runs made under different grants).
 */
data class AccessSnapshot(
    val sdkInt: Int,
    val isAllFilesAccess: Boolean,
    val isLegacyReadGranted: Boolean,
    val readImagesGranted: Boolean,
    val readVideoGranted: Boolean,
    val readAudioGranted: Boolean,
) {
    val hasAnyMediaRead: Boolean
        get() = readImagesGranted || readVideoGranted || readAudioGranted || isLegacyReadGranted

    fun summary(): String = buildString {
        append("sdk=").append(sdkInt)
        append(", all-files=").append(if (isAllFilesAccess) "granted" else "not granted")
        append(", READ_EXTERNAL_STORAGE=").append(if (isLegacyReadGranted) "granted" else "no")
        append(", READ_MEDIA_IMAGES=").append(if (readImagesGranted) "granted" else "no")
        append(", READ_MEDIA_VIDEO=").append(if (readVideoGranted) "granted" else "no")
        append(", READ_MEDIA_AUDIO=").append(if (readAudioGranted) "granted" else "no")
    }
}
