# SPDX-License-Identifier: AGPL-3.0-or-later
"""
What the desktop test tools share, so they send the model the same requests as the app:
the action set and reply schema, the short-form parser, the system prompt loader,
the user message ("what the model sees"), and the call to Ollama.

    tools/play-model.py   drives the phone, with you or a model deciding
    tools/replay.py       re-asks a model on recorded steps, offline, and scores it
"""
import json
import os
import re
import urllib.error
import urllib.request

HISTORY_SHOWN = 5  # how many recent actions the model sees


ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


DIRECTIONS = ("up", "down", "left", "right")


DEFAULT_URL = os.environ.get("VALET_OLLAMA_URL", "http://127.0.0.1:11434")  # your Ollama: set VALET_OLLAMA_URL, or --url


DEFAULT_MODEL = "qwen2.5:14b"


DEFAULT_PROMPT = os.path.join(ROOT, "tools", "prompt.md")


# Sent with every request, and recorded in each session's start line.
OLLAMA_OPTIONS = {"num_ctx": 8192, "temperature": 0}  # the default context silently cuts long prompts


KEEP_ALIVE = "1h"  # stay loaded: a cold start takes about 25 s


ACTIONS = ["tap", "find_and_tap", "long_press", "type", "submit", "set_value", "scroll", "scroll_to_top", "swipe", "open_app",
           "back", "home", "open_quick_settings", "open_notifications", "send_message", "wait", "ask_user", "done"]
# Never here: Valet's trusted shortcuts ("shortcut": timer, alarm, settings page, dial) and
# data queries. Only the tools' own code sends those; clean() rejects them from a model.


# Which fields each action uses; the rest of a reply is dropped before it runs. Never add
# "confirmed": only the person can OK a held-back action (play-model's confirm_risky).
FIELDS = {
    "tap": ["element"], "find_and_tap": ["text", "element"], "long_press": ["element"], "type": ["element", "text"],
    "submit": ["element"], "set_value": ["element", "value"],
    "scroll": ["direction", "element"], "scroll_to_top": ["element"], "swipe": ["direction", "element"],
    "open_app": ["name"], "ask_user": ["question"], "send_message": ["name", "text"],
}


OPTIONAL = {("scroll", "element"), ("scroll_to_top", "element"), ("swipe", "element"), ("submit", "element"), ("find_and_tap", "element")}


def stray_fields(action):
    """
    The fields an action carries that it doesn't take, e.g. a scroll with a "name". An AI
    judge's reply format allows every field on every action, and a judge sometimes puts a
    value in the wrong one (a swipe's element written as "name": "8"), which changes what
    the action means. Empty values don't count.
    """
    takes = set(FIELDS.get(action.get("action"), [])) | {"action"}
    return sorted(k for k, v in action.items() if k not in takes and v not in (None, ""))


# Ollama fills this shape for every reply, so the answer is always one JSON action.
# One shape per action (anyOf), each with that action's own fields in FIELDS order, which is
# the order of the prompt's examples. It used to be one flat object with every
# field, but a grammar keeps a flat object's fields in their listed order: once the model had
# written "name", "text" (listed earlier) was no longer allowed, so send_message's message
# went into "question" (0 of 5 replies had text; 5 of 5 with text listed after name). Scroll
# and find_and_tap lost their element the same way.
# goal_met and reason come first, so the model judges whether the goal is already met
# before it picks an action. Ollama enforces them; the code below treats them as optional,
# for runtimes that can't enforce a format (maybe Gemma on the phone in stage 3).
FIELD_SPECS = {
    "element": {"type": "integer"},
    "text": {"type": "string"},
    "direction": {"type": "string", "enum": list(DIRECTIONS)},
    "name": {"type": "string"},
    "question": {"type": "string"},
    "value": {"type": "integer", "minimum": 0, "maximum": 100},
}


def action_shape(action, elements=None):
    """One action's reply: goal_met, reason, the action, then its fields (required unless OPTIONAL)."""
    props = {"goal_met": {"type": "boolean"}, "reason": {"type": "string"},
             "action": {"type": "string", "enum": [action]}}
    fields = [f for f in FIELDS.get(action, []) if not (f == "element" and elements == [])]
    for f in fields:
        props[f] = {**FIELD_SPECS[f], **({"enum": elements} if f == "element" and elements else {})}
    required = ["goal_met", "reason", "action"] + [f for f in fields if (action, f) not in OPTIONAL]
    return {"type": "object", "properties": props, "required": required, "additionalProperties": False}


def reply_schema(actions, elements=None):
    """The reply format for these actions; elements, if given, are the only element numbers allowed."""
    return {"anyOf": [action_shape(a, elements) for a in actions]}


def schema_actions(schema):
    """The actions a reply format offers."""
    return [shape["properties"]["action"]["enum"][0] for shape in schema["anyOf"]]


def schema_elements(schema):
    """The element numbers a reply format allows ([] if any number, or none)."""
    for shape in schema["anyOf"]:
        if "enum" in shape["properties"].get("element", {}):
            return shape["properties"]["element"]["enum"]
    return []


REPLY_SCHEMA = reply_schema(ACTIONS)


# Which actions need something on screen: an element at all, a text field, a slider.
NEEDS_ELEMENT = {"tap", "long_press", "type", "submit", "set_value"}
FIELD_KINDS = ("text field",)


def reply_schema_for(screen, last_action=None):
    """
    REPLY_SCHEMA narrowed to this screen: "element" may only be a number
    that's on it, and actions that can't apply are left out (type and submit without a text
    field, set_value without a slider, element actions on a screen with no elements).
    Small models then can't pick element 31 on a 20-element screen. Returns REPLY_SCHEMA
    itself when there's no screen.

    Also offered only where the screen needs them:
    long_press when a line says "long-press"; swipe for a carousel, a system panel, or a
    screen with no list (home pages, full-screen views); wait for a progress bar, a
    "Loading"/"Please wait" line, or right after open_app (last_action, the name of the
    previous action); find_and_tap when there's a list to search; send_message inside an app
    with a list or a text field (a chat list or a chat). open_quick_settings stays:
    Xiaomi's auto-rotate switch is only in the Control Centre.
    """
    if not screen:
        return REPLY_SCHEMA
    lines = screen.splitlines()
    numbers = [int(m.group(1)) for m in (re.match(r"^\[(\d+)\] ", line) for line in lines) if m]
    kinds = " ".join(re.sub(r"^\[\d+\] ", "", line).split(" \"")[0] for line in lines if re.match(r"^\[\d+\] ", line))
    actions = [a for a in ACTIONS if not (a in NEEDS_ELEMENT and not numbers)]
    if not any(k in kinds for k in FIELD_KINDS):
        actions = [a for a in actions if a not in ("type", "submit")]
    if "slider" not in kinds:
        actions = [a for a in actions if a != "set_value"]
    has_list = re.search(r"\blist\b", kinds) is not None
    if "long-press" not in screen:
        actions = [a for a in actions if a != "long_press"]
    if not ("carousel" in kinds or any(line.startswith("Panel:") for line in lines) or not has_list):
        actions = [a for a in actions if a != "swipe"]
    if not ("progress bar" in kinds or re.search(r"(?i)\b(loading|please wait)\b", screen) or last_action == "open_app"):
        actions = [a for a in actions if a != "wait"]
    if not has_list:
        actions = [a for a in actions if a not in ("find_and_tap", "scroll_to_top")]
    if not (has_list or any(k in kinds for k in FIELD_KINDS)) or not re.search(r"(?m)^App: ", screen):
        actions = [a for a in actions if a != "send_message"]
    return reply_schema(actions, numbers)


def parse(text):
    """Turns short forms into the JSON action the model would send. Returns (action, error)."""
    t = text.strip()
    if t.startswith("{"):
        try:
            return json.loads(t), None
        except json.JSONDecodeError as e:
            return None, f"not valid JSON: {e}"
    words = t.split()
    if not words:
        return None, "type an action, or help"
    verb, rest = words[0].lower(), words[1:]

    def number(word):
        return int(word.strip("[]")) if word.strip("[]").isdigit() else None

    if verb in ("tap", "t") and len(rest) == 1 and number(rest[0]):
        return {"action": "tap", "element": number(rest[0])}, None
    if verb in ("long", "long_press", "lp") and len(rest) == 1 and number(rest[0]):
        return {"action": "long_press", "element": number(rest[0])}, None
    if verb == "type" and len(rest) >= 1 and number(rest[0]):
        text_part = t.split(None, 2)[2] if len(rest) >= 2 else ""
        return {"action": "type", "element": number(rest[0]), "text": text_part}, None
    if verb == "submit" and len(rest) <= 1:
        action = {"action": "submit"}
        if rest:
            if not number(rest[0]):
                return None, "submit [element]"
            action["element"] = number(rest[0])
        return action, None
    if verb in ("set", "set_value") and len(rest) == 2 and number(rest[0]) and rest[1].rstrip("%").isdigit():
        return {"action": "set_value", "element": number(rest[0]), "value": int(rest[1].rstrip("%"))}, None
    if verb == "scroll" and rest and rest[0].lower() in DIRECTIONS:
        action = {"action": "scroll", "direction": rest[0].lower()}
        if len(rest) == 2 and number(rest[1]):
            action["element"] = number(rest[1])
        elif len(rest) > 1:
            return None, "scroll <up|down|left|right> [element]"
        return action, None
    if verb == "swipe" and rest and rest[0].lower() in DIRECTIONS:
        action = {"action": "swipe", "direction": rest[0].lower()}
        if len(rest) == 2 and number(rest[1]):
            action["element"] = number(rest[1])
        elif len(rest) > 1:
            return None, "swipe <up|down|left|right> [element]"
        return action, None
    if verb in ("find", "find_and_tap") and rest:
        return {"action": "find_and_tap", "text": t.split(None, 1)[1]}, None
    if verb in ("send", "send_message"):
        # send "Matthias Testerson" see you at 5   (quotes around a name with spaces)
        m = re.match(r'^\S+\s+(?:"([^"]+)"|(\S+))\s+(.+)$', t)
        if not m:
            return None, 'send <name> <text>, with quotes around a name with spaces'
        return {"action": "send_message", "name": m.group(1) or m.group(2), "text": m.group(3)}, None
    if verb in ("open", "open_app") and rest:
        return {"action": "open_app", "name": t.split(None, 1)[1]}, None
    if verb in ("ask", "ask_user") and rest:
        return {"action": "ask_user", "question": t.split(None, 1)[1]}, None
    simple = {
        "back": "back", "home": "home", "wait": "wait", "done": "done",
        "qs": "open_quick_settings", "quick": "open_quick_settings", "open_quick_settings": "open_quick_settings",
        "notif": "open_notifications", "notifications": "open_notifications", "open_notifications": "open_notifications",
    }
    if verb in simple and not rest:
        return {"action": simple[verb]}, None
    return None, f"didn't understand \"{t}\" (type help)"


def describe(action):
    """The same short form Valet uses in its action history."""
    a = action.get("action")
    el = f" [{action['element']}]" if "element" in action else ""
    if a in ("tap", "long_press", "submit"):
        return a + el
    if a == "set_value":
        return f"set_value{el} {action.get('value')}"
    if a == "type":
        return f"type{el} \"{action.get('text', '')}\""
    if a == "scroll":
        return f"scroll {action.get('direction')}{el}"
    if a == "scroll_to_top":
        return "scroll_to_top" + el
    if a == "swipe":
        return f"swipe {action.get('direction')}{el}"
    if a == "open_app":
        return f"open_app {action.get('name')}"
    if a == "shortcut":  # Valet's trusted shortcuts, from patterns: never from the model
        args = {k: v for k, v in action.items() if k not in ("action", "name")}
        return f"shortcut {action.get('name')}" + "".join(f" {k}={v}" for k, v in args.items())
    if a == "send_message":
        return f"send_message \"{action.get('name', '')}\" \"{action.get('text', '')}\""
    if a == "find_and_tap":
        return f"find_and_tap \"{action.get('text', '')}\"" + (f" in [{action['element']}]" if "element" in action else "")
    if a == "ask_user":
        return f"ask_user \"{action.get('question')}\""
    return str(a)


class BrainOffline(Exception):
    pass


def load_prompt(path):
    """The system prompt file, without its <!-- comments -->, so notes there stay private."""
    with open(path) as f:
        return re.sub(r"<!--.*?-->", "", f.read(), flags=re.S).strip()


def allowed_actions(screen, last_action=None):
    """The actions offered on this screen (reply_schema_for's list), or None without a screen."""
    return schema_actions(reply_schema_for(screen, last_action)) if screen else None


def model_view(goal, screen, history, step=None, limit=None, note=None, allowed=None):
    """
    Exactly the text shown on screen as "what the model sees". With step and limit, a
    "Step 5 of 30" line follows the goal, so the model knows how far in it
    is; without them the text is as before, so older recordings rebuild byte-identically.
    note: Valet's line about how the task is going ("Valet: the last 2 actions failed. …",
    from its stop rules), always between the screen and "Last actions".
    allowed: the actions offered on this screen (allowed_actions); a "You can: …" line then
    follows the screen, so the model knows the choices the reply format enforces, and on a phone
    whose runtime can't enforce them it's what tells the model. Without it, as before.
    """
    lines = [f"Goal: {goal}"]
    if step is not None and limit is not None:
        lines.append(f"Step {step} of {limit}")
    lines.append(screen or "(no screen read yet)")
    if allowed:
        lines.append("You can: " + ", ".join(allowed))
    if note:
        lines.append(note)
    if history:
        lines.append("Last actions: " + "; ".join(history[-HISTORY_SHOWN:]))
    return "\n".join(lines)


def ask_ollama(args, system_prompt, user_text):
    """One step: returns (raw reply text, seconds the model took)."""
    reply = chat(args, system_prompt, user_text)
    return reply.get("message", {}).get("content", ""), reply.get("total_duration", 0) / 1e9


def ask(args, system_prompt, user_text, schema=None):
    """
    One step, with what it cost: returns a dict with the reply text, the seconds the model
    took, and token counts (prompt and output; None if Ollama didn't say). schema narrows
    the reply for this screen (reply_schema_for); default REPLY_SCHEMA.
    """
    reply = chat(args, system_prompt, user_text, schema)
    return {"output": reply.get("message", {}).get("content", ""),
            "seconds": reply.get("total_duration", 0) / 1e9,
            "prompt_tokens": reply.get("prompt_eval_count"),
            "output_tokens": reply.get("eval_count")}


def chat(args, system_prompt, user_text, schema=None):
    """
    One request to Ollama's /api/chat; returns its whole answer, which also has token
    counts (prompt_eval_count, eval_count). args needs url, model and timeout.
    """
    body = json.dumps({
        "model": args.model,
        "stream": False,
        "keep_alive": KEEP_ALIVE,
        "options": OLLAMA_OPTIONS,
        "format": schema or REPLY_SCHEMA,
        "messages": [
            {"role": "system", "content": system_prompt},
            {"role": "user", "content": user_text},
        ],
    }).encode()
    request = urllib.request.Request(args.url.rstrip("/") + "/api/chat", data=body,
                                     headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=args.timeout) as response:
            reply = json.loads(response.read())
    except urllib.error.HTTPError as e:
        raise BrainOffline(f"Ollama said {e.code} {e.reason}: {e.read().decode(errors='replace')[:200]}")
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        raise BrainOffline(f"can't reach your brain at {args.url} ({getattr(e, 'reason', e)}). "
                           "Is the GPU machine on, and is the relay running (sh ~/start-relay.sh)?")
    return reply


def judgement(reply_text):
    """The model's goal_met and reason, if it gave them. Missing goal_met counts as not met."""
    try:
        raw = json.loads(reply_text)
    except json.JSONDecodeError:
        return False, None
    if not isinstance(raw, dict):
        return False, None
    reason = raw.get("reason") if isinstance(raw.get("reason"), str) else None
    return raw.get("goal_met") is True, (reason or None)


def clean(reply_text):
    """Turns the model's reply into an action with only the fields it uses. Returns (action, error)."""
    try:
        raw = json.loads(reply_text)
    except json.JSONDecodeError as e:
        return None, f"not valid JSON: {e}"
    if not isinstance(raw, dict) or raw.get("action") not in ACTIONS:
        return None, f"unknown action in {reply_text[:80]}"
    name = raw["action"]
    action = {"action": name}
    for field in FIELDS.get(name, []):
        value = raw.get(field)
        if (name, field) in OPTIONAL and (value in (None, "", 0)):
            continue  # an optional field the model filled with nothing
        if value is not None:
            action[field] = value
    return action, None


def screen_key(screen):
    """The screen without element numbers, which shift when anything else changes."""
    return "\n".join(re.sub(r"^\[\d+\] ", "", line) for line in (screen or "").splitlines())


def screen_gist(screen):
    """
    screen_key with every number also blanked: a clock, a video's elapsed time or an unread
    count changing doesn't make it a new screen. For spotting loops and lack of progress.
    """
    return re.sub(r"\d+", "#", screen_key(screen))


def explain(action, screen):
    """
    The action as you'd say it, with what its element number points at, e.g.
    tap [21] = item "Display & brightness". Only for showing to you: the model's
    history keeps the plain form.
    """
    text = describe(action)
    number = action.get("element") if action else None
    if number is not None:
        for line in (screen or "").splitlines():
            if line.startswith(f"[{number}] "):
                return f"{text} = {line[len(f'[{number}] '):]}"
        return f"{text} = (no element [{number}] on this screen)"
    return text


# What the history line says of an action and what came of it.

def named(action, screen):
    """
    The action with what its element is, for the model's history:
    tap [21] item "Display & brightness". Numbers shift from screen to screen, so a bare
    "tap [21]" told the model little a step later. States are left out (they change).
    """
    text = describe(action)
    number = action.get("element") if action else None
    if number is None:
        return text
    for line in (screen or "").splitlines():
        if line.startswith(f"[{number}] "):
            body = re.sub(r" \([^()]*\)$", "", line[len(f"[{number}] "):])  # drop the states
            kind, _, label = body.partition(" \"")
            label = label[:-1] if label.endswith('"') else label
            if len(label) > 40:
                label = label[:40].rstrip() + "…"
            what = kind + (f" \"{label}\"" if label else "")
            return text.replace(f"[{number}]", f"[{number}] {what}", 1)
    return text


def front_of(screen):
    """The screen's first line, App: … or Panel: …, as a short name; None if there is none."""
    first = (screen or "").split("\n", 1)[0]
    if first.startswith("App: "):
        return first[len("App: "):]
    if first.startswith("Panel: "):
        return "a system panel"
    return None


def note_app_change(result, before, after):
    """Says when the action brought another app or panel to the front."""
    was, now = front_of(before), front_of(after)
    if now and was and now != was and not result.startswith("failed"):
        return f"{result}; now in {now}"
    return result


def note_no_change(action, result, before, after):
    """
    Says so when an action "worked" but the screen stayed the same. Without this the
    model only sees "ok" and has no reason to try something else: in one run Qwen sent
    open_app WhatsApp three times on an unchanged screen, told "ok" each time.
    Scroll and swipe already report "no change" themselves; wait isn't meant to change anything.
    """
    if action["action"] in ("scroll", "scroll_to_top", "swipe", "wait", "ask_user", "done"):
        return result
    if result.startswith("ok") and before is not None and after is not None and screen_key(before) == screen_key(after):
        return result + ", but nothing changed on screen"
    return result
