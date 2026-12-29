package nl.atlas.gallery

/** In-process instrumentation seam, absent from the release variant.
 * No intent, preference, broadcast, network or file can install it.
 */
internal object PicturesScanTestSeam {
    @Volatile var hook: (suspend (Long) -> Unit)? = null
}

internal suspend fun picturesScanTestBoundary(ticket: Long) {
    PicturesScanTestSeam.hook?.invoke(ticket)
}
