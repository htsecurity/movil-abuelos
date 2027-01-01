package org.abueloos.os;

import android.app.Activity;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * The Preguntar layout (spec §6.14):
 * title bar «PREGUNTAR», the answer card (paged with StaticLayout, never truncated, never below
 * 24 sp, in-card pager with its space always kept), the green TOCA Y HABLA toggle, two rows of
 * question keys (or, in the same space, the keys an answer offers) and VOLVER AL INICIO.
 * The screen owns no logic: the activity says what to show and what to read.
 */
final class AskScreen {
    /** What the fixed keys do. */
    interface Host {
        void onTalk();

        /** A question key: the text is the question, as if she had said it. */
        void onQuestion(String question);
    }

    /** The questions behind the four keys (what the recognizer would have heard). */
    private String question(int id, String spanish) {
        return Language.italian() ? a.getString(id) : spanish;
    }

    private static final int WEATHER_ICON_DP = 64;
    /** 72 sp on regular screens; 48 sp at compact, where 72 sp would leave the text one line. */
    private static final float TEMPERATURE_SP = 72f;
    private static final float TEMPERATURE_COMPACT_SP = 48f;
    private static final int TINY_CARD_SIDE_DP = 4;
    /** The widest side Ui.screen leaves. */
    private static final int SIDE_DP = 16;

    private final Activity a;
    private final Host host;
    private final Key talk;
    private final LinearLayout rows;
    private final LinearLayout card;
    private android.widget.ScrollView reading;
    /** A short screen: every row is lower, also with call keys, or TOCA Y HABLA would move from under her finger. */
    private final boolean lowRows;
    private final int rowPx;
    private final int rowGapPx;
    private final LinearLayout weatherRow;
    private final ImageView weatherIcon;
    private final TextView temperature;
    private final TextView kicker;
    private final TextView body;
    private final TextView pageCaption;
    private final PagerBar pager;

    /** While thinking, the question keys only say so: one slow request at a time. */
    private boolean thinking = false;
    private String text = "";
    private final List<String> pages = new ArrayList<>();
    private int textVersion = 0;
    private int pagedVersion = -1;
    private int pagedWidth = -1;
    private int pagedHeight = -1;
    /** Read the text page by page once it is paged (set by read()). */
    private boolean readWhenPaged = false;

    AskScreen(Activity activity, Host host) {
        this.a = activity;
        this.host = host;
        String title=a.getString(R.string.tile_ask);
        LinearLayout content=Ui.screen(a,title,false);
        int usable = Ui.usableSizeDp(a)[1];
        Key.Size key = Key.Size.HALF_2LINE;
        ScreenRules.Ask size = Ui.rules(a).ask(AskChoices.rowDp(usable, Ui.isCompact(a) ? key.compactDp : key.regularDp));
        int gap = Ui.dp(a, size.gap);

        card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(a.getColor(R.color.surface));
        bg.setStroke(Ui.dp(a, Ui.EDGE_DP), a.getColor(R.color.ink));
        bg.setCornerRadius(Ui.dp(a, Ui.RADIUS_KEY_DP));
        card.setBackground(bg);
        int pad = Ui.dp(a, size.pad);
        card.setPadding(pad, pad, pad, pad);
        int inner = Ui.dp(a, 8, 6);

        weatherRow = new LinearLayout(a);
        weatherRow.setOrientation(LinearLayout.HORIZONTAL);
        weatherRow.setGravity(Gravity.CENTER_VERTICAL);
        weatherIcon = new ImageView(a);
        weatherIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int icon = Ui.dp(a, WEATHER_ICON_DP);
        weatherRow.addView(weatherIcon, new LinearLayout.LayoutParams(icon, icon));
        temperature = Ui.text(a, "", Ui.Type.HERO, R.color.ink);
        temperature.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                Ui.textPx(a, Ui.isCompact(a) ? TEMPERATURE_COMPACT_SP : TEMPERATURE_SP, false));
        temperature.setMaxLines(1);
        temperature.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams tlp = wrap();
        tlp.setMarginStart(Ui.dp(a, 16));
        weatherRow.addView(temperature, tlp);
        weatherRow.setVisibility(View.GONE);
        card.addView(weatherRow, matchWrap(0));

        kicker = Ui.text(a, a.getString(R.string.ask_kicker), Ui.Type.CAPTION, R.color.ink_soft);
        kicker.setMaxLines(1);
        kicker.setVisibility(View.GONE);
        card.addView(kicker, matchWrap(0));

        body = Ui.text(a, "", Ui.Type.BODY, R.color.ink);
        body.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        body.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        body.setGravity(Gravity.TOP | Gravity.START);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        if(size.scrolls){
            reading=new android.widget.ScrollView(a);reading.setFillViewport(true);
            body.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,21);
            reading.addView(body,new android.widget.ScrollView.LayoutParams(-1,-2));card.addView(reading,blp);
        }else card.addView(body,blp);
        body.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> v.post(this::paginate));

        pageCaption = Ui.text(a, "", Ui.Type.CAPTION, R.color.ink_soft);
        pageCaption.setMaxLines(1);
        pageCaption.setVisibility(View.INVISIBLE);
        card.addView(pageCaption, matchWrap(inner));
        pager = new PagerBar(a, true, this::showPage);
        pager.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                PagerBar.heightPx(a, true));
        plp.topMargin = inner;
        if (Ui.isTiny(a)) {
            // «ANTERIOR» does not fit a half key inside the card's padding in tiny mode (as in Aviso).
            int out = Math.max(0, pad - Ui.dp(a, TINY_CARD_SIDE_DP));
            plp.leftMargin = -out;
            plp.rightMargin = -out;
            card.setClipToPadding(false);
        }
        card.addView(pager, plp);
        Ui.onRakuTap(card, this::repeatPage);
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(card, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        talk = Ui.key(a, Key.Kind.GO, Key.Size.PRIMARY, R.drawable.ic_mic, a.getString(R.string.ask_talk), null,
                host::onTalk);
        talk.setSelected(false);
        content.addView(talk,keyParams(Ui.dp(a,size.talk),gap));

        rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        lowRows = AskChoices.isLow(usable);
        rowPx = Ui.dp(a, size.row);
        rowGapPx = gap;
        content.addView(rows, keyParams(rowPx * 2 + gap, gap));
        fillQuestions();

        if(reading==null)content.addView(Ui.buildHomeButton(a),keyParams(Ui.dp(a,size.home),gap));
        else content.addView(Lines.button(a,AppText.get(R.string.start_name),0xff143c5c,()->a.startActivity(new android.content.Intent(a,HomeActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP|android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))),keyParams(Ui.dp(a,size.home),gap));
    }

    // --- the card -------------------------------------------------------------------------------

    /** A state or message (greeting, «Te escucho…», «Pensando…»): no header, no weather. */
    void showMessage(String message) {
        setContent(message, false, null, false);
    }

    /** An answer: «TE RESPONDO» over the text, and the weather icon and temperature if it has them. */
    void showAnswer(String answer, AskForecast.Day weather, boolean tomorrow) {
        setContent(answer, true, weather, tomorrow);
    }

    /** What the card holds now (all pages). */
    String text() {
        return text;
    }

    /**
     * Reads the card aloud. During a call (or its end card) the whole text waits for the call to
     * end (D22, ambient speech); otherwise each page is one utterance and the end of a page turns
     * to the next one (A6).
     */
    void read() {
        if (text.trim().isEmpty()) return;
        if(reading!=null||inCallOrEndCard(a)){
            readWhenPaged = false;
            pager.stopReading();
            VoiceSpeaker.speakAmbient(a, text);
            return;
        }
        if (pagedVersion == textVersion && !pages.isEmpty()) {
            pager.startReading(this::pageText);
        } else {
            readWhenPaged = true;
        }
    }

    /**
     * A call or its end card has her attention: the gate speakAmbient itself uses. Not
     * StatusCenter.callScreenBusy, which is also true whenever the voice is talking.
     */
    static boolean inCallOrEndCard(Activity a) {
        return StatusCenter.isInCall(a) || InCallActivity.endCardBusy();
    }

    /** Stops turning pages by itself (the sentence being said is not cut). */
    void stopReading() {
        readWhenPaged = false;
        pager.stopReading();
    }

    private void setContent(String newText, boolean answer, AskForecast.Day weather, boolean tomorrow) {
        stopReading();
        text = newText == null ? "" : newText.trim();
        textVersion++;
        // Tiny mode (D20) keeps the room for the text: no weather row there.
        boolean showWeather = weather != null && !Ui.isTiny(a);
        if (showWeather) {
            int degrees = tomorrow || weather.nowTemp == null ? weather.max : weather.nowTemp;
            weatherIcon.setImageDrawable(Ui.icon(a, weatherIconRes(weather), R.color.ink, WEATHER_ICON_DP));
            temperature.setText(a.getString(R.string.ask_degrees, degrees));
        }
        weatherRow.setVisibility(showWeather ? View.VISIBLE : View.GONE);
        // The weather row is the answer's header; «TE RESPONDO» heads every other answer.
        kicker.setVisibility(answer && !showWeather ? View.VISIBLE : View.GONE);
        pages.clear();
        pages.add(text);
        body.setText(text);
        pager.setVisibility(reading==null?View.INVISIBLE:View.GONE);
        pageCaption.setVisibility(reading==null?View.INVISIBLE:View.GONE);
        if(reading!=null)reading.scrollTo(0,0);
        Ui.setDescription(card, answer ? a.getString(R.string.ask_kicker) + ". " + text : text);
        body.requestLayout(); // the layout listener pages the new text with the final box
    }

    /** Cuts the text into pages of as many lines as the body box holds (same breaking as the view). */
    private void paginate() {
        if (a.isFinishing()||reading!=null) return;
        int w = body.getWidth() - body.getPaddingLeft() - body.getPaddingRight();
        int h = body.getHeight() - body.getCompoundPaddingTop() - body.getCompoundPaddingBottom();
        if (w <= 0 || h <= 0) return;
        if (w == pagedWidth && h == pagedHeight && pagedVersion == textVersion) return;
        pagedWidth = w;
        pagedHeight = h;
        pagedVersion = textVersion;
        int lineHeight = Math.max(1, body.getLineHeight());
        int lines = Math.max(1, h / lineHeight);
        StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), body.getPaint(), w)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setIncludePad(false)
                .build();
        pages.clear();
        int count = layout.getLineCount();
        for (int first = 0; first < count; first += lines) {
            int last = Math.min(first + lines, count) - 1;
            String page = text.substring(layout.getLineStart(first), layout.getLineEnd(last)).trim();
            if (!page.isEmpty()) pages.add(page);
        }
        if (pages.isEmpty()) pages.add(text);
        body.setMaxLines(lines);
        boolean several = pages.size() > 1;
        pager.setVisibility(several ? View.VISIBLE : View.INVISIBLE);
        pageCaption.setVisibility(several ? View.VISIBLE : View.INVISIBLE);
        showPage(0);
        if (readWhenPaged) {
            readWhenPaged = false;
            pager.startReading(this::pageText);
        }
    }

    private void showPage(int index) {
        int i = Math.max(0, Math.min(index, pages.size() - 1));
        body.setText(pages.get(i));
        pageCaption.setText(a.getString(R.string.ask_page, i + 1, pages.size()));
        pager.setPage(i, pages.size());
    }

    private String pageText(int index) {
        if (pages.isEmpty()) return text;
        return pages.get(Math.max(0, Math.min(index, pages.size() - 1)));
    }

    /** Tap on the card: the page on screen again. A direct answer to her tap: plain speak. */
    private void repeatPage() {
        stopReading();
        VoiceSpeaker.speak(a, pageText(pager.index()));
    }

    /** Sun, cloud, rain… from the forecast's own words (AskForecast.sky). */
    static int weatherIconRes(AskForecast.Day d) {
        String sky = (d.nowSky != null && !d.nowSky.isEmpty() ? d.nowSky : d.sky);
        sky = sky == null ? "" : sky;
        if (d.storm || sky.contains("tormenta")) return R.drawable.ic_thunderstorm;
        if (d.snow || sky.contains("nieve")) return R.drawable.ic_ac_unit;
        if (sky.contains("lluvia") || sky.contains("chubasco")) return R.drawable.ic_rainy;
        if (sky.contains("niebla")) return R.drawable.ic_foggy;
        if (sky.equals("nublado")) return R.drawable.ic_cloud;
        if (sky.contains("nubes") || sky.equals("casi despejado")) return R.drawable.ic_partly_cloudy_day;
        if (sky.equals("despejado")) return R.drawable.ic_sunny;
        return d.rains() ? R.drawable.ic_rainy : R.drawable.ic_partly_cloudy_day;
    }

    // --- TOCA Y HABLA -----------------------------------------------------------------------------

    /** Listening: the key stays sunk with the green edge; its label never changes (D8). */
    void setListening(boolean on) {
        thinking = false;
        talk.setAvailable();
        talk.setSelected(on);
        body.setGravity(on?Gravity.CENTER:Gravity.TOP|Gravity.START);
        body.setCompoundDrawables(null,on&&Ui.usableSizeDp(a)[1]>700?Ui.icon(a,R.drawable.ic_mic,R.color.action_go,62):null,null,null);
        body.setCompoundDrawablePadding(Ui.dp(a,8));
        talk.setLabel(on?AppText.get(R.string.stop_speaking):AppText.get(R.string.tap_talk));
        talk.setLabelSize(27,17);
        talk.setIcon(on?R.drawable.ic_stop:R.drawable.ic_mic);
        Ui.setDescription(talk,on?AppText.get(R.string.stop_speaking):AppText.get(R.string.tap_talk));
    }

    /** True while an answer is on its way (the question keys only say «Pensando…»). */
    boolean isThinking() {
        return thinking;
    }

    /** Thinking: the key is unavailable and says why when tapped. */
    void setThinking(boolean on) {
        thinking = on;
        talk.setSelected(false);
        if (on) {
            talk.setUnavailable(a.getString(R.string.ask_thinking_spoken));
        } else {
            talk.setAvailable();
        }
    }

    // --- the two rows -----------------------------------------------------------------------------

    /** The four question keys. */
    View panel(){return card;}
    void showQuestions() {
        swapRows(this::fillQuestions);
    }

    /** Row 1 keeps its questions; row 2 becomes the red APAGAR LA LUZ. */
    void showLightOff(Runnable onPress) {
        swapRows(() -> {
            addWeatherAndNews();
            addRow(Ui.key(a, Key.Kind.STOP, Key.Size.SECONDARY_2LINE, R.drawable.ic_flashlight_off,
                    a.getString(R.string.ask_light_off), null, onPress), null);
        });
    }

    /** One full-width key per row (an answer's offer: call keys or an action). */
    void showOffer(Key first, Key second) {
        swapRows(() -> {
            addRow(first, null);
            if (second != null) {
                addRow(second, null);
            } else {
                addSecondQuestionRow();
            }
        });
    }

    /** The keys AskChoices decided and, under them, the one for LLAMAR or for 112. */
    void showChoices(List<List<AskChoices.Face>> faces, IntConsumer onCall, Key last) {
        swapRows(() -> {
            for (List<AskChoices.Face> row : faces) {
                boolean half = row.size() == 2;
                addRow(choiceKey(row.get(0), half, onCall), half ? choiceKey(row.get(1), half, onCall) : null);
            }
            if (last != null) addRow(last, null);
            if (rows.getChildCount() < 2) addSecondQuestionRow();
        });
    }

    /** Never only «LLAMAR»: she is choosing between names. Spoken, always the whole name and the relation. */
    private Key choiceKey(AskChoices.Face face, boolean half, IntConsumer onCall) {
        String call = a.getString(R.string.ask_call_to, face.name);
        Runnable onPress = () -> onCall.accept(face.who);
        Key k = half
                ? Ui.key(a, Key.Kind.GO, Key.Size.HALF_2LINE, 0, face.lines[0], face.lines[1], onPress)
                : Ui.key(a, Key.Kind.GO, Key.Size.SECONDARY_2LINE, R.drawable.ic_call, call, face.below, onPress);
        if (half) {
            k.setLabelSize(AskChoices.halfLabelSp(lowRows), AskChoices.HALF_FLOOR_SP);
        } else {
            k.setFallbackLabel(face.name);
            k.setFallbackLines(face.lines[0], face.lines[1]);
        }
        k.setLinesFloor(half ? AskChoices.HALF_FLOOR_SP : AskChoices.ROW_FLOOR_SP);
        Ui.setDescription(k, call + (face.relation.isEmpty() ? "" : ", " + face.relation));
        return k;
    }

    /** This screen for AskChoices, which thinks on another thread: measured here, as Key measures its text. */
    AskChoices.Room room() {
        // Before the first layout, the least there may be: the usable width without the widest sides.
        int width = rows.getWidth() > 0 ? rows.getWidth() : Ui.dp(a, Ui.usableSizeDp(a)[0] - 2 * SIDE_DP);
        float half = Key.textWidthPx(a, Key.Size.HALF_2LINE, (width - Ui.gapPx(a)) / 2);
        float sp = Ui.textPx(a, 1, false);
        Paint paint = new Paint();
        paint.setTypeface(Ui.font(a, Ui.WEIGHT_HEAVY));
        return new AskChoices.Room() {
            @Override
            public boolean low() {
                return lowRows;
            }

            @Override
            public boolean fitsHalf(String line, float size) {
                paint.setTextSize(size * sp);
                return paint.measureText(line) <= half;
            }
        };
    }

    private static String upper(String name) {
        return NoticeCenter.titleCase(name).toUpperCase(new Locale("es", "ES"));
    }

    /** A green «LLAMAR A PACO» key for an offer row (a long name goes on two lines: never «LLAMAR» alone). */
    Key callKey(AbueloStore.ContactItem who, Runnable onPress) {
        String name = upper(who.name);
        Key k = Ui.key(a, Key.Kind.GO, Key.Size.SECONDARY_2LINE, R.drawable.ic_call,
                a.getString(R.string.ask_call_to, name), null, onPress);
        k.allowTwoLines();
        return k;
    }

    /** The green «LLAMAR AL 112»: her tap calls at once, with no countdown and no in-call guard. */
    Key emergencyKey() {
        return offerKey(Key.Kind.GO, R.drawable.ic_call, a.getString(R.string.ask_call_112),
                () -> TelecomHelper.placeDirectCall(a, "112"));
    }

    /** A call key she tapped: calls at once, but never a second call on top of one. */
    static void callNow(Activity a, String phone) {
        if (StatusCenter.isInCall(a)) {
            VoiceSpeaker.speak(a, a.getString(R.string.ask_in_call));
            return;
        }
        TelecomHelper.placeDirectCall(a, phone);
    }

    /** A full-width key that fits an offer row. */
    Key offerKey(Key.Kind kind, int iconRes, CharSequence label, Runnable onPress) {
        return Ui.key(a, kind, Key.Size.SECONDARY_2LINE, iconRes, label, null, onPress);
    }

    /** Every swap locks touches for 600 ms, so a tremor tap never lands on a key that just appeared. */
    private void swapRows(Runnable fill) {
        rows.removeAllViews();
        fill.run();
        Ui.crossfadeIn(rows);
        GuardedRoot.lock(a, Ui.LOCK_AFTER_REBUILD_MS);
    }

    private void addWeatherAndNews() {
        addRow(questionKey(R.string.ask_q_weather, 0, question(R.string.ask_q_weather, "qué tiempo hace")),
                questionKey(R.string.ask_q_news, 0, question(R.string.ask_q_news, "noticias")));
    }

    private void fillQuestions() {
        addWeatherAndNews();
        addSecondQuestionRow();
    }

    /** Row 2: «QUÉ DÍA ES» and «QUÉ PUEDO PEDIRTE», unless the screen brings its own left key. */
    private void addSecondQuestionRow() {
        String day = question(R.string.ask_q_day, "qué día es hoy");
        Key date = questionKey(R.string.ask_q_day, 0, day);
        // Fit the actual typeface and button width, keeping the full spoken question.
        date.setFallbackLabel(a.getString(R.string.ask_date_short));
        Ui.setDescription(date, day);
        addRow(date, helpKey());
    }

    private Key helpKey() {
        String question = question(R.string.ask_q_help_spoken, "qué puedo pedirte");
        if (Ui.isTiny(a) || Ui.shortItalianLabels(a)) {
            Key guide = questionKey(R.string.ask_guide_short, 0, question);
            Ui.setDescription(guide, question);
            return guide;
        }
        return questionKey(R.string.ask_q_help_1, R.string.ask_q_help_2, question);
    }

    /** White half key: one line at 24 sp (floor 22), or two lines at 22 sp. */
    private Key questionKey(int labelRes, int secondLineRes, String question) {
        Key k = Ui.key(a, Key.Kind.NEUTRAL, Key.Size.HALF_2LINE, 0, a.getString(labelRes),
                secondLineRes == 0 ? null : a.getString(secondLineRes), () -> {
                    if (thinking) {
                        VoiceSpeaker.speak(a, a.getString(R.string.ask_thinking_spoken));
                        return;
                    }
                    host.onQuestion(question);
                });
        if (secondLineRes == 0) {
            k.setLabelSize(24f, 22f);
        } else {
            k.setLabelSize(22f, 22f);
            Ui.setDescription(k, a.getString(R.string.ask_q_help_spoken));
        }
        return k;
    }

    private void addRow(View left, View right) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for(View button:new View[]{left,right})if(button instanceof android.widget.Button){
            TextView t=(TextView)button;t.setPadding(8,4,8,4);t.setMaxLines(2);t.setAutoSizeTextTypeUniformWithConfiguration(16,22,1,1);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        if (right != null) {
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            rp.setMarginStart(Ui.gapPx(a));
            row.addView(right, rp);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                rowPx);
        if (rows.getChildCount() > 0) lp.topMargin = rowGapPx;
        rows.addView(row, lp);
    }

    // --- helpers --------------------------------------------------------------------------------

    private static LinearLayout.LayoutParams keyParams(int height, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height);
        lp.topMargin = topMargin;
        return lp;
    }

    private static LinearLayout.LayoutParams matchWrap(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        return lp;
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }
}
