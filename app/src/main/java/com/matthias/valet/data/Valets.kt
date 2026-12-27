// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.matthias.valet.R

/** One of the characters a person can choose to appear as their valet. */
data class ValetCharacter(
    val id: String,          // stored in preferences; never change an existing id
    val label: String,       // read out by screen readers in the picker
    @DrawableRes val image: Int,
    /** The head, for marks under 48 dp, where the whole picture doesn't read. */
    val face: Face = Face.PERSON,
) {
    /** A square of the picture, in fractions of its width: [left] and [top] from its top-left corner. */
    data class Face(val left: Float, val top: Float, val size: Float) {
        companion object {
            /** Where the people's heads sit in the pictures (all drawn alike), with hair and chin: the 26 Dec redraw sits a little higher and larger. */
            val PERSON = Face(0.21f, 0.19f, 0.44f)
            /** The robot's head, in both poses. */
            val ROBOT = Face(0.21f, 0.33f, 0.36f)
        }
    }
}

/**
 * The "Choose your valet" set: a man and a woman from each of six backgrounds,
 * all in the same pose and uniform. Shown in this order in the picker.
 *
 * Valet never guesses which one fits a person, from a name, photo, account or
 * language. Only the person's own pick decides.
 */
object Valets {
    val all = listOf(
        ValetCharacter("black-woman", "Black woman", R.drawable.valet_black_woman),
        ValetCharacter("black-man", "Black man", R.drawable.valet_black_man),
        ValetCharacter("east-asian-woman", "East Asian woman", R.drawable.valet_east_asian_woman),
        ValetCharacter("east-asian-man", "East Asian man", R.drawable.valet_east_asian_man),
        ValetCharacter("south-asian-woman", "South Asian woman", R.drawable.valet_south_asian_woman),
        ValetCharacter("south-asian-man", "South Asian man", R.drawable.valet_south_asian_man),
        ValetCharacter("latina-woman", "Latina woman", R.drawable.valet_latina_woman),
        ValetCharacter("latino-man", "Latino man", R.drawable.valet_latino_man),
        ValetCharacter("middle-eastern-woman-hijab", "Middle Eastern woman (hijab)", R.drawable.valet_middle_eastern_woman_hijab),
        ValetCharacter("middle-eastern-man", "Middle Eastern man", R.drawable.valet_middle_eastern_man),
        ValetCharacter("white-woman", "White woman", R.drawable.valet_white_woman),
        ValetCharacter("white-man", "White man", R.drawable.valet_white_man),
    )

    /**
     * A friendly robot, with no race or gender. Shown before a person picks, and
     * offered as its own option above the grid, so people can choose it on purpose
     * or go back to it later. Not in [all], which is only the people.
     */
    val robot = ValetCharacter("robot", "Robot", R.drawable.valet_robot, ValetCharacter.Face.ROBOT)

    /** The robot waving: the welcome page and a "Done" ending, when the robot is the helper. Not a choice. */
    val robotWaving = ValetCharacter("robot", "Robot", R.drawable.valet_robot_wave, ValetCharacter.Face.ROBOT)

    fun byId(id: String?): ValetCharacter? = (all + robot).firstOrNull { it.id == id }
}

/**
 * Remembers which valet the person picked, on this phone only.
 * [chosen] is Compose state, so every screen showing the valet updates when it changes.
 * Until a pick is made it is null, and the screens show [Valets.robot] instead.
 * Choosing the robot on purpose stores it like any other pick.
 */
class ValetChoiceStore(context: Context) {
    private val prefs = context.getSharedPreferences("valet", Context.MODE_PRIVATE)

    var chosen: ValetCharacter? by mutableStateOf(Valets.byId(prefs.getString(KEY, null)))
        private set

    /** The person left the first-run picker without a pick: Home doesn't keep asking (Settings still has it). */
    var skipped: Boolean by mutableStateOf(prefs.getBoolean(KEY_SKIPPED, false))
        private set

    fun choose(valet: ValetCharacter) {
        chosen = valet
        prefs.edit().putString(KEY, valet.id).apply()
    }

    fun skip() {
        skipped = true
        prefs.edit().putBoolean(KEY_SKIPPED, true).apply()
    }

    private companion object {
        const val KEY = "chosen_valet"
        const val KEY_SKIPPED = "picker_skipped"
    }
}
