package dev.patrickgold.florisboard.app

/**
 * WHEN the updater looks, WHAT counts as newer, and WHEN it may install (TU1, 24.12.2026). Pure, so UpdateRuleTest can
 * run it without a phone; [AppUpdater] does the work.
 */
object UpdateRule {
    /** A keyboard comes up hundreds of times a day; GitHub allows 60 unsigned reads an hour per address. */
    const val EVERY_MS = 10 * 60 * 1000L

    /** The install closes the keyboard for a moment, so not while his finger is working. */
    const val QUIET_MS = 30 * 1000L

    /** A build whose install did not go through (he declined, Play Protect stopped it) is offered again after this. */
    const val RETRY_MS = 3 * 60 * 60 * 1000L

    /** The version code is 1000 + the build number (build-apk.yml, BUILD_NUMBER_OFFSET). */
    private const val OFFSET = 1000L
    private val TAG_SHAPE = Regex("build-(\\d+)")

    fun due(last: Long?, now: Long): Boolean = last == null || now - last >= EVERY_MS

    /** The version code of release [tag] when it is newer than [installed], else null. */
    fun newer(tag: String, installed: Long): Long? =
        TAG_SHAPE.matchEntire(tag)?.groupValues?.get(1)?.toLongOrNull()?.plus(OFFSET)?.takeIf { it > installed }

    fun quiet(lastTouch: Long, now: Long, working: Boolean): Boolean = !working && now - lastTouch >= QUIET_MS

    fun mayTry(build: Long, triedBuild: Long, triedAt: Long, now: Long): Boolean =
        build != triedBuild || now - triedAt >= RETRY_MS

    /** The number the release is named after. */
    fun shown(code: Long): Long = if (code > OFFSET) code - OFFSET else code
}
