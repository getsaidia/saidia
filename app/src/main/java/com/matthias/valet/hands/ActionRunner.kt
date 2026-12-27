// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.os.Bundle
import android.os.Handler
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import com.matthias.valet.people.PhoneCalls
import com.matthias.valet.people.PhoneSims

/**
 * Carries out one [Action] on the phone. Each action tries the clean way first
 * (asking the element to click, scroll or take text) and falls back to touching the
 * screen with a gesture, for apps whose elements don't respond to the clean way.
 *
 * Results are short, for the action history: "ok", "ok (by gesture)", or "failed: why".
 * Keep "ok" or "failed:" as the first word of every result, including what the after-action
 * checks add ("ok, now off", "failed: it's still on: …"): the desktop test tool, replay, the task
 * suite and the training export all go by it. Scroll and swipe checks are the one
 * exception: they report "no change …", which those tools also know.
 * Element numbers refer to [screen], the list the model was shown.
 */
class ActionRunner(private val service: AccessibilityService, private val handler: Handler,
                   /** Whether the script is still running: a call asked for after a wait (the permission question) isn't placed once the person stopped. */
                   private val active: () -> Boolean = { true },
                   /** When the person last touched something on screen (uptime ms): scroll_to_top waits for them. */
                   private val personInputAt: () -> Long = { 0L }) {

    /**
     * The app the last open_app launched, so the next read can wait until its window
     * is actually on screen instead of reading the home screen as it fades out.
     */
    var openedPackage: String? = null
        private set

    fun run(action: Action, screen: ScreenText?, done: (String) -> Unit) {
        openedPackage = null
        try {
            when (action) {
                is Action.Tap -> withElement(action.element, screen, done) { notAList(it, done) { tap(it, done) } }
                is Action.LongPress -> withElement(action.element, screen, done) { notAList(it, done) { longPress(it, done) } }
                is Action.Type -> withElement(action.element, screen, done) { type(it, action.text, screen, done) }
                is Action.Scroll -> scroll(action, screen, done)
                is Action.ScrollToTop -> scrollToTop(action, screen, done)
                is Action.Swipe -> swipe(action, screen, done)
                is Action.Submit -> submit(action, screen, done)
                is Action.SetValue -> withElement(action.element, screen, done) { setValue(it, action.percent, done) }
                is Action.OpenApp -> panelFirst(done) { openApp(action.name, action.fresh, action.strict) }
                is Action.CloseApp -> SystemPanel.closeThen(service, handler) { closeApp(action.name, done) }
                Action.Back -> done(global(AccessibilityService.GLOBAL_ACTION_BACK))
                Action.Home -> done(global(AccessibilityService.GLOBAL_ACTION_HOME))
                Action.OpenQuickSettings -> done(global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS))
                Action.OpenNotifications -> done(global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS))
                Action.Wait -> handler.postDelayed({ done("ok") }, WAIT_MS)
                Action.Done -> done("ok")
                is Action.AskUser -> done("failed: ask_user needs the agent loop (stage 2)")
                // Matched and turned into a tap (or scrolls) by the service before it gets here.
                is Action.FindAndTap -> done("failed: find_and_tap is run by Saidia's service")
                is Action.SendMessage -> done("failed: send_message is run by Saidia's service")
                is Action.Torch -> done(torch(action.on))
                is Action.SetTimer -> done(startIntent(
                    Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, action.seconds)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        .apply { action.label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) } },
                    "no clock app takes timers", waitForApp = false))
                is Action.SetAlarm -> done(startIntent(
                    Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, action.hour)
                        .putExtra(AlarmClock.EXTRA_MINUTES, action.minute)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                        .apply { action.label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) } },
                    "no clock app takes alarms", waitForApp = false))
                // The show ones open the Clock app; stop and snooze are checked by ear ([stopRinging]).
                is Action.Clock -> if (action.kind.shows) panelFirst(done) { startIntent(Intent(clockIntent(action.kind)), "your Clock app can't do that") }
                    else stopRinging(action.kind, done)
                is Action.WebSearch -> panelFirst(done) { startIntent(Intent(Intent.ACTION_WEB_SEARCH)
                    .putExtra(android.app.SearchManager.QUERY, action.query), "no app on this phone searches the web") }
                is Action.Directions -> panelFirst(done) { startIntent(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(action.place))),
                    "no maps app on this phone") }
                is Action.Volume -> done(volume(action))
                is Action.AddEvent -> panelFirst(done) { startIntent(eventIntent(action), "no calendar app takes new events") }
                // A fresh Settings task: else Android brings back Settings as it was left, and a
                // sub-page left open (Wi-Fi > Network acceleration) stayed in front, called done
                // (a Xiaomi tablet).
                is Action.OpenSettingsPage -> panelFirst(done) { startIntent(
                    Intent(Shortcuts.PAGES.getValue(action.page)).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK),
                    "this phone has no ${action.page} settings page") }
                is Action.Dial -> panelFirst(done) { startIntent(
                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(action.number))), "no dialler app") }
                is Action.Call -> SystemPanel.closeThen(service, handler) { call(action, done) }
                is Action.WhatsAppCall -> panelFirst(done) { whatsAppCall(action) }
                is Action.WhatsAppChat -> panelFirst(done) { whatsAppChat(action) }
                // "sms_body" is what messages apps read; EXTRA_TEXT too, for those that read only it.
                is Action.Sms -> panelFirst(done) { startIntent(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(action.number)))
                    .putExtra("sms_body", action.text).putExtra(Intent.EXTRA_TEXT, action.text), NO_MESSAGES_APP) }
                is Action.SearchYouTube -> panelFirst(done) { searchYouTube(action.query) }
                is Action.PlayFromSearch -> panelFirst(done) { playFromSearch(action.query, action.pkg) }
            }
        } catch (e: RuntimeException) {
            done("failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // ----- elements -----

    private fun withElement(number: Int, screen: ScreenText?, done: (String) -> Unit, block: (ScreenElement) -> Unit) {
        val element = screen?.element(number)
        when {
            element == null -> done("failed: there is no element [$number] on this screen")
            !element.node.enabled -> done("failed: [$number] is disabled")
            else -> block(element)
        }
    }

    /**
     * Refuses to tap or long-press a whole list: Valet would touch whatever happens to be
     * in its middle, which could flip a switch or open something. Seen with Qwen, which
     * tapped the Display & brightness list after reaching the page.
     */
    private fun notAList(element: ScreenElement, done: (String) -> Unit, block: () -> Unit) {
        if (element.kind == "list" || element.kind == "carousel") {
            done("failed: [${element.number}] is a ${element.kind}; tap an item in it, or scroll it")
        } else {
            block()
        }
    }

    /** The live Android node behind an element, or null if it has left the screen since it was read. */
    private fun liveNode(element: ScreenElement): AccessibilityNodeInfo? =
        (element.node.source as? AccessibilityNodeInfo)?.takeIf { it.refresh() }

    /**
     * Whether the node takes this action: flagged for it, or listing it among its actions.
     * Compose elements and some tiles only list it; asking them directly is quicker and
     * surer than touching their centre, which hits whatever is on top there.
     */
    private fun offers(node: AccessibilityNodeInfo, action: AccessibilityAction): Boolean = when (action) {
        AccessibilityAction.ACTION_CLICK -> node.isClickable
        AccessibilityAction.ACTION_LONG_CLICK -> node.isLongClickable
        else -> false
    } || node.actionList.any { it.id == action.id }

    private fun tap(element: ScreenElement, done: (String) -> Unit) {
        // If it's gone, the screen has changed since it was read: touching its old spot could hit something else.
        val node = liveNode(element) ?: return done("failed: [${element.number}] is no longer on screen")
        if (offers(node, AccessibilityAction.ACTION_CLICK) && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            done("ok")
        } else {
            // Not clickable itself (like plain text), or it refused the click: touch its centre.
            gesture(press(element.box.centerX, element.box.centerY, TAP_MS), done)
        }
    }

    /** Touches a switch with a finger-like tap, for switches that accept the click and ignore it. */
    fun tapByGesture(element: ScreenElement, done: (String) -> Unit) {
        val (x, y) = SwitchCheck.touchPoint(element)
        gesture(press(x, y, TAP_MS), done)
    }

    private fun longPress(element: ScreenElement, done: (String) -> Unit) {
        val node = liveNode(element) ?: return done("failed: [${element.number}] is no longer on screen")
        if (offers(node, AccessibilityAction.ACTION_LONG_CLICK) && node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
            done("ok")
        } else {
            gesture(press(element.box.centerX, element.box.centerY, LONG_PRESS_MS), done)
        }
    }

    /**
     * Replaces the field's text, then reads the field back to check it took. If the element
     * isn't a text field, taps it and types into whatever field gets focus. Never types into
     * a password field.
     */
    private fun type(element: ScreenElement, text: String, screen: ScreenText?, done: (String) -> Unit) {
        val node = liveNode(element) ?: return done("failed: [${element.number}] is no longer on screen")
        val field = if (node.isEditable) node else findEditable(node)
        if (field != null) {
            if (field.isPassword) return done(TypeCheck.PASSWORD)
            if (isPicker(field)) return typePicker(field, text, "ok", done)
            return if (setText(field, text)) verifyText(field, text, "ok", done) else done("failed: the field didn't accept the text")
        }
        if (!Hints.tapsToType(element)) return done(Hints.notATextField(element, screen))
        tap(element) { tapped ->
            if (!tapped.startsWith("ok")) return@tap done(Hints.notATextField(element, screen))
            handler.postDelayed({
                val focused = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                when {
                    focused == null || !focused.isEditable -> done(Hints.notATextField(element, screen))
                    focused.isPassword -> done(TypeCheck.PASSWORD)
                    setText(focused, text) -> verifyText(focused, text, "ok (tapped, then typed)", done)
                    else -> done("failed: the field didn't accept the text")
                }
            }, FOCUS_WAIT_MS)
        }
    }

    /**
     * Reads the field back. Some fields update a moment later (Compose), so a field that
     * doesn't show the text yet is read once more after a short pause before deciding.
     */
    private fun verifyText(field: AccessibilityNodeInfo, text: String, prefix: String, done: (String) -> Unit) {
        if (isPicker(field)) return typePicker(field, text, prefix, done)
        fun check() = if (field.refresh()) {
            TypeCheck.result(text, field.text?.toString(), field.isShowingHintText, prefix)
        } else {
            prefix // the field went away (the app moved on): nothing to compare
        }
        val first = check()
        if (first == prefix) return done(first)
        handler.postDelayed({ done(check()) }, TEXT_RECHECK_MS)
    }

    private fun isPicker(field: AccessibilityNodeInfo) =
        PickerInput.isPickerInput(field.parent?.className?.toString(), field.viewIdResourceName)

    /**
     * A number picker's box ([PickerInput]). Setting its text isn't enough: the picker takes the
     * number only once the box is committed. So, as a person would: the box is tapped for the
     * keyboard (unless it has it), the number typed, then Done pressed (else the box loses focus).
     * If the wheel doesn't show the number then, Valet steps the wheel one at a time until it does.
     * The value is read from the numbers beside the wheel, never only from the box (One UI's goes stale).
     */
    private fun typePicker(field: AccessibilityNodeInfo, text: String, prefix: String, done: (String) -> Unit) {
        val target = PickerInput.number(text) ?: return done(PickerInput.DIDNT_TAKE)
        val unit = PickerInput.unit(field.text?.toString())
        field.parent?.let { com.matthias.valet.Logs.content("Valet") { "Number picker: ${describePicker(it, field)}" } }
        field.refresh()
        if (field.isFocused && keyboardShowing()) return typeInto(field, field, unit, text, target, prefix, done)
        // Tapped before typing: on a Samsung A10s (One UI 3.1) a tap swaps in a box for typing,
        // with the keyboard, and text plus Done there set the timer in about 3 s; a tap after
        // the text was set did nothing.
        field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        awaitTypingBox(unit, 0) { box -> typeInto(box ?: field.also { it.refresh() }, field, unit, text, target, prefix, done) }
    }

    private fun keyboardShowing() =
        service.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    /** After the tap: the editable box with the keyboard, for the same unit ("Minute"), checked every [FOCUS_WAIT_MS] up to 4 times. */
    private fun awaitTypingBox(unit: String, tries: Int, then: (AccessibilityNodeInfo?) -> Unit) {
        handler.postDelayed({
            val box = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?.takeIf { it.isEditable && PickerInput.unit(it.text?.toString()) == unit }
            when {
                box != null -> then(box)
                tries < 3 -> awaitTypingBox(unit, tries + 1, then)
                else -> { com.matthias.valet.Logs.status("Valet", "Number picker: the tap didn't give it the keyboard"); then(null) }
            }
        }, FOCUS_WAIT_MS)
    }

    /** Types into [box], commits it, then reads the wheel; steps it if the number didn't take. */
    private fun typeInto(box: AccessibilityNodeInfo, field: AccessibilityNodeInfo, unit: String, text: String, target: Int,
                         prefix: String, done: (String) -> Unit) {
        setText(box, text)
        val enter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) AccessibilityAction.ACTION_IME_ENTER else null
        box.refresh()
        val committed = (enter != null && offers(box, enter) && box.performAction(enter.id)) ||
            box.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
        fun read(tries: Int) {
            handler.postDelayed({
                // The app may have swapped the boxes again (typing box out, wheel back): find it afresh.
                val now = currentPicker(box, field, unit)?.let { (wheel, b) -> pickerValue(wheel, b) }
                if (now == null && tries < 3) return@postDelayed read(tries + 1)
                com.matthias.valet.Logs.content("Valet") { "Number picker: typed $target, ${if (committed) "committed" else "couldn't commit"}; the wheel shows $now" }
                val wheel = currentPicker(box, field, unit)
                when {
                    now == target -> done(prefix)
                    wheel == null -> done(PickerInput.DIDNT_TAKE)
                    else -> stepPicker(wheel.first, wheel.second, target, 0, now, 0, done)
                }
            }, TEXT_RECHECK_MS)
        }
        read(0)
    }

    /**
     * The picker as it is on screen now (its wheel, its box): the box typed into or the one named,
     * if it still shows a number; else, as an app may swap the boxes (One UI's typing box isn't the
     * wheel's), the box on screen for the same [unit] ("Minute"). Without a unit, no search: it could
     * find another picker.
     */
    private fun currentPicker(box: AccessibilityNodeInfo, field: AccessibilityNodeInfo, unit: String): Pair<AccessibilityNodeInfo, AccessibilityNodeInfo>? {
        fun shows(n: AccessibilityNodeInfo) = n.refresh() && n.isVisibleToUser && n.parent?.let { pickerValue(it, n) } != null
        listOf(box, field).firstOrNull(::shows)?.let { n -> n.parent?.let { return it to n } }
        if (unit.isBlank()) return null
        val root = service.rootInActiveWindow ?: return null
        val again = findNode(root) { it.isEditable && it.isVisibleToUser && PickerInput.unit(it.text?.toString()) == unit } ?: return null
        return again.parent?.let { it to again }
    }

    private fun findNode(n: AccessibilityNodeInfo, depth: Int = 0, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (match(n)) return n
        if (depth > 40) return null
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> findNode(c, depth + 1, match)?.let { return it } }
        return null
    }

    /** One step of the wheel towards [target]; [stuck]: steps in a row that changed nothing. */
    private fun stepPicker(picker: AccessibilityNodeInfo, field: AccessibilityNodeInfo, target: Int, steps: Int,
                           now: Int?, stuck: Int, done: (String) -> Unit) {
        if (now == target) {
            com.matthias.valet.Logs.content("Valet") { "Number picker: the wheel shows $target after $steps steps" }
            return done("ok")
        }
        if (now == null || steps >= PickerInput.MAX_STEPS || stuck >= 3) {
            com.matthias.valet.Logs.content("Valet") { "Number picker: gave up at $now after $steps steps" }
            return done(PickerInput.DIDNT_TAKE)
        }
        val up = target > now
        val scroll = if (up) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        picker.refresh()
        val moved = picker.performAction(scroll) || neighbour(picker, field, below = up)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        if (!moved) return done(PickerInput.DIDNT_TAKE)
        handler.postDelayed({
            picker.refresh()
            val after = pickerValue(picker, field)
            stepPicker(picker, field, target, steps + 1, after, if (after == now) stuck + 1 else 0, done)
        }, PICKER_STEP_MS)
    }

    /** The picker's children other than its box: the numbers shown above ([below] false) and below it. */
    private fun neighbour(picker: AccessibilityNodeInfo, field: AccessibilityNodeInfo, below: Boolean): AccessibilityNodeInfo? {
        val kids = (0 until picker.childCount).mapNotNull { picker.getChild(it) }
        val at = kids.indexOfFirst { it == field }.takeIf { it >= 0 } ?: return null
        val side = if (below) kids.drop(at + 1) else kids.take(at).reversed()
        return side.firstOrNull { PickerInput.number(nodeLabel(it)) != null }
    }

    private fun nodeLabel(n: AccessibilityNodeInfo) = n.text?.toString()?.takeIf { it.isNotBlank() } ?: n.contentDescription?.toString()

    private fun pickerValue(picker: AccessibilityNodeInfo, field: AccessibilityNodeInfo): Int? {
        field.refresh()
        return PickerInput.value(neighbour(picker, field, below = false)?.let { PickerInput.number(nodeLabel(it)) },
            neighbour(picker, field, below = true)?.let { PickerInput.number(nodeLabel(it)) }, PickerInput.number(field.text?.toString()))
    }

    /** For the log (debug builds): the picker's children and what each offers. A clock's numbers only. */
    private fun describePicker(picker: AccessibilityNodeInfo, field: AccessibilityNodeInfo): String =
        "${picker.className} offers ${picker.actionList.joinToString { it.id.toString() }}; children: " +
            (0 until picker.childCount).mapNotNull { picker.getChild(it) }.joinToString(" | ") { c ->
                "${c.className?.toString()?.substringAfterLast('.')} \"${nodeLabel(c)}\"" + (if (c == field) " (box)" else "") +
                    " [${c.actionList.joinToString { it.id.toString() }}]"
            }

    /**
     * Presses the keyboard's enter key (Search, Go, Send…) on a text field: the one named,
     * or else the one with the keyboard. Only through Android's IME-enter action (Android 11
     * and later): guessing where the key is on a keyboard could press something else.
     */
    private fun submit(action: Action.Submit, screen: ScreenText?, done: (String) -> Unit) {
        val field = if (action.element != null) {
            val element = screen?.element(action.element) ?: return done("failed: there is no element [${action.element}] on this screen")
            val node = liveNode(element) ?: return done("failed: [${element.number}] is no longer on screen")
            (if (node.isEditable) node else findEditable(node)) ?: return done(Hints.notATextField(element, screen))
        } else {
            service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
                ?: return done("failed: no text field has the keyboard: type into one first; ${Hints.textFields(screen)}")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return done("failed: submit needs Android 11 or later")
        val enter = AccessibilityAction.ACTION_IME_ENTER
        if (!offers(field, enter)) return done("failed: this field has no enter key action: tap the app's own button instead")
        done(if (field.performAction(enter.id)) "ok" else "failed: the field refused the enter key")
    }

    /**
     * Sets a slider to [percent] of its range with a finger drag from where it is now to
     * where it should be, then reads the value back. Only if the drag moved nothing does
     * it try Android's set-progress action.
     *
     * Why a drag from the current value: some sliders follow the finger's movement, not its
     * position (the Xiaomi Control Centre brightness slider moved by the distance dragged,
     * and ignored taps altogether), while others jump to where the finger is (the Pixel's).
     * Starting at the current value and ending at the target lands right on both.
     *
     * Why not set-progress first: it can lie. On the Xiaomi tablet it moved that slider's
     * number to 20% while the brightness itself never changed.
     */
    private fun setValue(element: ScreenElement, percent: Int, done: (String) -> Unit) {
        val node = liveNode(element) ?: return done("failed: [${element.number}] is no longer on screen")
        val before = node.rangeInfo ?: return done("failed: [${element.number}] is not a slider")
        fun position(r: AccessibilityNodeInfo.RangeInfo) =
            Range(r.current, r.min, r.max, r.type == AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT).position
        fun afterAWhile(then: (AccessibilityNodeInfo.RangeInfo?) -> Unit) =
            handler.postDelayed({ then(node.takeIf { it.refresh() }?.rangeInfo) }, VALUE_READ_MS)
        fun report(prefix: String, now: AccessibilityNodeInfo.RangeInfo?) =
            done(if (now == null) prefix else "$prefix, now at ${position(now)}%")

        val from = position(before)
        if (from == percent) return done("ok, already at $percent%")
        gesture(slide(element.box, from, percent)) { dragged ->
            if (!dragged.startsWith("ok")) return@gesture done(dragged)
            afterAWhile { now ->
                val moved = now != null && now.current != before.current
                if (moved || !offers(node, AccessibilityAction.ACTION_SET_PROGRESS)) return@afterAWhile report(dragged, now)
                // The drag didn't move it: ask the slider directly, and say it may not have taken.
                val target = if (before.type == AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT) {
                    percent.toFloat()
                } else {
                    before.min + (before.max - before.min) * percent / 100f
                }
                val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, target) }
                if (!node.performAction(AccessibilityAction.ACTION_SET_PROGRESS.id, args)) return@afterAWhile report(dragged, now)
                afterAWhile { report("ok (set directly; check it took effect)", it) }
            }
        }
    }

    /** A drag along a slider from [from]% to [to]%: left to right if it's wide, bottom to top if it's tall. */
    private fun slide(box: Box, from: Int, to: Int): GestureDescription {
        fun point(p: Int): Pair<Float, Float> {
            val (x, y) = if (box.width >= box.height) {
                box.left + box.width * p / 100 to box.centerY
            } else {
                box.centerX to box.bottom - box.height * p / 100
            }
            return x.coerceIn(box.left + 1, box.right - 1).toFloat() to y.coerceIn(box.top + 1, box.bottom - 1).toFloat()
        }
        val (x1, y1) = point(from)
        val (x2, y2) = point(to)
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        return GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, DRAG_MS)).build()
    }

    private fun setText(field: AccessibilityNodeInfo, text: String): Boolean {
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (child.isEditable) return child
            findEditable(child)?.let { return it }
        }
        return null
    }

    // ----- scrolling -----

    private fun scroll(action: Action.Scroll, screen: ScreenText?, done: (String) -> Unit) {
        val target = if (action.element != null) {
            screen?.element(action.element) ?: return done("failed: there is no element [${action.element}] on this screen")
        } else {
            // No element given: the biggest scrollable thing on screen, usually the main list.
            screen?.elements?.filter { it.node.scrollable }?.maxByOrNull { it.box.width.toLong() * it.box.height }
        }
        if (target == null) {
            // In a system panel, a drag doesn't scroll anything: it closes the panel (a Pixel's
            // notification shade with a few notifications, phase 5's first pass), and the
            // model loses what it opened the panel to read. A long shade has a scrollable list.
            if (screen?.inSystemPanel == true) return done("failed: ${Hints.NOTHING_SCROLLS_IN_PANEL}")
            // Nothing reports as scrollable: drag across the middle of the screen instead.
            return gesture(drag(screenBox(), action.direction), done)
        }
        if (action.element != null && !target.node.scrollable) {
            return done("failed: [${action.element}] can't scroll; ${Hints.lists(screen)}")
        }
        if (!MoveCheck.canMove(target.node.scrollActions, action.direction)) {
            // The list says it can't go this way: it's at the end. Dragging anyway can pull
            // what's around it instead, e.g. close Xiaomi's Control Centre.
            return done(MoveCheck.endOfList(action.direction))
        }
        val node = liveNode(target) ?: return done("failed: [${target.number}] is no longer on screen")
        if (node.performAction(scrollActionFor(target, action.direction).id)) {
            done("ok")
        } else {
            gesture(drag(target.box, action.direction), done)
        }
    }

    /** Back to the very top of the list, confirmed ([ScrollTop]); one look at a time on [handler]. */
    private fun scrollToTop(action: Action.ScrollToTop, screen: ScreenText?, done: (String) -> Unit) {
        val target = if (action.element != null) {
            screen?.element(action.element) ?: return done("failed: there is no element [${action.element}] on this screen")
        } else {
            screen?.elements?.filter { it.node.scrollable }?.maxByOrNull { it.box.width.toLong() * it.box.height }
        } ?: return done(ScrollTop.NOT_CONFIRMED)
        val node = liveNode(target) ?: return done("failed: [${target.number}] is no longer on screen")
        val run = ScrollTop()
        var touchSeen = personInputAt()
        val look = object : Runnable {
            override fun run() {
                if (!active()) return done("failed: stopped")
                if (!node.refresh()) return done(ScrollTop.NOT_CONFIRMED) // the list went away
                val touched = personInputAt() > touchSeen
                touchSeen = personInputAt()
                val back = node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ||
                    it.id == AccessibilityAction.ACTION_SCROLL_UP.id }
                when (val next = run.next(back, firstRow(node), touched)) {
                    ScrollTop.Next.Scroll -> {
                        if (!node.performAction(scrollActionFor(target, Direction.Up).id)) gesture(drag(target.box, Direction.Up)) {}
                        handler.postDelayed(this, ScrollTop.SETTLE_MS)
                    }
                    ScrollTop.Next.Drag -> gesture(drag(target.box, Direction.Up)) { handler.postDelayed(this, ScrollTop.SETTLE_MS) }
                    is ScrollTop.Next.Look -> handler.postDelayed(this, next.ms)
                    is ScrollTop.Next.Done -> done(next.result)
                }
            }
        }
        look.run()
    }

    /** The text of the list's first row on screen, to see it stop changing; null if none can be read. */
    private fun firstRow(list: AccessibilityNodeInfo): String? {
        for (i in 0 until list.childCount) {
            val child = list.getChild(i) ?: continue
            if (!child.isVisibleToUser) continue
            val text = StringBuilder()
            fun gather(n: AccessibilityNodeInfo, depth: Int) {
                if (text.length > 200 || depth > 5) return
                n.text?.let { text.append(it).append(' ') }
                n.contentDescription?.let { text.append(it).append(' ') }
                for (j in 0 until n.childCount) n.getChild(j)?.let { gather(it, depth + 1) }
            }
            gather(child, 0)
            if (text.isNotBlank()) return text.toString().trim()
        }
        return null
    }

    /**
     * Scrolls by dragging a finger across the list, skipping the clean way. Used when an
     * app said yes to a scroll but nothing moved: seen in Xiaomi's Settings, whose menu
     * sometimes accepts "scroll forward" and stays put.
     */
    fun scrollByGesture(action: Action.Scroll, screen: ScreenText?, done: (String) -> Unit) {
        val target = action.element?.let { screen?.element(it) }
            ?: screen?.elements?.filter { it.node.scrollable }?.maxByOrNull { it.box.width.toLong() * it.box.height }
        gesture(drag(target?.box ?: screenBox(), action.direction), done)
    }

    /** The exact direction if the element offers it, otherwise forward or backward. */
    private fun scrollActionFor(target: ScreenElement, direction: Direction): AccessibilityAction {
        val offered = target.node.scrollActions
        val exact = when (direction) {
            Direction.Up -> AccessibilityAction.ACTION_SCROLL_UP to "up"
            Direction.Down -> AccessibilityAction.ACTION_SCROLL_DOWN to "down"
            Direction.Left -> AccessibilityAction.ACTION_SCROLL_LEFT to "left"
            Direction.Right -> AccessibilityAction.ACTION_SCROLL_RIGHT to "right"
        }
        if (exact.second in offered) return exact.first
        return when (direction) {
            Direction.Down, Direction.Right -> AccessibilityAction.ACTION_SCROLL_FORWARD
            Direction.Up, Direction.Left -> AccessibilityAction.ACTION_SCROLL_BACKWARD
        }
    }

    // ----- gestures -----

    /**
     * Without an element, drags across the middle of the screen. With one, drags inside it:
     * the middle of the screen isn't always the right place, e.g. Xiaomi's Control Centre
     * sits on the right, and a drag in the middle moves the panel instead of its tiles.
     */
    private fun swipe(action: Action.Swipe, screen: ScreenText?, done: (String) -> Unit) {
        val area = if (action.element != null) {
            screen?.element(action.element)?.box ?: return done("failed: there is no element [${action.element}] on this screen")
        } else {
            screenBox()
        }
        // A swipe names the way the finger moves; a scroll names the way the content goes.
        val asScroll = when (action.direction) {
            Direction.Up -> Direction.Down
            Direction.Down -> Direction.Up
            Direction.Left -> Direction.Right
            Direction.Right -> Direction.Left
        }
        gesture(drag(area, asScroll), done)
    }

    private fun press(x: Int, y: Int, durationMs: Long): GestureDescription {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build()
    }

    /**
     * A finger drag inside [box] that scrolls the content in [direction]:
     * to see what's further down, the finger moves up.
     */
    private fun drag(box: Box, direction: Direction): GestureDescription {
        val (x1, y1, x2, y2) = when (direction) {
            Direction.Down -> listOf(box.centerX, at(box.top, box.height, 0.75), box.centerX, at(box.top, box.height, 0.25))
            Direction.Up -> listOf(box.centerX, at(box.top, box.height, 0.25), box.centerX, at(box.top, box.height, 0.75))
            Direction.Right -> listOf(at(box.left, box.width, 0.8), box.centerY, at(box.left, box.width, 0.2), box.centerY)
            Direction.Left -> listOf(at(box.left, box.width, 0.2), box.centerY, at(box.left, box.width, 0.8), box.centerY)
        }
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        return GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, DRAG_MS)).build()
    }

    private fun at(start: Int, length: Int, fraction: Double) = start + (length * fraction).toInt()

    /**
     * Told before each gesture (true) and after it (false), so Valet's bubble can let touches
     * through: Android delivers a gesture to whatever window is on top at that spot. Returns
     * true when it changed something, and the gesture then waits [PASS_THROUGH_MS] for the
     * window change to reach the input system.
     */
    var onGesture: ((Boolean) -> Boolean)? = null

    private fun gesture(g: GestureDescription, done: (String) -> Unit) {
        val finish = { result: String ->
            onGesture?.invoke(false)
            done(result)
        }
        val send = {
            val sent = service.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) = finish("ok (by gesture)")
                override fun onCancelled(gestureDescription: GestureDescription?) = finish("failed: the gesture was interrupted")
            }, handler)
            if (!sent) finish("failed: Android refused the gesture")
        }
        if (onGesture?.invoke(true) == true) handler.postDelayed({ send() }, PASS_THROUGH_MS) else send()
    }

    private fun screenBox() = TreeCapture.screenBox(service)

    // ----- system -----

    private fun global(action: Int) = if (service.performGlobalAction(action)) "ok" else "failed: Android refused it"

    /**
     * Opens an app by the name on its icon. Exact match first, then names that start
     * with it, then names that contain it, so "whatsapp" finds "WhatsApp".
     */
    /**
     * The home screen's apps with their names. Loading every name took about 360 ms on the
     * tablet, on every open_app, so the list is kept and only loaded again when a name isn't
     * found or an app has gone (installed or removed since).
     */
    private var launcherApps: List<Pair<String, android.content.pm.ActivityInfo>>? = null

    private fun loadLauncherApps(): List<Pair<String, android.content.pm.ActivityInfo>> {
        val pm = service.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
            .map { it.loadLabel(pm).toString() to it.activityInfo }
            .also { launcherApps = it }
    }

    // A package name (com.google.android.youtube) works too: a model may copy one ([AppMatch]).
    /** The package open_app would launch for [name], or null if there's no such app. */
    fun packageFor(name: String, strict: Boolean = false): String? =
        (launcherApps?.let { findApp(it, name.trim(), strict) } ?: findApp(loadLauncherApps(), name.trim(), strict))?.second?.packageName

    private fun findApp(apps: List<Pair<String, android.content.pm.ActivityInfo>>, wanted: String, strict: Boolean = false) =
        AppMatch.pick(apps.map { it.first }, apps.map { it.second.packageName }, wanted, strict)?.let { apps[it] }

    /**
     * Starts an app or one of its screens once the notification shade or Quick Settings is out of
     * the way: an app started under the panel starts behind it ([SystemPanel]).
     */
    private fun panelFirst(done: (String) -> Unit, start: () -> String) =
        SystemPanel.closeThen(service, handler) { done(runCatching(start).getOrElse { "failed: ${it.javaClass.simpleName}: ${it.message}" }) }

    /**
     * Stops or snoozes what's ringing, and says "ok" only once no alarm sound plays: the Xiaomi
     * tablet's Clock took DISMISS_ALARM and SNOOZE_ALARM and kept ringing. First
     * AlarmClock's intent, then the ringing notification's own Stop or Snooze button. Nothing
     * ringing, or still ringing: "failed", and the model takes the request from there, as before
     * (a running timer, or an alarm to come, with its card).
     */
    private fun stopRinging(kind: ClockKind, done: (String) -> Unit) {
        if (!alarmSounding()) return done("failed: nothing is ringing")
        val sent = startIntent(Intent(clockIntent(kind)), "your Clock app can't do that", waitForApp = false)
        fun byNotification() {
            val button = if (kind == ClockKind.SNOOZE_ALARM) SNOOZE_BUTTON else STOP_BUTTON
            val clock = runCatching { Intent(AlarmClock.ACTION_SET_ALARM).resolveActivity(service.packageManager)?.packageName }.getOrNull()
            if (ValetNotificationListener.instance?.pressAlarmButton(button, clock) != true) {
                return done(if (sent.startsWith("failed")) "$sent; no Stop button found" else "failed: your Clock didn't stop it, and no Stop button was found")
            }
            handler.postDelayed({ done(if (alarmSounding()) "failed: it's still ringing" else "ok (from its notification)") }, RING_CHECK_MS)
        }
        if (sent.startsWith("failed")) return byNotification()
        handler.postDelayed({ if (alarmSounding()) byNotification() else done("ok") }, RING_CHECK_MS)
    }

    /** Whether an alarm or timer sound is playing (Android's own list of what plays; no permission). */
    private fun alarmSounding(): Boolean = runCatching {
        service.getSystemService(android.media.AudioManager::class.java)?.activePlaybackConfigurations
            ?.any { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_ALARM } == true
    }.getOrDefault(false)

    /**
     * The media volume up, down, muted or set, read back after: Android 17
     * ignores a change from an app it doesn't count as in use, and the read-back is how Saidia
     * notices ("failed", and the model goes on). "ok (now 60%)" says where it ended.
     */
    private fun volume(v: Action.Volume): String {
        val am = service.getSystemService(android.media.AudioManager::class.java) ?: return "failed: no volume control"
        val s = android.media.AudioManager.STREAM_MUSIC
        val min = if (Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(s) else 0
        val max = am.getStreamMaxVolume(s)
        val before = am.getStreamVolume(s)
        val mutedBefore = am.isStreamMute(s)
        val show = android.media.AudioManager.FLAG_SHOW_UI
        try {
            when (v.op) {
                "up" -> am.adjustStreamVolume(s, android.media.AudioManager.ADJUST_RAISE, show)
                "down" -> am.adjustStreamVolume(s, android.media.AudioManager.ADJUST_LOWER, show)
                "mute" -> am.adjustStreamVolume(s, android.media.AudioManager.ADJUST_MUTE, show)
                "unmute" -> am.adjustStreamVolume(s, android.media.AudioManager.ADJUST_UNMUTE, show)
                else -> am.setStreamVolume(s, min + Math.round((v.percent ?: 0) / 100.0 * (max - min)).toInt(), show)
            }
        } catch (e: SecurityException) {
            return "failed: Android didn't let Saidia change the volume"
        }
        val after = am.getStreamVolume(s)
        val percent = if (max > min) (after - min) * 100 / (max - min) else 0
        val changed = when (v.op) {
            "up" -> after > before || before == max
            "down" -> after < before || before == min
            "mute" -> am.isStreamMute(s) || after == min
            "unmute" -> !am.isStreamMute(s) || !mutedBefore
            else -> after == min + Math.round((v.percent ?: 0) / 100.0 * (max - min)).toInt()
        }
        return if (changed) "ok (now $percent%)" else "failed: the volume didn't change (Android may have ignored it)"
    }

    /** The calendar's new-event editor, filled in; no calendar permission needed (the person taps Save). */
    private fun eventIntent(e: Action.AddEvent): Intent {
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now(zone)
        return Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
            .putExtra(android.provider.CalendarContract.Events.TITLE, e.title)
            .apply {
                e.note?.let { putExtra(android.provider.CalendarContract.Events.DESCRIPTION, it) }
                val begin = EventWords.begin(e, today)
                if (begin != null) {
                    val ms = begin.atZone(zone).toInstant().toEpochMilli()
                    putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, ms)
                    putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, ms + e.minutes * 60_000L)
                } else if (e.day != null) {
                    val ms = EventWords.date(e.day, today).atStartOfDay(zone).toInstant().toEpochMilli()
                    putExtra(android.provider.CalendarContract.EXTRA_EVENT_ALL_DAY, true)
                    putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, ms)
                    putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, ms + 24 * 3_600_000L)
                }
            }
    }

    /** AlarmClock's intent for [kind]. DISMISS_TIMER is Android 9's: older phones' clocks say they can't. */
    private fun clockIntent(kind: ClockKind): String = when (kind) {
        ClockKind.STOP_ALARM -> AlarmClock.ACTION_DISMISS_ALARM
        ClockKind.SNOOZE_ALARM -> AlarmClock.ACTION_SNOOZE_ALARM
        ClockKind.STOP_TIMER -> "android.intent.action.DISMISS_TIMER" // AlarmClock.ACTION_DISMISS_TIMER, API 28
        ClockKind.SHOW_ALARMS -> AlarmClock.ACTION_SHOW_ALARMS
        ClockKind.SHOW_TIMERS -> AlarmClock.ACTION_SHOW_TIMERS
    }

    /** The flashlight on or off through the camera with a flash (no permission needed). */
    private fun torch(on: Boolean): String {
        val cameras = service.getSystemService(android.hardware.camera2.CameraManager::class.java) ?: return "failed: this phone has no flashlight"
        val id = cameras.cameraIdList.firstOrNull { id ->
            cameras.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "failed: this phone has no flashlight"
        return try {
            cameras.setTorchMode(id, on)
            "ok"
        } catch (e: android.hardware.camera2.CameraAccessException) {
            "failed: the flashlight is in use by another app"
        }
    }

    /** Apps opened on their main page even when the model didn't ask for it. */
    internal fun freshAlways(pkg: String) = pkg == "com.android.settings"

    private fun openApp(name: String, asked: Boolean = false, strict: Boolean = false): String {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val wanted = name.trim()
        val match = launcherApps?.let { findApp(it, wanted, strict) }
            ?: findApp(loadLauncherApps(), wanted, strict)
            ?: return noSuchApp(wanted)
        // Settings always opens on its main page: a model run started with Settings left on
        // Software information scrolled up there three times and stopped (Samsung A10s), as the settings skill had before it opened fresh.
        val fresh = asked || freshAlways(match.second.packageName)
        // Already in front: say so, rather than "ok" for a launch that changes nothing.
        if (!fresh && service.rootInActiveWindow?.packageName == match.second.packageName) return "ok (${match.first} is already open)"
        // Fresh: a new task on the app's main page. Else Android brings the app back as it was
        // left, and Settings left on its Internet page has no Search (Pixel 7).
        val intent = Intent(launcher)
            .setClassName(match.second.packageName, match.second.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                if (fresh) Intent.FLAG_ACTIVITY_CLEAR_TASK else Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            service.startActivity(intent)
        } catch (e: android.content.ActivityNotFoundException) {
            launcherApps = null // removed since the list was loaded
            return "failed: ${match.first} isn't installed any more"
        }
        openedPackage = match.second.packageName
        return if (match.first.equals(wanted, ignoreCase = true)) "ok" else "ok (opened ${match.first})"
    }

    /** `failed: no app called "Whatsap Business"; closest: WhatsApp, WhatsApp Business` */
    /**
     * Closes an app the way a person does ([CloseApp]): Recents, its card removed, checked gone, then
     * Home. "ok: <app> wasn't open" when it's in neither the front nor Recents: Recents is left as
     * it came (Back), and nothing else changes.
     */
    private fun closeApp(name: String, done: (String) -> Unit) {
        val wanted = name.trim()
        val match = launcherApps?.let { findApp(it, wanted) } ?: findApp(loadLauncherApps(), wanted) ?: return done(noSuchApp(wanted))
        val label = match.first
        val pkg = match.second.packageName
        if (pkg == service.packageName) return done("failed: Saidia doesn't close itself")
        val front = service.rootInActiveWindow?.packageName?.toString()
        val inFront = front == pkg
        // Where the person was, to go back to: its card in Recents (Back from Recents went Home on Pixel).
        val wasIn = front?.takeIf { it != pkg }?.let { p -> (launcherApps ?: loadLauncherApps()).firstOrNull { it.second.packageName == p }?.first }
        val launcher = runCatching {
            service.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()
        if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) return done("failed: Android didn't open recent apps")
        val started = android.os.SystemClock.uptimeMillis()
        fun elapsed() = android.os.SystemClock.uptimeMillis() - started
        fun recentsNodes(): List<AccessibilityNodeInfo>? {
            val roots = runCatching { service.windows.mapNotNull { it.root } }.getOrDefault(emptyList())
                .ifEmpty { listOfNotNull(service.rootInActiveWindow) }
                .filter { CloseApp.isRecentsPackage(it.packageName?.toString(), launcher) }
            if (roots.isEmpty()) return null
            val out = ArrayList<AccessibilityNodeInfo>()
            val queue = ArrayDeque(roots)
            while (queue.isNotEmpty() && out.size < CLOSE_MAX_NODES) {
                val n = queue.removeFirst()
                out.add(n)
                for (i in 0 until n.childCount) n.getChild(i)?.let { queue.addLast(it) }
            }
            return out
        }
        val screen = screenBox()
        fun node(n: AccessibilityNodeInfo): CloseApp.Node {
            val r = android.graphics.Rect().also { n.getBoundsInScreen(it) }
            return CloseApp.Node(n.text?.toString(), n.contentDescription?.toString(),
                n.actionList.mapNotNull { it.label?.toString() } + if (n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_DISMISS }) listOf("dismiss") else emptyList(),
                big = r.height() >= screen.height / 5 && r.width() >= screen.width / 12)
        }
        fun findCard() = recentsNodes()?.let { CloseApp.card(it, label, ::node) }
        fun leave(result: String, home: Boolean) {
            val back = if (home) null else wasIn?.let { l -> recentsNodes()?.let { CloseApp.card(it, l, ::node) } }
            when {
                home -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                back != null && back.performAction(AccessibilityNodeInfo.ACTION_CLICK) -> {}
                // Started from Home (the launcher has no card): Home.
                wasIn == null -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                // Its card scrolled out of reach: the app as it was left, as its icon brings it back; else Back.
                else -> runCatching {
                    service.startActivity(service.packageManager.getLaunchIntentForPackage(front!!)!!
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
                }.onFailure { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            }
            com.matthias.valet.Logs.content("Valet") { "close_app: $result (${elapsed()} ms)" }
            handler.postDelayed({ done(result) }, CLOSE_LEAVE_MS)
        }
        // The ways to remove a card, in order: its own action, a swipe up, a swipe sideways.
        val ways = ArrayDeque(listOf("action", "up", "left"))
        lateinit var tryNext: () -> Unit
        fun checkGone(since: Long, way: String) {
            handler.postDelayed({
                if (!active()) return@postDelayed done("failed: stopped")
                // Closed from the front: Home, as a person ends. From the background: Back to where they were.
                if (findCard() == null) leave("ok: closed $label (by ${if (way == "action") "its Close" else "a swipe $way"})", home = inFront)
                else if (android.os.SystemClock.uptimeMillis() - since < CLOSE_GONE_MS) checkGone(since, way)
                else tryNext()
            }, CLOSE_POLL_MS)
        }
        tryNext = {
            val card = findCard()
            val way = ways.removeFirstOrNull()
            when {
                card == null -> leave("ok: closed $label", home = inFront)
                way == null -> leave("failed: $label stayed in recent apps", home = true)
                way == "action" -> {
                    val all = card.actionList
                    val chosen = CloseApp.closeAction(all.mapNotNull { it.label?.toString() })
                        ?.let { l -> all.firstOrNull { it.label?.toString() == l } }
                        ?: all.firstOrNull { it.id == AccessibilityNodeInfo.ACTION_DISMISS }
                    if (chosen != null && card.performAction(chosen.id)) checkGone(android.os.SystemClock.uptimeMillis(), way) else tryNext()
                }
                else -> {
                    val r = android.graphics.Rect().also { card.getBoundsInScreen(it) }
                    val x = r.centerX().coerceIn(screen.left + 10, screen.right - 10)
                    val y = r.centerY().coerceIn(screen.top + 10, screen.bottom - 10)
                    val path = Path().apply {
                        moveTo(x.toFloat(), y.toFloat())
                        if (way == "up") lineTo(x.toFloat(), (y - screen.height * 0.45f).coerceAtLeast(screen.top + 1f))
                        else lineTo((x - screen.width * 0.6f).coerceAtLeast(screen.left + 1f), y.toFloat())
                    }
                    gesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, CLOSE_SWIPE_MS)).build()) { r2 ->
                        if (r2.startsWith("ok")) checkGone(android.os.SystemClock.uptimeMillis(), way) else tryNext()
                    }
                }
            }
        }
        var scrolls = 0
        var forward = true
        var seen = emptySet<String>()
        var cardsAt = 0L
        var lastNames: Set<String>? = null
        var sameLooks = 0
        fun look() {
            if (!active()) return done("failed: stopped")
            val nodes = recentsNodes()
            if (nodes == null) {
                return if (elapsed() < CLOSE_OPEN_MS) { handler.postDelayed(::look, CLOSE_POLL_MS); Unit }
                    else done("failed: recent apps didn't open")
            }
            if (CloseApp.card(nodes, label, ::node) != null) return tryNext()
            // No card at all by CLOSE_OPEN_MS: Recents is empty. Never scroll before a card shows: Home's pages scroll too.
            val cards = CloseApp.showsCards(nodes, ::node)
            if (cards && cardsAt == 0L) cardsAt = elapsed()
            if (!cards && elapsed() < CLOSE_OPEN_MS) { handler.postDelayed(::look, CLOSE_POLL_MS); return }
            // The cards are drawn once three looks in a row (400 ms) show the same ones: no fixed wait
            // (Samsung: "wasn't open" and "closed" both took 4.8 s).
            val names = nodes.map(::node).filter { it.big }.mapNotNull { it.description ?: it.text }.toSet()
            sameLooks = if (names == lastNames) sameLooks + 1 else 0
            lastNames = names
            val steady = sameLooks >= CLOSE_SAME_LOOKS
            if (cards && !steady && elapsed() - cardsAt < CLOSE_SEARCH_MS) { handler.postDelayed(::look, CLOSE_POLL_MS); return }
            // Searched long enough once cards showed: "wasn't open" in about 3 s, not 7 (emulator).
            if (cards && elapsed() - cardsAt > CLOSE_SEARCH_MS) scrolls = CLOSE_MAX_SCROLLS
            // Further along the list, one way then the other, while a scroll shows cards not seen before.
            val fresh = (names - seen).isNotEmpty()
            seen = seen + names
            if (!fresh && scrolls > 0) { if (forward) forward = false else scrolls = CLOSE_MAX_SCROLLS }
            val list = nodes.firstOrNull { it.isScrollable }?.takeIf { cards }
            if (list != null && scrolls < CLOSE_MAX_SCROLLS) {
                scrolls++
                val moved = list.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                if (moved) { lastNames = null; sameLooks = 0; handler.postDelayed(::look, CLOSE_POLL_MS); return }
                if (forward) { forward = false; scrolls--; handler.post(::look); return }
            }
            // Not among the cards: it wasn't open. Back leaves Recents as it came.
            leave(if (inFront) "failed: $label isn't in recent apps" else "ok: $label wasn't open", home = false)
        }
        handler.postDelayed(::look, CLOSE_POLL_MS)
    }

    private fun noSuchApp(wanted: String): String {
        val closest = Hints.closestApps(wanted, launcherApps.orEmpty().map { it.first })
        return "failed: no app called \"$wanted\" is installed" +
            if (closest.isEmpty()) "" else "; closest: " + closest.joinToString(", ")
    }

    /** Starts one of Android's own screens (a shortcut): "ok", or why not. */
    /**
     * Rings [Action.Call.number] once the person has OK'd it ([PhoneCalls.step]): straight away
     * when Valet may place calls; the first time, it asks for that permission right then
     * ([CallPermission]) and rings on a yes. On a no, or if the person said no before, the
     * dialler opens with the number and the result says to tap the green Call button: Valet
     * doesn't tap it, since they just said no to Valet making calls.
     */
    private fun call(action: Action.Call, done: (String) -> Unit) {
        if (!action.confirmed) return done("failed: a call needs the person's OK") // RiskCheck holds it before this
        // Never rung by Valet, even after the OK: the dialler opens with it and the person taps Call.
        if (com.matthias.valet.people.Emergency.isEmergency(service, action.number)) {
            com.matthias.valet.Logs.status("Valet", "An emergency number: the dialler opens, Valet doesn't ring it")
            val dial = startIntent(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(action.number))), "no dialler app")
            return done(if (dial == "ok") PhoneCalls.emergencyDialler(action.name) else dial)
        }
        val sims = PhoneSims(service)
        when (PhoneCalls.step(sims.mayCall)) {
            PhoneCalls.Step.Call -> ring(action, sims, done)
            PhoneCalls.Step.AskFirst -> CallPermission.request(service, PhoneCalls.permissionReason(action.name), handler) { answer ->
                if (!active()) return@request done("failed: stopped before the call") // Stop while Android asked
                when (answer) {
                    CallPermission.Answer.Allowed -> ring(action, sims, done)
                    CallPermission.Answer.Refused -> done(dialler(action))
                    CallPermission.Answer.NoAnswer -> done(dialler(action))
                }
            }
        }
    }

    /**
     * Places the call from the SIM the card named: the phone's default, or the SIM the person
     * picked on the card, straight through that SIM so Android doesn't ask again.
     * With none named (SIMs Valet could only read once the permission came, after the
     * card), the phone uses its default, or shows its own SIM picker, and the result says so.
     */
    private fun ring(action: Action.Call, sims: PhoneSims, done: (String) -> Unit) {
        val sim = action.sim
        if (sim != null && !sims.stillIn(sim)) return done(PhoneCalls.simGone(sim))
        val phonePicks = sim == null && (sims.sims()?.size ?: 0) > 1 && sims.phoneDefault() == null
        try {
            sims.place(action.number, sim)
        } catch (e: SecurityException) {
            return done(dialler(action)) // the permission was taken back meanwhile
        } catch (e: UnsupportedOperationException) {
            return done(PhoneCalls.CANT_CALL)
        } catch (e: IllegalArgumentException) {
            return done("failed: ${e.message}")
        }
        if (phonePicks) return done(PhoneCalls.callingPhonePicks(action.name))
        // "Calling" only once Telecom has the call: it may open the dialler instead and ring nothing
        // (it does for a number only the dialler may ring, emulator).
        val started = android.os.SystemClock.uptimeMillis()
        fun check() {
            // Telecom when Saidia may ask it; else the audio mode, only ever as a yes ([CallWatch]).
            val inCall = sims.inCall() ?: true.takeIf { CallWatch.audioInCall(service) }
            if (inCall == true) CallWatch.saw()
            val waited = android.os.SystemClock.uptimeMillis() - started
            if (inCall == false && waited < CALL_START_MS) return run { handler.postDelayed(::check, CALL_POLL_MS) }
            com.matthias.valet.Logs.status("Valet", "Call: ${when (inCall) { true -> "started"; false -> "not started"; null -> "can't tell" }} after $waited ms")
            done(PhoneCalls.afterPlace(inCall, action.name, sim, phonePicks = false))
        }
        handler.postDelayed(::check, CALL_POLL_MS)
    }

    private fun dialler(action: Action.Call): String {
        val dial = startIntent(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(action.number))), "no dialler app")
        return if (dial == "ok") PhoneCalls.dialler(action.name) else dial
    }

    /**
     * Starts the WhatsApp call the person OK'd: opens WhatsApp's own call row for the contact
     * (people/WhatsAppCalls.kt), in WhatsApp. The row must still be a WhatsApp call row of the
     * kind asked for. Anything wrong is a plain failure: never a phone call instead.
     */
    private fun whatsAppCall(action: Action.WhatsAppCall): String {
        if (!action.confirmed) return "failed: a call needs the person's OK" // RiskCheck holds it before this
        val type = com.matthias.valet.people.WhatsAppCalls.typeFor(action.video)
        val uri = android.content.ContentUris.withAppendedId(android.provider.ContactsContract.Data.CONTENT_URI, action.row)
        val rowType = try {
            service.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.Data.MIMETYPE), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: SecurityException) {
            return "failed: Saidia may not access your contacts"
        }
        if (rowType != type) return "failed: ${action.name} isn't on WhatsApp, or WhatsApp hasn't synced contacts"
        val result = startIntent(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
            .setPackage(com.matthias.valet.people.WhatsAppCalls.PACKAGE), "WhatsApp isn't installed")
        return if (result == "ok") "ok: calling ${action.name} on WhatsApp" + if (action.video) " (video)" else "" else result
    }

    /**
     * WhatsApp's click-to-chat link (faq.whatsapp.com/5913398998672934) opens the chat with the
     * number, the text already in the box, in WhatsApp itself (or WhatsApp Business), never a browser.
     */
    private fun whatsAppChat(action: Action.WhatsAppChat): String {
        // WhatsApp's own "Message" row for the contact: the chat opens, a first chat too, with no
        // number to format (the link with a local number opened WhatsApp's picker, Xiaomi tablet). The text isn't put in the box this way: the send types it.
        action.row?.let { row ->
            val uri = android.content.ContentUris.withAppendedId(android.provider.ContactsContract.Data.CONTENT_URI, row)
            val type = com.matthias.valet.people.WhatsAppCalls.CHAT_TYPE
            val rowType = try {
                service.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.Data.MIMETYPE), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            } catch (e: SecurityException) { null }
            if (rowType == type) {
                val opened = startIntent(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                    .setPackage(com.matthias.valet.people.WhatsAppCalls.PACKAGE), "WhatsApp isn't installed")
                if (opened == "ok") return "ok: opened by WhatsApp's contact row"
            }
            com.matthias.valet.Logs.status("Valet", "WhatsApp's contact row didn't open the chat: the link instead")
        }
        val number = action.number ?: return "failed: WhatsApp's contact row didn't open the chat"
        val uri = Uri.parse("https://api.whatsapp.com/send?phone=$number&text=${Uri.encode(action.text)}")
        for (pkg in WHATSAPP_PACKAGES) {
            val result = startIntent(Intent(Intent.ACTION_VIEW, uri).setPackage(pkg), "WhatsApp isn't installed")
            if (result == "ok") return result
        }
        return "failed: WhatsApp isn't installed"
    }

    /** YouTube's own search (as Google's assistant opens it), else its results page by link. */
    private fun searchYouTube(query: String): String {
        val search = startIntent(Intent(Intent.ACTION_SEARCH).setPackage(YOUTUBE).putExtra(android.app.SearchManager.QUERY, query),
            "YouTube isn't installed")
        if (search == "ok") return search
        return startIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))),
            "no app opens YouTube")
    }

    /**
     * Android's play-from-search to [pkg]: the app finds [query] and starts playing it ([query]
     * empty: anything). An unstructured search, as a voice assistant sends it.
     */
    private fun playFromSearch(query: String, pkg: String): String =
        startIntent(Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(pkg)
            .putExtra(android.app.SearchManager.QUERY, query)
            .putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*"),
            "that app isn't installed")

    /**
     * Starts [intent] and notes the app it opens ([openedPackage]), so the next read waits for that
     * app as open_app's does. Without it the WhatsApp chat link was read on the launcher: its page
     * dots ("1 screen", "2 screen") were taken for chats (Xiaomi tablet).
     * Android's chooser ("android") isn't an app to wait for.
     */
    private fun startIntent(intent: Intent, missing: String, waitForApp: Boolean = true): String = try {
        val target = intent.`package` ?: runCatching { intent.resolveActivity(service.packageManager)?.packageName }.getOrNull()
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // A skip-UI intent (an alarm, a timer) may show no window at all: Samsung's Clock sets it and
        // closes, and waiting for its window took the full 3 s cap (task 3).
        openedPackage = target?.takeIf { it != "android" && waitForApp }
        "ok"
    } catch (e: android.content.ActivityNotFoundException) {
        "failed: $missing"
    } catch (e: SecurityException) {
        "failed: Android refused it: ${e.message}"
    }

    private companion object {
        /** After the bubble lets touches through, before the gesture: the change is applied asynchronously. */
        const val PASS_THROUGH_MS = 60L
        val WHATSAPP_PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")
        /** A Wi-Fi-only tablet has no messages app (telephony isn't required). */
        const val NO_MESSAGES_APP = "no messages app on this phone"
        const val YOUTUBE = "com.google.android.youtube"
        const val TAP_MS = 50L
        /** After a stop or snooze, before listening again: the clock needs a moment to stop its sound. */
        const val RING_CHECK_MS = 1_500L
        // A Xiaomi timer's only button is "Silence" (Xiaomi tablet).
        val STOP_BUTTON = Regex("(?i)stop|dismiss|turn off|silence")
        val SNOOZE_BUTTON = Regex("(?i)snooze.*")
        /** How long Back takes to close a system panel before open_app launches. */
        const val LONG_PRESS_MS = 800L
        const val DRAG_MS = 350L
        const val WAIT_MS = 1500L
        // close_app ([closeApp]): how long Recents may take to open, its cards to be drawn, a card to go.
        const val CLOSE_POLL_MS = 200L
        const val CLOSE_OPEN_MS = 2500L
        const val CLOSE_GONE_MS = 1500L
        const val CLOSE_SWIPE_MS = 220L
        const val CLOSE_LEAVE_MS = 300L
        const val CLOSE_MAX_SCROLLS = 6
        /** Looks after the first that must show the same cards before they count as drawn. */
        const val CLOSE_SAME_LOOKS = 2
        const val CLOSE_SEARCH_MS = 2000L
        const val CLOSE_MAX_NODES = 1500
        const val FOCUS_WAIT_MS = 500L
        const val TEXT_RECHECK_MS = 300L
        /** How long Telecom gets to show a call Valet asked it to place, checked every [CALL_POLL_MS]. */
        const val CALL_START_MS = 3_000L
        const val CALL_POLL_MS = 250L
        /** Between steps of a number picker's wheel: long enough for its scroll to settle. */
        const val PICKER_STEP_MS = 250L
        const val VALUE_READ_MS = 200L
    }
}
