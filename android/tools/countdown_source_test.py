#!/usr/bin/env python3
"""Source checks for a call that is about to be placed: whatever opens or speaks by itself waits for
it as for a call, every screen this app opens is classified here, and Sheet and Home do what
CountdownRules answers (its own test runs on the JVM). countdown_mutants.py breaks all of it."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ANDROID = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1]
SRC = ANDROID / "src/org/abueloos/os"
NS = "{http://schemas.android.com/apk/res/android}"
OPENS = re.compile(r"\bstartActivit(?:y|ies|yForResult|yIfNeeded)\(")
WAITS = re.compile(r"StatusCenter\.(?:callOnItsWay|callStarting|callScreenBusy)\(")
METHOD = re.compile(r"^    (?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|private|protected|static|final|synchronized)\s+)*[\w<>\[\].]+\s+(\w+)\s*\([^;{]*\)[^;{]*\{", re.M)

# Opens a screen or speaks with nobody touching the phone: it must wait for a call on its way.
BY_ITSELF = {
    ("SystemEventReceiver.java", "onReceive"), ("ReminderScheduler.java", "onScreenOn"),
    ("ReminderScheduler.java", "checkCallEnded"), ("ReminderActivity.java", "present"),
    ("ReminderActivity.java", "playVoice"), ("RemoteApps.java", "busy"), ("CallBell.java", "handle"),
    ("PowerWatcher.java", "startFrameIfIdle"), ("PowerWatcher.java", "isQuietMoment"),
    ("PhotosActivity.java", "onCreate"), ("PhotosActivity.java", "slideshowAllowed"),
    ("AskActivity.java", "openRadioNow"), ("HomeActivity.java", "openFamily"),
    ("NoticeCenter.java", "announceArrival"), ("NoticeCenter.java", "chimeForCallLog"),
    ("VoiceSpeaker.java", "speakAmbient"), ("VoiceSpeaker.java", "checkAmbient"), ("EventVoice.java", "busy"),
}
# Opens a screen after one of the checks above, in the same step.
CHECKED_BEFORE = {("ReminderScheduler.java", "show"), ("RemoteApps.java", "open")}
# Opens a screen because she (or the family with the phone in hand) touched a key, because a call is
# already there, or while the app itself is being updated or tested.
TOUCHED = {
    "AbueloInCallService.java", "DialerActivity.java", "FamilyActivity.java", "HelpDesk.java", "InternetActivity.java",
    "Lines.java", "LinesActivity.java", "NoticeActivity.java", "RadioActivity.java", "RingScreen.java",
    "TelecomHelper.java", "TitleBar.java", "Ui.java", "VideoActivity.java", "WebOwnTask.java", "AskScreen.java",
}
TOUCHED_METHODS = {
    ("HomeActivity.java", "launchTile"), ("HomeActivity.java", "openNotice"),
    ("HomeActivity.java", "openAsk"), ("AskActivity.java", "offerChoices"),
    ("SystemEventReceiver.java", "backHome"), ("RemoteConfigReceiver.java", "askText"),
}


def code(name):
    text = (SRC / name).read_text(encoding="utf-8")
    return re.sub(r"/\*.*?\*/|(?<![:\"])//[^\n]*", "", text, flags=re.S)


def block(text, start):
    depth, i = 1, start
    while depth and i < len(text):
        depth += {"{": 1, "}": -1}.get(text[i], 0)
        i += 1
    return text[start:i]


def methods(text):
    return [(m.group(1), block(text, m.end())) for m in METHOD.finditer(text)]


def bodies(name, method):
    return [b for n, b in methods(code(name)) if n == method]


errors = []
for name, method in sorted(BY_ITSELF):
    found = bodies(name, method)
    if not found:
        errors.append(f"{name} has no method {method}")
    elif not any(WAITS.search(b) for b in found):
        errors.append(f"{name}:{method} does not wait for a call that is about to be placed")
for path in sorted(SRC.glob("*.java")):
    if path.name in TOUCHED:
        continue
    text = code(path.name)
    seen = 0
    for name, body in methods(text):
        hits = OPENS.findall(body)
        seen += len(hits)
        key = (path.name, name)
        if hits and key not in BY_ITSELF | CHECKED_BEFORE | TOUCHED_METHODS:
            errors.append(f"{path.name}:{name} opens a screen: say in this test whether it opens by itself")
        elif hits and key in BY_ITSELF:
            first = WAITS.search(body)
            if first and first.start() > OPENS.search(body).start():
                errors.append(f"{path.name}:{name} opens a screen before asking")
    if seen < len(OPENS.findall(text)):
        errors.append(f"{path.name} opens a screen outside the methods this test can read")

refusals = (bodies("RemoteApps.java", "busy") or [""])[0]
for asked in ("isInCall(", "callStarting(", "StatusCenter.helpKeysUp(", "ReminderActivity.isOnScreen(", "EventVoice.isTelling(",
              "NoticeActivity.isTellingEvent("):
    if asked not in refusals:
        errors.append(f"RemoteApps.busy does not ask {asked[:-1]}")
# A video ring of the family may be the help: it does not wait for the key of 112.
if "helpKeysUp" in code("CallBell.java"):
    errors.append("a video call of the family waits for the key of 112")
if "Ahora está atendiendo un aviso. Prueba en un minuto." not in code("ItalianReceipt.java"):
    errors.append("the new answer to an order has no Italian text for her phone")


def squeeze(text):
    return re.sub(r"\s+", " ", text)


def inner(name, start, method):
    """A method of a class inside another: one level deeper than METHOD reads."""
    text = code(name)
    body = block(text, text.index("{", text.index(start)) + 1)
    return "".join(b for n, b in methods(re.sub(r"(?m)^    ", "", body)) if n == method)


# What stays in Android: each method has these pieces, in this order.
DOES = {
    ("StatusCenter.java", "callOnItsWay"): ["{ return isInCall(c) || callStarting(); }"],
    ("StatusCenter.java", "callStarting"): [
        "return CALL_AHEAD.on(SystemClock.elapsedRealtime()) || AbueloInCallService.isConnecting();"],
    ("AbueloInCallService.java", "isConnecting"): [
        "return state == Call.STATE_NEW || state == Call.STATE_CONNECTING || state == Call.STATE_SELECT_PHONE_ACCOUNT;"],
    ("StatusCenter.java", "callScreenBusy"): [
        "return callOnItsWay(c) || InCallActivity.endCardBusy() || VoiceSpeaker.isSpeaking();"],
    ("StatusCenter.java", "countdownStarted"): [
        "NOT_CALLED.answered();", "CALL_AHEAD.countdownStarted(countdown, SystemClock.elapsedRealtime(), maxMs);"],
    ("StatusCenter.java", "countdownEnded"): ["CALL_AHEAD.countdownEnded(countdown);"],
    ("StatusCenter.java", "callPlaced"): [
        "NOT_CALLED.answered();", "CALL_AHEAD.placed(SystemClock.elapsedRealtime());"],
    ("StatusCenter.java", "callArrived"): ["CALL_AHEAD.arrived();"],
    ("AbueloInCallService.java", "onCallRemoved"): ["super.onCallRemoved(call); StatusCenter.callArrived();"],
    ("TelecomHelper.java", "placeDirectCall"): ["StatusCenter.callPlaced();", "tm.placeCall("],
    ("SystemEventReceiver.java", "onReceive"): [
        "if (StatusCenter.callOnItsWay(context) || StatusCenter.helpKeysUp()) {"
        " ReminderScheduler.deferForCall(context, r, true, day); return; }",
        "context.startActivity(ui);"],
    ("ReminderActivity.java", "present"): [
        "if (StatusCenter.callOnItsWay(this)) {"
        " if (!isDemo(found)) ReminderScheduler.deferForCall(this, found, loud, day);"
        " if (item == null || item.id.equals(found.id)) finishQuietly(); return; }", "build();"],
    ("ReminderScheduler.java", "deferForCall"): [
        "{ if (alarmRound) { SharedPreferences p = prefs(c); if (p.getLong(keyRepeatAt(r.id), 0L) > 0L) {"
        " int done = p.getInt(keyRepeats(r.id), 0);"
        " SharedPreferences.Editor e = p.edit().remove(keyRepeatAt(r.id));"
        " if (done > 0) e.putInt(keyRepeats(r.id), done - 1); e.apply(); }"
        " askAgainAt(c, r.id, System.currentTimeMillis() + CALL_BACKUP_MS, day); }"
        " waitForCallEnd(c, r.id, alarmRound, day); }"],
    ("ReminderScheduler.java", "askAgainAt"): [
        "AbueloStore.setSnoozedUntil(c, reminderId, at); scheduleAtMillis(c, reminderId, at); }"],
    ("ReminderScheduler.java", "waitForCallEnd"): [
        "{ Context app = c.getApplicationContext(); synchronized (WAITING_FOR_CALL) {",
        "WAITING_FOR_CALL.put(reminderId, alarmRound || Boolean.TRUE.equals(before)); startCallPoll(app, CALL_POLL_MS);"],
    ("ReminderScheduler.java", "checkCallEnded"): [
        "{ if (StatusCenter.isInCall(app)) {", "MAIN.postDelayed(() -> checkCallEnded(app), CALL_POLL_MS); return; }",
        "if (StatusCenter.callScreenBusy(app) || VoiceSpeaker.hasWaitingAmbient() || StatusCenter.helpKeysUp()) {"
        " MAIN.postDelayed(() -> checkCallEnded(app), CALL_SCREEN_POLL_MS); return; } showAfterCall(app); }"],
    # The key of 112 in PREGUNTAR: a medicine waits for it, two minutes at most. What it does is in night_doses_selftest.sh.
    ("StatusCenter.java", "helpKeysShown"): [
        "HELP_KEYS.countdownStarted(screen, SystemClock.elapsedRealtime(), CountdownRules.HELP_KEYS_MS);"],
    ("StatusCenter.java", "helpKeysGone"): ["HELP_KEYS.countdownEnded(screen);"],
    ("StatusCenter.java", "helpKeysUp"): ["{ return HELP_KEYS.on(SystemClock.elapsedRealtime()); }"],
    ("ReminderScheduler.java", "onScreenOn"): [
        "if (StatusCenter.callOnItsWay(app) || StatusCenter.helpKeysUp() || StatusCenter.isFamilyMaintenance(app)) return;"],
    ("ReminderActivity.java", "onStart"): ["onScreen++;"],
    ("ReminderActivity.java", "onStop"): ["onScreen = Math.max(0, onScreen - 1);"],
    ("ReminderActivity.java", "isOnScreen"): ["return onScreen > 0;"],
    ("RemoteApps.java", "busy"): [
        "{ if (isInCall(c)) { return RemoteOrder.Outcome.failed(",
        "if (StatusCenter.callStarting() || StatusCenter.helpKeysUp() || ReminderActivity.isOnScreen()", "{ return RemoteOrder.Outcome.failed(",
        "return null;"],
    ("CallBell.java", "handle"): [
        'if(!kind.equals("invite")||busy()||StatusCenter.callStarting()||!ring.isEmpty())return;', "startActivity(open)"],
    ("RemoteApps.java", "open"): [
        "RemoteOrder.Outcome busy = busy(c); if (busy != null) return busy;", "approve(c, pkg);",
        "busy = busy(c); if (busy != null) return busy; wakeScreen(c);", "c.startActivity("],
    ("HomeActivity.java", "openFamily"): [
        "{ if (StatusCenter.callOnItsWay(this)) { if (StatusCenter.isInCall(this)) VoiceSpeaker.speak(this,",
        "return; }", "startActivity("],
    ("HomeActivity.java", "startUrgent"): [
        "() -> { if (StatusCenter.isInCall(this)) return;", "TelecomHelper.placeDirectCall(this, who.phone);",
        "}, null, this::tellNotCalled);"],
    ("HomeActivity.java", "onResume"): [
        "inFront = true; handler.removeCallbacks(wentBehind);"
        " if (frontSince == 0L) frontSince = SystemClock.elapsedRealtime();", "showNotCalled();"],
    ("HomeActivity.java", "onPause"): [
        "inFront = false;", "super.onPause();", "handler.post(wentBehind);",
        "handler.removeCallbacks(watchNotCalled);"],
    ("HomeActivity.java", "onNewIntent"): [
        "StatusCenter.NOT_CALLED.homeKey(notCalledIsUp(), frontSince, SystemClock.elapsedRealtime());", "sheet.dismiss();"],
    ("HomeActivity.java", "onBackAction"): ["if (closeSheet()) return;"],
    ("HomeActivity.java", "closeSheet"): [
        "if (notCalledIsUp()) StatusCenter.NOT_CALLED.answered(); sheet.dismiss(); return true;"],
    ("HomeActivity.java", "notCalledIsUp"): ["return notCalledSheet != null && notCalledSheet.isShowing();"],
    ("HomeActivity.java", "tellNotCalled"): [
        "StatusCenter.NOT_CALLED.write(CountdownRules.From.URGENT, SystemClock.elapsedRealtime());",
        "if (!showNotCalled()) VoiceSpeaker.speak(this, getString(R.string.home_urgent_not_called));"],
    ("HomeActivity.java", "showNotCalled"): [
        "if (!inFront) return false;", "from = StatusCenter.NOT_CALLED.owed(now);",
        "StatusCenter.NOT_CALLED.next(notCalledIsUp(), StatusCenter.callOnItsWay(this),"
        " ReminderActivity.isOnScreen(), now);",
        "if (next == CountdownRules.Do.HIDE) notCalledSheet.dismiss();", "if (next == CountdownRules.Do.SHOW) {",
        "ask = from != CountdownRules.From.URGENT;", "notCalledSheet = Sheet.error(this,", "ask ? R.string.ask_not_called : R.string.home_urgent_not_called",
        "ask ? R.string.tile_ask : R.string.btn_sos",
        "StatusCenter.NOT_CALLED.answered(); if (ask) openAsk(from == CountdownRules.From.ASK_112); else startUrgent();",
        "if (from != null) handler.postDelayed(watchNotCalled, CountdownRules.NOT_CALLED_WATCH_MS);", "return notCalledIsUp();"],
    ("HomeActivity.java", "openAsk"): [
        "startActivity(new Intent(this, AskActivity.class).putExtra(AskActivity.EXTRA_OFFER_112, offer112));"],
    ("Ui.java", "goHome"): ["if (((HomeActivity) activity).closeSheet()) return;"],
    ("Sheet.java", "countdown"): [
        "new Countdown(a, s, digit, seconds, onGo, onCancel, onCut);",
        "Ui.key(a, Key.Kind.STOP,", "null, count::cancelByHer);", "s.addKey(stop,",
        "s.backAction = count::cancelByHer;", "count.start(warning);"],
    ("AskActivity.java", "onCreate"): [
        "notCalled = savedInstanceState != null && savedInstanceState.getBoolean(STATE_NOT_CALLED);",
        "offers112 = savedInstanceState != null ? savedInstanceState.getBoolean(STATE_OFFERS_112)"
        " : getIntent().getBooleanExtra(EXTRA_OFFER_112, false);",
        "screen.showMessage(notCalled ? getString(R.string.ask_not_called) : greeting());",
        "if (offers112) offerSomebodyAnd112(getString(R.string.ask_112_not_called)); screen.read();"],
    ("AskActivity.java", "onSaveInstanceState"): [
        "out.putBoolean(STATE_NOT_CALLED, notCalled);", "out.putBoolean(STATE_OFFERS_112, offers112);"],
    ("AskActivity.java", "ask"): ["notCalled = false; offers112 = false; StatusCenter.NOT_CALLED.answered();"],
    ("AskActivity.java", "startCountdown"): [
        "() -> { if (StatusCenter.isInCall(this)) return;", "TelecomHelper.placeDirectCall(this, who.phone);",
        "}, () -> tellNotCalled(people));"],
    ("AskActivity.java", "tellNotCalled"): [
        "notCalled = true;",
        "StatusCenter.NOT_CALLED.write(CountdownRules.From.ASK, SystemClock.elapsedRealtime());",
        "lastReply = getString(R.string.ask_not_called);", "screen.showAnswer(lastReply, null, false);",
        "offerCalls(people, false);", "VoiceSpeaker.speak(this, lastReply);"],
    # The 112 of the screen after two misses. The 112 of the help screen calls at once: it has no count to cut.
    ("AskActivity.java", "countDownTo112"): [
        "offers112 = false; Sheet.countdownTo112(this,", "if (StatusCenter.isInCall(this)) return;",
        'TelecomHelper.placeDirectCall(this, "112");', "}, this::tell112NotCalled);"],
    ("AskActivity.java", "tell112NotCalled"): [
        "notCalled = true; offers112 = true;",
        "StatusCenter.NOT_CALLED.write(CountdownRules.From.ASK_112, SystemClock.elapsedRealtime());",
        "offerSomebodyAnd112(getString(R.string.ask_112_not_called));", "VoiceSpeaker.speak(this, lastReply);"],
    ("AskScreen.java", "emergencyKey"): ['TelecomHelper.placeDirectCall(a, "112")'],
    ("Sheet.java", "countdownTo112"): ["seconds, onGo, null, onCut);"],
}
COUNTDOWN_DOES = {
    "start": ["StatusCenter.countdownStarted(this, rules.markMs(Ui.COUNTDOWN_SPEECH_MAX_MS, Ui.COUNTDOWN_STEP_MS));",
              "registerActivityLifecycleCallbacks(this);",
              "addOnWindowFocusChangeListener(this);", "onWindowFocusChanged(decor.hasWindowFocus());",
              "VoiceSpeaker.speakThen(a, warning, startTicks);", "postDelayed(startTicks, Ui.COUNTDOWN_SPEECH_MAX_MS);"],
    "startTicks": ["obey(rules.startNumbers(isAway(), StatusCenter.isInCall(a), SystemClock.uptimeMillis()));"],
    "tick": ["obey(rules.tick(isAway(), StatusCenter.isInCall(a), SystemClock.uptimeMillis()));"],
    "isAway": ["return a.isFinishing() || a.isDestroyed() || !sheet.showing;"],
    "obey": ["case SAY_NUMBER: showAndSay(rules.left()); sheet.box.postDelayed(tick, Ui.COUNTDOWN_STEP_MS); break;",
             "case CALL:", "StatusCenter.callPlaced(); finish(); release(); if (onGo != null) onGo.run(); break;",
             "case CUT: finish(); settle(); break;"],
    "cancelByHer": ["if (!rules.cancelByHer()) return;", "finish(); release(); sayCancelled();"],
    "sayCancelled": ["R.string.kit_countdown_cancel_spoken", "if (onCancel != null) onCancel.run();"],
    "endBecauseLeft": ["if (!rules.leave()) return; finish();",
                       "if (a.isChangingConfigurations() || a.isDestroyed()) { settle(); } else {",
                       "main.postDelayed(settle, a instanceof HomeActivity ? 0L : CountdownRules.HOME_SETTLE_MS);"],
    "settle": ["release();", "cut = rules.settle(StatusCenter.isInCall(a), isScreenOn()); if (cut == null) return;",
               "if (cut == CountdownRules.Cut.HER) { sayCancelled(); }"
               " else if (cut == CountdownRules.Cut.OTHER) { onCut.run(); }"],
    "isScreenOn": ["return pm == null || pm.isInteractive();"],
    "finish": ["StatusCenter.countdownEnded(this);", "removeCallbacks(tick);", "removeCallbacks(startTicks);",
               "VoiceSpeaker.stop();", "sheet.dismiss();"],
    "onWindowFocusChanged": ["rules.focus(hasFocus, SystemClock.uptimeMillis());"],
    "onActivityPaused": ["if (paused == a) endBecauseLeft();"],
    "onActivityDestroyed": ["if (destroyed == a) endBecauseLeft();"],
    "onActivityResumed": ["if (act instanceof HomeActivity && rules.homeInFront()) settle();"],
}


def check(where, body, pieces):
    text, at = "{" + squeeze(body), 0  # a piece that begins with «{» is the very first thing it does
    for piece in pieces:
        found = text.find(piece, at)
        if found < 0:
            errors.append(f"{where} lacks, or has out of place: {piece}")
            return
        at = found + len(piece)


for (name, method), pieces in DOES.items():
    check(f"{name}:{method}", (bodies(name, method) or [""])[-1], pieces)
for method, pieces in COUNTDOWN_DOES.items():
    check(f"Sheet.Countdown.{method}", inner("Sheet.java", "class Countdown", method), pieces)
check("Sheet.countdown without a title", (bodies("Sheet.java", "countdown") or [""])[0],
      ["{ return countdown(a, a.getString(R.string.tile_phone), name, avatar, seconds, onGo, onCancel, onCut); }"])
# Between the first and the one that counts there is only the one with a title, for URGENCIA.
check("Sheet.countdown with a title", "".join(bodies("Sheet.java", "countdown")[1:-1]),
      ["{ return countdown(a, screenTitle, a.getString(R.string.kit_countdown_lead), name, avatar,"
       " a.getString(R.string.kit_countdown_spoken, name), seconds, onGo, onCancel, onCut); }"])
check("Sheet.Countdown", code("Sheet.java").partition("class Countdown")[2],
      ["this.onGo = onGo; this.onCancel = onCancel; this.onCut = onCut;"])
answers = sorted((p.name, n) for p in SRC.glob("*.java") for n, b in methods(code(p.name)) if "NOT_CALLED.answered()" in b)
if answers != [("AskActivity.java", "ask"), ("HomeActivity.java", "closeSheet"), ("HomeActivity.java", "showNotCalled"),
               ("StatusCenter.java", "callPlaced"), ("StatusCenter.java", "countdownStarted")]:
    errors.append(f"the note «not called» is taken away by {answers}: only she, a new countdown or a call may")
# Telecom does not count a call that is CONNECTING, and one that waits for a SIM goes back to that: whoever
# clears the mark because a call has appeared opens a gap in which there seems to be no call.
clears = sorted((p.name, n) for p in SRC.glob("*.java") for n, b in methods(code(p.name))
                for _ in re.findall(r"\bcallArrived\(|\bCALL_AHEAD\.arrived\(", b))
uses = sum(len(re.findall(r"\bcallArrived\(|\bCALL_AHEAD\.arrived\(", code(p.name))) for p in SRC.glob("*.java"))
if clears != [("AbueloInCallService.java", "onCallRemoved"), ("StatusCenter.java", "callArrived")] or uses != 3:
    errors.append(f"the mark of a placed call is cleared by {clears}: only the end of a call may")
if "Runnable wentBehind = () -> frontSince = 0L;" not in code("HomeActivity.java"):
    errors.append("HomeActivity never knows that it went behind another screen")

manifest = ET.parse(ANDROID / "AndroidManifest.xml").getroot()
home = next(a for a in manifest.iter("activity") if a.get(NS + "name") == ".HomeActivity")
kept = set(home.get(NS + "configChanges", "").split("|"))
missing = {"uiMode", "fontScale", "fontWeightAdjustment", "density", "locale", "layoutDirection"} - kept
if missing:
    errors.append(f"Home is recreated, and URGENCIA lost, when {sorted(missing)} change")
for folder in ("values", "values-it"):
    texts = "".join(p.read_text(encoding="utf-8") for p in (ANDROID / "res" / folder).glob("strings*.xml"))
    for key in ("home_urgent_not_called", "ask_not_called", "ask_112_not_called"):
        if f'name="{key}"' not in texts:
            errors.append(f"res/{folder} has no {key}")
if errors:
    raise SystemExit("FAIL: " + "\nFAIL: ".join(errors))
print(f"Countdown source checks passed: {len(BY_ITSELF)} paths wait for a call on its way")
