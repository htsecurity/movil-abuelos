#!/usr/bin/env python3
"""Breaks the countdown before a call one way at a time and runs its two tests on each broken copy:
at least one must fail. Called by countdown_rules_selftest.sh, once both pass on the real code."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import shutil
import subprocess
import sys

OUT = Path(sys.argv[1]).resolve() / "mutants"
SRC = Path("src/org/abueloos/os")
RULES = "CountdownRules"

# What breaks, the file, a text that is there once, and what takes its place.
MUTANTS = [
    # Broken copies that the tests of 4e874c8 were asked about; 17 of them went unnoticed.
    ("the alarm asks only for a call", "SystemEventReceiver", "StatusCenter.callOnItsWay(context)", "StatusCenter.isInCall(context)"),
    ("the alarm drops the medicine", "SystemEventReceiver", "ReminderScheduler.deferForCall(context, r, true, day);", ""),
    ("the reminder drops the medicine", "ReminderActivity",
     "if (!isDemo(found)) ReminderScheduler.deferForCall(this, found, loud, day);", ""),
    ("the reminder asks only for a call", "ReminderActivity",
     "if (StatusCenter.callOnItsWay(this)) {", "if (StatusCenter.isInCall(this)) {"),
    ("an app opens over a medicine", "RemoteApps", "|| ReminderActivity.isOnScreen() ", ""),
    ("the first refusal is ignored", "RemoteApps", "RemoteOrder.Outcome busy = busy(c);\n        if (busy != null) return busy;",
     "RemoteOrder.Outcome busy = busy(c);"),
    ("the second refusal is ignored", "RemoteApps", "        busy = busy(c);\n        if (busy != null) return busy;", "        busy = busy(c);"),
    ("a video ring over the countdown", "CallBell", "||StatusCenter.callStarting()", ""),
    ("the countdown is never marked", "Sheet", "StatusCenter.countdownStarted(this,", "new Object().equals("),
    ("the mark stays after the countdown", "Sheet", "            StatusCenter.countdownEnded(this);\n", ""),
    ("a gap between the last number and the call", "Sheet", "StatusCenter.callPlaced(); // before", "// before"),
    ("NO LLAMAR does not stop the count", "Sheet",
     'by her");\n            finish();', 'by her");'),
    ("not her, and told as hers", "Sheet", "onCut.run();", "sayCancelled();"),
    ("the reasons swapped", RULES, "? Cut.HER : Cut.OTHER", "? Cut.OTHER : Cut.HER"),
    ("the home key is not hers", RULES, "wentHome = true;", ""),
    ("the lost focus is never told", "Sheet", "rules.focus(hasFocus, ", "rules.focus(true, "),
    ("any loss of focus cuts it", RULES, "now - lostAt >= FOCUS_GRACE_MS", "now >= lostAt"),
    ("a countdown is not a call on its way", "StatusCenter", "return isInCall(c) || callStarting();", "return isInCall(c);"),
    ("nothing ever starts a call", "StatusCenter",
     "return CALL_AHEAD.on(SystemClock.elapsedRealtime()) || AbueloInCallService.isConnecting();", "return false;"),
    ("a call still connecting is no call", "StatusCenter",
     "return CALL_AHEAD.on(SystemClock.elapsedRealtime()) || AbueloInCallService.isConnecting();",
     "return CALL_AHEAD.on(SystemClock.elapsedRealtime());"),
    ("connecting is not one of its states", "AbueloInCallService",
     "return state == Call.STATE_NEW || state == Call.STATE_CONNECTING || ", "return state == Call.STATE_NEW || "),
    ("a change of state clears the mark", "AbueloInCallService",
     "if (state != Call.STATE_RINGING) {\n                stopLoudRinging();",
     "StatusCenter.callArrived();\n            if (state != Call.STATE_RINGING) {\n                stopLoudRinging();"),
    ("the call screen is free during a countdown", "StatusCenter", "return callOnItsWay(c) || InCall", "return isInCall(c) || InCall"),
    ("the note of URGENCIA is never written", "HomeActivity",
     "StatusCenter.NOT_CALLED.write(CountdownRules.From.URGENT, SystemClock.elapsedRealtime());", ""),
    ("Home does not look for the note", "HomeActivity",
     "maybeSayRadioIsOn();\n        showNotCalled();", "maybeSayRadioIsOn();"),
    ("the scheduler does not wait", "ReminderScheduler", "if (StatusCenter.callScreenBusy(app) || VoiceSpeaker", "if (VoiceSpeaker"),
    ("bold text makes Home again", "AndroidManifest.xml", "fontWeightAdjustment|", ""),
    ("the countdown's mark has no limit", RULES, "(countdown != null && now < countdownUntil)", "(countdown != null)"),
    ("ten minutes of mark", RULES, "PLACED_MAX_MS = 10_000L", "PLACED_MAX_MS = 600_000L"),
    ("a call that is seen clears its mark", "StatusCenter", "return isInCall(c) || callStarting();",
     "if (!isInCall(c)) return callStarting();\n        CALL_AHEAD.arrived();\n        return true;"),
    ("URGENCIA over a call that came first", "HomeActivity",
     "if (StatusCenter.isInCall(this)) return;\n            lastLaunchAt", "lastLaunchAt"),
    ("no medicine is ever on screen", "ReminderActivity", "return onScreen > 0;", "return false;"),
    ("the key of 112 is never marked", "StatusCenter",
     "HELP_KEYS.countdownStarted(screen, SystemClock.elapsedRealtime(), CountdownRules.HELP_KEYS_MS);", ""),
    ("the key of 112 is there for ever", "StatusCenter", "HELP_KEYS.countdownEnded(screen);", ""),
    ("a medicine waits half an hour for the key of 112", RULES, "HELP_KEYS_MS = 120_000L", "HELP_KEYS_MS = 1_800_000L"),
    ("a medicine waits ten seconds for the key of 112", RULES, "HELP_KEYS_MS = 120_000L", "HELP_KEYS_MS = 10_000L"),
    ("the alarm does not ask about the key of 112", "SystemEventReceiver", " || StatusCenter.helpKeysUp()", ""),
    ("an app that the family opens over the key of 112", "RemoteApps", "|| StatusCenter.helpKeysUp() ", ""),
    ("the video call of the family waits for the key of 112", "CallBell", "||StatusCenter.callStarting()||!ring", "||StatusCenter.callStarting()||StatusCenter.helpKeysUp()||!ring"),
    ("a fasting alert over the key of 112", "ReminderScheduler", "StatusCenter.helpKeysUp() || StatusCenter.isFamily", "StatusCenter.isFamily"),
    # The note «not called».
    ("a Home made again loses the note", "HomeActivity", "        super.onCreate(state);\n",
     "        super.onCreate(state);\n        StatusCenter.NOT_CALLED.answered();\n"),
    ("a look spends the note", RULES, "            shownAt = now;\n", "            shownAt = now;\n            from = null;\n"),
    ("the note never ends", RULES, "from != null && now - since < NOT_CALLED_MS ?", "from != null ?"),
    ("the note lasts ten seconds", RULES, "NOT_CALLED_MS = 120_000L", "NOT_CALLED_MS = 10_000L"),
    ("the note over a call", RULES, "if (callOnItsWay || owed(now) == null)", "if (owed(now) == null)"),
    ("the note over a countdown", "HomeActivity", "next(notCalledIsUp(), StatusCenter.callOnItsWay(this),", "next(notCalledIsUp(), StatusCenter.isInCall(this),"),
    ("the note over a medicine", RULES, "if (sheetUp || medicine) return", "if (sheetUp) return"),
    ("the home key always answers", RULES, "if (sheetUp && frontSince", "if (true || sheetUp && frontSince"),
    ("the home key never answers", "HomeActivity", "homeKey(notCalledIsUp(), ", "homeKey(false, "),
    ("hidden under another app counts as seen", "HomeActivity", "homeKey(notCalledIsUp(), frontSince,", "homeKey(notCalledIsUp(), 1L,"),
    ("behind another screen counts as seen", RULES, "sheetUp && frontSince > 0L && now", "sheetUp && now"),
    ("the home key that brought her counts as seen", RULES, "SEEN_MS = 2_000L", "SEEN_MS = 0L"),
    ("a sheet that just came up counts as seen", RULES, "Math.max(frontSince, shownAt)", "frontSince"),
    ("Home never knows it was behind", "HomeActivity", "        handler.post(wentBehind);", "       "),
    ("Home is behind for ever", "HomeActivity", "        if (frontSince == 0L) frontSince = SystemClock.elapsedRealtime();\n", ""),
    ("VOLVER AL INICIO does not answer", "Ui", "if (((HomeActivity) activity).closeSheet()) return;",
     "if (Sheet.showing(activity) != null) {\n                Sheet.showing(activity).dismiss();\n                return;\n            }"),
    ("a key of the sheet does not answer", "HomeActivity",
     "                        StatusCenter.NOT_CALLED.answered();\n                        if (ask)", "                        if (ask)"),
    ("another URGENCIA keeps the note", "StatusCenter",
     "        NOT_CALLED.answered();\n        CALL_AHEAD.countdownStarted(", "        CALL_AHEAD.countdownStarted("),
    ("a call she placed keeps the note", "StatusCenter",
     "        NOT_CALLED.answered();\n        CALL_AHEAD.placed(", "        CALL_AHEAD.placed("),
    ("Home does not look again after a medicine", "HomeActivity",
     "if (from != null) handler.postDelayed(watchNotCalled, CountdownRules.NOT_CALLED_WATCH_MS);", ""),
    ("PREGUNTAR leaves no note", "AskActivity",
     "StatusCenter.NOT_CALLED.write(CountdownRules.From.ASK, SystemClock.elapsedRealtime());", ""),
    ("PREGUNTAR's note speaks of URGENCIA", "AskActivity", "CountdownRules.From.ASK,", "CountdownRules.From.URGENT,"),
    ("PREGUNTAR's key starts URGENCIA", "HomeActivity", "if (ask) openAsk(from == CountdownRules.From.ASK_112);\n                        else startUrgent();", "startUrgent();"),
    ("a new question keeps the note", "AskActivity", "        StatusCenter.NOT_CALLED.answered();\n", ""),
    # The count, the mark and Telecom.
    ("a call after NO LLAMAR", RULES, "if (over || !counting) return Step.NOTHING;", "if (!counting) return Step.NOTHING;"),
    ("the numbers start twice", RULES, "if (over || counting) return Step.NOTHING;", "if (over) return Step.NOTHING;"),
    ("a number less", RULES, "if (left > 0) return Step.SAY_NUMBER;", "if (left > 1) return Step.SAY_NUMBER;"),
    ("the count goes on over a call", RULES, "over = away || inCall ||", "over = away ||"),
    ("the count goes on with nobody looking", RULES, "over = away || inCall ||", "over = inCall ||"),
    ("each loss of focus starts the second again", RULES, "else if (lostAt == 0L) lostAt = now;", "else lostAt = now;"),
    ("the reason is told twice", RULES, "            told = true;\n            return cut(", "            return cut("),
    ("the power key is not hers", RULES, "return !screenOn || wentHome ?", "return wentHome ?"),
    ("another screen in front does not stop it", "Sheet", "if (paused == a) endBecauseLeft();", ""),
    ("the call is never placed", "Sheet", "                    if (onGo != null) onGo.run();\n", ""),
    ("the call arrives, still CONNECTING, and the mark goes", "AbueloInCallService",
     "super.onCallAdded(call);", "super.onCallAdded(call);\n        StatusCenter.callArrived();"),
    ("the call ends and the mark stays", "AbueloInCallService",
     "super.onCallRemoved(call);\n        StatusCenter.callArrived();", "super.onCallRemoved(call);"),
    ("arriving clears nothing", RULES, "placedUntil = 0L;", ""),
    ("a medicine that left is still on screen", "ReminderActivity", "onScreen = Math.max(0, onScreen - 1);", ""),
    ("the family panel over a call on its way", "HomeActivity",
     "if (StatusCenter.callOnItsWay(this)) {\n            // A direct", "if (StatusCenter.isInCall(this)) {\n            // A direct"),
    ("an app opens over a call on its way", "RemoteApps", "if (StatusCenter.callStarting() || StatusCenter.help", "if (StatusCenter.help"),
    # How Sheet, Home, PREGUNTAR and the scheduler are wired to the rules.
    ("the back key does not stop the count", "Sheet", "s.backAction = count::cancelByHer;", "s.backAction = () -> {};"),
    ("NO LLAMAR only closes the sheet", "Sheet", "null, count::cancelByHer);", "null, s::dismiss);"),
    ("a cut is told as a cancel", "Sheet", "digit, seconds, onGo, onCancel, onCut);\n        Key stop",
     "digit, seconds, onGo, onCancel, onCancel);\n        Key stop"),
    ("a cut of PREGUNTAR is told as a cancel", "Sheet", "name, avatar, seconds, onGo, onCancel, onCut);",
     "name, avatar, seconds, onGo, onCancel, onCancel);"),
    ("the count keeps the cancel as its cut", "Sheet", "this.onCut = onCut;", "this.onCut = onCancel;"),
    ("Home makes the note's sheet again every second", "HomeActivity", "notCalledSheet = Sheet.error(", "Sheet.error("),
    ("no time for Home to come after its key", RULES, "HOME_SETTLE_MS = 700L", "HOME_SETTLE_MS = 0L"),
    ("seven seconds until she is told", RULES, "HOME_SETTLE_MS = 700L", "HOME_SETTLE_MS = 7_000L"),
    ("Home looks again after a minute", RULES, "NOT_CALLED_WATCH_MS = 1_000L", "NOT_CALLED_WATCH_MS = 60_000L"),
    ("PREGUNTAR forgets the cut when made again", "AskActivity", "out.putBoolean(STATE_NOT_CALLED, notCalled);", ""),
    ("PREGUNTAR made again does not say the cut", "AskActivity",
     "notCalled ? getString(R.string.ask_not_called) : greeting()", "greeting()"),
    ("PREGUNTAR does not offer the call key", "AskActivity",
     "        offerCalls(people, false);\n        VoiceSpeaker.speak(this, lastReply);", "        VoiceSpeaker.speak(this, lastReply);"),
    # The 112 of PREGUNTAR after two misses.
    ("a cut of 112 is told to nobody", "AskActivity", "}, this::tell112NotCalled);", "}, () -> {});"),
    ("a cut of 112 is told as another call", "AskActivity", "}, this::tell112NotCalled);",
     "}, () -> tellNotCalled(AskBrain.callable(this)));"),
    ("a cut of 112 is told as a cancel", "Sheet", "seconds, onGo, null, onCut);", "seconds, onGo, null, null);"),
    ("a cut of 112 leaves no note", "AskActivity",
     "StatusCenter.NOT_CALLED.write(CountdownRules.From.ASK_112, SystemClock.elapsedRealtime());", ""),
    ("a cut of 112 offers no key", "AskActivity",
     "        offerSomebodyAnd112(getString(R.string.ask_112_not_called));\n        Voice", "        Voice"),
    ("a cut of 112 is not said", "AskActivity",
     "getString(R.string.ask_112_not_called));\n        VoiceSpeaker.speak(this, lastReply);",
     "getString(R.string.ask_112_not_called));"),
    ("Home's note opens PREGUNTAR without 112", "HomeActivity",
     "openAsk(from == CountdownRules.From.ASK_112)", "openAsk(false)"),
    ("PREGUNTAR does not read what Home's note asks", "AskActivity",
     "getIntent().getBooleanExtra(EXTRA_OFFER_112, false)", "false"),
    ("PREGUNTAR made again forgets 112", "AskActivity", "out.putBoolean(STATE_OFFERS_112, offers112);", ""),
    ("PREGUNTAR made again does not offer 112", "AskActivity",
     "if (offers112) offerSomebodyAnd112(getString(R.string.ask_112_not_called));", ""),
    ("a new question keeps 112 owed", "AskActivity", "        offers112 = false;\n        StatusCenter", "        StatusCenter"),
    ("a new count of 112 keeps the old cut", "AskActivity", "        offers112 = false;\n        Sheet", "        Sheet"),
    ("112 over a call that came first", "AskActivity",
     "if (StatusCenter.isInCall(this)) return; // never a second call on top\n            TelecomHelper.placeDirectCall(this, \"112\");",
     "TelecomHelper.placeDirectCall(this, \"112\");"),
    ("the medicine that waits is lost", "ReminderScheduler",
     "AbueloStore.ReminderItem r, boolean alarmRound, String day) {\n        if (alarmRound) {",
     "AbueloStore.ReminderItem r, boolean alarmRound, String day) {\n        if (r != null) return;\n        if (alarmRound) {"),
    ("nobody waits for the end of the call", "ReminderScheduler",
     "            startCallPoll(app, CALL_POLL_MS);\n", ""),
    ("the mark ends before the count", RULES, "MARK_MARGIN_MS = 5_000L", "MARK_MARGIN_MS = -12_000L"),
    ("the mark forgets the warning", RULES, "return warningMaxMs + left", "return left"),
]


def fails(command):
    run = subprocess.run(command, capture_output=True, text=True)
    return run.returncode != 0 and ("AssertionError" in run.stderr or "FAIL: " in run.stderr)


def noticed(number):
    name, file, old, new = MUTANTS[number]
    folder = OUT / str(number)
    path = folder / (file if "." in file else SRC / f"{file}.java")
    text = path.read_text(encoding="utf-8")
    if text.count(old) != 1:
        return f"{name}: its text is in {file} {text.count(old)} times, not once"
    path.write_text(text.replace(old, new), encoding="utf-8")
    if file != RULES:
        return None if fails(["python3", "-I", "tools/countdown_source_test.py", str(folder)]) else f"{name}: NOT NOTICED"
    build = subprocess.run(["javac", "-J-XX:TieredStopAtLevel=1", "-encoding", "UTF-8", "--release", "11", "-nowarn",
                            "-Xlint:-options", "-d", str(folder / "classes"), str(path), "tools/CountdownRulesSelfTest.java"],
                           capture_output=True, text=True)
    if build.returncode:
        return f"{name}: does not compile\n{build.stderr}"
    run = ["java", "-XX:TieredStopAtLevel=1", "-cp", str(folder / "classes"), "org.abueloos.os.CountdownRulesSelfTest"]
    return None if fails(run) else f"{name}: NOT NOTICED"


def copy(folder):
    shutil.copytree(SRC, folder / SRC)
    shutil.copy("AndroidManifest.xml", folder)
    for values in ("values", "values-it"):
        shutil.copytree(Path("res") / values, folder / "res" / values)


shutil.rmtree(OUT, ignore_errors=True)
copy(OUT / "whole")
if subprocess.run(["python3", "-I", "tools/countdown_source_test.py", str(OUT / "whole")], capture_output=True).returncode:
    raise SystemExit("FAIL: a copy with nothing broken does not pass")
for n in range(len(MUTANTS)):
    copy(OUT / str(n))
with ThreadPoolExecutor(4) as pool:
    problems = [p for p in pool.map(noticed, range(len(MUTANTS))) if p]
if problems:
    raise SystemExit("FAIL: " + "\nFAIL: ".join(problems))
shutil.rmtree(OUT)
print(f"countdown: {len(MUTANTS)} broken copies, all noticed")
