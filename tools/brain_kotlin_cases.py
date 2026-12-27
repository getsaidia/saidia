# SPDX-License-Identifier: AGPL-3.0-or-later
"""
Writes app/src/test/resources/brain/cases.json: what tools/valet_brain.py
gives for the model's view, the reply schema and the history lines, so ModelViewTest can check
that the app's own brain loop (brain/ModelView.kt) sends the model exactly the same text.
Run it again after changing that file or tools/prompt.md:

    python3 tools/brain_kotlin_cases.py
"""
import hashlib
import json
import os

import valet_brain as vb

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app/src/test/resources/brain/cases.json")

# Made-up screens only, in the form Valet writes them for the model.
SCREENS = {
    "settings": 'App: Settings\n[1] list (scrollable: down)\n[2] item "Display & brightness"\n[3] switch "Wi-Fi" (on)',
    "home": 'App: Home screen\n[1] button "Chrome"\n[2] button "Clock" (long-press)',
    "panel": 'Panel: system (notifications, quick settings or lock screen)\n[1] list (scrollable: down)\n'
             '[2] button "Torch" (off)\n[3] slider "Brightness" (40%)',
    "loading": 'App: YouTube\n[1] text "Loading…"\n[2] list',
    "carousel": 'App: Play Store\n[1] carousel (scrollable: right)\n[2] list (scrollable: down)\n[3] item "Chess"',
    "chat": 'App: WhatsApp\n[1] button "Back"\n[2] text "Matthias"\n[3] text field "Message" (focused)\n[4] button "Send"',
    "empty": 'App: Camera\n(nothing on this screen can be tapped)',
    "long_label": 'App: Notes\n[1] list\n[2] item "' + "A very long note title that goes on and on past forty letters" + '" (selected)',
    "digits": 'App: Clock\n[1] text "10:42"\n[2] text "3 alarms"\n[3] button "Add alarm"',
}

ACTIONS = [
    {"action": "tap", "element": 2},
    {"action": "tap", "element": 9},
    {"action": "long_press", "element": 2},
    {"action": "type", "element": 3, "text": "see you at 5"},
    {"action": "submit"},
    {"action": "submit", "element": 3},
    {"action": "set_value", "element": 3, "value": 70},
    {"action": "scroll", "direction": "down"},
    {"action": "scroll", "direction": "down", "element": 1},
    {"action": "scroll_to_top"},
    {"action": "scroll_to_top", "element": 1},
    {"action": "swipe", "direction": "left"},
    {"action": "open_app", "name": "Settings"},
    {"action": "find_and_tap", "text": "Display"},
    {"action": "find_and_tap", "text": "Display", "element": 1},
    {"action": "send_message", "name": "Matthias Testerson", "text": "Merry Christmas"},
    {"action": "ask_user", "question": "Which Matthias?"},
    {"action": "back"}, {"action": "home"}, {"action": "wait"}, {"action": "done"},
    {"action": "open_quick_settings"}, {"action": "open_notifications"},
]

REPLIES = [
    '{"goal_met": false, "reason": "need Display", "action": "tap", "element": 2}',
    '{"goal_met": true, "reason": "Wi-Fi is on", "action": "done"}',
    '{"goal_met": false, "reason": "", "action": "scroll", "direction": "down", "element": 0, "name": "x"}',
    '{"goal_met": false, "action": "find_and_tap", "text": "Wi-Fi", "element": null}',
    '{"goal_met": "yes", "reason": 5, "action": "back"}',
    '{"action": "shortcut", "name": "timer"}',
    '{"action": "tap", "element": 2, "confirmed": true}',
    '[1, 2]',
    'not json',
    '',
]


def main():
    cases = {"schemas": [], "views": [], "actions": [], "replies": [], "notes": [], "gists": []}
    cases["reply_schema"] = vb.REPLY_SCHEMA
    for name, screen in SCREENS.items():
        for last in (None, "open_app", "tap"):
            cases["schemas"].append({"screen": name, "last_action": last, "expected": vb.reply_schema_for(screen, last)})
        cases["gists"].append({"screen": name, "key": vb.screen_key(screen), "gist": vb.screen_gist(screen),
                               "front": vb.front_of(screen)})
    cases["schemas"].append({"screen": None, "last_action": None, "expected": vb.reply_schema_for(None)})
    history = [f"tap [{i}] item \"Row {i}\" -> ok" for i in range(1, 8)]
    for args in [
        ("Turn on Wi-Fi", "settings", [], None, None, None),
        ("Turn on Wi-Fi", "settings", history[:2], 3, 30, None),
        ("Turn on Wi-Fi", "settings", history, 8, 30, "Saidia: the last 2 actions failed. Try something else."),
        ("Open WhatsApp", None, [], 1, 30, None),
        ("Open WhatsApp", "home", history[:1], None, None, "Valet: a note"),
    ]:
        goal, screen, hist, step, limit, note = args
        for last in (None, "open_app"):
            allowed = vb.allowed_actions(SCREENS.get(screen), last_action=last)
            cases["views"].append({"goal": goal, "screen": screen, "history": hist, "step": step, "limit": limit,
                                   "note": note, "last_action": last, "allowed": allowed,
                                   "expected": vb.model_view(goal, SCREENS.get(screen), hist, step, limit, note, allowed=allowed)})
        cases["views"].append({"goal": goal, "screen": screen, "history": hist, "step": step, "limit": limit,
                               "note": note,
                               "expected": vb.model_view(goal, SCREENS.get(screen), hist, step, limit, note)})
    for action in ACTIONS:
        cases["actions"].append({"action": action, "describe": vb.describe(action),
                                 "named": {name: vb.named(action, screen) for name, screen in SCREENS.items()}})
    for reply in REPLIES:
        action, error = vb.clean(reply)
        goal_met, reason = vb.judgement(reply)
        cases["replies"].append({"reply": reply, "action": action, "error": error is not None,
                                 "goal_met": goal_met, "reason": reason})
    for action in ACTIONS[:3] + [{"action": "scroll", "direction": "down"}, {"action": "open_app", "name": "Clock"}]:
        for result in ("ok", "failed: no element [9]", "no change"):
            for before, after in (("settings", "settings"), ("settings", "panel"), ("home", "digits"), ("settings", None)):
                b, a = SCREENS[before], SCREENS.get(after)
                cases["notes"].append({"action": action, "result": result, "before": before, "after": after,
                                       "expected": vb.note_app_change(vb.note_no_change(action, result, b, a), b, a)})
    cases["screens"] = SCREENS
    prompt = vb.load_prompt(vb.DEFAULT_PROMPT)
    cases["prompt"] = {"sha256": hashlib.sha256(prompt.encode()).hexdigest(), "length": len(prompt)}
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w") as f:
        json.dump(cases, f, indent=1, ensure_ascii=False)
        f.write("\n")
    print(f"wrote {OUT}: {len(cases['schemas'])} schemas, {len(cases['views'])} views, "
          f"{len(cases['actions'])} actions, {len(cases['replies'])} replies, {len(cases['notes'])} notes")


if __name__ == "__main__":
    main()
