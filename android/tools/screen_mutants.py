#!/usr/bin/env python3
"""Breaks the screens one way at a time and runs their two tests on each broken copy: at least one
must fail. Called by screen_rules_selftest.sh, once both pass on the real code."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import shutil
import subprocess
import sys

OUT = Path(sys.argv[1]).resolve() / "mutants"
SRC = Path("src/org/abueloos/os")
PURE = ("ScreenRules", "SmsRules", "SmsPages", "OutsideText")
PAGES = "SmsPages"
RULES = "ScreenRules"

# What breaks, the file, a text that is there once, and what takes its place.
MUTANTS = [
    # Who is shown on a row of LLAMAR, and who it calls.
    ("the people after the last full page", RULES, "(count + perPage - 1) / perPage", "Math.max(1, count / perPage)"),
    ("every page is the first", RULES, "int i = page * perPage + row;", "int i = row;"),
    ("the row above", RULES, "int i = page * perPage + row;", "int i = page * perPage + Math.max(0, row - 1);"),
    ("the last person of the list is hidden", RULES, "i >= count ? NOBODY", "i >= count - 1 ? NOBODY"),
    ("a row shows one person and calls the first of the page", "DialerActivity", "contactCard(people.get(i))",
     "contactCard(people.get(Math.min(slot, people.size() - 1)))"),
    ("the key calls the first of the list", "DialerActivity", "() -> callPerson(person, name)", "() -> callPerson(people.get(0), name)"),
    ("the call goes to the first of the list", "DialerActivity", "TelecomHelper.placeDirectCall(this, person.phone)",
     "TelecomHelper.placeDirectCall(this, people.get(0).phone)"),
    ("three people a page for all", RULES, "MAX_PEOPLE = 4", "MAX_PEOPLE = 3"),
    ("the pager on a list of one page", RULES, "this.pages = paged ?", "this.pages = true ? count / 2 + 1 : paged ?"),
    ("no pager", "DialerActivity", "pages > 1 ? View.VISIBLE : View.GONE", "View.GONE"),
    ("cards under 64 dp", RULES, "if (room < (rows + keys) * KEY_MIN) continue;", ""),
    ("the lower keys before the cards", RULES, "int key = clamp((room - rows * KEY_FULL) / keys, KEY_MIN, KEY_FULL);", "int key = KEY_FULL;"),
    ("VER MÁS always shows the first page", "DialerActivity", "        page = index;\n", "        page = 0;\n"),
    ("the video key hides MARCAR", "DialerActivity", "video.setLabelSize(22f,15f);", "video.setLabelSize(22f,15f);dial.setVisibility(View.GONE);"),
    ("only the end of a long name in LLAMAR", "DialerActivity", "name.setText(ScreenRules.hyphenated(text));", "name.setText(text.substring(4));"),
    ("only the end of a long name on Home", "HomeActivity", "label.setText(ScreenRules.hyphenated(name));", "label.setText(halves.split(\"\\n\")[1]);"),
    ("a name in halves loses the first", RULES, "longest.substring(0, at) + hyphen + \"\\n\" + longest.substring(at)", "longest.substring(at)"),
    ("a place in a name is found in another string", RULES, "String w = lower.toString();", "String w = word.toLowerCase(java.util.Locale.ROOT);"),
    ("a word said twice is broken twice", RULES, "name.substring(from + longest.length());",
     "name.substring(from + longest.length()).replace(longest, longest.substring(0, at) + hyphen + \"\\n\");"),
    ("the card of Home takes a name of any length", RULES, "Widths widths) {\n        String name = OutsideText.name(written);\n        float room = rowWidth * NAME_SLACK;\n        float most",
     "Widths widths) {\n        String name = written;\n        float room = rowWidth * NAME_SLACK;\n        float most"),
    ("a name that throws closes Home", "HomeActivity", "drawPlain(name, who, Ui.textPx(this, SLOT_LINE_SP, false), e);", "throw e;"),
    ("a face that throws closes Home", "HomeActivity", "drawPlain(label, name, floor, e);", "throw e;"),
    ("her data in the log", "HomeActivity", "e.getClass().getName()); // never", "e); // never"),
    # The room there is.
    ("the usable height forgets the three-button bar", RULES, "(heightPx - topPx - bottomPx)", "(heightPx - topPx)"),
    ("the usable height is not told of the three-button bar", "Ui", "in.right, in.bottom, density)", "in.right, 0, density)"),
    ("the bars are not asked for", "Ui", "getInsetsIgnoringVisibility(\n                        WindowInsets.Type.systemBars() | ", "getInsetsIgnoringVisibility(\n                        "),
    ("a phone of 720x1600 is not small any more", RULES, "TINY_HEIGHT = 740", "TINY_HEIGHT = 700"),
    ("a phone of 1080x2400 is not short any more", RULES, "COMPACT_HEIGHT = 820", "COMPACT_HEIGHT = 800"),
    # The countdown and its cancel key.
    ("NO LLAMAR is hidden", "Sheet", "s.addKey(stop, Ui.dp(a, rows.stop));", "s.addKey(stop, 0);"),
    ("NO LLAMAR is not there", "Sheet", "        s.addKey(stop, Ui.dp(a, rows.stop));\n", ""),
    ("NO LLAMAR is invisible", "Sheet", "        stop.setLabelSize(34, 24);", "        stop.setVisibility(View.GONE);"),
    ("NO LLAMAR has no height", RULES, "int stop = compact ? 104 : 120;", "int stop = 0;"),
    ("NO LLAMAR under the edge", RULES, "        if (photo + number > room) {", "        if (false) {"),
    ("the number does not shrink with its row", RULES, "Math.min(NUMBER_SP, number / LINE)", "NUMBER_SP"),
    ("the number keeps its size on the screen", "Sheet", "rows.numberSp", "120f"),
    ("the countdown of 112 says the lead of a call", "Sheet", "R.string.kit_countdown_112_lead", "R.string.kit_countdown_lead"),
    ("the countdown says nobody's name", "Sheet", "a.getString(R.string.kit_countdown_spoken, name)", "leadText.toString()"),
    ("a long name in the countdown keeps to one line", "Sheet", "rows = size.countdownWithLongName();", "rows = size.countdown();"),
    ("the countdown shows no name", "Sheet", "Ui.nameText(a, called, Ui.Type.HERO", "Ui.nameText(a, \"\", Ui.Type.HERO"),
    ("a long name in the countdown is cut clean", "Ui", "        t.setMaxLines(fit.lines);\n        t.setEllipsize(TextUtils.TruncateAt.END);\n",
     "        t.setMaxLines(fit.lines);\n"),
    ("the long name takes the room of the number", RULES, "Math.max(PHOTO_LEAST, one.photo - lack)", "one.photo"),
    ("a name that does not fit says it does", RULES, "new Name(name, leastPx, 1, false)", "new Name(name, leastPx, 1, true)"),
    ("two lines in a row for one", RULES, "rowHeight >= 2 * leastPx * LINE", "rowHeight >= leastPx * LINE"),
    ("a name wider than its row", RULES, "if (widest <= room) return px;", "if (widest <= 2 * room) return px;"),
    ("only the end of a long name", RULES, "text.substring(0, best) + \"\\n\" + text.substring(best + 1)", "text.substring(best + 1)"),
    ("the hint is low on the larger phones", RULES, "int hint = compact ? 64 : 72;", "int hint = 64;"),
    ("the sender is cut clean", "NoticeActivity", "        sender.setEllipsize(android.text.TextUtils.TruncateAt.END);\n", ""),
    ("the portrait keeps its size on the screen", "Sheet", "Ui.dp(a, rows.photo)", "Ui.dp(a, 88)"),
    # MARCAR.
    ("the digits are squeezed", RULES, "int g = height < SHORTEST_HEIGHT ? 3 : tiny ? 4 : 7;", "int g = tiny ? 14 : 7;"),
    ("the lower keys of MARCAR keep 88", RULES, "KEY_MIN, tiny ? KEY_FAIR : KEY_FULL);\n        if (room - call", "KEY_FULL, KEY_FULL);\n        if (room - call"),
    ("LLAMAR AHORA keeps its height", RULES, "if (room - call - 3 * key < 4 * KEY_MIN) call =", "if (false) call ="),
    ("the feet of the figures on the lip", RULES, "return face < sp * LINE ? Math.max(0, Math.round(sp * FIGURE_MIDDLE - face / 2)) : 0;", "return 0;"),
    ("the place of an appointment is cut", RULES, "return height < 545 ? 28f :", "return false ? 28f :"),
    ("MARCAR does not ask", "DialerActivity", "Ui.dp(this, size.call)", "Key.Size.PRIMARY.heightPx(this)"),
    ("every key of a row dials the first digit", "DialerActivity", "() -> press(symbol)", "() -> press(ScreenRules.KEYPAD[0][0])"),
    ("two digits the wrong way round", RULES, "{\"4\", \"5\", \"6\"}", "{\"4\", \"6\", \"5\"}"),
    ("the figures go down instead of up", "Key", "label.setTranslationY(-px);", "label.setTranslationY(px);"),
    ("a key loses the second line of its name", "Key", "text = ScreenRules.inTwoLines(text.toString(), label.getPaint()::measureText);",
     "text = ScreenRules.inTwoLines(text.toString(), label.getPaint()::measureText).split(\"\\n\")[0];"),
    # PREGUNTAR and the medicine.
    ("INICIO of PREGUNTAR is low", RULES, "int home = scrolls ? KEY_MIN :", "int home = scrolls ? 58 :"),
    ("INICIO keeps a height of its own", "AskScreen", ".FLAG_ACTIVITY_SINGLE_TOP))),keyParams(Ui.dp(a,size.home),gap)", ".FLAG_ACTIVITY_SINGLE_TOP))),keyParams(Ui.dp(a,58),gap)"),
    ("TOCA Y HABLA is low", RULES, "ASK_TALK_LOW = 67", "ASK_TALK_LOW = 60"),
    ("TOCA Y HABLA keeps its height", "AskScreen", "keyParams(Ui.dp(a,size.talk),gap)", "keyParams(Key.Size.PRIMARY.heightPx(a),gap)"),
    ("the answer has no room", RULES, "int g = shortest ? 3 : gap;\n        int talk = scrolls", "int g = 2 * gap;\n        int talk = scrolls"),
    ("the card counts one row", RULES, "talk - 2 * row - home", "talk - row - home"),
    ("the card has no pages and does not scroll", "AskScreen", "if(size.scrolls){", "if(false){"),
    ("the key of help says only LLAMAR", "AskScreen", "        k.allowTwoLines();\n", ""),
    ("the name of the medicine is cut clean", "ReminderActivity", "        name.setEllipsize(TextUtils.TruncateAt.END);\n", ""),
    ("SÍ keeps its height", "ReminderActivity", "Ui.dp(this, size.yes)", "Ui.dp(this, 160)"),
    ("AVÍSAME LUEGO is not there", "ReminderActivity", "            content.addView(later, llp);\n", ""),
    ("AVÍSAME LUEGO is low", RULES, "int later = fasting ? 0 : compact ? KEY_FULL : 96;", "int later = fasting ? 0 : 48;"),
    ("the photo of the box takes the room of the keys", RULES, "- yes - apart - later, name", "- yes, name"),
    ("what she may drink before a test is cut", RULES, "fasting && width < TINY_WIDTH ? 2 : 1", "1"),
    ("two lines in the height of one", RULES, "hourLines > 1 ? NAME_TWO_LINES : compact", "compact"),
    ("what she may drink keeps to one line", "ReminderActivity", "R.color.ink_soft, size.hourLines)", "R.color.ink_soft, 1)"),
    ("one line for the name of the medicine", RULES, "int name = compact ? 72 : 76;", "int name = 36;"),
    # A message: its lines, its warning, its voice and its key.
    ("a line is lost on every page", RULES, "            first = end;\n", "            first = end + 1;\n"),
    ("half a line at the end of a page", RULES, "lineEnds[end] - start <= roomPx) end++;", "lineEnds[end - 1] - start < roomPx) end++;"),
    ("one word alone on the last page", RULES, "if (lonelyTail && end", "if (false && end"),
    ("the warning has no page", RULES, "if (ownWarning) pages.add(", "if (false) pages.add("),
    ("the warning is hidden with no page", "NoticeActivity", "warning != null && !onCard)", "false)"),
    ("the warning page is empty", PAGES, "new Page(caution, caution, true)", "new Page(\"\", caution, true)"),
    ("the warning page is not said", PAGES, "new Page(caution, caution, true)", "new Page(caution, \"\", true)"),
    ("the warning page may shrink to nothing", RULES, "int least = Math.round(WARNING_LEAST_SP * density);", "int least = 1;"),
    ("the warning on the card is not said", PAGES, "sentence(last.spoken) + \" \" + caution", "sentence(last.spoken)"),
    ("the voice reads another page than the one shown", PAGES, "return pages.get(page(index)).spoken;", "return pages.get(page(index + 1)).spoken;"),
    ("the voice reads another page than the one shown, from the screen", "NoticeActivity", "return pages.spoken(index);", "return pages.spoken(index + 1);"),
    ("who wrote is said on every page", PAGES, "pages.isEmpty() ? intro.apply(part) : part", "intro.apply(part)"),
    ("lines counted wider than they are drawn", "NoticeActivity", "smsLayout(bodyText, body.getPaint(), w)", "smsLayout(bodyText, body.getPaint(), w * 2)"),
    ("YA LO HE VISTO leaves the notice", "NoticeActivity", "getString(R.string.notice_seen), null, this::dismissCurrent)", "getString(R.string.notice_seen), null, () -> Ui.goHome(this))"),
    ("YA LO HE VISTO says so and leaves the notice", "NoticeActivity", "        NoticeCenter.dismissNotice(this, item.id);\n        // The sheet", "        // The sheet"),
    ("a stranger gets no warning", "NoticeActivity", "        if (unknown) {\n            warning =", "        if (false) {\n            warning ="),
    ("no room and the warning stays", RULES, "roomPx < SMS_LEAST_LINES * linePx", "false"),
    ("a message with no room is not read", "NoticeActivity", "            startReadingOnce();\n            return;\n", "            return;\n"),
    ("the voice has no page to say", "NoticeActivity", "if (pages == null || pages.count() == 0) return wholeSmsSpoken();", "if (pages == null || pages.count() == 0) return \"\";"),
    ("read aloud without the warning", "NoticeActivity", " + \" \" + warning.getText();", ";"),
    ("a message with no room draws half a line", RULES, "return linePx <= 0 || roomPx < linePx;", "return false;"),
    ("one line a page", RULES, "SMS_LEAST_LINES = 2", "SMS_LEAST_LINES = 1"),
    ("a stranger's shield goes", RULES, "boolean withKicker = stranger || ", "boolean withKicker = "),
    ("an unknown number is not on the card", "NoticeActivity",
     "stamp.addView(buildHero(), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.45f));\n", ""),
    ("NUMERO alone beside the shield", "NoticeActivity", "        if (compactSms() && unknown && !kickerFits(", "        if (false && unknown && !kickerFits("),
    ("the two warnings swapped", "NoticeActivity", "item.isSms() ? R.string.notice_sms_warning :", "!item.isSms() ? R.string.notice_sms_warning :"),
    ("the key of the family says only LLAMAR", "NoticeActivity", "call.allowTwoLines();", "call.setFallbackLabel(getString(R.string.notice_call_verb));"),
    ("the key names one and calls another", "NoticeActivity", "number = face.phone;", "number = item.phone;"),
    ("the end of a link stays", "SmsRules", "if (clean) kept.append(run.group());", "kept.append(clean ? run.group() : BARE.matcher(run.group()).replaceAll(\"\"));"),
    ("a long run freezes the phone", "SmsRules", "if (clean) kept.append(run.group());",
     "kept.append(run.group().replaceAll(\"(?i)\\\\S*[a-z0-9-]+\\\\.(com|es)\\\\S*\", \"\"));"),
    # A full stop without its space: each condition that keeps an address from passing for one.
    ("an hour with a full stop is a link", "SmsRules", "(?:\" + HOUR + \"|\" + SENTENCE + \")", "(?:\" + SENTENCE + \")"),
    ("a sentence with no space is a link", "SmsRules", "(?:\" + HOUR + \"|\" + SENTENCE + \")", "(?:\" + HOUR + \")"),
    ("every full stop is a link", "SmsRules", "if (found.group(1) == null) return true;", "return true;"),
    ("casa.Top begins a sentence", "SmsRules", "(?:Me|Es|Io|Info)", "(?:Me|Es|Io|Info|Top)"),
    ("casa.Com begins a sentence", "SmsRules", "(?:Me|Es|Io|Info)", "(?:Me|Es|Io|Info|Com)"),
    ("any ending with its capital begins a sentence", "SmsRules", "(?:Me|Es|Io|Info)", "[A-Z][a-z]+"),
    ("12.top is an hour", "SmsRules", "\\\\.(?i:\" + FIRST_WORD + \")\";", "\\\\.(?i:\" + FIRST_WORD + \"|top)\";"),
    ("17:30.com is an hour", "SmsRules", "\\\\.(?i:\" + FIRST_WORD + \")\";", "\\\\.(?i:\" + FIRST_WORD + \"|com)\";"),
    ("an hour needs a capital behind", "SmsRules", "\\\\.(?i:\" + FIRST_WORD + \")\";", "\\\\.(?:Me|Es|Io|Info)\";"),
    ("a sentence begins in small letters", "SmsRules", "(?:Me|Es|Io|Info)", "(?i:Me|Es|Io|Info)"),
    ("nothing has to come behind", "SmsRules", "(?=\\\\s++\\\\p{L})", ""),
    ("the message may end there", "SmsRules", "(?=\\\\s++\\\\p{L})", "(?=\\\\s++\\\\p{L}|\\\\s*+$)"),
    ("anything may be stuck to it", "SmsRules", "(?=\\\\s++\\\\p{L})", "(?=\\\\S*+\\\\s++\\\\p{L})"),
    ("a word behind with no space", "SmsRules", "(?=\\\\s++\\\\p{L})", "(?=[\\\\s/?:#.@-]++\\\\p{L})"),
    ("a space and no word", "SmsRules", "(?=\\\\s++\\\\p{L})", "(?=\\\\s)"),
    ("a space and a figure", "SmsRules", "(?=\\\\s++\\\\p{L})", "(?=\\\\s++[\\\\p{L}0-9])"),
    ("a space and a sign", "SmsRules", "(?=\\\\s++\\\\p{L})", "(?=\\\\s++\\\\S)"),
    ("only one space, and a word without an accent", "SmsRules", "(?=\\\\s++\\\\p{L})", "(?=\\\\s[A-Za-z])"),
    ("any number is an hour", "SmsRules", "|[0-9]{1,2})", "|[0-9]++)"),
    ("three figures are an hour", "SmsRules", "|[0-9]{1,2})", "|[0-9]{1,3})"),
    ("an hour of one figure is a link", "SmsRules", "|[0-9]{1,2})", "|[0-9]{2})"),
    ("99.99 is an hour", "SmsRules", "(?:[01]?[0-9]|2[0-3])[:.][0-5][0-9]", "[0-9]{1,2}[:.][0-9]{2}"),
    ("an hour with no hour before it", "SmsRules", "(?:[01]?[0-9]|2[0-3])[:.][0-5][0-9]|", ""),
    ("the name of a bank with its capital ends a sentence", "SmsRules", "\\\\p{Ll}\\\\p{L}++(?<!", "\\\\p{L}\\\\p{L}++(?<!"),
    ("a letter alone ends a sentence", "SmsRules", "\\\\p{Ll}\\\\p{L}++(?<!", "\\\\p{Ll}\\\\p{L}*+(?<!"),
    ("a word with a capital inside is lost", "SmsRules", "\\\\p{Ll}\\\\p{L}++(?<!", "\\\\p{Ll}++(?<!"),
    ("a word needs three letters", "SmsRules", "\\\\p{Ll}\\\\p{L}++(?<!", "\\\\p{Ll}\\\\p{L}{2,}+(?<!"),
    ("a word with a hyphen", "SmsRules", "\\\\p{Ll}\\\\p{L}++(?<!", "\\\\p{Ll}[\\\\p{L}-]++(?<!"),
    ("a word with figures", "SmsRules", "\\\\p{Ll}\\\\p{L}++(?<!", "\\\\p{Ll}[\\\\p{L}0-9]++(?<!"),
    ("a word with a line under it", "SmsRules", "\\\\p{Ll}\\\\p{L}++(?<!", "\\\\p{Ll}[\\\\p{L}_]++(?<!"),
    ("a word of plain letters only", "SmsRules", "\\\\p{Ll}\\\\p{L}++(?<!", "[a-z][A-Za-z]++(?<!"),
    ("www is a word", "SmsRules", "(?<![Ww]{3})", ""),
    ("anything before the word", "SmsRules", "(\" + ALONE + \"(?:", "((?:"),
    ("an at sign before the word", "SmsRules", "¿¡,])", "¿¡,@])"),
    ("another name before the word", "SmsRules", "¿¡,])", "¿¡,.])"),
    ("a long hyphen before the word", "SmsRules", "¿¡,])", "¿¡,–])"),
    ("a line under before the word", "SmsRules", "¿¡,])", "¿¡,_])"),
    ("a bar before the word", "SmsRules", "¿¡,])", "¿¡,/])"),
    ("a colon before the number", "SmsRules", "¿¡,])", "¿¡,:])"),
    ("a letter before the hour", "SmsRules", "¿¡,])", "¿¡,\\\\p{L}])"),
    ("only a space before the word", "SmsRules", "[^\\\\s(\\\\[«\\\"“‘'¿¡,]", "[^\\\\s]"),
    ("each run is judged alone", "SmsRules", "if (clean) kept.append(run.group());", "if (known ? clean : !hasLink(run.group(), false)) kept.append(run.group());"),
    ("only the first link goes", "SmsRules", "                more = nextLink(link);\n", "                more = false;\n"),
    ("an address in capitals is no link", "SmsRules", "NAME + \"(?i:(?:\"", "NAME + \"(?:(?:\""),
    ("the Italian ending is no link", "SmsRules", "\"|it|eu|", "\"|eu|"),
    ("the endings of the new scams are no link", "SmsRules", "|shop|store|app|vip|", "|"),
    ("a short ending needs nothing behind", "SmsRules", "PATH_ENDING + \")\" + BEHIND + \")|\"", "PATH_ENDING + \"))|\""),
    ("only a path follows an address", "SmsRules", "(?=:[0-9]{2,5}\\\\b|[/?#]++[^\\\\s/?#])", "(?=/[^\\\\s/])"),
    ("a port follows no address", "SmsRules", "(?=:[0-9]{2,5}\\\\b|", "(?="),
    ("a hyphen makes no address", "SmsRules", "(?=[A-Za-z0-9]*+-|", "(?="),
    ("a figure makes no address", "SmsRules", "|[A-Za-z]++[0-9])", ")"),
    ("figures alone are a name", "SmsRules", "|[A-Za-z]++[0-9])", "|[A-Za-z]*+[0-9])"),
    ("a short ending is never a link", "SmsRules", "\"gl|gd|fr|pt|uk|page\"", "\"zzz\""),
    ("a contact is judged as a stranger", "SmsRules", "if (!known) return nextLink(STRANGER_LINK.matcher(body));", "if (true) return nextLink(STRANGER_LINK.matcher(body));"),
    ("a contact's words are taken out as a stranger's", "SmsRules", "boolean more = !known && nextLink(link);", "boolean more = nextLink(link);"),
    ("a stranger is judged as a contact", "SmsRules", "if (!known) return nextLink(STRANGER_LINK.matcher(body));", ""),
    ("the links of a contact stay", "SmsRules", "boolean clean = !known || !isContactLink(run.group());", "boolean clean = true;"),
    ("a contact's «casa.me llamas» is an address", "SmsRules", "\"(?:\" + NAME + \"(?!(?i:\" + FIRST_WORD + \")\\\\b)(?i:", "\"(?:\" + NAME + \"(?i:"),
    ("a contact's «casa.com» is a sentence", "SmsRules", "\" + NAME + \"(?!(?i:\" + FIRST_WORD + \")\\\\b)(?i:\" + ENDING + \")|", ""),
    ("a contact's «correos-es.es» is a sentence", "SmsRules", "|(?!\" + SAID + \")\" + NAME + \"(?i:es)", ""),
    ("a contact's «OFERTA24.ES» is a sentence", "SmsRules", "\" + NAME + \"(?i:es)", "\" + NAME + \"(?:es)"),
    ("a contact's «ex-marido.Me» is an address", "SmsRules", "\" + NAME + \"(?i:es)", "\" + NAME + \"(?i:es|me)"),
    ("a contact's year is an address", "SmsRules", "\"(?:[0-9]++|[A-Za-z]++|", "\"(?:[A-Za-z]++|"),
    ("a contact's «Madrid.Es» is an address", "SmsRules", "\"(?:[0-9]++|[A-Za-z]++|", "\"(?:[0-9]++|"),
    ("a contact's «11:00h» is an address", "SmsRules", "|(?<=[0-9][:.])[0-5][0-9])[hH]", ")[hH]"),
    ("a contact's «9h» is an address", "SmsRules", "(?:[01]?[0-9]|2[0-3]|(?<=[0-9][:.])[0-5][0-9])[hH]", "(?<=[0-9][:.])[0-5][0-9][hH]"),
    ("«30h.es» is an hour", "SmsRules", "(?:[01]?[0-9]|2[0-3]|(?<=", "(?:[0-9]{1,2}|(?<="),
    ("a contact's address with its path stays", "SmsRules", "return bare.find() && bare.end() <= run.lastIndexOf('/');", "return false;"),
    ("a contact's «13/8.Es» is an address", "SmsRules", "bare.end() <= run.lastIndexOf('/')", "run.indexOf('/') >= 0"),
    ("an emoji beside a link is the message", "SmsRules", "!WORDS.matcher(text).find()", "text.isEmpty()"),
    ("an emoji with no link is taken for one", "SmsRules", "return link && !WORDS", "return !WORDS"),
    ("a figure beside a link is no message", "SmsRules", "[\\\\p{L}\\\\p{N}]", "[\\\\p{L}]"),
    ("an accent beside a link is no message", "SmsRules", "[\\\\p{L}\\\\p{N}]", "[A-Za-z0-9]"),
    ("the figure of an emoji is a message", "SmsRules", "(?![\\\\uFE0F\\\\u20E3])", ""),
    ("the links are read", "NoticeCenter", "KIND_SMS, name, phone, safeBody,", "KIND_SMS, name, phone, body,"),
    ("only a link from her daughter is lost", "SmsRules", "link && !WORDS.matcher(text).find() ? onlyLink : text", "text"),
    ("a stranger's link reaches her", "SmsRules", "if (link && !known) return \"\";", ""),
    ("a stranger is taken for a contact", "NoticeCenter", "SmsRules.noticeText(body, known,", "SmsRules.noticeText(body, true,"),
    # BUSCAR, the call, Home and the frame.
    ("the question of BUSCAR is cut", RULES, "talk = clamp(room - needs - 2 * key, KEY_MIN, KEY_FULL);", "talk = KEY_FULL;"),
    ("VOLVER behind the keyboard", RULES, "boolean pair = content() - KEYBOARD < field + 2 * (gap + KEY_MIN);", "boolean pair = false;"),
    ("VOLVER behind the keyboard, 88 dp", RULES, "- field - 2 * gap) / 2, KEY_MIN, KEY_FULL)", "- field - 2 * gap) / 2, KEY_FULL, KEY_FULL)"),
    ("BUSCAR ESTO leaves and VOLVER searches", "InternetActivity", "getString(R.string.web_search_this), null, this::submitTyped)", "getString(R.string.web_search_this), null, this::showSearch)"),
    ("VOLVER searches", "InternetActivity", "getString(R.string.web_leave_typing), null, this::showSearch)", "getString(R.string.web_leave_typing), null, this::submitTyped)"),
    ("CONTESTAR has no height", "InCallActivity", "Ui.dp(this, ringing ? size.answerKey() : during.pair)", "0"),
    ("the digits of a call give way", RULES, "int hangUp = clamp(room - pair - 4 * KEY_MIN, HANG_UP_LEAST, KEY_FULL);", "int hangUp = KEY_FULL;"),
    ("ALTAVOZ takes the room of the digits", RULES, "int pair = clamp(room - HANG_UP_LEAST - 4 * KEY_MIN, CALL_PAIR_LEAST, KEY_FULL);", "int pair = KEY_FULL;"),
    ("the word ALTAVOZ is cut", RULES, "CALL_PAIR_LEAST = 84;", "CALL_PAIR_LEAST = 64;"),
    ("the keypad of a call is taller than the screen", RULES, "(room - hangUp - pair) / 4, 28f", "(room - hangUp - pair) / 4 + 4, 28f"),
    ("COLGAR moves when the keypad opens", "InCallActivity", "ringing ? size.hangUpKey() : during.hangUp", "!keypadOn ? size.hangUpKey() : during.hangUp"),
    ("the digits of a call keep their padding", "InCallActivity", "if (Ui.isTiny(this)) k.setPadding(", "if (false) k.setPadding("),
    ("CONTESTAR is low", RULES, "return height < 620 ? KEY_FULL :", "return height < 620 ? 30 :"),
    ("star and hash the wrong way round", "InCallActivity", "if (\"*\".equals(d)) Ui.setDescription(k, getString(R.string.dialer_star_spoken));",
     "if (\"*\".equals(d)) Ui.setDescription(k, getString(R.string.dialer_hash_spoken));"),
    ("the names on the faces have no height", "HomeActivity",
     "tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);", "tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0);"),
    # A name is measured as wide as its row, at each size, and drawn at the one that fits.
    ("the countdown measures a name without its margins", "Sheet", "int wide = size.width - 2 * size.side;",
     "int wide = size.width * 2;"),
    ("a name is drawn at full size", "Ui", "        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, fit.px);\n        t.setMaxLines(fit.lines);",
     "        t.setMaxLines(fit.lines);"),
    ("a name is always measured small", "Ui", "                    paint.setTextSize(px);\n                    return paint.measureText(text);",
     "                    return paint.measureText(text);"),
    ("two lines for the short names", "Ui", "&& !nameFit(c, name, role, rowWidthDp, rowHeightDp).whole",
     "&& nameFit(c, name, role, rowWidthDp, rowHeightDp).whole"),
    ("a sender is measured wider than the card", "NoticeActivity", "return rules.width - 2 * rules.side - 2 * (rules.compact ? CARD_PAD_TIGHT_DP : CARD_PAD_DP);",
     "return rules.width * 2;"),
    ("a sender takes a line from the message", "NoticeActivity", "item.isSms() || Ui.isTiny(this) ? line : 2 * line",
     "2 * line"),
    ("PREGUNTAR says «Dice» of our words and not of hers", "AskBrain", "n.isOnlyLink(c)",
     "!n.isOnlyLink(c)"),
    ("«Dice: Te ha mandado un enlace»", "NoticeCenter", "body.equals(c.getString(R.string.notice_only_link))",
     "body.equals(c.getString(R.string.notice_read_only_link))"),
    ("every message of a contact is ours", "NoticeCenter", "return isSms() && known && body.equals(c.getString(R.string.notice_only_link));",
     "return isSms() && known;"),
    ("a stranger who writes our words", "NoticeCenter", "return isSms() && known && body.equals(",
     "return isSms() && body.equals("),
    ("the message goes back to its first page", "NoticeActivity", "        showPage(pager.index());\n        startReadingOnce();",
     "        showPage(0);\n        startReadingOnce();"),
    ("half a name on Home is cut", "HomeActivity", "widest = Math.max(widest, paint.measureText(half));",
     "widest = paint.measureText(half);"),
    # The name on the card of Home, like the faces beside it.
    ("the name on the card of Home breaks anywhere", "HomeActivity", "        if (line2IsName) fitName(",
     "        if (false) fitName("),
    ("the title of an appointment is a name", "HomeActivity", "who, R.color.ink, !top.isEvent(), count,",
     "who, R.color.ink, true, count,"),
    ("the name on the card of Home goes under the count", "HomeActivity", "columnPx(asKey) - (showCount ? countPx(countView) : 0));",
     "columnPx(asKey));"),
    ("the name on the card of Home is always measured small", "HomeActivity", "                        p.setTextSize(px);\n                        return p.measureText(text);",
     "                        return p.measureText(text);"),
    ("the name on the card of Home is drawn large", "HomeActivity", "        name.setTextSize(TypedValue.COMPLEX_UNIT_PX, fit.px);\n",
     ""),
    ("the name on the card of Home goes back to the autosize", "HomeActivity", "        name.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);\n            name.setText",
     "        name.setText"),
    ("the card of Home does not break at a hyphen", RULES, "if (c == '-') breaks.add(",
     "if (c == '_') breaks.add("),
    ("the card of Home does not break at a space", RULES, "if (c == ' ') breaks.add(",
     "if (c == '_') breaks.add("),
    ("her own hyphen is lost", RULES, "breaks.add(name.substring(0, i + 1) + \"\\n\"",
     "breaks.add(name.substring(0, i) + \"\\n\""),
    ("two hyphens", RULES, "longest.charAt(at - 1) == '-' ? \"\" : \"-\"",
     "\"-\""),
    ("a small name on one line of the card of Home", RULES, "(two == null || onePx >= two.px)",
     "true"),
    ("a small name on two lines of the card of Home", RULES, "(two == null || onePx >= two.px)",
     "two == null"),
    ("the smallest way to break a name", RULES, "px >= best.px",
     "px < best.px"),
    ("two lines higher than the card of Home", RULES, "Math.max(floorPx, Math.min(mostPx, rowHeight / (2 * LINE)))",
     "mostPx"),
    ("the first line of the card of Home is cut in two", RULES, "each.indexOf('\\n')), px) <= room",
     "each.indexOf('\\n')), px) > 0"),
    ("a long word on the card of Home with no hyphen", RULES, "        two = largestInTwo(inside, room, most, floorPx, widths);\n        if (two != null) return two;\n",
     ""),
    ("the end of a long word on the card of Home breaks anywhere", RULES, "        if (longest == null) longest = firstLineFits(inside, room, px, widths);\n",
     ""),
    ("a cut appointment with no ellipsis", "HomeActivity", "        name.setEllipsize(android.text.TextUtils.TruncateAt.END);\n", ""),
    ("every key is 30 dp", RULES, "KEY_MIN = 64", "KEY_MIN = 30"),
    ("the lower keys do not give way", RULES, "return height < SHORTEST_HEIGHT ? KEY_MIN : height < 600 ? KEY_FAIR : KEY_FULL;", "return 30;"),
    ("a name split anywhere", RULES, "return best;\n    }\n\n    static String longestWord", "return w.length() / 2;\n    }\n\n    static String longestWord"),
]


def fails(command):
    run = subprocess.run(command, capture_output=True, text=True)
    return run.returncode != 0 and "FAIL" in run.stdout + run.stderr


def noticed(number):
    name, file, old, new = MUTANTS[number]
    folder = OUT / str(number)
    path = folder / SRC / f"{file}.java"
    text = path.read_text(encoding="utf-8")
    if text.count(old) != 1:
        return f"{name}: its text is in {file} {text.count(old)} times, not once"
    path.write_text(text.replace(old, new), encoding="utf-8")
    if file not in PURE:
        return None if fails(["python3", "-I", "tools/screen_source_test.py", str(folder)]) else f"{name}: NOT NOTICED"
    build = subprocess.run(["javac", "-J-XX:TieredStopAtLevel=1", "-encoding", "UTF-8", "--release", "11", "-nowarn",
                            "-Xlint:-options", "-d", str(folder / "classes"), *(str(folder / SRC / f"{p}.java") for p in PURE),
                            "tools/ScreenRulesSelfTest.java"], capture_output=True, text=True)
    if build.returncode:
        return f"{name}: does not compile\n{build.stderr}"
    run = ["java", "-XX:TieredStopAtLevel=1", "-cp", str(folder / "classes"), "org.abueloos.os.ScreenRulesSelfTest"]
    return None if fails(run) else f"{name}: NOT NOTICED"


def copy(folder):
    shutil.copytree(SRC, folder / SRC)
    for values in ("values", "values-it"):
        (folder / "res" / values).mkdir(parents=True)
        shutil.copy(Path("res") / values / "strings_notice.xml", folder / "res" / values)


shutil.rmtree(OUT, ignore_errors=True)
copy(OUT / "whole")
if subprocess.run(["python3", "-I", "tools/screen_source_test.py", str(OUT / "whole")], capture_output=True).returncode:
    raise SystemExit("FAIL: a copy with nothing broken does not pass")
for n in range(len(MUTANTS)):
    copy(OUT / str(n))
with ThreadPoolExecutor(4) as pool:
    problems = [p for p in pool.map(noticed, range(len(MUTANTS))) if p]
if problems:
    raise SystemExit("FAIL: " + "\nFAIL: ".join(problems))
shutil.rmtree(OUT)
print(f"screens: {len(MUTANTS)} broken copies, all noticed")
