package org.futo.inputmethod.latin.tapswipe

/**
 * Switches for the lab tools. Published builds are debug builds (assembleUnstableDebug), so
 * BuildConfig.DEBUG is true for users too and cannot gate anything private.
 */
object TapSwipeDebug {
    /**
     * Log typed words and readings to logcat. Off by default in every build; the lab turns it
     * on with `adb shell am broadcast -a org.futo.inputmethod.latin.tapswipe.SET_LOG --ez on true`.
     */
    @JvmField @Volatile var logText = false

    /**
     * The lab receivers accept a broadcast only from a sender with this permission. The adb shell
     * holds it; an ordinary app cannot get it.
     */
    const val SENDER_PERMISSION = "android.permission.DUMP"
}
