package org.abueloos.os;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.function.ToDoubleFunction;
import java.util.regex.Pattern;

/**
 * The sizes of her screens, without Android types (tools/screen_rules_selftest.sh): from the usable
 * width and height in dp (inside the system bars, so the three-button bar counts) it says how tall
 * each key is, how many people a page of LLAMAR holds and who is on each row, which lines of a
 * message go on each page, and what the countdown and MARCAR keep on a short screen. The screens
 * only obey. All sizes are dp unless a name says otherwise.
 *
 * On a short screen the order is always the same: what she has to read or press for the task keeps
 * its room, the keys of the lower rows give theirs down to KEY_MIN, and pictures give theirs first.
 */
final class ScreenRules {
    /** No key of hers is lower than this, except the digits of MARCAR where there is no room. */
    static final int KEY_MIN = 64;
    /** Every key grows up to this where it fits. */
    static final int KEY_FULL = 88;
    /** A key of the lower rows gives way to a higher calling key only above this. */
    private static final int KEY_FAIR = 72;
    /** Line height of the app font over its size. */
    static final float LINE = 1.3f;
    /** Rounding dp to pixels, row by row, never adds up to more than this. */
    private static final int SPARE = 3;

    private static final int COMPACT_HEIGHT = 820;
    private static final int COMPACT_WIDTH = 400;
    private static final int TINY_HEIGHT = 740;
    private static final int TINY_WIDTH = 340;
    /** 720x1280 with the display size "large" and the three-button bar: the frame gives its air too. */
    private static final int SHORTEST_HEIGHT = 530;

    static final int MAX_PEOPLE = 4;
    /** «Page of its own» for the warning in smsPages. */
    static final int WARNING = -1;
    /** Nobody on this row. */
    static final int NOBODY = -1;

    final int width;
    final int height;
    /** The 360x760 class. */
    final boolean compact;
    /** A small phone, or one with the display size "large". */
    final boolean tiny;

    // The frame of every screen: the title bar and the air around the content.
    final int side;
    final int top;
    final int title;
    final int titleGap;
    final int bottom;
    /** Between rows. */
    final int gap;

    ScreenRules(int widthDp, int heightDp) {
        width = widthDp;
        height = heightDp;
        compact = height < COMPACT_HEIGHT || width < COMPACT_WIDTH;
        tiny = height < TINY_HEIGHT || width < TINY_WIDTH;
        boolean shortest = height < SHORTEST_HEIGHT;
        side = compact ? 12 : 16;
        top = shortest ? 2 : compact ? 6 : 10;
        title = compact ? 72 : 80;
        gap = compact ? 8 : 10;
        titleGap = shortest ? 3 : gap;
        bottom = shortest ? 3 : compact ? 8 : 10;
    }

    /**
     * The width and height of a window in dp inside its system bars and its cutout, all given in
     * pixels: with the three-button bar at the bottom there is less room than the window says.
     */
    static int[] usableDp(int widthPx, int heightPx, int leftPx, int topPx, int rightPx, int bottomPx, float density) {
        return new int[]{Math.round((widthPx - leftPx - rightPx) / density),
                Math.round((heightPx - topPx - bottomPx) / density)};
    }

    /** What is left under the title bar. */
    int content() {
        return height - top - title - titleGap - bottom;
    }

    /** ANTERIOR, VER MÁS, VOLVER AL INICIO and the like on a screen with nothing tighter to keep. */
    int navKey() {
        return height < SHORTEST_HEIGHT ? KEY_MIN : height < 600 ? KEY_FAIR : KEY_FULL;
    }

    /** CONTESTAR. The pair of keys that takes its place during the call is in callPad. */
    int answerKey() {
        return height < 620 ? KEY_FULL : compact ? 124 : 152;
    }

    /** NO CONTESTAR, and COLGAR in a video call (in a call, callPad). */
    int hangUpKey() {
        return compact ? KEY_FULL : 96;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    // --- LLAMAR ---------------------------------------------------------------------------------

    /** One page of LLAMAR: the same rows and sizes on every page, so no key moves under her finger. */
    static final class People {
        final int count;
        /** Rows of a page, with someone or empty. */
        final int perPage;
        final int pages;
        final int gap;
        /** Each card; what is left over goes to the cards too. */
        final int card;
        /** The keys under the cards. */
        final int key;

        private People(int count, int perPage, boolean paged, int gap, int card, int key) {
            this.count = count;
            this.perPage = perPage;
            this.pages = paged ? (count + perPage - 1) / perPage : 1;
            this.gap = gap;
            this.card = card;
            this.key = key;
        }

        int page(int wanted) {
            return clamp(wanted, 0, pages - 1);
        }

        /** Who is on a row of a page (its place in the list), or NOBODY. */
        int personAt(int page, int row) {
            int i = page * perPage + row;
            return page < 0 || row < 0 || row >= perPage || i >= count ? NOBODY : i;
        }
    }

    /** Four to a page wherever four cards of KEY_MIN fit; ANTERIOR / VER MÁS only when somebody is left over. */
    People people(int count) {
        if (count <= MAX_PEOPLE) {
            for (int rows = MAX_PEOPLE; rows >= Math.max(1, count); rows--) {
                People one = peopleRows(count, rows, false);
                if (one != null) return one;
            }
        }
        for (int rows = MAX_PEOPLE; rows > 1; rows--) {
            People some = peopleRows(count, rows, true);
            if (some != null) return some;
        }
        int room = content() - 3 * gap - 3 * KEY_MIN;
        return new People(count, 1, true, gap, room, KEY_MIN);
    }

    private People peopleRows(int count, int rows, boolean paged) {
        int keys = paged ? 3 : 2;
        for (int g = gap; g >= 3; g--) {
            int room = content() - (rows - 1 + keys) * g;
            if (room < (rows + keys) * KEY_MIN) continue;
            // The cards call: they come first up to KEY_FULL, but not by squeezing the keys under KEY_FAIR.
            int key = clamp((room - rows * KEY_FULL) / keys, KEY_MIN, KEY_FULL);
            if (key < KEY_FAIR) key = clamp((room - rows * KEY_FAIR) / keys, KEY_MIN, KEY_FAIR);
            return new People(count, rows, paged, g, (room - keys * key) / rows, key);
        }
        return null;
    }

    // --- MARCAR ---------------------------------------------------------------------------------

    /** The digits of MARCAR: each key shows, says and dials its own symbol. */
    static final String[][] KEYPAD = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"*", "0", "#"}};

    /** MARCAR: number and BORRAR, four rows of digits, LLAMAR AHORA, VOLVER, INICIO. */
    static final class Pad {
        final int gap;
        /** BORRAR, VOLVER A LA LISTA and VOLVER AL INICIO. */
        final int key;
        final int call;
        /** Each row of digits; what is left over goes to them. */
        final int digit;
        final float digitSp;
        /** How far a figure goes up in a row lower than its line, to stand clear of the lip of the key. */
        final int lift;

        private Pad(int gap, int key, int call, int digit, float digitSp) {
            this.gap = gap;
            this.key = key;
            this.call = call;
            this.digit = digit;
            this.digitSp = digitSp;
            this.lift = liftOf(digit, digitSp);
        }
    }

    private static int liftOf(int row, float sp) {
        float face = row - LIP;
        return face < sp * LINE ? Math.max(0, Math.round(sp * FIGURE_MIDDLE - face / 2)) : 0;
    }

    /** A row where a 28 sp digit has air around it. */
    private static final int DIGIT_FAIR = 45;
    /** The dark lower edge of a key (Ui.LIP_DP). */
    private static final int LIP = 4;
    /** From the top of a line to the middle of its figures, over the letter size. */
    private static final float FIGURE_MIDDLE = 0.64f;

    Pad pad() {
        int g = height < SHORTEST_HEIGHT ? 3 : tiny ? 4 : 7;
        int room = content() - 7 * g;
        int call = compact ? 96 : 104;
        int digits = 4 * (KEY_MIN + 1); // one more than the least: rounding to pixels must not take it under
        int key = clamp((room - call - digits) / 3, KEY_MIN, tiny ? KEY_FAIR : KEY_FULL);
        if (room - call - 3 * key < 4 * KEY_MIN) call = clamp(room - 3 * key - 4 * DIGIT_FAIR, KEY_MIN, KEY_FULL);
        return new Pad(g, key, call, (room - call - 3 * key) / 4, tiny ? 28f : compact ? 36f : 40f);
    }

    // --- NÚMEROS, during a call -------------------------------------------------------------------

    /**
     * The call with its keypad («pulse 1 para...»): name, typed digits, four rows of digits, ALTAVOZ and NÚMEROS, COLGAR.
     * The two lower rows are the same with the keypad open or closed, so no key moves under her finger.
     */
    static final class CallPad {
        final int name;
        final int typed;
        /** Under the name and under the typed digits. */
        final int air;
        /** Between the rows of digits, and under the last one. */
        final int gap;
        /** Each row of digits; what is left over goes to them. */
        final int digit;
        final float digitSp;
        final int lift;
        /** ALTAVOZ and NÚMEROS. */
        final int pair;
        final int apart;
        final int hangUp;

        private CallPad(int name, int typed, int air, int gap, int digit, float digitSp, int pair, int apart, int hangUp) {
            this.name = name;
            this.typed = typed;
            this.air = air;
            this.gap = gap;
            this.digit = digit;
            this.digitSp = digitSp;
            this.lift = liftOf(digit, digitSp);
            this.pair = pair;
            this.apart = apart;
            this.hangUp = hangUp;
        }
    }

    /** Under this height the digits of a call come first and the other rows give way. */
    private static final int CALL_SHORT_HEIGHT = 620;
    /** ALTAVOZ and NÚMEROS need this for their picture over their word. */
    private static final int CALL_PAIR_LEAST = 84;
    private static final int HANG_UP_LEAST = 66;
    /** Rows of digits of about 88 dp, tall enough for the largest figures. */
    private static final int CALL_LARGE_HEIGHT = 868;

    CallPad callPad() {
        int frame = compact ? 6 + 8 : 10 + 10; // the edges of InCallActivity
        int apart = compact ? 24 : 32;
        if (height < CALL_SHORT_HEIGHT) {
            int g = height < SHORTEST_HEIGHT ? 3 : 4;
            int name = 48;
            int typed = 36;
            int room = height - frame - SPARE - name - typed - 6 * g - apart;
            int pair = clamp(room - HANG_UP_LEAST - 4 * KEY_MIN, CALL_PAIR_LEAST, KEY_FULL);
            int hangUp = clamp(room - pair - 4 * KEY_MIN, HANG_UP_LEAST, KEY_FULL);
            return new CallPad(name, typed, g, g, (room - hangUp - pair) / 4, 28f, pair, apart, hangUp);
        }
        int name = compact ? 52 : 56;
        int typed = compact ? 48 : 52;
        int air = compact ? 6 : 8;
        int status = tiny ? 0 : (compact ? 38 : 42) + air;
        int room = height - frame - status - name - typed - 2 * air - 4 * gap - answerKey() - apart - hangUpKey();
        return new CallPad(name, typed, air, gap, room / 4, tiny ? 28f : height < CALL_LARGE_HEIGHT ? 36f : 40f,
                answerKey(), apart, hangUpKey());
    }

    // --- The countdown before a call --------------------------------------------------------------

    /** «VOY A LLAMAR A», portrait, name, 3-2-1, the hint, and NO LLAMAR whole on the screen. */
    static final class Count {
        final int lead;
        final int photo;
        final int name;
        /** The row of the number, and its letter size. */
        final int number;
        final float numberSp;
        final int hint;
        /** NO LLAMAR. */
        final int stop;

        private Count(int lead, int photo, int name, int number, int hint, int stop) {
            this.lead = lead;
            this.photo = photo;
            this.name = name;
            this.number = number;
            this.numberSp = Math.min(NUMBER_SP, number / LINE);
            this.hint = hint;
            this.stop = stop;
        }

        /** From the first row to the end of NO LLAMAR, with the gaps: what content() must hold. */
        int total(int gap) {
            return lead + 8 + photo + name + number + hint + gap + stop;
        }
    }

    private static final float NUMBER_SP = 120f;
    private static final float NUMBER_LEAST_SP = 60f;
    private static final int PHOTO_LEAST = 40;

    Count countdown() {
        int lead = 40;
        int name = compact ? 48 : 53;
        int hint = compact ? 64 : 72; // two lines of the hint, with Android's larger text too
        int stop = compact ? 104 : 120;
        int photo = compact ? 88 : 140;
        int number = (int) Math.ceil(NUMBER_SP * LINE);
        int room = content() - lead - 8 - name - hint - gap - SPARE;
        // The picture and the number give way together; the red key only after them, never under KEY_FULL.
        int least = 40 + 60;
        if (room - stop < least) stop = clamp(room - least, KEY_FULL, stop);
        room = Math.max(0, room - stop);
        if (photo + number > room) {
            photo = Math.min(photo, room * 36 / 100);
            number = room - photo;
        }
        return new Count(lead, photo, name, number, hint, stop);
    }

    /** The countdown of a name that needs two lines: the picture gives them their room, then the number. */
    Count countdownWithLongName() {
        Count one = countdown();
        int spare = content() - SPARE - one.total(gap);
        int lack = Math.max(0, NAME_TWO_LINES - one.name - spare);
        int photo = Math.min(one.photo, Math.max(PHOTO_LEAST, one.photo - lack));
        int number = one.number - lack + one.photo - photo;
        if (number < NUMBER_LEAST_SP * LINE) return one;
        return new Count(one.lead, photo, NAME_TWO_LINES, number, one.hint, one.stop);
    }

    // --- PREGUNTAR --------------------------------------------------------------------------------

    /** The card of the answer over TOCA Y HABLA, two rows of keys and INICIO: the same whatever is asked, so no key moves. */
    static final class Ask {
        /** The card scrolls under her finger, with no pages: there is no room for ANTERIOR / VER MÁS. */
        final boolean scrolls;
        /** Around the text, inside the card. */
        final int pad;
        /** Over each of the four rows of keys. */
        final int gap;
        final int talk;
        final int row;
        final int home;
        final int card;

        private Ask(boolean scrolls, int pad, int gap, int talk, int row, int home, int card) {
            this.scrolls = scrolls;
            this.pad = pad;
            this.gap = gap;
            this.talk = talk;
            this.row = row;
            this.home = home;
            this.card = card;
        }
    }

    private static final int ASK_SCROLLS_HEIGHT = 680;
    private static final int ASK_TALK_LOW = 67;

    /** row: a row of keys as AskChoices.rowDp says it, that knows the letter its names need. */
    Ask ask(int row) {
        boolean scrolls = height < ASK_SCROLLS_HEIGHT;
        boolean shortest = height < SHORTEST_HEIGHT;
        int pad = shortest ? 8 : compact ? 12 : 16;
        int g = shortest ? 3 : gap;
        int talk = scrolls ? ASK_TALK_LOW : compact ? 96 : 104;
        int home = scrolls ? KEY_MIN : compact ? KEY_FAIR : 80;
        return new Ask(scrolls, pad, g, talk, row, home, content() - talk - 2 * row - home - 4 * g);
    }

    // --- MEDICINA ---------------------------------------------------------------------------------

    /** The photo of the box, two lines of name, the hour, SÍ and AVÍSAME LUEGO (or ENTENDIDO alone before a test). */
    static final class Medicine {
        final int photo;
        final int name;
        /** The hour, or what she may drink before a test. */
        final int hour;
        final int hourLines;
        final int yes;
        /** Between SÍ and AVÍSAME LUEGO, that mean the opposite. */
        final int apart;
        /** 0 with ENTENDIDO alone. */
        final int later;

        private Medicine(int photo, int name, int hour, int hourLines, int yes, int apart, int later) {
            this.photo = photo;
            this.name = name;
            this.hour = hour;
            this.hourLines = hourLines;
            this.yes = yes;
            this.apart = apart;
            this.later = later;
        }
    }

    /** The picture gives its room first: the name and the two keys keep theirs on every phone. */
    Medicine medicine(boolean fasting) {
        int name = compact ? 72 : 76;
        // «Puoi bere acqua. Non mangiare.» needs two lines on a narrow screen.
        int hourLines = fasting && width < TINY_WIDTH ? 2 : 1;
        int hour = hourLines > 1 ? NAME_TWO_LINES : compact ? 32 : 36;
        int yes = compact ? 104 : 112;
        int apart = fasting ? 0 : compact ? 12 : 16;
        int later = fasting ? 0 : compact ? KEY_FULL : 96;
        return new Medicine(content() - 2 * gap - name - hour - yes - apart - later, name, hour, hourLines, yes, apart, later);
    }

    // --- BUSCAR -----------------------------------------------------------------------------------

    /** The search card over TOCA Y HABLA, ESCRIBIR and VOLVER. */
    static final class Search {
        /** The magnifying glass, 0 where the question needs its room. */
        final int icon;
        final int pad;
        final int talk;
        final int key;
        final int field;
        /** BUSCAR ESTO and VOLVER over her keyboard, side by side where they do not fit one under the other. */
        final int typing;
        final boolean typingPair;
        /** The card, and what its two title lines and three lines of text need. */
        final int card;
        final int needs;

        private Search(int icon, int pad, int talk, int key, int field, int typing, boolean typingPair, int card,
                       int needs) {
            this.icon = icon;
            this.pad = pad;
            this.talk = talk;
            this.key = key;
            this.field = field;
            this.typing = typing;
            this.typingPair = typingPair;
            this.card = card;
            this.needs = needs;
        }
    }

    /** What her keyboard takes from the content (with its row of suggestions, over the three-button bar). */
    private static final int KEYBOARD = 262;

    Search search() {
        int field = tiny ? KEY_MIN : 96;
        int typing = clamp((content() - KEYBOARD - field - 2 * gap) / 2, KEY_MIN, KEY_FULL);
        boolean pair = content() - KEYBOARD < field + 2 * (gap + KEY_MIN);
        int text = Math.round(2 * 30 * LINE + 3 * 24 * LINE);
        int icon = compact ? 72 : 96;
        int pad = compact ? 12 : 16;
        int talk = compact ? 96 : 104;
        int room = content() - 3 * gap;
        int needs = 2 * pad + icon + 12 + 12 + text + SPARE;
        if (room - talk - 2 * KEY_FULL >= needs) {
            return new Search(icon, pad, talk, KEY_FULL, field, typing, pair, room - talk - 2 * KEY_FULL, needs);
        }
        pad = 4;
        needs = 2 * pad + 6 + text + SPARE;
        int key = clamp((room - KEY_FULL - needs) / 2, KEY_MIN, KEY_FULL);
        talk = clamp(room - needs - 2 * key, KEY_MIN, KEY_FULL);
        return new Search(0, pad, talk, key, field, typing, pair, room - talk - 2 * key, needs);
    }

    // --- AVISO: a text message --------------------------------------------------------------------

    /** The card of a message and the keys under it. */
    static final class Sms {
        /** One tight card: each row has a fixed height. False: the roomy card of the larger phones. */
        final boolean tight;
        final int gap;
        /** LLAMAR A..., YA LO HE VISTO and VOLVER AL INICIO, ANTERIOR / VER MÁS. */
        final int call;
        final int key;
        final int pager;
        /** «Mensaje de»; without it the name alone says whose message it is. */
        final boolean kicker;
        /** Room for the text on the tight card, 0 on the roomy one (measured there). */
        final int body;

        private Sms(boolean tight, int gap, int call, int key, int pager, boolean kicker, int body) {
            this.tight = tight;
            this.gap = gap;
            this.call = call;
            this.key = key;
            this.pager = pager;
            this.kicker = kicker;
            this.body = body;
        }

        /** Whole lines of text on a page of the tight card. */
        int lines() {
            return (int) (body / (SMS_TEXT_SP * LINE));
        }
    }

    static final int SMS_PAD = 4;
    static final int SMS_INNER = 1;
    static final int SMS_KICKER = 29;
    static final int SMS_NAME = 34;
    static final int SMS_STAMP = 27;
    static final int SMS_TEXT_SP = 22;
    private static final int SMS_LEAST_LINES = 2;
    /** A stranger's message ends with the warning on a page of its own: it needs three lines. */
    private static final int SMS_WARNING_LINES = 3;

    Sms sms(boolean stranger) {
        // The larger phones keep the keys they had, so that no page shows fewer lines than it did.
        if (!tiny) return new Sms(false, gap, hangUpKey(), compact ? 72 : 80, 64, true, 0);
        int g = 3;
        int rows = 2 * SMS_PAD + SMS_NAME + 2 * SMS_INNER + (stranger ? 0 : SMS_STAMP + SMS_INNER);
        int room = content() - 3 * g - rows;
        int kicker = SMS_KICKER + SMS_INNER;
        int text = lines(stranger ? SMS_WARNING_LINES : SMS_LEAST_LINES);
        // The shield and «NO LO CONOCES» always stay.
        boolean withKicker = stranger || room - kicker >= KEY_FULL + 3 * KEY_MIN + text;
        if (withKicker) room -= kicker;
        int key = clamp((room - KEY_FULL - text) / 3, KEY_MIN, KEY_FULL);
        int call = clamp(room - 3 * key - text, KEY_MIN, KEY_FULL);
        return new Sms(true, g, call, key, key, withKicker, room - call - 3 * key);
    }

    private static int lines(int n) {
        return (int) Math.ceil(n * SMS_TEXT_SP * LINE) + SPARE - 1;
    }

    /** Lines first (included) to end (excluded) of a message, or the warning when first is WARNING. */
    static final class Page {
        final int first;
        final int end;

        Page(int first, int end) {
            this.first = first;
            this.end = end;
        }

        boolean isWarning() {
            return first == WARNING;
        }
    }

    /** Not even one whole line fits: nothing is drawn, and the message and its warning are read aloud. */
    static boolean onlyAloud(int roomPx, int linePx) {
        return linePx <= 0 || roomPx < linePx;
    }

    /** With less than two lines left, the warning leaves the card and takes a page of its own. */
    static boolean warningLeavesCard(int roomPx, int linePx) {
        return linePx <= 0 || roomPx < SMS_LEAST_LINES * linePx;
    }

    /**
     * The pages of a message: whole lines only, every line once and in order. lineEnds: the bottom
     * of each line in pixels, from the top of the text. lonelyTail: its last line is one word, that
     * never goes alone to the next page. ownWarning: the message is a stranger's and the warning is
     * not on the card.
     */
    static List<Page> smsPages(int[] lineEnds, int roomPx, boolean lonelyTail, boolean ownWarning) {
        List<Page> pages = new ArrayList<>();
        int first = 0;
        while (first < lineEnds.length) {
            int start = first == 0 ? 0 : lineEnds[first - 1];
            int end = first + 1;
            while (end < lineEnds.length && lineEnds[end] - start <= roomPx) end++;
            if (lonelyTail && end == lineEnds.length - 1 && end - first > 1) end--;
            pages.add(new Page(first, end));
            first = end;
        }
        if (ownWarning) pages.add(new Page(WARNING, WARNING));
        return Collections.unmodifiableList(pages);
    }

    /** The warning of a stranger is never smaller than this on its own page. */
    private static final float WARNING_LEAST_SP = 16f;

    /** The letter size of the warning on its own page: the largest that fits, down to its least. */
    static int warningPx(int mostPx, float density, IntPredicate fits) {
        int least = Math.round(WARNING_LEAST_SP * density);
        int px = mostPx;
        while (px > least && !fits.test(px)) px--;
        return px;
    }

    // --- AVISO: an appointment --------------------------------------------------------------------

    static final int EVENT_ICON = 48;

    /** Her appointment: three lines of what and two of where, whole on the shortest screen too. */
    float eventTitleSp() {
        return height < 545 ? 28f : compact ? 36f : 40f;
    }

    // --- Names ------------------------------------------------------------------------------------

    /** A person's name is never smaller than this where she has to know who it is. */
    static final float NAME_LEAST_SP = 22f;
    /** Two lines of a name at that size. */
    static final int NAME_TWO_LINES = (int) Math.ceil(2 * NAME_LEAST_SP * LINE);
    /** Two consonants that go on the same line. */
    private static final Pattern TOGETHER = Pattern.compile("[bcdfgpt][lr]|ch|ll|rr|gn|qu|sc");
    /** A TextView may break a line a little before the measured width. */
    private static final float NAME_SLACK = 0.98f;

    /** How wide a text is at a letter size, both in pixels (a Paint on the phone). */
    interface Widths {
        float of(String text, float px);
    }

    /** A name as its row shows it. Not whole: the row ends it with an ellipsis, so it never reads as another name. */
    static final class Name {
        final String text;
        final float px;
        final int lines;
        final boolean whole;

        private Name(String text, float px, int lines, boolean whole) {
            this.text = text;
            this.px = px;
            this.lines = lines;
            this.whole = whole;
        }
    }

    /** The name whole on one line down to leastPx, or else on two if the row has the height for them. */
    static Name name(String written, float rowWidth, float rowHeight, float mostPx, float leastPx, Widths widths) {
        String name = OutsideText.name(written);
        float room = rowWidth * NAME_SLACK;
        float px = largest(new String[]{name}, room, mostPx, leastPx, widths);
        if (px > 0) return new Name(name, px, 1, true);
        boolean two = name.indexOf(' ') > 0 && rowHeight >= 2 * leastPx * LINE;
        if (!two) return new Name(name, leastPx, 1, false);
        String split = inTwoLines(name, text -> widths.of(text, leastPx));
        px = largest(split.split("\n"), room, Math.min(mostPx, rowHeight / (2 * LINE)), leastPx, widths);
        return px > 0 ? new Name(split, px, 2, true) : new Name(name, leastPx, 2, false);
    }

    /** The largest size, in steps of a pixel, at which every line fits, or -1. */
    private static float largest(String[] lines, float room, float mostPx, float leastPx, Widths widths) {
        for (float px = mostPx; ; px = Math.max(leastPx, px - 1f)) {
            float widest = 0f;
            for (String line : lines) widest = Math.max(widest, widths.of(line, px));
            if (widest <= room) return px;
            if (px <= leastPx) return -1f;
        }
    }

    /**
     * The name on the card of Home, as large as it can on one line (never under leastPx) or on two (down to
     * floorPx, like the faces beside it): broken at a space or after its own hyphen, and only when that is
     * not enough inside its longest word, with a hyphen. What still does not fit ends with an ellipsis.
     */
    static Name cardName(String written, float rowWidth, float rowHeight, float mostPx, float leastPx, float floorPx,
                         Widths widths) {
        String name = OutsideText.name(written);
        float room = rowWidth * NAME_SLACK;
        float most = Math.max(floorPx, Math.min(mostPx, rowHeight / (2 * LINE)));
        List<String> breaks = ownBreaks(name);
        float onePx = largest(new String[]{name}, room, mostPx, leastPx, widths);
        Name two = largestInTwo(breaks, room, most, floorPx, widths);
        if (onePx > 0 && (two == null || onePx >= two.px)) return new Name(name, onePx, 1, true);
        if (two != null) return two;
        String hyphenated = hyphenated(name);
        List<String> inside = hyphenated.equals(name) ? Collections.emptyList() : Collections.singletonList(hyphenated);
        two = largestInTwo(inside, room, most, floorPx, widths);
        if (two != null) return two;
        // Not whole: the ellipsis goes at the end of the second line, never the first one cut in two.
        float px = Math.min(most, leastPx);
        String longest = firstLineFits(breaks, room, px, widths);
        if (longest == null) longest = firstLineFits(inside, room, px, widths);
        return longest == null ? new Name(name, px, 1, false) : new Name(longest, px, 2, false);
    }

    /** Of these ways to break a name, the one with the longest first line that fits, or null. */
    private static String firstLineFits(List<String> breaks, float room, float px, Widths widths) {
        String longest = null;
        for (String each : breaks) {
            if (widths.of(each.substring(0, each.indexOf('\n')), px) <= room) longest = each;
        }
        return longest;
    }

    /** Of these ways to break a name, the one that keeps it whole at the largest size (the last of them), or null. */
    private static Name largestInTwo(List<String> breaks, float room, float mostPx, float leastPx, Widths widths) {
        Name best = null;
        for (String two : breaks) {
            float px = largest(two.split("\n"), room, mostPx, leastPx, widths);
            if (px > 0 && (best == null || px >= best.px)) best = new Name(two, px, 2, true);
        }
        return best;
    }

    /** The name on two lines, once for each space and each hyphen of its own. */
    private static List<String> ownBreaks(String name) {
        List<String> breaks = new ArrayList<>();
        for (int i = 1; i < name.length() - 1; i++) {
            char c = name.charAt(i);
            if (c == ' ') breaks.add(name.substring(0, i) + "\n" + name.substring(i + 1));
            if (c == '-') breaks.add(name.substring(0, i + 1) + "\n" + name.substring(i + 1));
        }
        return breaks;
    }

    /** The text broken at the space that leaves its two lines most alike; whole when it has no space. */
    static String inTwoLines(String text, ToDoubleFunction<String> width) {
        int best = -1;
        double least = Double.MAX_VALUE;
        for (int i = text.indexOf(' '); i >= 0; i = text.indexOf(' ', i + 1)) {
            double widest = Math.max(width.applyAsDouble(text.substring(0, i)), width.applyAsDouble(text.substring(i + 1)));
            if (widest < least) {
                least = widest;
                best = i;
            }
        }
        return best < 0 ? text : text.substring(0, best) + "\n" + text.substring(best + 1);
    }

    /**
     * Where a one-word name that does not fit whole is split, with a hyphen: before a consonant and
     * its vowel, as near the middle as it can («Bienaven-turada»). 0 when it has no such place.
     */
    static int nameBreak(String word) {
        // Letter by letter: «İ» in lower case is two letters in a String, and every place after it would be another.
        StringBuilder lower = new StringBuilder(word.length());
        for (int i = 0; i < word.length(); i++) lower.append(Character.toLowerCase(word.charAt(i)));
        String w = lower.toString();
        int best = 0;
        for (int i = 3; i <= w.length() - 3; i++) {
            char c = w.charAt(i);
            if (!Character.isLetter(c) || isVowel(c) || !isVowel(w.charAt(i + 1))) continue;
            String pair = w.substring(i - 1, i + 1);
            int at = TOGETHER.matcher(pair).matches() ? i - 1 : i;
            if (at >= 3 && Math.abs(2 * at - w.length()) < Math.abs(2 * best - w.length())) best = at;
        }
        return best;
    }

    static String longestWord(String name) {
        String longest = "";
        for (String word : name.split(" ")) if (word.length() > longest.length()) longest = word;
        return longest;
    }

    /** The name with its longest word on two lines («Bienaven-», «turada»), or as it is when that has no such place. */
    static String hyphenated(String name) {
        String longest = longestWord(name);
        int at = nameBreak(longest);
        if (at == 0) return name;
        String hyphen = longest.charAt(at - 1) == '-' ? "" : "-";
        int from = name.indexOf(longest); // only the first one: said twice, it would be three lines
        return name.substring(0, from) + longest.substring(0, at) + hyphen + "\n" + longest.substring(at)
                + name.substring(from + longest.length());
    }

    private static boolean isVowel(char c) {
        return "aeiouáéíóúüàèìòù".indexOf(c) >= 0;
    }
}
