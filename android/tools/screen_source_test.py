#!/usr/bin/env python3
"""Source checks for the screens that take their sizes from ScreenRules (its own test runs on the
JVM): the card of a row shows and calls the same person, the countdown keeps NO LLAMAR, a message
keeps its lines, its warning and its voice. screen_mutants.py breaks all of it."""
from pathlib import Path
import re
import sys

ANDROID = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1]
SRC = ANDROID / "src/org/abueloos/os"
METHOD = re.compile(r"^    (?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|private|protected|static|final|synchronized)\s+)*[\w<>\[\].]+\s+(\w+)\s*\([^;{]*\)[^;{]*\{", re.M)
errors = []


def code(name):
    text = (SRC / f"{name}.java").read_text(encoding="utf-8")
    return re.sub(r"/\*.*?\*/|(?<![:\"])//[^\n]*", "", text, flags=re.S)


def squeeze(text):
    return re.sub(r"\s+", " ", text)


def body(name, method):
    text = code(name)
    for m in METHOD.finditer(text):
        if m.group(1) != method:
            continue
        depth, i = 1, m.end()
        while depth and i < len(text):
            depth += {"{": 1, "}": -1}.get(text[i], 0)
            i += 1
        return squeeze(text[m.start():i])
    errors.append(f"{name} has no method {method}")
    return ""


def needs(what, name, method, *pieces):
    """The pieces must be in the method, in this order."""
    text, at = body(name, method), 0
    for piece in pieces:
        found = text.find(piece, at)
        if found < 0:
            errors.append(f"{what}: {name}.{method} does not say «{piece}» in its place")
            return
        at = found + len(piece)


# One place decides: the screens ask ScreenRules and keep no heights of their own.
needs("the room", "Ui", "rules", "usableSizeDp(c)", "new ScreenRules(s[0], s[1])")
needs("the bars of the phone", "Ui", "usableSizeDp", "windowUsableDp(a, density)")
needs("the bars of the phone", "Ui", "windowUsableDp", "WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()",
      "return ScreenRules.usableDp(b.width(), b.height(), in.left, in.top, in.right, in.bottom, density);")
needs("the lower keys", "Ui", "navKeyPx", "rules(c).navKey()")
for path in sorted(SRC.glob("*.java")):
    if "ELDER_KEY_DP" in path.read_text(encoding="utf-8"):
        errors.append(f"{path.name} has a key height that does not look at the screen")

# LLAMAR: who is on a row, and who the row calls.
needs("the people of a page", "DialerActivity", "renderList",
      "rows = Ui.rules(this).people(people.size());", "Ui.dp(this, rows.key)", "content.addView(pager, rowParams(keyHeight, gap))")
needs("who is on a row", "DialerActivity", "fillPage", "page = rows.page(page);",
      "slot < rows.perPage", "int i = rows.personAt(page, slot);",
      "i == ScreenRules.NOBODY ? new Space(this) : contactCard(people.get(i));",
      "pager.setVisibility(pages > 1 ? View.VISIBLE : View.GONE);", "pager.setPage(page, pages);")
needs("the card calls its own person", "DialerActivity", "contactCard", "person.", "() -> callPerson(person, name)")
needs("the next page of LLAMAR", "DialerActivity", "renderList", "new PagerBar(this, false, this::showPage)")
needs("the next page of LLAMAR", "DialerActivity", "showPage", "page = index; fillPage();")
people = body("DialerActivity", "renderList")
if set(re.findall(r"\bdial\.(\w+)", people)) != {"setLabel"} or people.count("(dial,") != 2:
    errors.append("MARCAR UN NÚMERO is not on LLAMAR as it was, with the video key and without it")
needs("the call goes to that person", "DialerActivity", "callPerson", "TelecomHelper.placeDirectCall(this, person.phone);")

# A name is measured as wide as its row, at each size, and drawn at the one that fits.
needs("a name in its row", "Ui", "nameText", "nameFit(c, name, role, rowWidthDp, rowHeightDp);", "t.setText(fit.text);",
      "t.setTextSize(TypedValue.COMPLEX_UNIT_PX, fit.px);", "t.setMaxLines(fit.lines);", "t.setContentDescription(name);")
needs("a name in its row", "Ui", "nameFit", "ScreenRules.name(name, dp(c, rowWidthDp), dp(c, rowHeightDp),",
      "paint.setTextSize(px); return paint.measureText(text);")
needs("a name that needs two lines", "Ui", "nameNeedsTwoLines",
      "return name.indexOf(' ') > 0 && !nameFit(c, name, role, rowWidthDp, rowHeightDp).whole;")
if "int wide = size.width - 2 * size.side; if (Ui.nameNeedsTwoLines(a, called, Ui.Type.HERO, wide, rows.name))" not in squeeze(code("Sheet")):
    errors.append("the countdown measures the name without its margins")

# MARCAR.
keypad = squeeze(code("DialerActivity"))
for piece in ("ScreenRules.Pad size = Ui.rules(this).pad();", "int gap = Ui.dp(this, size.gap);",
              "int keyHeight = Ui.dp(this, size.key);", "buildKeyGrid(size, gap)",
              "rowParams(Ui.dp(this, size.call), gap)",
              "k.setLabelSize(size.digitSp, DIGIT_FLOOR_SP);", "k.liftLabel(Ui.dp(this, size.lift));", "final String symbol = ScreenRules.KEYPAD[r][col];",
              "Ui.key(this, Key.Kind.NEUTRAL, Key.Size.HALF, 0, symbol, null, () -> press(symbol));",
              "Ui.setDescription(k, spokenSymbol(symbol));", "name.setText(ScreenRules.hyphenated(text));"):
    if keypad.count(piece) != 1:
        errors.append(f"MARCAR and the names: DialerActivity does not say «{piece}» once")

needs("a key dials what it shows", "DialerActivity", "press", "dialed.append(symbol);", "refreshDisplay();", "spokenSymbol(symbol)")
needs("a figure stands clear of the lip", "Key", "liftLabel", "label.setTranslationY(-px);")
needs("the two lines of a key", "Key", "fitLabels", "text = ScreenRules.inTwoLines(text.toString(), label.getPaint()::measureText);", "label.setText(text);")

# The countdown: each row its height, and NO LLAMAR.
sheet = squeeze(code("Sheet"))
last = 0
for piece in ("ScreenRules.Count rows = size.countdown();", "String called = name.toString();",
              "if (Ui.nameNeedsTwoLines(a, called, Ui.Type.HERO, wide, rows.name)) rows = size.countdownWithLongName();",
              "Ui.autoText(a, leadText, Ui.Type.TITLE, R.color.ink, 1);", "s.addRow(lead, rows.lead);", "Ui.dp(a, rows.photo)",
              "TextView who = Ui.nameText(a, called, Ui.Type.HERO, wide, rows.name);", "s.addRow(who, rows.name);", "Ui.textPx(a, rows.numberSp, false)", "s.addRow(digit, rows.number);",
              "s.addRow(hint, rows.hint);", "R.string.kit_countdown_cancel), null, count::cancelByHer);",
              "s.addKey(stop, Ui.dp(a, rows.stop));", "count.start(warning);"):
    at = sheet.find(piece, last)
    if at < 0:
        errors.append(f"the countdown: Sheet does not say «{piece}» in its place")
    else:
        last = at
# One countdown for everybody and for 112: only its words change.
for piece in ("a.getString(R.string.kit_countdown_lead), name, avatar, a.getString(R.string.kit_countdown_spoken, name), seconds, onGo, onCancel, onCut);",
              "a.getString(R.string.kit_countdown_112_lead), \"112\","):
    if sheet.count(piece) != 1:
        errors.append(f"the countdown: Sheet does not say «{piece}» once")
if re.search(r"\bstop\.(?:setVisibility|hide)\(", sheet):
    errors.append("the countdown hides NO LLAMAR")

# A name whole or with an ellipsis, never cut clean: in the countdown and as the sender of a notice.
needs("a name in its row", "Ui", "nameText", "nameFit(c, name, role, rowWidthDp, rowHeightDp)", "t.setText(fit.text);",
      "t.setMaxLines(fit.lines);", "t.setEllipsize(TextUtils.TruncateAt.END);", "t.setContentDescription(name);")
needs("the sender", "NoticeActivity", "buildHero", "if (!unknown) return Ui.nameText(this, sender,",
      "return endsWithEllipsis(Ui.autoText(this, sender,", "return endsWithEllipsis(Ui.autoText(this, name,",
      "return Ui.nameText(this, name,", "return endsWithEllipsis(t);")
needs("the sender's ellipsis", "NoticeActivity", "endsWithEllipsis", "sender.setEllipsize(android.text.TextUtils.TruncateAt.END);")

# PREGUNTAR (its keys and rows are in ask_source_test.py) and the medicine.
needs("a medicine", "ReminderActivity", "build", "ScreenRules.Medicine size = Ui.rules(this).medicine(fasting);",
      "content.addView(buildPhotoCard(fasting),", "Ui.dp(this, size.name)", "content.addView(name,", "Ui.Type.CAPTION, R.color.ink_soft, size.hourLines);", "Ui.dp(this, size.hour)",
      "Ui.dp(this, size.yes)", "content.addView(yes, ylp);", "if (!fasting) {", "Ui.dp(this, size.later)", "llp.topMargin = Ui.dp(this, size.apart);", "content.addView(later, llp);")
needs("the name of a medicine", "ReminderActivity", "build", "name.setMaxLines(2);", "name.setEllipsize(TextUtils.TruncateAt.END);")
needs("who PREGUNTAR calls", "AskScreen", "callKey", "a.getString(R.string.ask_call_to, name)", "k.allowTwoLines();")
ask = squeeze(code("AskScreen"))
for piece in ("ScreenRules.Ask size = Ui.rules(a).ask(AskChoices.rowDp(usable, Ui.isCompact(a) ? key.compactDp : key.regularDp));",
              "int pad = Ui.dp(a, size.pad);", "if(size.scrolls){", "content.addView(talk,keyParams(Ui.dp(a,size.talk),gap));", "rowPx = Ui.dp(a, size.row);"):
    if ask.count(piece) != 1:
        errors.append(f"PREGUNTAR: AskScreen does not say «{piece}» once")
if ask.count("keyParams(Ui.dp(a,size.home),gap)") != 2:
    errors.append("PREGUNTAR: INICIO has a height of its own")

# A text message.
needs("the keys of a message", "NoticeActivity", "build", "size = rules.sms(unknown);", "sms ? size.key : rules.navKey()",
      "sms ? size.call : rules.hangUpKey()", "getString(R.string.notice_seen), null, this::dismissCurrent);")
needs("YA LO HE VISTO", "NoticeActivity", "dismissCurrent", "NoticeCenter.dismissNotice(this, item.id);")
needs("the width of a sender", "NoticeActivity", "nameWidth",
      "return rules.width - 2 * rules.side - 2 * (rules.compact ? CARD_PAD_TIGHT_DP : CARD_PAD_DP);")
needs("the sender takes no line from the message", "NoticeActivity", "buildHero",
      "Ui.nameText(this, sender, Ui.Type.LABEL, nameWidth(), ScreenRules.SMS_NAME);",
      "Ui.nameText(this, name, Ui.Type.HERO, nameWidth(), item.isSms() || Ui.isTiny(this) ? line : 2 * line);")
needs("the card of a message", "NoticeActivity", "buildCard", "boolean kicker = !shortCard || size.kicker;",
      "stamp.addView(buildHero(),", "stamp.addView(when,", "row(shortNumber ? ScreenRules.SMS_NAME : ScreenRules.SMS_STAMP",
      "if (unknown) { warning = Ui.autoText(this, warningText(),", "card.addView(warning,", "Ui.dp(this, size.pager)",
      "wholeSmsSpoken()")
needs("the shield of a stranger", "NoticeActivity", "buildKickerRow",
      "if (compactSms() && unknown && !kickerFits(kicker, k, iconDp)) k.setText(R.string.home_notice_unknown);")
needs("the pages of a message", "NoticeActivity", "paginate",
      "if (onCard && ScreenRules.warningLeavesCard(h, lineHeight)) { warning.setVisibility(View.GONE); return;",
      "if (ScreenRules.onlyAloud(h, lineHeight)) {", "startReadingOnce(); return;",
      "smsLayout(bodyText, body.getPaint(), w);", "lineEnds[i] = layout.getLineBottom(i); lineStarts[i + 1] = layout.getLineEnd(i);",
      "String caution = warning == null ? \"\" : warning.getText().toString();",
      "SmsPages.of(bodyText, lineStarts, ScreenRules.smsPages(lineEnds, h, lonelyTail, warning != null && !onCard), this::smsIntro, caution, onCard);",
      "showPage(pager.index());", "startReadingOnce();")
needs("the page that is shown", "NoticeActivity", "showPage", "int i = pages.page(index);", "String text = pages.shown(i);",
      "body.setText(pages.isWarning(i) ? warningPage(text, pagedWidth, pagedHeight) : text);", "pager.setPage(i, pages.count());")
needs("the warning on its page", "NoticeActivity", "warningPage", "ScreenRules.warningPx(", "new SpannableString(text)")
needs("a message with no room is read whole", "NoticeActivity", "pageSpoken",
      "if (pages == null || pages.count() == 0) return wholeSmsSpoken();", "return pages.spoken(index);")
needs("with its warning", "NoticeActivity", "wholeSmsSpoken", "if (warning == null) return smsIntro(item.body);",
      'smsIntro(SmsPages.sentence(item.body)) + " " + warning.getText()')
needs("the voice", "NoticeActivity", "startReadingOnce", "wholeSmsSpoken()", "reader.startReading(this::pageSpoken)")
needs("a message warns of its links, a call of its number", "NoticeActivity", "warningText",
      "getString(item.isSms() ? R.string.notice_sms_warning_family : R.string.notice_unknown_warning_family",
      "getString(item.isSms() ? R.string.notice_sms_warning : R.string.notice_unknown_warning")
# The key says who it calls: the person of the family that the warning names.
needs("who the key calls", "NoticeActivity", "buildCallKey", "familyFaceOne()", "number = face.phone;",
      "getString(R.string.notice_call_to, target.toUpperCase(Language.locale()))", "() -> callNow(dial, dismiss)",
      "call.allowTwoLines();")
if "call.setFallbackLabel(" in body("NoticeActivity", "buildCallKey"):
    errors.append("the key of a notice may say only LLAMAR")
needs("the link", "NoticeCenter", "onIncomingSms", "boolean known = contact != null;",
      "SmsRules.noticeText(body, known, c.getString(R.string.notice_only_link))", "if (safeBody.isEmpty()) {", "phone = contact.phone;",
      "KIND_SMS, name, phone, safeBody,", "announceArrival(c, stored);")
needs("only a link", "NoticeActivity", "smsIntro", "if (unknown) return getString(R.string.notice_read_unknown_sms, text);",
      "item.isOnlyLink(this) ? R.string.notice_read_only_link : R.string.notice_read_sms, who,")
if ("boolean isOnlyLink(Context c) { return isSms() && known && body.equals(c.getString(R.string.notice_only_link)); }"
        not in squeeze(code("NoticeCenter"))):
    errors.append("only a link: NoticeCenter.isOnlyLink takes her daughter's words for ours, or ours for hers")
needs("whose words PREGUNTAR says", "AskBrain", "notices", "n.count, n.body, n.isOnlyLink(c))")
for folder, action in (("values", "no contestes"), ("values-it", "non rispondere")):
    text = (ANDROID / "res" / folder / "strings_notice.xml").read_text(encoding="utf-8")
    if text.count(action) != 2:
        errors.append(f"{folder}: «{action}» must be in the two warnings of a message")

needs("an appointment", "NoticeActivity", "buildEventCard", "Ui.rules(this).eventTitleSp()", "what.setEllipsize(")

# BUSCAR, the call and Home.
needs("BUSCAR", "WebSearchViews", "searchCard", "Ui.rules(a).search()", "size.icon > 0")
needs("the keys of BUSCAR", "WebSearchViews", "keyParams", "Ui.rules(c).search()", "size == Key.Size.PRIMARY ? rows.talk : rows.key")
needs("the keys over her keyboard", "WebSearchViews", "addTypingKeys", "Ui.dp(c, size.typing)", "if (!size.typingPair)",
      "keys.addView(search, first); keys.addView(leave, second);", "row.addView(search, first); row.addView(leave, second);")
needs("typing in BUSCAR", "InternetActivity", "showTyping", "Ui.rules(this).search().field", "WebSearchViews.addTypingKeys(keys,",
      "getString(R.string.web_search_this), null, this::submitTyped),", "getString(R.string.web_leave_typing), null, this::showSearch));")
incall = squeeze(code("InCallActivity"))
for piece in ("addRow(buildSlotA(p), Ui.dp(this, ringing ? size.answerKey() : during.pair));", "addRow(buildSlotB(p), Ui.dp(this, ringing ? size.hangUpKey() : during.hangUp));",
              "ScreenRules.CallPad during = size.callPad();", "boolean ringing = p == Phase.RINGING || p == Phase.ANSWERING;", "addGap(Ui.dp(this, during.apart));",
              "ScreenRules.CallPad size = Ui.rules(this).callPad();", "addRow(nameLine(number, contact), Ui.dp(this, size.name));", "addRow(digitsView, Ui.dp(this, size.typed));",
              "int gap = Ui.dp(this, size.gap);", "k.setLabelSize(size.digitSp, DIGIT_KEY_FLOOR_SP);", "k.liftLabel(Ui.dp(this, size.lift));",
              "if (Ui.isTiny(this)) k.setPadding(k.getPaddingLeft(), 0, k.getPaddingRight(), Ui.dp(this, Ui.LIP_DP));",
              'if ("*".equals(d)) Ui.setDescription(k, getString(R.string.dialer_star_spoken));',
              'if ("#".equals(d)) Ui.setDescription(k, getString(R.string.dialer_hash_spoken));'):
    if incall.count(piece) != 1:
        errors.append(f"the call: InCallActivity does not say «{piece}» once")
needs("the names on the faces", "HomeActivity", "faceKey", "label.setMaxLines(2)", "hyphenate(label, name,",
      "tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);", "inner.addView(label, tlp);")
needs("a name in two halves", "HomeActivity", "hyphenate", "label.setText(ScreenRules.hyphenated(name));")
home = squeeze(code("HomeActivity"))
if "name.setMaxLines(2); name.setEllipsize(android.text.TextUtils.TruncateAt.END);" not in home:
    errors.append("Home: an appointment that is cut does not say so with an ellipsis")
needs("half a name on Home is never cut", "HomeActivity", "hyphenate", "float widest = 0;",
      'for (String half : halves.split("\\n")) widest = Math.max(widest, paint.measureText(half));',
      "(int) (maxPx * width / widest)")
needs("the names on the card of Home", "HomeActivity", "noticeCard", "who, R.color.ink, !top.isEvent(), count,")
needs("the names on the card of Home", "HomeActivity", "callCard", "lines[1], R.color.on_action, true, null,")
needs("the names on the card of Home", "HomeActivity", "slotCard",
      "boolean showCount = countView != null && nameFitsBesideCount(name, line2, countView, asKey);",
      "if (line2IsName) fitName(name, line2, columnPx(asKey) - (showCount ? countPx(countView) : 0));")
needs("the names on the card of Home", "HomeActivity", "fitName",
      "slotDp() - 2 * SLOT_VERT_DP - Ui.LIP_DP - SLOT_LINE_SP * ScreenRules.LINE - 1;",
      "ScreenRules.cardName(who, widthPx, Ui.dp(this, heightDp), Ui.textPx(this, SLOT_NAME_SP, false),",
      "p.setTextSize(px); return p.measureText(text);", "name.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);",
      "name.setText(fit.text);", "name.setTextSize(TypedValue.COMPLEX_UNIT_PX, fit.px);", "name.setMaxLines(fit.lines);")
for method, fits, plain in (("fitName", "ScreenRules.cardName(", "drawPlain(name, who, Ui.textPx(this, SLOT_LINE_SP, false), e);"),
                            ("faceKey", "hyphenate(label, name,", "drawPlain(label, name, floor, e);")):
    needs("Home opens with a name that cannot be fitted", "HomeActivity", method, "try {", fits, "} catch (RuntimeException e) {", plain)
needs("Home opens with a name that cannot be fitted", "HomeActivity", "drawPlain",
      'Log.w(TAG, "a name was not fitted: " + e.getClass().getName());', "view.setText(name);", "view.setMaxLines(2);",
      "view.setEllipsize(android.text.TextUtils.TruncateAt.END);")
for name in ("DialerActivity", "FamilyActivity"):
    if "delete.setLabelSize(26, 18);" not in code(name):
        errors.append(f"{name}: BORRAR is cut on a small screen")

if errors:
    raise SystemExit("FAIL: " + "\nFAIL: ".join(errors))
print("screens: they obey ScreenRules")
