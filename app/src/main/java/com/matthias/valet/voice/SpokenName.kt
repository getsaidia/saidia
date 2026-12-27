// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

/**
 * Valet's name at the start of a request ("Hey Valet, turn on the flashlight"), as speech
 * recognisers write it. Both a Pixel's and a Samsung's heard "Hello Valet" as "Hello Valley".
 * The look-alikes count only after a greeting or before a comma, so
 * "Valley of the Kings documentary" keeps its first word.
 */
object SpokenName {
    private const val GREETING = "(?:hey|ok|okay|hello|hi)"
    private const val LOOK_ALIKE = "(?:valley|valerie|vallet)"

    /** A regex fragment for the leading name, comma and space; wrap it in (?:…)? where it may be missing. */
    const val LEAD = "(?:(?:$GREETING )?valet,?\\s+|$GREETING $LOOK_ALIKE,?\\s+|$LOOK_ALIKE,\\s+)"
}
