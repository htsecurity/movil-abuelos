#!/usr/bin/env python3
"""Prepares the app for NightDosesSelfTest: its sources, reading the hour from TestClock, so that a month
of nights passes in a second; the numbers of R; and two screens that Android need not draw, with the
methods that decide taken word for word: ReminderScreen, what ReminderActivity asks and notes, over
ReminderScreenParts; and AskPanel, what AskActivity answers and offers, over AskPanelParts."""
from pathlib import Path
import collections
import re
import sys

SRC = Path("src/org/abueloos/os")
CLOCK = [(re.compile(r"\bSystem\.currentTimeMillis\(\)"), "org.abueloos.os.TestClock.read()"),
         (re.compile(r"\bnew (?:java\.util\.)?Date\(\)"), "new java.util.Date(org.abueloos.os.TestClock.read())"),
         (re.compile(r"\b(?:java\.util\.)?Calendar\.getInstance\(\)"), "org.abueloos.os.TestClock.calendar()")]
TEST_CLOCK = """package org.abueloos.os;

public final class TestClock {
    public static long now;
    /** How far the hour has been moved by hand: what counts from when the phone was turned on does not notice. */
    public static long moved;
    /** After this many readings, tick runs once: midnight may fall between any two. */
    public static int readings = -1;
    public static Runnable tick;

    public static long uptime() {
        return now - moved;
    }

    public static long read() {
        if (readings >= 0 && readings-- == 0) tick.run();
        return now;
    }

    public static java.util.Calendar calendar() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(read());
        return c;
    }
}
"""
METHODS = ["void onNewIntent(", "void present(", "boolean isStale(", "boolean yieldScreenTo(", "void onYes(", "void onLater(",
           "void onUserLeaveHint(", "void onStop(", "void leaveForCall(", "void onDestroy(", "void finishQuietly(",
           "void announce(", "AbueloStore.ReminderItem findById(", "boolean isDemo(", "String clockWords("]
ASK_METHODS = ["void onResume(", "void onPause(", "boolean pillsChanged(", "void whenSheLooks(", "void helpKeys(", "String greeting(", "void onTalkPressed(", "void ask(", "void apply(",
               "boolean missedAgain(", "void offerSomebodyAnd112(", "void sayMessage(", "void openRadioNow(", "boolean canCountDown(",
               "void offerCallKeys(", "void startCountdown(", "void tellNotCalled(", "void countDownTo112(", "void tell112NotCalled(",
               "void offerCalls(", "void offerHelp(", "void offerChoices(", "void torchOff("]
CONSTANT = re.compile(r"^    (?:(?:public|private) )?static final (?:String|int|long|float) .*;$", re.M)


def on_test_clock(text):
    for reads, test in CLOCK:
        text = reads.sub(test, text)
    return text


def method(text, name, where):
    found = re.findall(rf"^    [\w ]*{re.escape(name)}", text, re.M)
    if len(found) != 1:
        raise SystemExit(f"FAIL: {where} has «{name}» {len(found)} times, not once")
    start = text.index(found[0])
    end = text.index("{", start) + 1
    depth = 1
    while depth:
        depth += {"{": 1, "}": -1}.get(text[end], 0)
        end += 1
    return text[start:end]


def screen(text, name="ReminderScreen", methods=METHODS, where="ReminderActivity"):
    return "\n\n".join(["package org.abueloos.os;", *re.findall(r"^import .*;$", text, re.M),
                        f"final class {name} extends {name}Parts {{",
                        f"    {name}(NightPhone phone) {{\n        super(phone);\n    }}", *CONSTANT.findall(text),
                        *(method(text, m, where).replace("private ", "", 1) for m in methods), "}\n"])


def ask_panel(text):
    return screen(text, "AskPanel", ASK_METHODS, "AskActivity")


def numbers():
    used = collections.defaultdict(set)
    for f in SRC.glob("*.java"):
        for kind, name in re.findall(r"(?<![\w.])R\.([a-z]+)\.(\w+)", f.read_text(encoding="utf-8")):
            used[kind].add(name)
    n = 0x7f000000
    lines = ["package org.abueloos.os;", "", "public final class R {"]
    for kind, names in sorted(used.items()):
        lines.append(f"    public static final class {kind} {{")
        for name in sorted(names):
            n += 1
            lines.append(f"        public static final int {name} = {n};")
        lines.append("    }")
    return "\n".join(lines + ["}", ""])


if __name__ == "__main__":
    out = Path(sys.argv[1])
    for folder in ("src", "screen"):
        (out / folder).mkdir(parents=True)
    for f in SRC.glob("*.java"):
        (out / "src" / f.name).write_text(on_test_clock(f.read_text(encoding="utf-8")), encoding="utf-8")
    (out / "src/TestClock.java").write_text(TEST_CLOCK, encoding="utf-8")
    (out / "src/R.java").write_text(numbers(), encoding="utf-8")
    (out / "screen/ReminderScreen.java").write_text(screen((out / "src/ReminderActivity.java").read_text(encoding="utf-8")), encoding="utf-8")
    (out / "screen/AskPanel.java").write_text(ask_panel((out / "src/AskActivity.java").read_text(encoding="utf-8")), encoding="utf-8")
