// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet

import org.json.JSONArray
import org.json.JSONObject

/**
 * Whether two JSON values hold the same data, keys in any order (as org.json's similar(), which
 * the tests can't call: they compile against Android's copy of org.json, which lacks it).
 * Numbers compare by value, so 70 and 70.0 are the same.
 */
fun sameJson(a: Any?, b: Any?): Boolean = when {
    a is JSONObject && b is JSONObject -> a.length() == b.length() && a.keys().asSequence().all { b.has(it) && sameJson(a.get(it), b.get(it)) }
    a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { sameJson(a.get(it), b.get(it)) }
    a is Number && b is Number -> a.toDouble() == b.toDouble()
    else -> a == b
}
