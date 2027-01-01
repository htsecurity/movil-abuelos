"""The screens ask TouchTimes, KeyTouch, AfterTouch, KeypadTones and CallReturn (their own tests run on the
JVM), with the times of the finger on that key. Each wiring is also broken once and must be noticed."""
import re
import sys
from pathlib import Path

SRC = Path(__file__).resolve().parent.parent / "src/org/abueloos/os"
# How often each file has each text. The digits and BORRAR are typed; no other key is.
WIRING = {
    "Press.java": {
        "if (st.inert || GuardedRoot.isLocked(view)) return;": 2,
        "st.down = true;\n            st.finger = event.getPointerId(0);\n            st.touch.touched(event.getEventTime());": 1,
        "return (up.getFlags() & MotionEvent.FLAG_CANCELED) != 0;": 1,
        "boolean press = st.down && !isTakenBack(event) && inside(view, event, slop) && isPress(st, event);\n            if (press || action == MotionEvent.ACTION_UP) releaseLook(view, st);\n            if (press) fire(view, st, event.getEventTime());": 1,
        "} else if (action == MotionEvent.ACTION_CANCEL) {\n            releaseLook(view, st);": 1,
        "} else if (action == MotionEvent.ACTION_UP || isOwnFingerOfButton(view, st, event)) {": 1,
        "return view instanceof Button && event.getActionMasked() == MotionEvent.ACTION_POINTER_UP\n                && event.getPointerId(event.getActionIndex()) == st.finger;": 1,
        "float x = event.getX(event.getActionIndex());\n        float y = event.getY(event.getActionIndex());": 1,
        "return x >= -slop && x <= view.getWidth() + slop && y >= -slop && y <= view.getHeight() + slop;": 1,
        "return st.touch.stayed(up.getEventTime(), Ui.RAKU_MIN_PRESS_MS);": 1,
        "if (!st.touch.answers(liftedAt, SystemClock.uptimeMillis())) return;": 1,
        "if (st.onPress != null) GuardedRoot.afterTouch(st.onPress);": 1,
        "v.setOnClickListener(view -> fire(view, state(view), SystemClock.uptimeMillis()));": 1,
        "fire(": 3,
        "Ui.dp(v.getContext(), Ui.RELEASE_SLOP_DP);": 1,
        "listen(v);": 2,
        "listenToTouches(v);": 2,
        "state(v).onPress = () -> v.post(v::callOnClick);\n        listenToTouches(v);": 1,
        "static void setTyped(View v) {\n        state(v).touch.setTyped();\n    }": 1,
        "if (inert && s.down) releaseLook(v, s);": 1,
        "private static void releaseLook(View view, State st) {\n        st.down = false;": 1,
        "st.showPressed = null;\n        showRest(view, st);": 1,
        "v.setPressed(false);": 1,
        "view.postDelayed(st.showPressed, Ui.RAKU_MIN_PRESS_MS);": 1,
        "onPress.run()": 0,
    },
    "Ui.java": {
        "long RAKU_MIN_PRESS_MS = 55L;": 1,
        "long REPEAT_GUARD_MS = 350L;": 1,
        "long LOCK_AFTER_REBUILD_MS = 600L;": 1,
        "long LOCK_AFTER_CALL_STATE_MS = 1000L;": 1,
        "int RELEASE_SLOP_DP = 16;": 1,
        "public static void setTyped(View v) {\n        Press.setTyped(v);\n    }": 1,
        "public static void onRakuTap(View v, Runnable onTap) {\n        Press.onTap(v, onTap);\n    }": 1,
        "a.setContentView(root);\n        systemBars(a, dark);\n        root.lockFor(LOCK_AFTER_REBUILD_MS);": 1,
    },
    "Key.java": {"public void setTyped() {\n        Ui.setTyped(this);\n    }": 1},
    "Lines.java": {"Ui.onRakuTap(t,tap);": 1},
    "LinesActivity.java": {
        "Ui.onRakuTap(target,()->manage(l));": 1,
        "setContentView(root);\n        root.lockFor(Ui.LOCK_AFTER_REBUILD_MS);": 1,
    },
    "RingScreen.java": {
        "box.addView(button(this,AppText.get(R.string.answer),0xff007354,this::answer));": 1,
        "box.addView(button(this,AppText.get(R.string.reject),0xffb62840,this::reject));": 1,
        "setContentView(root);\n        root.lockFor(Ui.LOCK_AFTER_REBUILD_MS);": 1,
        "if(accepted||!live()||sample){finish();return;}": 1,
        'accepted=true;\n            startActivity(l.intent(this).putExtra("ring",id).putExtra("answer",true));': 1,
        "void reject(){if(!sample&&live())CallBell.instance.clear(true);finish();}": 1,
        "if(code==KeyEvent.KEYCODE_CALL){answer();return true;}": 1,
        "if(code==KeyEvent.KEYCODE_ENDCALL){reject();return true;}": 1,
    },
    "VideoActivity.java": {
        "if(code==android.view.KeyEvent.KEYCODE_ENDCALL&&stop!=null&&!ended){endCall();return true;}": 1,
        'private void endCall(){\n        if(web==null||ended||!stop.isEnabled())return;\n        stop.setEnabled(false);\n        web.evaluateJavascript("end(finishedText)",null);\n        stop.postDelayed(()->finished(AppText.get(R.string.call_ended)),950);\n    }': 1,
        "stop=Lines.button(this,AppText.get(R.string.end_call),0xffb71632,this::endCall);": 1,
        "setContentView(guarded);\n        guarded.lockFor(Ui.LOCK_AFTER_REBUILD_MS);": 1,
        "if(ended||isFinishing())return;\n        GuardedRoot.lock(this,Ui.LOCK_AFTER_CALL_STATE_MS);": 1,
    },
    "GuardedRoot.java": {
        "if (until > lockUntil) lockUntil = until;": 1,
        "return SystemClock.uptimeMillis() < lockUntil;": 1,
        "if (TouchTimes.isLocked(ev.getEventTime(), SystemClock.uptimeMillis(), lockUntil)) {": 1,
        "cancel.setAction(MotionEvent.ACTION_CANCEL);\n                super.dispatchTouchEvent(cancel);": 1,
        "return AFTER_TOUCH.handOut(() -> deliver(ev));": 1,
        "AFTER_TOUCH.run(action);": 1,
    },
    "GuardedDialog.java": {
        "dialog.create();": 1,
        "{DialogInterface.BUTTON_POSITIVE, DialogInterface.BUTTON_NEGATIVE,\n            DialogInterface.BUTTON_NEUTRAL}": 1,
        "for (int which : KEYS) {": 1,
        "if (key != null) Press.onPlainKey(key);": 1,
    },
    "Sheet.java": {
        "if (e.getActionMasked() != MotionEvent.ACTION_UP || !closable || Press.isTakenBack(e)) return true;": 1,
        "GuardedRoot.afterTouch(this::dismiss);": 1,
    },
    "Header.java": {
        "hold.touched(e.getEventTime());\n                    onHiddenFamilyHoldStart.run();": 1,
        "if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {\n                    onHiddenFamilyHoldCancel.run();": 1,
        "if (hold.stayed(e.getEventTime(), HomeActivity.FAMILY_HOLD_MS)) {\n                        e.setAction(MotionEvent.ACTION_CANCEL);": 1,
    },
    "DialerActivity.java": {"delete.setTyped();": 1, "k.setTyped();": 1, ".setTyped(": 2},
    "FamilyActivity.java": {"delete.setTyped();": 1, "k.setTyped();": 1, ".setTyped(": 2},
    "InCallActivity.java": {
        "k.setTyped();": 1,
        ".setTyped(": 1,
        "if (toneCall.getState() != Call.STATE_DISCONNECTED) toneCall.playDtmfTone(digit);": 1,
        "toneCall.stopDtmfTone();": 1,
        "handler.postDelayed(next, ms);": 1,
        "handler.removeCallbacks(next);": 1,
        "if (call != toneCall) tones.clear();\n        toneCall = call;\n        tones.add(d);": 1,
        "dtmfDigits.setLength(0);\n            tones.clear();": 1,
        "if (next == Phase.ENDED) {\n            tones.clear();": 1,
        "tones.clear();\n            if (s != null) s.hangupCurrentCall();": 1,
        "tones.clear();\n        super.onPause();": 1,
    },
    "HomeActivity.java": {
        "long FAMILY_HOLD_MS = 4000L;": 1,
        "TelecomHelper.backToCall(this)": 3,
        '(TelecomHelper.wayBack(this) == CallReturn.Way.SAY ? "|flat" : "")': 1,
        "boolean wayBack = TelecomHelper.wayBack(this) != CallReturn.Way.SAY;": 1,
        "() -> TelecomHelper.backToCall(this), wayBack);": 1,
    },
    "TitleBar.java": {"TelecomHelper.backToCall(activity)": 1},
    "TelecomHelper.java": {
        "boolean ours = AbueloInCallService.currentCall() != null || InCallActivity.endCardBusy();": 1,
        "boolean inCall = !ours && tm != null && tm.isInCall();": 1,
        "boolean simCall = inCall && tm.isInManagedCall();": 1,
        "if (way == CallReturn.Way.PHONE_APP) {\n                tm.showInCallScreen(false);": 1,
        "return CallReturn.way(ours, inCall, simCall, inCall && !simCall ? callApp(c, tm) : null);": 1,
        "!pkg.equals(c.getPackageName()) && ": 1,
        "return CallReturn.app(apps);": 1,
        "if (open != null) {\n                    c.startActivity(open);\n                    return;": 1,
        "if (way != CallReturn.Way.OURS) {\n            VoiceSpeaker.speak(c, c.getString(R.string.home_call_elsewhere_spoken));": 1,
    },
}
# The only files that listen to touches themselves, that make a key typed, that open the call screen, and that
# show a window of Android's own, whose keys would answer to a brush.
ONLY = {
    ".setOnTouchListener(": {"Press.java", "Sheet.java"},
    # A brush presses what listens to clicks alone: the splash, and a dialog's button once Press has guarded it.
    ".setOnClickListener(": {"Press.java", "Splash.java", "LinesActivity.java"},
    "new Button(": {"Lines.java"},
    "performClick(": set(),
    ".setTyped(": {"Press.java", "Ui.java", "Key.java", "DialerActivity.java", "FamilyActivity.java", "InCallActivity.java"},
    "InCallActivity.class": {"AbueloInCallService.java", "TelecomHelper.java"},
    "getDownTime(": set(),
    "AlertDialog.Builder(": set(),
    "new Dialog(": set(),
    "new PopupWindow(": set(),
    "playDtmfTone(": {"InCallActivity.java"},
}


def code(text):
    return re.sub(r"/\*.*?\*/|(?<![:\"])//[^\n]*", "", text, flags=re.S)


def faults(files):
    out = [f"{name} has {files[name].count(text)} times, not {times}: {text}"
           for name, texts in WIRING.items() for text, times in texts.items() if files[name].count(text) != times]
    for text, allowed in ONLY.items():
        extra = {name for name, body in files.items() if text in body} - allowed
        if extra:
            out.append(f"{text} is also in {', '.join(sorted(extra))}")
    for name, body in files.items():
        for shown in re.findall(r"\bsetContentView\((.*?)\);", body):
            if not re.search(rf"\b{re.escape(shown)} ?= ?new GuardedRoot\(", body):
                out.append(f"{name} shows {shown}, which is not a GuardedRoot")
    return out


files = {p.name: code(p.read_text(encoding="utf-8")) for p in SRC.glob("*.java")}
errors = faults(files)
BREAKS = [
    ("Ui.java", "RAKU_MIN_PRESS_MS = 55L", "RAKU_MIN_PRESS_MS = 5L"),
    ("Ui.java", "LOCK_AFTER_REBUILD_MS = 600L", "LOCK_AFTER_REBUILD_MS = 0L"),
    ("Ui.java", "RELEASE_SLOP_DP = 16", "RELEASE_SLOP_DP = 0"),
    ("Ui.java", "Press.setTyped(v);", ""),
    ("Ui.java", "Press.onTap(v, onTap);", "v.setOnClickListener(x -> onTap.run());"),
    ("Press.java", "st.touch.touched(event.getEventTime());", "st.touch.touched(event.getDownTime());"),
    ("Press.java", "if (st.inert || GuardedRoot.isLocked(view)) return;\n            st.down", "st.down"),
    ("Press.java", "if (st.inert || GuardedRoot.isLocked(view)) return;\n        if (!st", "if (!st"),
    ("Press.java", "!isTakenBack(event) && ", ""),
    ("Press.java", "FLAG_CANCELED) != 0", "FLAG_CANCELED) == 0"),
    ("Press.java", "inside(view, event, slop) && ", ""),
    ("Press.java", " || isOwnFingerOfButton(view, st, event)", ""),
    ("Press.java", "view instanceof Button && ", ""),
    ("Press.java", "if (press || action == MotionEvent.ACTION_UP) releaseLook", "releaseLook"),
    ("Press.java", "float x = event.getX(event.getActionIndex());", "float x = event.getX();"),
    ("Press.java", " && isPress(st, event)", ""),
    ("Press.java", "GuardedRoot.afterTouch(st.onPress);", "st.onPress.run();"),
    ("Press.java", "GuardedRoot.afterTouch(st.onPress);", "view.post(st.onPress);"),
    ("Press.java", "GuardedRoot.afterTouch(st.onPress);", "{ GuardedRoot.afterTouch(st.onPress); GuardedRoot.afterTouch(st.onPress); }"),
    ("Press.java", "answers(liftedAt, SystemClock.uptimeMillis())", "answers(liftedAt, liftedAt)"),
    ("Press.java", "state(v).touch.setTyped();", ""),
    ("Press.java", "v.post(v::callOnClick)", "{}"),
    ("Press.java", "v.setPressed(false);", ""),
    ("Press.java", "st.showPressed = null;\n        showRest(view, st);", "st.showPressed = null;"),
    ("Press.java", "view.postDelayed(st.showPressed, Ui.RAKU_MIN_PRESS_MS);", "view.post(st.showPressed);"),
    ("Key.java", "Ui.setTyped(this);", ""),
    ("GuardedRoot.java", "isLocked(ev.getEventTime(), ", "isLocked(SystemClock.uptimeMillis(), "),
    ("GuardedRoot.java", "AFTER_TOUCH.handOut(() -> deliver(ev))", "deliver(ev)"),
    ("GuardedRoot.java", "super.dispatchTouchEvent(cancel);", ""),
    ("Lines.java", "Ui.onRakuTap(t,tap);", "t.setOnClickListener(v->tap.run());"),
    ("LinesActivity.java", "Ui.onRakuTap(target,()->manage(l));", "target.setOnClickListener(v->manage(l));"),
    ("LinesActivity.java", "root.lockFor(Ui.LOCK_AFTER_REBUILD_MS);", ""),
    ("RingScreen.java", "root.lockFor(Ui.LOCK_AFTER_REBUILD_MS);", ""),
    ("VideoActivity.java", "GuardedRoot.lock(this,Ui.LOCK_AFTER_CALL_STATE_MS);", ""),
    ("VideoActivity.java", "0xffb71632,this::endCall);", "0xffb71632,this::endCall);stop.setOnClickListener(v->endCall());"),
    ("RingScreen.java", "accepted=true;", "accepted=false;"),
    ("RingScreen.java", 'putExtra("answer",true)', 'putExtra("answer",false)'),
    ("RingScreen.java", "0xff007354,this::answer", "0xff007354,this::reject"),
    ("RingScreen.java", "KEYCODE_CALL){answer();", "KEYCODE_CALL){reject();"),
    ("VideoActivity.java", "&&!ended){endCall();return true;}", "&&!ended){return true;}"),
    ("VideoActivity.java", 'web.evaluateJavascript("end(finishedText)",null);\n        stop.', "stop."),
    ("VideoActivity.java", "stop.setEnabled(false);", ""),
    ("VideoActivity.java", "||!stop.isEnabled()", ""),
    ("GuardedDialog.java", "if (key != null) Press.onPlainKey(key);", ""),
    ("GuardedDialog.java", "dialog.create();", ""),
    ("HelpDesk.java", "new GuardedDialog(a)", "new AlertDialog.Builder(a)"),
    ("RingScreen.java", "setContentView(root)", "setContentView(scroll)"),
    ("Sheet.java", "GuardedRoot.afterTouch(this::dismiss)", "dismiss()"),
    ("Sheet.java", " || Press.isTakenBack(e)", ""),
    ("Header.java", "hold.touched(e.getEventTime())", "hold.touched(e.getDownTime())"),
    ("Header.java", "hold.stayed(e.getEventTime(), ", "hold.stayed(e.getEventTime() - e.getDownTime(), "),
    ("Header.java", "onHiddenFamilyHoldStart.run();", ""),
    ("Header.java", "e.setAction(MotionEvent.ACTION_CANCEL);", ""),
    ("HomeActivity.java", "FAMILY_HOLD_MS = 4000L", "FAMILY_HOLD_MS = 400L"),
    ("DialerActivity.java", "k.setTyped();", ""),
    ("InCallActivity.java", "k.setTyped();", ""),
    ("InCallActivity.java", "stop.setLabelSize(STOP_SP, KEY_FLOOR_SP);", "stop.setLabelSize(STOP_SP, KEY_FLOOR_SP); stop.setTyped();"),
    ("InCallActivity.java", "tones.add(d);", "call.playDtmfTone(d);"),
    ("InCallActivity.java", "tones.clear();\n        super.onPause();", "super.onPause();"),
    ("InCallActivity.java", "tones.clear();\n            if (s != null)", "if (s != null)"),
    ("FamilyActivity.java", "delete.setTyped();", ""),
    ("ReminderActivity.java", "class ReminderActivity", "class ReminderActivity { void x(Key k) { k.setTyped(); } } class Y"),
    ("HomeActivity.java", "TelecomHelper.backToCall(this)", "startActivity(new Intent(this, InCallActivity.class))"),
    ("HomeActivity.java", "!= CallReturn.Way.SAY;", "== CallReturn.Way.SAY;"),
    ("HomeActivity.java", ' + (TelecomHelper.wayBack(this) == CallReturn.Way.SAY ? "|flat" : "")', ""),
    ("TitleBar.java", "TelecomHelper.backToCall(activity)", "activity.startActivity(new Intent(activity, InCallActivity.class))"),
    ("TelecomHelper.java", "tm.showInCallScreen(false);", ""),
    ("TelecomHelper.java", "!pkg.equals(c.getPackageName()) && ", ""),
    ("TelecomHelper.java", "boolean ours = AbueloInCallService.currentCall() != null || InCallActivity.endCardBusy();", "boolean ours = false;"),
    ("TelecomHelper.java", "inCall && tm.isInManagedCall()", "inCall"),
    ("TelecomHelper.java", "c.startActivity(open);", ""),
]
for name, old, new in BREAKS:
    broken = files[name].replace(old, new, 1)
    if broken == files[name] or not faults({**files, name: broken}):
        errors.append(f"{name} without «{old}» is not noticed")
if errors:
    sys.exit("\n".join(errors))
print(f"Touch times source checks passed; {len(BREAKS)} broken copies noticed")
