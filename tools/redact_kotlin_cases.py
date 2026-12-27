# SPDX-License-Identifier: AGPL-3.0-or-later
"""
Writes app/src/test/resources/redact/cases.json: what tools/redact.py gives on the
regression screens and on tricky texts, so RedactorTest can check that Valet's Kotlin
Redactor gives exactly the same. Run it again after changing redact.py:

    python3 tools/redact_kotlin_cases.py
"""
import glob
import json
import os

from redact import Redactor, texts_in_raw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app/src/test/resources/redact/cases.json")

# Made-up values only: none of this is anyone's real data.
TEXT_CASES = [
    {"words": ["Matthias Testerson", "Matthias"], "texts": [
        "Matthias Testerson, call +44 7700 900123", "matthias said hi", "Your code is 482913", "Mail me: a.b@example.com",
        "10:42", "Page 1. Total pages: 5", "Your code is 482913 again", "MATTHIAS TESTERSON and Matthias and matthias",
        "See https://example.com/x?y=1 or www.example.org/a", "1,234 steps · 12.5 km · 2026", "v1.0.25 build 2048",
        "Call 0800-003-4567 now", "Noëlle Brückbaum wrote: résumé@exämple.de", "Ref ١٢٣٤٥", "<EMAIL_9> stays",
        "Battery 87%", "PIN: 1234", "12:30, 3456", "", "Matthias's 2-factor code 993311 (expires 10:05)",
    ]},
    {"words": ["Test B", "", "  ", "Garden Plans Follow-Up"], "texts": [
        "Test B said hello", "test b, 5556, Mobile", "Garden plans follow-up (3)", "Texting with Test (SMS/MMS)",
    ]},
    {"words": [], "texts": ["+1 (555) 555-0101", "555 0101", "a@b.co, c@d.org; a@b.co"]},
    # Private words inside emails, links and numbers: patterns first.
    {"words": ["Matthias", "mail", "0101"], "texts": [
        "matthias@example.com, Matthias", "https://matthias.example/x and www.matthias.org", "Email Matthias at matthias@example.com",
        "Call Matthias on +1 555 555 0101", "Matthias <EMAIL_9> mail",
    ]},
]


def main():
    cases = {"texts": [], "screens": []}
    for case in TEXT_CASES:
        r = Redactor(case["words"])
        cases["texts"].append({"words": case["words"], "texts": case["texts"], "expected": [r.text(t) for t in case["texts"]]})
    for path in sorted(glob.glob(os.path.join(ROOT, "app/src/test/resources/regression/screens/*.json"))):
        raw = json.load(open(path))["raw"]
        texts = texts_in_raw(raw)
        words = texts[1:3]  # two of the screen's own texts stand in for names the person would give
        r = Redactor(words)
        cases["screens"].append({"file": os.path.basename(path), "words": words, "texts": texts,
                                 "expected": r.raw(raw)})
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w") as f:
        json.dump(cases, f, indent=1, ensure_ascii=False)
        f.write("\n")
    print(f"wrote {OUT}: {sum(len(c['texts']) for c in cases['texts'])} texts, {len(cases['screens'])} screens")


if __name__ == "__main__":
    main()
