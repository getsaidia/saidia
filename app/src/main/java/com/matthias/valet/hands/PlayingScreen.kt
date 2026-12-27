// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Whether the screen shows a player playing: its own Pause control ("Pause video" in YouTube,
 * "Pause" in most music apps) says so; a Play or Resume control says it isn't. The second signal
 * beside Android's isMusicActive (Xiaomi tablet: YouTube played from step 2, the screen said "Pause video", and the
 * model tapped the player for 100 s more, then gave up).
 */
object PlayingScreen {

    private val PAUSE = Regex("^\\[\\d+] button \"(?:Pause|Pause video|Pause playback|Pause [^\"]{1,40})\"(?! \\([^)]*disabled)", RegexOption.MULTILINE)
    private val PLAY = Regex("^\\[\\d+] button \"(?:Play|Play video|Resume|Resume playback)\"(?! \\([^)]*disabled)", RegexOption.MULTILINE)

    /** True: a Pause control shows; false: only a Play one; null: the screen doesn't say. */
    fun of(screen: String?): Boolean? = when {
        screen == null -> null
        PAUSE.containsMatchIn(screen) -> true
        PLAY.containsMatchIn(screen) -> false
        else -> null
    }
}
