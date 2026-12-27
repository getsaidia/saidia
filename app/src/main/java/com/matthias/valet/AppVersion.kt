// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet

/** "0.1 · 8ff3d59": the version and the commit it was built from, for testers and the run logs. */
object AppVersion {
    val label: String get() = "${BuildConfig.VERSION_NAME} \u00b7 ${BuildConfig.GIT_COMMIT}"
}
