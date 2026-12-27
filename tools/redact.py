# SPDX-License-Identifier: AGPL-3.0-or-later
"""
Strips private text from recorded screens before they become tests in the repo. The person always sees the result and
says yes before anything is saved, so these rules don't have to catch everything.

Two kinds of rule:
- patterns, always: email addresses, phone numbers, web links, long numbers (codes,
  account numbers)
- words the person names ("Matthias", "Garden Plans Follow-Up"), replaced wherever they appear

The patterns go first, then the words, never inside a stand-in: with "Matthias" a private word,
"matthias@example.com" is one <EMAIL_1>, not "<PRIVATE_1>@example.com" with the domain left.

Each distinct private value gets one stand-in for the whole test (<EMAIL_1>, <PRIVATE_2>),
used the same way in the raw screen and in the text the model saw, so the two still match.
"""
import re

PATTERNS = [
    ("EMAIL", re.compile(r"[\w.+-]+@[\w-]+\.[\w.-]+")),
    ("URL", re.compile(r"https?://\S+|www\.\S+")),
    # 7+ digits, allowing spaces, dashes and a leading +: phone numbers
    ("PHONE", re.compile(r"\+?\d[\d\s-]{6,}\d")),
    # 4+ digits on their own: codes, account numbers (years like 2026 too: harmless to hide)
    ("NUMBER", re.compile(r"(?<![\w:.])\d{4,}(?![\w:.])")),
]

STAND_IN = re.compile(r"<(?:EMAIL|URL|PHONE|NUMBER|PRIVATE)_\d+>")

# Fields of a raw screen node that can hold someone's words.
TEXT_FIELDS = ("text", "desc", "hint", "state", "error")


class Redactor:
    def __init__(self, private_words=()):
        self.map = {}  # private value -> stand-in
        self.counts = {}
        self.words = sorted({w for w in private_words if w.strip()}, key=len, reverse=True)

    def _stand_in(self, kind, value):
        if value not in self.map:
            self.counts[kind] = self.counts.get(kind, 0) + 1
            self.map[value] = f"<{kind}_{self.counts[kind]}>"
        return self.map[value]

    def text(self, s):
        """s with every private value replaced; None stays None."""
        if s is None:
            return None
        for kind, pattern in PATTERNS:
            s = pattern.sub(lambda m: m.group(0) if m.group(0).startswith("<") else self._stand_in(kind, m.group(0)), s)
        for word in self.words:  # longest first, so "Matthias Testerson" goes before "Matthias"; stand-ins are left as they are
            s = re.sub(f"({STAND_IN.pattern})|{re.escape(word)}",
                       lambda m: m.group(0) if m.group(1) else self._stand_in("PRIVATE", m.group(0)), s, flags=re.I)
        return s

    def raw(self, raw):
        """A copy of a raw screen (dict, see app/.../RawScreen.kt) with private text replaced."""
        out = dict(raw)
        out["windows"] = []
        for w in raw.get("windows", []):
            w = dict(w)
            w["title"] = self.text(w.get("title"))
            if "root" in w:
                w["root"] = self._node(w["root"])
            out["windows"].append(w)
        return out

    def _node(self, n):
        n = dict(n)
        for field in TEXT_FIELDS:
            if field in n:
                n[field] = self.text(n[field])
        if "children" in n:
            n["children"] = [self._node(c) for c in n["children"]]
        return n


def texts_in_raw(raw):
    """Every piece of text in a raw screen, once each, for the person to look over."""
    seen = []

    def walk(n):
        for field in TEXT_FIELDS:
            v = n.get(field)
            if v and v not in seen:
                seen.append(v)
        for c in n.get("children", []):
            walk(c)

    for w in raw.get("windows", []):
        if w.get("title") and w["title"] not in seen:
            seen.append(w["title"])
        if "root" in w:
            walk(w["root"])
    return seen


def self_test():
    r = Redactor(["Matthias Testerson", "Matthias"])
    assert r.text("Matthias Testerson, call +44 7700 900123") == "<PRIVATE_1>, call <PHONE_1>", r.text("Matthias Testerson, call +44 7700 900123")
    assert r.text("matthias said hi") == "<PRIVATE_2> said hi"
    assert r.text("Your code is 482913") == "Your code is <NUMBER_1>"
    assert r.text("Mail me: a.b@example.com") == "Mail me: <EMAIL_1>"
    assert r.text("10:42") == "10:42" and r.text("Page 1. Total pages: 5") == "Page 1. Total pages: 5"
    assert r.text("Your code is 482913 again") == "Your code is <NUMBER_1> again"  # same value, same stand-in
    raw = {"windows": [{"title": "Chat with Matthias", "root": {"class": "X", "text": "Matthias: hi", "children": [{"class": "Y", "desc": "Call Matthias"}]}}]}
    red = r.raw(raw)
    assert "Matthias" not in str(red), red
    assert raw["windows"][0]["root"]["text"] == "Matthias: hi"  # the original is untouched
    # A private word inside an email, a link or a phone number: the whole value is one stand-in.
    r2 = Redactor(["Matthias", "mail"])
    assert r2.text("matthias@example.com, Matthias") == "<EMAIL_1>, <PRIVATE_1>", r2.text("matthias@example.com, Matthias")
    assert r2.text("https://matthias.example/x") == "<URL_1>"
    assert r2.text("Email Matthias at matthias@example.com") == "E<PRIVATE_2> <PRIVATE_1> at <EMAIL_1>", r2.text("Email Matthias at matthias@example.com")
    print("redact self-test passed")


if __name__ == "__main__":
    self_test()
