#!/usr/bin/env python3
"""Source checks for PREGUNTAR's calls, where no JVM test reaches: the screen offers the people AskChoices
chose and nobody else, only a sure CALL starts the countdown, TOCA Y HABLA never moves, and every hour
and day is the phone's own."""
from pathlib import Path
import re
import sys

SRC = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1] / "src/org/abueloos/os"
errors = []


def code(name):
    text = (SRC / name).read_text(encoding="utf-8")
    text = re.sub(r"/\*.*?\*/|(?<![:\"])//[^\n]*", "", text, flags=re.S)
    return re.sub(r"\s+", " ", text)


def body(text, start):
    at = text.find(start)
    if at < 0:
        raise SystemExit(f"FAIL: «{start}» not found")
    first = i = text.index("{", at) + 1
    depth = 1
    while depth:
        depth += {"{": 1, "}": -1}.get(text[i], 0)
        i += 1
    return text[first:i - 1].strip()


def expect(ok, why):
    if not ok:
        errors.append(why)


brain = code("AskBrain.java")
expect("case HELP: case CALL: case CALL_WHO: case CALL_OFF: return aboutCall(people, AskChoices.of(m, named, room));" in brain,
       "AskBrain: every answer about a call comes from AskChoices")
expect(body(brain, "Answer aboutCall(") == "List<AbueloStore.ContactItem> shown = new ArrayList<>(); "
       "for (int i : choices.shown) shown.add(people.get(i)); "
       "return new Answer(callText(choices), callAction(choices.step), shown, choices, null, false);",
       "AskBrain.aboutCall offers somebody AskChoices did not choose")
said = body(brain, "String callText(")
expect("Object[] names = choices.names.toArray();" in said and "case HELP_NAMED: return AppText.get(R.string.help_with_name, names);" in said
       and "case HELP_TWO: return AppText.get(R.string.help_with_two, names);" in said,
       "AskBrain.callText: with two people on the keys, both are said")
actions = body(brain, "Action callAction(")
expect("case COUNTDOWN: return Action.CALL;" in actions and "case ASK: return Action.PICK_CONTACT;" in actions
       and len(re.findall(r"\bAction\.CALL\b", brain)) == 1, "AskBrain: only COUNTDOWN is Action.CALL")

expect("AskIntents.Match m = AskIntents.match(utterance, guesses, named);" in brain and brain.count("AskIntents.match(") == 1,
       "AskBrain: every guess counts, or «llamé» heard as «llame» dials")

expect("case MEDS: return new Answer(medicines(c), Action.MEDS, new ArrayList<>());" in brain
       and body(brain, "String medicines(") == "long at = System.currentTimeMillis(); return AskSayings.pills(pills(c, at), PhoneZone.at(at));"
       and "List<AskSayings.Pill> pills = pills(c, at);" in body(brain, "String summary(")
       and "String day = ReminderScheduler.dayTold(c, r, at);" in body(brain, "List<AskSayings.Pill> pills(")
       and "confirmedDate" not in brain,
       "AskBrain: a medicine is of the day its reminder asks about, alone and in the summary of the day")

activity = code("AskActivity.java")
expect("ask(guesses);" in body(activity, "void onHeard("), "AskActivity: a guess is lost before AskBrain sees it")
cases = dict(re.findall(r"case (\w+): (.*?)(?=case \w+:|default:)", body(activity, "void apply(")))
expect("startCountdown(a.people);" in cases.get("CALL", ""), "AskActivity: CALL does not count down")
expect(cases.get("PICK_CONTACT", "").strip() == "offerChoices(a.people, a.choices); break;",
       "AskActivity: PICK_CONTACT must only ask")
expect(activity.count("startCountdown(") == 2, "AskActivity: the countdown starts outside CALL")
expect(activity.count("placeDirectCall(") == 2 and "placeDirectCall(" in body(activity, "void startCountdown(")
       and "placeDirectCall(" in body(activity, "void countDownTo112("), "AskActivity: a call is placed outside the countdown")
# The countdown shows and dials the one person of the answer; nothing between her and that phone.
expect(body(activity, "void startCountdown(") == "AbueloStore.ContactItem who = people.get(0); "
       "Drawable avatar = Ui.avatarDrawableForName(this, who.name, who.photoPath, who.initials(), who.colorHex, AVATAR_DP); "
       "Sheet.countdown(this, NoticeCenter.titleCase(who.name), avatar, Ui.COUNTDOWN_STEPS, () -> { "
       "if (StatusCenter.isInCall(this)) return; TelecomHelper.placeDirectCall(this, who.phone); }, () -> { "
       "if (canCountDown()) { screen.showAnswer(getString(R.string.kit_countdown_cancel_spoken), null, false); "
       "screen.showQuestions(); } else { offerCallKeys(people); } }, () -> tellNotCalled(people));",
       "AskActivity.startCountdown: it must show and dial the same person")
expect(cases.get("HELP_BUTTONS", "").strip() == "offerHelp(a.people, a.choices); break;",
       "AskActivity: help must offer whoever the answer says, and 112")
expect(body(activity, "void offerHelp(") == "if (choices.rows.isEmpty()) offerCalls(people, true); "
       "else screen.showChoices(choices.rows, who -> AskScreen.callNow(this, people.get(who).phone), screen.emergencyKey()); helpKeys(true);",
       "AskActivity.offerHelp: 112 is always there, with one person or with two")
expect(body(activity, "void offerCalls(") == "Key first = null; Key second = null; "
       "for (AbueloStore.ContactItem p : people) { Key k = screen.callKey(p, () -> AskScreen.callNow(this, p.phone)); "
       "if (first == null) first = k; else if (second == null && !emergency) second = k; } "
       "if (emergency) { Key sos = screen.emergencyKey(); if (first == null) first = sos; else second = sos; } "
       "if (first == null) { screen.showQuestions(); } else { screen.showOffer(first, second); }",
       "AskActivity.offerCalls: a key must call its own person, and 112 is always there with an emergency")
expect(body(activity, "void offerChoices(").endswith(
       "screen.showChoices(choices.rows, who -> AskScreen.callNow(this, people.get(who).phone), list);"),
       "AskActivity.offerChoices: a key must call the person on it, and only when tapped")

# Not understood twice in a row: the first of the family's order and 112. Only on this screen does 112 count 3, 2, 1: she has
# not said it is an emergency. On the help screen her tap on 112 calls at once (AskScreen.emergencyKey, below).
expect("default: return Answer.missed(AskSayings.fallback());" in brain and brain.count("Answer.missed(") == 1
       and "MISSED" not in body(brain, "Answer say(") and "Action.MISSED" in body(brain, "Answer missed("),
       "AskBrain: only what was not understood is a miss")
expect(body(activity, "void apply(").startswith(
       "screen.setThinking(false); if (a.action != AskBrain.Action.MISSED) MISSES.understood(); else if (missedAgain(R.string.ask_missed_twice)) return; "),
       "AskActivity.apply: every answer starts the count again, and every miss counts")
expect("a = AskBrain.Answer.missed(app.getString(R.string.ask_confused));" in body(activity, "void ask("),
       "AskActivity.ask: a failed answer is a miss")
expect(body(activity, "void onNotHeard(") == "screen.setListening(false); "
       "if (!missedAgain(R.string.ask_missed_twice)) sayMessage(getString(R.string.ask_not_heard));", "AskActivity: hearing nothing is a miss")
expect(body(activity, "void onUnavailable(") == "screen.setListening(false); "
       "if (!missedAgain(R.string.ask_no_mic_twice)) sayMessage(getString(R.string.ask_no_mic));",
       "AskActivity: not being able to listen is a miss too, and she is not told that she was not understood")
expect(body(activity, "boolean missedAgain(") == "if (!MISSES.missed(SystemClock.elapsedRealtime())) return false; "
       "offerSomebodyAnd112(getString(text)); whenSheLooks(screen::read); return true;",
       "AskActivity.missedAgain: the second miss must offer somebody and 112")
expect(body(activity, "void offerSomebodyAnd112(") == "lastReply = text; screen.showAnswer(lastReply, null, false); "
       "Key sos = screen.offerKey(Key.Kind.GO, R.drawable.ic_call, getString(R.string.ask_call_112), this::countDownTo112); "
       "List<AbueloStore.ContactItem> people = AskBrain.callable(this); "
       "if (people.isEmpty()) { screen.showOffer(sos, null); } else { AbueloStore.ContactItem who = people.get(0); "
       "screen.showOffer(screen.callKey(who, () -> AskScreen.callNow(this, who.phone)), sos); } helpKeys(true);",
       "AskActivity.offerSomebodyAnd112: 112 must always be there, next to the first of the family's order")
expect(body(activity, "void countDownTo112(") == "if (StatusCenter.isInCall(this)) { "
       "VoiceSpeaker.speak(this, getString(R.string.ask_in_call)); return; } offers112 = false; "
       "Sheet.countdownTo112(this, Ui.COUNTDOWN_STEPS, () -> { if (StatusCenter.isInCall(this)) return; "
       'TelecomHelper.placeDirectCall(this, "112"); }, this::tell112NotCalled);',
       "AskActivity.countDownTo112: after two misses, 112 only after the 3, 2, 1")
# And that count, after two misses, is a real one: the same as for anybody, with its red key, and nothing else in between.
sheet = code("Sheet.java")
expect(body(sheet, "static Sheet countdownTo112(") == 'return countdown(a, a.getString(R.string.btn_sos), a.getString(R.string.kit_countdown_112_lead), "112", '
       "Ui.icon(a, R.drawable.ic_call, R.color.ink, ICON_DP), a.getString(R.string.kit_countdown_112_spoken), seconds, onGo, null, onCut);",
       "Sheet.countdownTo112: it must count, and only the count may call")
count = body(sheet, "private static Sheet countdown(")
expect("Countdown count = new Countdown(a, s, digit, seconds, onGo, onCancel, onCut);" in count and "count.start(warning);" in count
       and "a.getString(R.string.kit_countdown_cancel), null, count::cancelByHer);" in count and len(re.findall(r"\bonGo\b", count)) == 1
       and sheet.count("onGo.run()") == 1
       and "finish(); release(); if (onGo != null) onGo.run(); break; case CUT:" in body(sheet, "private void obey("),
       "Sheet.countdown: the call is placed only when the count reaches its end")
expect("static final AskMisses MISSES = new AskMisses();" in activity,
       "AskActivity: leaving the screen must not forget the first miss")

screen = code("AskScreen.java")
expect(body(screen, "void showChoices(") == "swapRows(() -> { for (List<AskChoices.Face> row : faces) { "
       "boolean half = row.size() == 2; "
       "addRow(choiceKey(row.get(0), half, onCall), half ? choiceKey(row.get(1), half, onCall) : null); } "
       "if (last != null) addRow(last, null); if (rows.getChildCount() < 2) addSecondQuestionRow(); });",
       "AskScreen.showChoices: a row is not the one AskChoices decided")
expect(body(screen, "Key choiceKey(") == "String call = a.getString(R.string.ask_call_to, face.name); "
       "Runnable onPress = () -> onCall.accept(face.who); "
       "Key k = half ? Ui.key(a, Key.Kind.GO, Key.Size.HALF_2LINE, 0, face.lines[0], face.lines[1], onPress) "
       ": Ui.key(a, Key.Kind.GO, Key.Size.SECONDARY_2LINE, R.drawable.ic_call, call, face.below, onPress); "
       "if (half) { k.setLabelSize(AskChoices.halfLabelSp(lowRows), AskChoices.HALF_FLOOR_SP); } "
       "else { k.setFallbackLabel(face.name); k.setFallbackLines(face.lines[0], face.lines[1]); } "
       "k.setLinesFloor(half ? AskChoices.HALF_FLOOR_SP : AskChoices.ROW_FLOOR_SP); "
       'Ui.setDescription(k, call + (face.relation.isEmpty() ? "" : ", " + face.relation)); return k;',
       "AskScreen.choiceKey: a key must say and call its own person, never only «LLAMAR»")
expect(body(screen, "Key callKey(") == "String name = upper(who.name); "
       "Key k = Ui.key(a, Key.Kind.GO, Key.Size.SECONDARY_2LINE, R.drawable.ic_call, a.getString(R.string.ask_call_to, name), null, onPress); "
       "k.allowTwoLines(); return k;",
       "AskScreen.callKey: the key must say who it calls")
expect(body(screen, "Key emergencyKey(") == "return offerKey(Key.Kind.GO, R.drawable.ic_call, a.getString(R.string.ask_call_112), "
       '() -> TelecomHelper.placeDirectCall(a, "112"));', "AskScreen.emergencyKey: the 112 of the help screen calls at once, with no count")
expect(body(screen, "Room room(") == "int width = rows.getWidth() > 0 ? rows.getWidth() : Ui.dp(a, Ui.usableSizeDp(a)[0] - 2 * SIDE_DP); "
       "float half = Key.textWidthPx(a, Key.Size.HALF_2LINE, (width - Ui.gapPx(a)) / 2); float sp = Ui.textPx(a, 1, false); "
       "Paint paint = new Paint(); paint.setTypeface(Ui.font(a, Ui.WEIGHT_HEAVY)); return new AskChoices.Room() { "
       "@Override public boolean low() { return lowRows; } "
       "@Override public boolean fitsHalf(String line, float size) { paint.setTextSize(size * sp); return paint.measureText(line) <= half; } };",
       "AskScreen.room: AskChoices must be told the real screen and the real width of half a row")
expect("lowRows = AskChoices.isLow(usable);" in screen and screen.count("lowRows =") == 1, "AskScreen: a short screen is what AskChoices says")
# A name that does not fit takes both lines whole, and never becomes another one.
key = code("Key.java")
expect("fallbackLines = new CharSequence[]{first, second};" in body(key, "void setFallbackLines(")
       and "linesFloorSp = sp;" in body(key, "void setLinesFloor(")
       and "if (chosen < 0 && fallbackLines != null) { text = fallbackLines[0]; under = fallbackLines[1]; iconSpace = 0;" in body(key, "void fitLabels(")
       and "showSublabel(under);" in body(key, "void fitLabels("),
       "Key.fitLabels: a name too long for one line must be on its two lines")
# The height of a row: AskChoices.rowDp decides it once, and nothing else touches it.
expect("ScreenRules.Ask size = Ui.rules(a).ask(AskChoices.rowDp(usable, Ui.isCompact(a) ? key.compactDp : key.regularDp));" in screen
       and "int gap = Ui.dp(a, size.gap);" in screen and "rowPx = Ui.dp(a, size.row); rowGapPx = gap;" in screen
       and "keyParams(Ui.dp(a,size.talk),gap)" in screen and screen.count("keyParams(Ui.dp(a,size.home),gap)") == 2
       and "content.addView(rows, keyParams(rowPx * 2 + gap, gap));" in screen
       and body(screen, "void addRow(").endswith(
           "LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, rowPx); "
           "if (rows.getChildCount() > 0) lp.topMargin = rowGapPx; rows.addView(row, lp);")
       and screen.count("rowPx") == 4 and screen.count("rows.addView(") == 1
       and not re.search(r"setLayoutParams|getLayoutParams|setMinimumHeight|setMinHeight|\blp\.height|\.setScale|setTranslation", screen)
       and set(re.findall(r"\brows\.(\w+)\(", screen)) == {"setOrientation", "getChildCount", "getWidth", "removeAllViews", "addView"}
       and set(re.findall(r"\btalk\.(\w+)\(", screen)) == {"setSelected", "setUnavailable", "setAvailable", "setLabel", "setLabelSize", "setIcon"},
       "AskScreen: the rows change height, so TOCA Y HABLA moves and a call key takes its place")

for name in ("AskBrain.java", "AskForecast.java", "AskWeather.java"):
    expect(not re.search(r"MADRID|Europe/", code(name)), f"{name} must use the phone's zone")

if errors:
    raise SystemExit("FAIL: " + "\nFAIL: ".join(errors))
print("PREGUNTAR source checks passed")
