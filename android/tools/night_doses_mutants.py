#!/usr/bin/env python3
"""Breaks what keeps a dose on its own day one way at a time and runs NightDosesSelfTest on each broken
copy: it must fail. Called by night_doses_selftest.sh, once it passes on the real code."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import importlib.util
import os
import shutil
import subprocess
import sys

BUILT, JAR = Path(sys.argv[1]).resolve(), sys.argv[2]
OUT = BUILT / "mutants"
SRC = Path("src/org/abueloos/os")
SCHEDULER, SCREEN, RECEIVER, SYNC = "ReminderScheduler", "ReminderActivity", "SystemEventReceiver", "FamilySyncClient"
BRAIN, SAYINGS, ASK = "AskBrain", "AskSayings", "AskActivity"

# What breaks, the file, a text that is there once, and what takes its place.
MUTANTS = [
    # Which day a moment belongs to.
    ("a dose is of the day of the clock", SCHEDULER, "if (stillTheLast) then.add(Calendar.DAY_OF_YEAR, -1);", ""),
    ("the new dose begins at its hour, not half an hour before", SCHEDULER, "parseHmToMinutes(r.timeHm) - CONTEXT_BEFORE_MIN;", "parseHmToMinutes(r.timeHm);"),
    ("the new dose begins only at its ring", SCHEDULER, "parseHmToMinutes(r.timeHm) - CONTEXT_BEFORE_MIN;", "parseHmToMinutes(r.timeHm) + GRACE_MIN;"),
    ("a fasting alert may be yesterday's", SCHEDULER, "boolean stillTheLast = !r.fastingAlert && ", "boolean stillTheLast = "),
    ("a day still to come is believed", SCHEDULER, " || carried.compareTo(today()) > 0 ? doseDay(r)", " ? doseDay(r)"),
    ("the day that is carried is ignored", SCHEDULER, "carried == null || carried.isEmpty() ||", "carried != null ||"),
    ("a later yes does not count", SCHEDULER, "return day.compareTo(r.confirmedDate) <= 0 &&", "return day.equals(r.confirmedDate) &&"),
    ("a yes still to come counts", SCHEDULER, " && r.confirmedDate.compareTo(today()) <= 0;", ";"),
    ("after midnight nothing is offered after a call", SCHEDULER, "(day.equals(today) ? 0 : MINUTES_PER_DAY)", "0"),
    ("what is taken is offered after a call", SCHEDULER, "            if (isTaken(r, day)) continue;\n", ""),
    # Which ring comes next.
    ("the ring after midnight is lost by a sync", SCHEDULER, "else day.add(Calendar.DAY_OF_YEAR, -1); // y", "// y"),
    ("it looks a day less ahead", SCHEDULER, "DAYS_TO_LOOK = 3;", "DAYS_TO_LOOK = 2;"),
    ("the dose that is over rings again", SCHEDULER, " && iso.compareTo(over) > 0 &&", " &&"),
    ("the dose that is taken rings again", SCHEDULER, "iso.compareTo(over) > 0 && !isTaken(r, iso)", "iso.compareTo(over) > 0"),
    ("a ring after midnight is of its evening's date", SCHEDULER, "        if (ring >= MINUTES_PER_DAY) cal.add(Calendar.DAY_OF_YEAR, 1);\n", ""),
    ("what was put off rings although it is taken", SCHEDULER, "if (!isTaken(r, dayRinging(c, r, snooze)))", "if (r != null)"),
    ("what was put off is taken by today's yes", SCHEDULER, "if (!isTaken(r, dayRinging(c, r, snooze)))", "if (!isTaken(r, today()))"),
    ("what was put off is taken by a yes to the dose before the one it rings for", SCHEDULER,
     "if (!isTaken(r, dayRinging(c, r, snooze)))", "if (!isTaken(r, dayAsked(r, prefs(c).getString(keyAskAgainDay(r.id), \"\"))))"),
    ("a one-day alert is looked for on three days", SCHEDULER, "only != null ? 1 : DAYS_TO_LOOK", "DAYS_TO_LOOK"),
    ("a one-day alert put off before its alarm loses it", SCHEDULER, "scheduleNext(c, r, r.isOneDayOnly() ? \"\" : day);", "scheduleNext(c, r, day);"),
    ("a sync forgets what was put off", SCHEDULER, "if (snooze > now) {", "if (snooze < 0L) {"),
    # What was put off while the clock was ahead.
    ("what was put off with the clock ahead is believed", SCHEDULER, "if (snooze > now + LONGEST_SNOOZE_MS) {", "if (snooze < 0L) {"),
    ("any snooze is of a clock that was ahead", SCHEDULER, "if (snooze > now + LONGEST_SNOOZE_MS) {", "if (snooze > now) {"),
    ("what was put off with the clock ahead is forgotten", SCHEDULER, "long right = mayRingAgainAt(c, r, soon, now) ? soon : 0L;", "long right = 0L;"),
    ("what was put off with the clock ahead always rings soon", SCHEDULER, "long right = mayRingAgainAt(c, r, soon, now) ? soon : 0L;", "long right = soon;"),
    ("the new time of what was put off is not kept", SCHEDULER,
     "soon : 0L;\n        AbueloStore.setSnoozedUntil(c, r.id, right);\n", "soon : 0L;\n"),
    ("what was put off with the clock ahead keeps the wrong day", SCHEDULER, ".putString(keyAskAgainDay(r.id), day).putLong(", ".putLong("),
    ("what was put off with the clock ahead is of the day it carries", SCHEDULER,
     "String day = dayAsked(r, doseDay(r, meant.getTimeInMillis()));", "String day = dayAsked(r, prefs(c).getString(keyAskAgainDay(r.id), \"\"));"),
    ("what was put off with the clock ahead is of the last dose", SCHEDULER,
     "String day = dayAsked(r, doseDay(r, meant.getTimeInMillis()));", "String day = doseDay(r);"),
    ("what was put off with the clock ahead is of a day still to come", SCHEDULER,
     "String day = dayAsked(r, doseDay(r, meant.getTimeInMillis()));", "String day = doseDay(r, meant.getTimeInMillis());"),
    ("what was put off with the clock ahead rings before its hour", SCHEDULER,
     "        if (ringAt(r, parseHmToMinutes(r.timeHm), day) > now) return false;\n", ""),
    ("a fasting alert put off with the clock ahead rings at any hour", SCHEDULER,
     "        if (!r.fastingAlert) return true;\n", "        if (now > 0L) return true;\n"),
    ("what was put off is lost when the clock is put back for a moment", SCHEDULER, ".putLong(keyFarSnooze(r.id), snooze)", ""),
    ("what was put off with the clock ahead comes back at any distance", SCHEDULER, "before > now && before <= now + LONGEST_SNOOZE_MS", "before > now"),
    ("what was put off before a clock put back rings after her yes", SCHEDULER,
     "                .remove(keyFarSnooze(reminderId))\n", ""),
    ("what was put off with the clock ahead comes back on that date", SCHEDULER, "day).remove(keyFarSnooze(reminderId))", "day)"),
    # The day of what is asked again.
    ("what was put off does not keep its day", SCHEDULER, ".putString(keyAskAgainDay(reminderId), day).remove(", ".remove("),
    ("what was put off keeps the day of the clock", SCHEDULER, "putString(keyAskAgainDay(reminderId), day)", "putString(keyAskAgainDay(reminderId), today())"),
    ("what rings again is of the day of the clock", SCHEDULER, "if (again.compareTo(now) >= 0) return again;", "if (now != null) return today();"),
    ("what rings again is always the new dose", SCHEDULER, "return nextRang ? now : again;", "return now;"),
    ("what rings again is always the old dose", SCHEDULER, "return nextRang ? now : again;", "return again;"),
    ("the ring arms the day after the clock's", SCHEDULER, "r.isOneDayOnly() ? \"\" : day);", "r.isOneDayOnly() ? \"\" : today());"),
    ("the ring repeats as the clock's day", SCHEDULER, "        armRepeat(c, r, day);\n        return day;", "        armRepeat(c, r, today());\n        return day;"),
    ("the ring says the day of the clock", SCHEDULER, "        armRepeat(c, r, day);\n        return day;", "        armRepeat(c, r, day);\n        return today();"),
    ("the round begins again at midnight", SCHEDULER, "int done = day.equals(p.getString(", "int done = today().equals(p.getString("),
    ("the round is noted with the clock's day", SCHEDULER, ".putString(keyEpisodeDay(r.id), day)", ".putString(keyEpisodeDay(r.id), today())"),
    ("no answer is noted for the clock's day", SCHEDULER, "putString(keyUnanswered(reminderId), day)", "putString(keyUnanswered(reminderId), today())"),
    # Her yes.
    ("her yes is noted for the clock's day", SCHEDULER, "markReminderConfirmed(c, r.id, day);", "markReminderConfirmed(c, r.id, today());"),
    ("after her yes, the day after the clock's", SCHEDULER, "scheduleNext(c, r.withConfirmedDate(day), day);", "scheduleNext(c, r.withConfirmedDate(day), today());"),
    ("the screen says yes for the clock's day", SCREEN, "ReminderScheduler.dayAnswered(target, doseDay);", "ReminderScheduler.today();"),
    ("the screen believes a day still to come", SCREEN, "ReminderScheduler.dayAnswered(target, doseDay);", "doseDay;"),
    ("yesterday's screen says yes only for yesterday", SCREEN, "ReminderScheduler.dayAnswered(target, doseDay);", "ReminderScheduler.dayAsked(target, doseDay);"),
    ("yesterday's screen says yes for the new dose half an hour before its hour", SCHEDULER, "String due = dayOf(last);", "String due = doseDay(r);"),
    ("yesterday's screen says yes for the new dose only from its ring", SCHEDULER,
     "if (minutesOfDay(last) < parseHmToMinutes(r.timeHm)) last", "if (minutesOfDay(last) < parseHmToMinutes(r.timeHm) + GRACE_MIN) last"),
    ("yesterday's screen says yes for the clock's day", SCHEDULER, "        if (minutesOfDay(last) < parseHmToMinutes(r.timeHm)) last.add(Calendar.DAY_OF_YEAR, -1);\n", ""),
    ("a yes to a dose offered before its hour is yesterday's", SCHEDULER, "return due.compareTo(asked) > 0 ? due : asked;", "return due;"),
    ("a yes the day after is for another fasting alert", SCHEDULER, "        if (r.fastingAlert) return asked;\n", ""),
    ("the family is told the clock's day", SYNC, "body.put(\"confirmed_date\", day);", "body.put(\"confirmed_date\", ReminderScheduler.today());"),
    ("the family loses the yes of a later dose", SYNC, "\"&confirmed_date=lt.\" + enc(day);", "\"\";"),
    # The screen.
    ("the alarm does not say the day", RECEIVER, "                    .putExtra(ReminderActivity.EXTRA_DOSE_DAY, day)\n", ""),
    ("the screen takes the clock's day", SCREEN, "        doseDay = day;\n", "        doseDay = ReminderScheduler.today();\n"),
    ("a screen made again shows what it was opened for", SCREEN, "        setIntent(intent); // a recreated screen shows this reminder again\n", ""),
    ("a screen that does not say the day is today's", SCREEN, "if (day == null) day = ReminderScheduler.doseDay(found);", "if (day == null) day = ReminderScheduler.today();"),
    ("last night's is stale by today's yes", SCREEN, "return ReminderScheduler.isTaken(found, day);", "return ReminderScheduler.today().equals(found.confirmedDate);"),
    ("AVÍSAME LUEGO is for the clock's day", SCREEN,
     "boolean snoozed = isDemo(item) || ReminderScheduler.snoozeOrSkip(this, item, ReminderScheduler.SNOOZE_MIN, doseDay);",
     "boolean snoozed = isDemo(item) || ReminderScheduler.snoozeOrSkip(this, item, ReminderScheduler.SNOOZE_MIN, ReminderScheduler.today());"),
    ("the home key is for the clock's day", SCREEN,
     "        if (!isDemo(item)) ReminderScheduler.snoozeOrSkip(this, item, ReminderScheduler.SNOOZE_MIN, doseDay);",
     "        if (!isDemo(item)) ReminderScheduler.snoozeOrSkip(this, item, ReminderScheduler.SNOOZE_MIN, ReminderScheduler.today());"),
    ("a screen the system closes is of the clock's day", SCREEN,
     "                ReminderScheduler.snoozeOrSkip(this, item, ReminderScheduler.SNOOZE_MIN, doseDay);",
     "                ReminderScheduler.snoozeOrSkip(this, item, ReminderScheduler.SNOOZE_MIN, ReminderScheduler.today());"),
    ("last night's screen keeps the morning's quiet", SCREEN,
     "(isDemo(item) || !ReminderScheduler.hasGivenUp(this, item.id, doseDay))", "(isDemo(item) || !ReminderScheduler.hasGivenUp(this, item.id, ReminderScheduler.today()))"),
    ("the one that waits for the screen is of the clock's day", SCREEN, "found.id, BUSY_RETRY_MIN, day);", "found.id, BUSY_RETRY_MIN, ReminderScheduler.today());"),
    # Calls.
    ("a ring during a call is of the clock's day", RECEIVER, "deferForCall(context, r, true, day);", "deferForCall(context, r, true, ReminderScheduler.today());"),
    ("a screen that leaves for a call is of the clock's day", SCREEN,
     "if (!isDemo(item)) ReminderScheduler.deferForCall(this, item, alarmRound, doseDay);", "if (!isDemo(item)) ReminderScheduler.deferForCall(this, item, alarmRound, ReminderScheduler.today());"),
    ("a screen that a call closes is of the clock's day", SCREEN,
     "                ReminderScheduler.deferForCall(this, item, alarmRound, doseDay);", "                ReminderScheduler.deferForCall(this, item, alarmRound, ReminderScheduler.today());"),
    ("the round after a call is of the clock's day", SCREEN, "ReminderScheduler.startRepeats(this, item, day);", "ReminderScheduler.startRepeats(this, item, ReminderScheduler.today());"),
    ("after a call it is of the clock's day", SCHEDULER, "show(app, r.id, true, waiting.get(id), days.get(id));", "show(app, r.id, true, waiting.get(id), today());"),
    ("the backup of a call is of the clock's day", SCHEDULER, "System.currentTimeMillis() + CALL_BACKUP_MS, day);", "System.currentTimeMillis() + CALL_BACKUP_MS, today());"),
    ("what waits for a call is taken by today's yes", SCHEDULER, "isTaken(r, days.get(id))", "isTaken(r, \"\")"),
    ("what is offered after a call is of the clock's day", SCHEDULER, "show(app, due.id, true, false, doseDay(due));", "show(app, due.id, true, false, today());"),
    ("the scheduler's screen does not say the day", SCHEDULER, "                .putExtra(ReminderActivity.EXTRA_DOSE_DAY, day)\n", ""),
    # What PREGUNTAR says of them.
    ("PREGUNTAR speaks of the clock's day", BRAIN, "String day = ReminderScheduler.dayTold(c, r, at);", "String day = today;"),
    ("PREGUNTAR speaks of the day of the dose, also in the morning", BRAIN, "ReminderScheduler.dayTold(c, r, at);", "ReminderScheduler.doseDay(r);"),
    ("PREGUNTAR does not know what was put off", SCHEDULER, "        if (again > now) {\n", "        if (again < 0L) {\n"),
    ("PREGUNTAR forgets last night's in the small hours", SCHEDULER, "        then.add(Calendar.DAY_OF_YEAR, -1);\n        return dayOf(then);\n    }\n\n    /** Her yes",
     "        return dayOf(then);\n    }\n\n    /** Her yes"),
    ("last night's lasts all day for PREGUNTAR", SCHEDULER, "minutesOfDay(then) >= SMALL_HOURS_END_MIN || ", ""),
    ("in the small hours every dose is yesterday's", SCHEDULER, " || parseHmToMinutes(r.timeHm) < NIGHT_FROM_MIN) return today;", ") return today;"),
    ("last night's is still to come", BRAIN, "r.fastingAlert, !day.equals(today)));", "r.fastingAlert, false));"),
    ("last night's goes after the morning's", BRAIN, "AskSayings.Pill::minutes", "p -> p.hour * 60 + p.minute"),
    ("no word of care for last night's", SAYINGS, "!p.confirmed && p.past(now)", "!p.confirmed && !p.dayBefore && p.past(now)"),
    # PREGUNTAR under the reminder.
    ("PREGUNTAR talks over the medicine", ASK, "        if (visible) say.run();\n", "        if (turn >= 0) say.run();\n"),
    ("what PREGUNTAR had to say is lost", ASK, "        else onReturn = say;\n", ""),
    ("PREGUNTAR's card still says no after her yes", ASK, "        boolean changed = pillsChanged();\n", "        boolean changed = false;\n"),
    ("PREGUNTAR does not say what her yes has changed", ASK, "        else if (changed) screen.read();\n", ""),
    ("PREGUNTAR says again what has not changed", ASK, "        if (now.equals(lastReply)) return false;\n", ""),
    ("PREGUNTAR comes back to «Te escucho…»", ASK, "        if (cut) screen.showMessage(greeting());", "       "),
    ("a medicine takes the key of 112 from under her finger", RECEIVER, " || StatusCenter.helpKeysUp()", ""),
    ("what waits for the key of 112 does not wait", SCHEDULER, "VoiceSpeaker.hasWaitingAmbient() || StatusCenter.helpKeysUp()", "VoiceSpeaker.hasWaitingAmbient()"),
    ("PREGUNTAR does not say that 112 is there", ASK, "        if (up && visible) StatusCenter.helpKeysShown(this);\n        else StatusCenter", "        StatusCenter"),
    ("the keys of help that are gone still count", ASK, "        helpKeys(false);\n        screen.showAnswer(", "        screen.showAnswer("),
    ("the keys of help count when she has left", ASK, "        visible = false;\n        StatusCenter.helpKeysGone(this);\n", "        visible = false;\n"),
    ("not understood twice is not help", ASK, "who.phone)), sos);\n        }\n        helpKeys(true);\n", "who.phone)), sos);\n        }\n"),
    ("asking for help is not help", ASK, "screen.emergencyKey());\n        helpKeys(true);\n", "screen.emergencyKey());\n"),
    ("the light goes off and takes 112 with it", ASK, "            if (!helpUp) screen.showQuestions();\n", "            screen.showQuestions();\n"),
    ("PREGUNTAR goes on listening under the medicine", ASK, "cut = listener.isListening();\n        listener.destroy();\n", "cut = listener.isListening();\n"),
]

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("prepare", "tools/night_doses/prepare.py")
prepare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare)
# The screens that are not drawn: each is made again from its broken copy.
DRAWN = {SCREEN: ("ReminderScreen", prepare.screen), ASK: ("AskPanel", prepare.ask_panel)}


def tool(*command):
    return subprocess.run(command, capture_output=True, text=True)


def javac(folder, path, source):
    return tool("javac", "-J-XX:TieredStopAtLevel=1", "-encoding", "UTF-8", "--release", "11", "-nowarn", "-Xlint:-options",
                "-cp", os.pathsep.join(map(str, path)), "-d", str(folder / "classes"), str(source))


def noticed(number):
    name, file, old, new = MUTANTS[number]
    text = (SRC / f"{file}.java").read_text(encoding="utf-8")
    if text.count(old) != 1:
        return f"{name}: its text is in {file} {text.count(old)} times, not once"
    folder = OUT / str(number)
    folder.mkdir()
    broken = folder / f"{file}.java"
    broken.write_text(prepare.on_test_clock(text.replace(old, new)), encoding="utf-8")
    built = [folder / "classes", *(BUILT / part for part in ("app", "android", "real")), JAR]
    build = javac(folder, [BUILT / "real", JAR], broken)
    if file in DRAWN and not build.returncode:
        name_there, methods_of = DRAWN[file]
        screen = folder / f"{name_there}.java"
        screen.write_text(methods_of(broken.read_text(encoding="utf-8")), encoding="utf-8")
        build = javac(folder, built, screen)
    if build.returncode:
        return f"{name}: does not compile\n{build.stderr}"
    run = tool("java", "-Dstdout.encoding=UTF-8", "-cp", os.pathsep.join(map(str, built)), "org.abueloos.os.NightDosesSelfTest", "broken")
    if "FAIL: " in run.stdout:
        return None
    return f"{name}: NOT NOTICED\n{run.stderr}"


shutil.rmtree(OUT, ignore_errors=True)
OUT.mkdir(parents=True)
with ThreadPoolExecutor(4) as pool:
    problems = [p for p in pool.map(noticed, range(len(MUTANTS))) if p]
if problems:
    raise SystemExit("FAIL: " + "\nFAIL: ".join(problems))
shutil.rmtree(OUT)
print(f"night doses: {len(MUTANTS)} broken copies, all noticed")
