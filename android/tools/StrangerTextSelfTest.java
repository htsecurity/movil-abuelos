package org.abueloos.os;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * What somebody else writes and this phone reads, draws or says: the sender and the words of a message, the name of
 * a chat, the contacts, the agenda and the medicines, the family's orders, the news, the web and what the recogniser
 * hears. Each reader gets a fixed list of strange texts and 20,000 made at random from them: it never throws, never
 * gives more than its limit and never takes over 200 ms (MOST_NS). It runs on the JVM (stranger_text_selftest.sh) and on
 * Android, whose regular expressions are another engine (android_engine_check.sh).
 */
public final class StrangerTextSelfTest {
    private static final int RANDOM_TEXTS = 20_000;
    /**
     * What one text may take. Android runs this without compiling it first and each match of a pattern costs it far more:
     * there it only has to notice the ones that never end.
     */
    private static final long MOST_NS = "Dalvik".equals(System.getProperty("java.vm.name")) ? 2_000_000_000L : 200_000_000L;
    /** A slow one is tried again: the computer may have been busy. */
    private static final int TRIES = 8;
    private static final int LONG = 5_000;
    private static final int HUGE = 100_000;
    /** After this many random texts, the other language. */
    private static final int TURN = 2_000;

    private static final String ID = "0123abcd-0123-0123-0123-0123456789ab";
    private static final String SIG = "A".repeat(43) + "=";
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 12, 30, 10, 0, 0, 0, ZoneId.of("Europe/Madrid"));
    private static final Set<String> BLOCKED = new HashSet<>(Arrays.asList("ads.example.com"));

    /** What the random texts are made of. */
    private static final String[] PIECES = {
            // Letters that change length or have no other case, and marks that go over the one before.
            "a", "e", "n", "x", "Ñ", "İ", "ı", "ß", "ŉ", "ﬁ", "ΐ", "\u0301", "\u0327", "\u0345", "ª",
            // Half an emoji, whole ones, with skin and in a family.
            "\uD83D", "\uDC69", "👩🏽", "👨\u200D👩\u200D👧", "❤\uFE0F", "1\uFE0F\u20E3",
            // Right to left, zero width, and every kind of white space and line break.
            "\u200F", "\u202E", "\u200B", "\u200D", "\uFEFF", "\t", "\n", "\r\n", " ", "   ", "\u00A0", "\u3000", "\u2028", "\u0085", "\u0000",
            // Figures and signs that somebody splits by, or that mean something to a pattern.
            "0", "9", "34", "٣", "１", "-", ".", ",", "/", ":", "+", "(", ")", "&", "#", "%", "@", "~", "'", "?", "=", "|", "$", "${past}",
            "\\", "*", "[", "{", "2026-02-31", "31/02/2026", "10:30", "99:99",
            // The tags and entities of a feed, and addresses.
            "<", ">", "<item>", "</item>", "<title>", "</title>", "<pubDate>", "</pubDate>", "<![CDATA[", "&#", "&#x", "&#99999999;", "&#xD83D;",
            "http://", "https://", "www.", ".com", ".es", ".me ", "xn--", "bbva", "wa.me/", "phone=", ".apk",
            // Words of names and of what she says.
            "Rosa", "Bienaventurada", "Hija ", "Mª", "José ", "llama ", "llamé ", "no ", "a mi hija ", "mi marido ", "de ", "me he caído ", "se ha caído ",
            "mañana ", "hoy ", "hace ", "puede ayudar ", "la luz ", "que ", "y ", "chiama ", "mia figlia ", "è caduta ", "sì", "sí",
    };

    /** The rest of the fixed list: whole texts that broke this app, or nearly. */
    private static final String[] WHOLE = {
            "", " ", "\n", "\u200B", "\uD83D", "\uDC69", ":", "9:", ":9", "::", "9:9:9", "-5:00", "25:75", "24:00", "24:59", "24:99", "9:75", "99:99", "99999999999:00", "2026-13-45", "+", "-", "--", "/", "()",
            "İİİİİİİİİİİİbax", "İİİİbacal", "ŉŉŉŉŉŉbacal", "Bienaventurada Bienaventurada", "\u00A0Rosa López", "\u3000Rosa\u3000López", "Rosa\nLópez", "~", "~\u202F", "(3 mensajes)",
            "👩🏽 👨\u200D👩\u200D👧", "\uDC69\uD83D \uDC69\uD83D", "event:", "event:x:2026-02-31", "|", "x|", "https://", "https://@", "https://[", "https://]", "https://...", "https://./",
            "<item><title>", "<item><title></title></item>", "&#1114112;", "&#x110000;", "+34", "0034", "Son las ", "{\"ring\":1}",
    };

    private interface Reader {
        void read(String text) throws Exception;
    }

    private static final Map<String, Reader> READERS = new LinkedHashMap<>();
    private static final Map<String, String> FAILED = new LinkedHashMap<>();
    private static long calls;
    private static long slowestNs;
    private static String slowest = "";

    private StrangerTextSelfTest() {}

    public static void main(String[] args) {
        names();
        messages();
        agendaAndMedicines();
        orders();
        news();
        web();
        heard();
        for (String language : new String[]{"es", "it"}) {
            Language.select(language);
            for (String text : fixed(language)) all(text);
        }
        Random random = new Random(344);
        for (int i = 0; i < RANDOM_TEXTS; i++) {
            Language.select(i / TURN % 2 == 0 ? "es" : "it");
            all(made(random));
        }
        for (Map.Entry<String, String> f : FAILED.entrySet()) System.out.println("FAIL: " + f.getKey() + ": " + f.getValue());
        if (!FAILED.isEmpty()) System.exit(1);
        System.out.println("a stranger's text: " + READERS.size() + " readers, " + calls + " readings, none throws or passes its limit; the slowest, "
                + slowestNs / 1_000_000 + " ms: " + slowest);
    }

    private static List<String> fixed(String language) {
        List<String> out = new ArrayList<>(Arrays.asList(WHOLE));
        for (String p : PIECES) {
            out.add(p);
            out.add("Rosa" + p + "Rosa");
            out.add(longer(p, LONG));
            out.add(longer(p.trim() + " ", LONG));
            if ("es".equals(language)) out.add(longer(p, HUGE));
        }
        for (String p : new String[]{"a ", "a-", "\u00A0a", "ba", "a.", "1 ", "<item><title>a", "<title><title>", "<pubDate> ", "llama a mi hija Rosa ", "me he caído ", "y mi marido Paco "}) {
            out.add(longer(p, HUGE));
        }
        return out;
    }

    private static String longer(String piece, int length) {
        return piece.repeat(length / piece.length() + 1).substring(0, length);
    }

    private static String made(Random random) {
        StringBuilder out = new StringBuilder();
        for (int n = 1 + random.nextInt(random.nextInt(8) == 0 ? 60 : 12); n > 0; n--) out.append(PIECES[random.nextInt(PIECES.length)]);
        return out.toString();
    }

    private static void all(String text) {
        for (Map.Entry<String, Reader> r : READERS.entrySet()) {
            if (FAILED.containsKey(r.getKey())) continue;
            long best = Long.MAX_VALUE;
            try {
                for (int i = 0; i < TRIES && best > MOST_NS; i++) {
                    long from = System.nanoTime();
                    r.getValue().read(text);
                    best = Math.min(best, System.nanoTime() - from);
                }
            } catch (Throwable e) {
                FAILED.put(r.getKey(), e + " at " + at(e) + " with " + shown(text));
                continue;
            }
            calls++;
            if (best > slowestNs) {
                slowestNs = best;
                slowest = r.getKey() + ", " + shown(text);
            }
            if (best > MOST_NS) FAILED.put(r.getKey(), best / 1_000_000 + " ms with " + shown(text));
        }
    }

    /** Where in the app it broke. */
    private static String at(Throwable e) {
        for (StackTraceElement s : e.getStackTrace()) if (s.getClassName().startsWith("org.abueloos.os.")) return s.getClassName().substring(16) + "." + s.getMethodName() + ":" + s.getLineNumber();
        return "?";
    }

    private static String shown(String text) {
        StringBuilder out = new StringBuilder("«");
        for (char c : text.substring(0, Math.min(60, text.length())).toCharArray()) {
            if (c >= ' ' && c < 127) out.append(c);
            else out.append(String.format("\\u%04X", (int) c));
        }
        return out.append(text.length() > 60 ? "…" : "").append("» (").append(text.length()).append(")").toString();
    }

    private static void within(String what, int length, int most) {
        if (length > most) throw new IllegalStateException(what + ": " + length + ", over " + most);
    }

    private static void yes(String what, boolean ok) {
        if (!ok) throw new IllegalStateException(what);
    }

    /** What only the family writes on this phone, or the phone itself kept. */
    private static String typed(String text) {
        return text.substring(0, Math.min(LONG, text.length()));
    }

    /** A string with half an emoji in it that was not in the text it comes from. */
    private static boolean cutsAnEmoji(String part, String whole) {
        return halves(part) > halves(whole);
    }

    private static int halves(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isSurrogate(s.charAt(i))) continue;
            if (Character.isHighSurrogate(s.charAt(i)) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) i++;
            else n++;
        }
        return n;
    }

    /** Reads every letter, as a Paint does. */
    private static float wide(String text, float px) {
        float width = 0;
        for (int i = 0; i < text.length(); i++) width += text.charAt(i) == 'i' ? px / 4 : px / 2;
        return width;
    }

    // ---- Who writes ----

    private static void names() {
        READERS.put("a name on the card of Home", t -> {
            for (float width : new float[]{0, 180, 560}) {
                ScreenRules.Name n = ScreenRules.cardName(t, width, 200, 90, 66, 48, StrangerTextSelfTest::wide);
                within("the name", n.text.length(), OutsideText.NAME_MAX + 2);
                within("its lines", n.text.split("\n", -1).length, n.lines);
                yes("its size " + n.px, n.px >= 48 && n.px <= 90);
            }
        });
        READERS.put("a name in a row", t -> {
            ScreenRules.Name n = ScreenRules.name(t, 560, 200, 90, 66, StrangerTextSelfTest::wide);
            within("the name", n.text.length(), OutsideText.NAME_MAX + 2);
            within("its lines", n.text.split("\n", -1).length, n.lines);
        });
        READERS.put("a name in two halves", t -> {
            int at = ScreenRules.nameBreak(t);
            yes("a place in the word: " + at, at == 0 || (at >= 3 && at < t.length()));
            String halves = ScreenRules.hyphenated(t);
            within("two halves", halves.length(), t.length() + 2);
            yes("nothing is lost", halves.replaceAll("[-\\n]", "").equals(t.replaceAll("[-\\n]", "")));
        });
        READERS.put("a name as it is kept", t -> {
            String n = OutsideText.name(t);
            within("the name", n.length(), OutsideText.NAME_MAX);
            yes("no half emoji", !cutsAnEmoji(n, t));
            yes("on one line", n.indexOf('\n') < 0);
            ScreenRules.inTwoLines(n, s -> wide(s, 60));
        });
        READERS.put("the letters of a face", t -> {
            String letters = OutsideText.initials(t);
            within("the letters", letters.length(), 12);
            yes("something to draw", !letters.isEmpty());
            yes("no half emoji", !cutsAnEmoji(letters, t));
        });
        READERS.put("a name with its capitals", t -> {
            String name = OutsideText.name(t); // as every contact is kept
            NoticeCenter.titleCase(NoticeCenter.shortFamilyName(name));
            DialerActivity.displayName(name);
            NoticeCenter.hasLetters(t);
            within("the end of a number", NoticeCenter.normalize9(t).length(), 9);
        });
        READERS.put("who a notice is from", t -> {
            for (int kind = NoticeCenter.KIND_MISSED_CALL; kind <= NoticeCenter.KIND_WHATSAPP_GROUP; kind++) {
                for (boolean known : new boolean[]{true, false}) {
                    NoticeCenter.NoticeItem n = new NoticeCenter.NoticeItem(t, kind, t, t, t, 1L, 1, known, 0L, 0L);
                    within("who it is", NoticeCenter.labelWithoutContact(n).length(), 2 * OutsideText.NAME_MAX);
                    within("what it says", n.body.length(), OutsideText.BODY_MAX);
                    n.canCallBack();
                    n.whatsAppPackage();
                }
            }
        });
        READERS.put("the name of a chat", t -> {
            String name = WhatsAppRules.displayName(t);
            within("the name", name.length(), t.length());
            WhatsAppRules.isStranger(t, name);
            WhatsAppRules.phoneOf(t, t);
            WhatsAppRules.phoneOf(t, "34000000001@s.whatsapp.net");
            WhatsAppRules.phoneIn(t);
        });
        READERS.put("the name of a button", t -> {
            within("the label", RemoteApps.trimLabel(t).length(), RemoteApps.MAX_LABEL);
            yes("no half emoji", !cutsAnEmoji(RemoteApps.trimLabel(t), t));
            RemoteApps.cleanEmoji(t);
            RemoteApps.isValidPackage(t);
        });
        READERS.put("a number", t -> {
            within("the number", PhoneFormat.display(t).length(), 2 * t.length() + 1);
            PhoneFormat.forSpeech(t);
            PhoneFormat.humanized(t);
        });
    }

    // ---- What a message says ----

    private static void messages() {
        for (boolean known : new boolean[]{true, false}) {
            READERS.put(known ? "a message of a contact" : "a message of a stranger", t -> {
                SmsRules.hasLink(t, known);
                within("the message", SmsRules.noticeText(t, known, "Te ha mandado un enlace.").length(), Math.max(t.length(), 30));
            });
        }
        READERS.put("a message as it is kept", t -> {
            within("what is kept of it", OutsideText.body(t).length(), OutsideText.BODY_MAX);
            yes("no half emoji", !cutsAnEmoji(OutsideText.body(t), t));
        });
        READERS.put("the pages of a message", t -> {
            int line = 25;
            int lines = t.length() / line + 1;
            int[] starts = new int[lines + 1];
            int[] ends = new int[lines];
            for (int i = 0; i < lines; i++) {
                ends[i] = (i + 1) * 40;
                starts[i + 1] = Math.min(t.length(), (i + 1) * line);
            }
            SmsPages pages = SmsPages.of(t, starts, ScreenRules.smsPages(ends, 200, true, true), s -> s, "Cuidado.", false);
            for (int i = -1; i <= pages.count(); i++) {
                if (pages.count() == 0) break;
                within("a page", pages.shown(i).length(), Math.max(8, 5 * line));
                SmsPages.sentence(pages.spoken(i));
            }
        });
        READERS.put("her notices read aloud", t -> AskSayings.notices(Arrays.asList(new AskSayings.Notice(false, t, t, 1, t), new AskSayings.Notice(true, t, t, 2, t)), 2));
    }

    // ---- The family's agenda and medicines ----

    private static void agendaAndMedicines() {
        READERS.put("an appointment", t -> {
            EventText.problem(t, 1, EventText.TITLE_MAX);
            String why = EventText.eventProblem("Médico", t);
            EventRules.Event e = EventRules.parse(ID, t, t, "2026-12-31", "10:30", "none", true, true, 60, t, SIG, 1L);
            yes("only what passes the rule of the text", e == null || why == null);
            EventRules.parse(ID, "Médico", "", t, t, "none", true, true, 60, t, SIG, 1L);
            EventRules.parse(t, "Médico", "", "2026-12-31", "10:30", t, true, true, 60, t, t, 1L);
        });
        READERS.put("the card of an appointment", t -> {
            EventRules.occOfCard(t);
            EventRules.occOfCard("event:" + t);
            EventRules.occOfKey(t);
            EventSayings.kickerOf(t, t, NOW);
            EventSayings.kickerOf("2026-12-31", t, NOW);
            EventSayings.sayingOf(t, t, "2026-12-31", "10:30", NOW);
            EventSayings.sayingOf(t, t, t, t, NOW);
            EventSayings.capital(t);
            EventSayings.together(Arrays.asList(t, t, t, t, t));
        });
        READERS.put("a medicine", t -> {
            int minutes = OutsideText.minutes(t);
            yes("a time or none: " + minutes, minutes >= -1);
            LocalDateTime now = LocalDateTime.of(2026, 12, 30, 10, 0);
            AskSayings.pills(Collections.singletonList(new AskSayings.Pill(9, 30, t, false, false)), now);
            if (minutes >= 0) AskSayings.pills(Collections.singletonList(new AskSayings.Pill(minutes / 60, minutes % 60, "La tensión", false, false)), now);
            AskSayings.capabilities(t);
            AskSayings.capitalize(t);
        });
    }

    // ---- The orders, the buttons and the photos of the family ----

    private static void orders() {
        READERS.put("an order", t -> {
            VolumeLevels.parse(t);
            VolumeLevels.parse("{\"ring\":" + t + ",\"call\":" + t + ",\"media\":" + t + "}");
            RemoteSigning.formatCode(RemoteSigning.normalizeCode(typed(t)));
            RemoteSigning.signatureMatches(RemoteSigning.sign("ABCDEFGH23456789", t, t, t, t, t, t, 1L), t);
            FamilyRules.isValidPin(t);
            FamilyRules.pinMatches("v1:" + (t.length() < 20 ? t : "x") + ":a:b", "1234");
            for (String key : FamilyRules.splitTileOrder(typed(t))) within("the key of a button", key.length(), 200);
            FamilyRules.uploadableNoticeId(t);
            String sender = FamilyRules.uploadSender(true, t);
            within("the sender for the family", sender.length(), FamilyRules.NOTICE_SENDER_MAX);
            yes("no half emoji", !cutsAnEmoji(sender, t));
            PhoneZone.isSet(t);
            LocationRules.scope(t, t, t);
            ItalianReceipt.show(t);
            ItalianReceipt.show("Botón «" + t + "» puesto en inicio");
        });
        READERS.put("a photo", t -> {
            String own = "abuela";
            FamilyPhotoRules.validElderId(t);
            FamilyPhotoRules.validPath(own, "face", t);
            FamilyPhotoRules.validPath(own, "face", own + "/face/" + t + ".jpg");
            FamilyPhotoRules.uuidOf(t);
            FamilyPhotoRules.isFileOfRow(t, t);
            FamilyPhotoRules.isFileOfRow(FamilyPhotoRules.safeRowId(t) + "_" + t, t);
            FamilyPhotoRules.albumUuidOf(t);
            FamilyPhotoRules.albumUuidOf("familia_" + t);
            FamilyPhotoRules.contentRangeTotal(t);
            FamilyPhotoRules.contentRangeTotal("0-0/" + t);
            FamilyPhotoRules.contentEncodingOk(t);
            FamilyPhotoRules.baseAllowed(t, true);
            FamilyPhotoRules.parseTimestampMs(t);
            FamilyPhotoRules.shortId(t);
            FamilyPhotoRules.staleFiles(Arrays.asList(t, t + ".part"), Collections.emptySet(), Collections.emptySet(), Collections.emptyMap(), 1L);
            String sender = FamilyPhotoRules.cleanSender(t);
            yes("no half emoji", sender == null || halves(sender) == 0);
            within("who sent it", sender == null ? 0 : sender.codePointCount(0, sender.length()), 40);
        });
    }

    // ---- The news and the web ----

    private static void news() {
        READERS.put("the news", t -> {
            for (String xml : new String[]{t, "<rss><item><title>" + t + "</title><pubDate>" + t + "</pubDate></item></rss>",
                    "<rss><item><title>Una noticia larga " + t, "<rss><item>" + t + "</item>"}) {
                AskRss.newestMs(xml);
                List<String> titles = AskRss.headlines(xml, 3);
                within("how many", titles.size(), 3);
                for (String title : titles) {
                    within("a headline", title.length(), AskRss.MAX_TITLE_CHARS);
                }
                AskRss.spoken(titles, "El Mundo");
            }
            if (!t.contains("&#")) yes("no half emoji", !cutsAnEmoji(AskRss.clean(t), t));
            AskForecast.sky(t);
        });
    }

    private static void web() {
        READERS.put("an address", t -> {
            for (String url : new String[]{t, "https://" + t, "https://bbva." + t + ".com/a?b=" + t}) {
                String host = WebRules.host(url);
                if (host != null) within("the host", host.length(), url.length());
                WebRules.scheme(url);
                WebRules.toHttps(url);
                WebRules.judge(url, WebRules.Call.NOW, BLOCKED, false);
                WebRules.blocksResource(url, BLOCKED);
                WebRules.frameVerdict(url, true, WebRules.Call.NOW, BLOCKED);
                WebRules.refererVerdict(url, WebRules.Call.NOW);
            }
            WebRules.whatsAppNumber("https://api.whatsapp.com/send?" + t);
            WebRules.whatsAppNumber("https://wa.me/" + t);
        });
        READERS.put("a host", whole -> {
            String t = whole.substring(0, Math.min(WebRules.HOST_MAX, whole.length())); // host() gives no longer one
            WebRules.registrable(t);
            WebRules.isBlocked(t, BLOCKED);
            WebRules.isBankOrPayment(t);
            WebRules.lookalike(t);
            WebRules.siteTitle(t);
            WebLookalike.plainLetters(t);
            WebRules.samePhone(t, t);
        });
        READERS.put("a search", t -> {
            WebRules.addressFor(t);
            WebRules.addressFor("abre " + t + " punto com");
            WebRules.searchUrl(t);
        });
    }

    // ---- What the recogniser hears ----

    private static void heard() {
        List<AskIntents.Person> family = Arrays.asList(new AskIntents.Person(0, "Rosa López", "Hija"), new AskIntents.Person(1, "Luis (Pepe)", "Hijo"),
                new AskIntents.Person(2, "Mª Carmen", "Vecina"), new AskIntents.Person(3, "Paco de la Fuente", "Marido"));
        AskChoices.Room room = new AskChoices.Room() {
            @Override
            public boolean low() {
                return false;
            }

            @Override
            public boolean fitsHalf(String line, float sp) {
                return line.length() < 12;
            }
        };
        READERS.put("what she says", t -> {
            List<String> guesses = Arrays.asList(t, "llama a " + t);
            String best = AskIntents.bestGuess(guesses, family);
            AskChoices.of(AskIntents.match(best, guesses, family), family, room);
        });
        READERS.put("what she says that worries", t -> {
            AskSafetyRules.match(t);
            AskSafetyRules.match("me piden " + t);
        });
        READERS.put("whom she calls", t -> {
            String name = OutsideText.name(t);
            List<AskIntents.Person> people = Arrays.asList(new AskIntents.Person(0, name, name), new AskIntents.Person(1, "Rosa", "Hija"), new AskIntents.Person(2, name, "Hijo"));
            for (String said : new String[]{"llama a mi hija Rosa", "llama a " + name, "me he caído, llama a " + name}) {
                AskChoices.of(AskIntents.match(said, people), people, room);
            }
            AskChoices.relation(name);
        });
    }
}
