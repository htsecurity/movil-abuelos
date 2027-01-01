package org.abueloos.os;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telecom.Call;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Inicio (§6.1-§6.3): a fixed frame that never scrolls and never moves.
 * Page 1: the night band, the status slot (the faces 1 2 3, or a call, a notice or the family's
 * maintenance card, all with the faces' height) and a 3 x 2 grid of tiles. With more than 6 tiles,
 * cell 6 is MÁS COSAS and opens page 2: the title bar, the same grid and VOLVER AL INICIO.
 * Every tile on both pages goes through launchTile (the 900 ms debounce and the bank block).
 */
public class HomeActivity extends Activity {
    static final String EXTRA_SPLASH = "abuelo_splash";
    private static final String TAG = "AbueloOS";
    static final long FAMILY_HOLD_MS = 4000L;
    private static final long LIVE_SYNC_MS = 10_000L;
    private static final long PAGE2_IDLE_MS = 60_000L;
    private static final long RADIO_HINT_EVERY_MS = 10 * 60_000L;
    private static final int EXTERNAL_HINT_TIMES = 3;
    private static final String PREFS = "home_screen";
    private static final int PAGE_FIRST = 0;
    private static final int PAGE_MORE = 1;
    /** The slot (faces / call / notice / maintenance): 132 | 116 dp. */
    private static final int SLOT_DP = 132;
    private static final int SLOT_COMPACT_DP = 116;
    private static final int FACE_GAP_DP = 8;
    /** Page side padding (applySafeInsets), regular | compact. */
    private static final int PAGE_SIDE_DP = 16;
    private static final int PAGE_SIDE_COMPACT_DP = 12;
    /** Slot card: 12 dp padding each side, icon 40 + 10, chevron 28 + 8, count margin 8. */
    private static final int SLOT_PAD_DP = 12;
    private static final int SLOT_VERT_DP = 8;
    private static final int SLOT_ICON_DP = 40;
    private static final int SLOT_ICON_GAP_DP = 10;
    private static final int SLOT_CHEVRON_DP = 28;
    private static final int SLOT_CHEVRON_GAP_DP = 8;
    private static final int SLOT_COUNT_GAP_DP = 8;
    private static final float SLOT_LINE_SP = 22f;
    private static final float SLOT_NAME_SP = 30f;
    /** Down to here before a name is broken inside a word, like the names on the faces. */
    private static final float SLOT_NAME_FLOOR_SP = 16f;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable openFamily = this::openFamily;
    private final Runnable ensureLocked = this::syncKioskLockState;
    private final Runnable backToFirstPage = this::onPageIdle;
    private final Runnable refreshFromCall = () -> handler.post(this::refreshSlot);
    private final Runnable liveSyncTick = new Runnable() {
        @Override
        public void run() {
            AbueloCoreService.requestSyncNow(HomeActivity.this);
            handler.postDelayed(this, LIVE_SYNC_MS);
        }
    };

    private GuardedRoot root;
    private View column;
    private boolean featured;
    private Header header;
    private FrameLayout slotBox;
    private View splash;
    private int page = PAGE_FIRST;
    private long lastLaunchAt;
    private String shownContentKey = "";
    private String shownSlotKey = null;
    private StatusCenter.Slot shownSlot = null;
    private String shownConfig = "";
    /** When Home last left the screen (elapsedRealtime), so page 2 also times out across screen-off. */
    private long pausedAt;
    private boolean inFront;
    /** Since when Home is in front (elapsedRealtime), 0 behind another screen; its own home key does not count as leaving. */
    private long frontSince;
    private final Runnable wentBehind = () -> frontSince = 0L;
    /** The sheet of StatusCenter.NOT_CALLED, or the last one there was. */
    private Sheet notCalledSheet;
    private final Runnable watchNotCalled = this::showNotCalled;

    private final BroadcastReceiver systemEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                if (header != null) header.refreshBattery(intent);
                return;
            }
            if (Intent.ACTION_TIME_TICK.equals(action) || Intent.ACTION_TIME_CHANGED.equals(action)
                    || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
                if (header != null) header.refreshClock();
            }
            // Redraw the grid only when the family changed something she sees, so the tiles never
            // jump under her finger on an ordinary sync. The slot is re-read every time (call,
            // notice, and the maintenance window, which ends without a broadcast).
            if (!contentKey().equals(shownContentKey)) {
                buildFrame();
            } else {
                refreshSlot();
            }
        }
    };

    // =============================================================================================
    // Lifecycle
    // =============================================================================================

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        AbueloCoreService.startWhenFree(this, null);
        root = new GuardedRoot(this);
        root.setBackgroundColor(getColor(R.color.page));
        setContentView(root);
        Ui.systemBars(this, false);
        Ui.onBack(this, this::onBackAction);
        buildFrame();
        Ui.debugCheckFits(root);
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_SPLASH, false)) {
            maybeShowSplash();
        }
    }


    private final Runnable listenVideo = () -> {CallBell.front=new java.lang.ref.WeakReference<>(this); CallBell.ensure(this);};

    @Override
    protected void onResume() {
        super.onResume();
        inFront = true;
        handler.removeCallbacks(wentBehind);
        if (frontSince == 0L) frontSince = SystemClock.elapsedRealtime();
        handler.postDelayed(listenVideo, 1200L);
        syncKioskLockState();
        handler.postDelayed(ensureLocked, 450L);
        // Page 2 left alone for 60 s (screen off, or another screen) wakes on page 1.
        boolean pageExpired = page >= PAGE_MORE && pausedAt > 0
                && SystemClock.elapsedRealtime() - pausedAt >= PAGE2_IDLE_MS;
        if (pageExpired) page = PAGE_FIRST;
        if (pageExpired || !contentKey().equals(shownContentKey) || !configKey().equals(shownConfig)) {
            buildFrame();
        } else {
            refreshSlot();
        }
        // A second tap of a tremor on the key that brought her home must not open a tile.
        root.lockFor(Ui.LOCK_AFTER_REBUILD_MS);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(FamilySyncClient.ACTION_SYNCED);
        f.addAction(NoticeCenter.ACTION_NOTICES_CHANGED);
        f.addAction(StatusCenter.ACTION_CHANGED);
        Intent batt = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                ? registerReceiver(systemEvents, f, Context.RECEIVER_NOT_EXPORTED)
                : registerReceiver(systemEvents, f);
        if (header != null) {
            header.refreshBattery(batt);
            header.refreshClock();
        }
        AbueloInCallService.addListener(refreshFromCall);
        handler.removeCallbacks(liveSyncTick);
        handler.postDelayed(liveSyncTick, 1500L);
        if (page >= PAGE_MORE) restartPageTimer();
        maybeSayRadioIsOn();
        showNotCalled();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            syncKioskLockState();
        }
    }

    @Override
    protected void onPause() {
        inFront = false; // first: super.onPause() is where a countdown learns that it is over
        super.onPause();
        handler.post(wentBehind); // the home key on Home itself resumes it before this runs
        handler.removeCallbacks(watchNotCalled);
        handler.removeCallbacks(listenVideo);
        CallBell.front.clear();
        pausedAt = SystemClock.elapsedRealtime();
        try {
            unregisterReceiver(systemEvents);
        } catch (RuntimeException ignored) {}
        AbueloInCallService.removeListener(refreshFromCall);
        handler.removeCallbacks(openFamily);
        handler.removeCallbacks(ensureLocked);
        handler.removeCallbacks(liveSyncTick);
        handler.removeCallbacks(backToFirstPage);
    }

    /** The home circle (or VOLVER AL INICIO on another screen): always page 1, nothing on top. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        StatusCenter.NOT_CALLED.homeKey(notCalledIsUp(), frontSince, SystemClock.elapsedRealtime());
        Sheet sheet = Sheet.showing(this);
        if (sheet != null) sheet.dismiss();
        showPage(PAGE_FIRST);
    }

    /** Display size, font size or screen size changed (the manifest routes them here): redraw. */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!configKey().equals(shownConfig)) buildFrame();
    }

    @Override
    public void onBackPressed() {
        Ui.dispatchBack(this);
    }

    /** Back: closes a sheet, or page 2 goes back to page 1. On page 1 it does nothing (kiosk root). */
    void wakeHome(){if(!isFinishing()&&hasWindowFocus()&&page!=PAGE_FIRST)showPage(PAGE_FIRST);}
    @Override public boolean onKeyDown(int code,android.view.KeyEvent e){
        if(code==android.view.KeyEvent.KEYCODE_CALL&&e.getRepeatCount()==0){launchTile(tiles().get("phone"));return true;}
        return super.onKeyDown(code,e);
    }
    private void onBackAction() {
        if (closeSheet()) return;
        if (page >= PAGE_MORE) showPage(page - 1);
    }

    /** Back, or VOLVER AL INICIO on a sheet: it closes, and «No he llamado» is answered. */
    boolean closeSheet() {
        Sheet sheet = Sheet.showing(this);
        if (sheet == null) return false;
        if (notCalledIsUp()) StatusCenter.NOT_CALLED.answered();
        sheet.dismiss();
        return true;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (page >= PAGE_MORE && ev.getActionMasked() == MotionEvent.ACTION_DOWN) restartPageTimer();
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        return Ui.blockVolumeKeys(this, event) || super.dispatchKeyEvent(event);
    }

    // =============================================================================================
    // Frame
    // =============================================================================================

    private String configKey() {
        Configuration cfg = getResources().getConfiguration();
        int bold = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? cfg.fontWeightAdjustment : 0;
        return cfg.densityDpi + "/" + cfg.fontScale + "/" + bold + "/" + cfg.screenWidthDp + "x" + cfg.screenHeightDp + "/" + getString(R.string.content_language);
    }

    /** Builds the whole page (band or title bar, slot, grid, home key) for the current size. */
    private void buildFrame() {
        shownConfig = configKey();
        shownContentKey = contentKey();
        boolean compact = Ui.isCompact(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        Ui.applySafeInsets(col, compact ? PAGE_SIDE_COMPACT_DP : PAGE_SIDE_DP, compact ? 6 : 10, compact ? 8 : 10);
        int gap = Ui.gapPx(this);

        Map<String, Tile> tiles = tiles();
        List<List<String>> pages = Tile.pages(tileKeys(tiles));
        if (page >= pages.size()) page = PAGE_FIRST;
        boolean radioOnSecondPage = pages.size() > 1 && pages.get(1).contains("radio");

        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        if (page == PAGE_FIRST) {
            header = new Header(this, this::onFamilyHoldStart, () -> handler.removeCallbacks(openFamily),
                    this::askStopSharing, this::askRingHere);
            col.addView(header.view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Header.heightPx(this)));
            slotBox = new FrameLayout(this);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Ui.dp(this, slotDp()));
            slp.topMargin = gap;
            col.addView(slotBox, slp);
            col.addView(grid, weighted(gap));
            fillGrid(grid, pages.get(0), tiles, radioOnSecondPage);
        } else {
            header = null;
            slotBox = null;
            TitleBar bar = new TitleBar(this, getString(R.string.home_more_title), false);
            col.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, TitleBar.heightPx(this)));
            col.addView(grid, weighted(gap));
            fillGrid(grid, pages.get(page), tiles, false);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Ui.navKeyPx(this));
            hlp.topMargin = gap;
            col.addView(Ui.buildHomeButton(this), hlp);
        }

        if (column != null) root.removeView(column);
        column = col;
        if(Ui.usableSizeDp(this)[1]<(featured?480:545)){
            android.widget.ScrollView sc=new android.widget.ScrollView(this);
            sc.setFillViewport(true);
            col.setMinimumHeight(Ui.dp(this,page==0?featured?495:584:500));
            sc.addView(col);column=sc;
        }
        root.addView(column, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        root.requestApplyInsets();
        shownSlotKey = null;
        shownSlot = null;
        refreshSlot();
        if (header != null) {
            header.refreshClock();
            header.refreshBattery(null);
        }
        root.lockFor(Ui.LOCK_AFTER_REBUILD_MS);
    }

    private static LinearLayout.LayoutParams weighted(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = topMargin;
        return lp;
    }

    /** Always 3 rows x 2: a missing cell is a blank Space, so tiles never resize. */
    private void fillGrid(LinearLayout grid, List<String> keys, Map<String, Tile> tiles, boolean radioOnSecondPage) {
        int gap = Ui.gapPx(this);
        boolean radioOn = RadioActivity.isOn();
        int rows = featured && page==0 ? 2 : Tile.PAGE_CELLS / Tile.COLUMNS;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            if (r > 0) rlp.topMargin = gap;
            grid.addView(row, rlp);
            for (int col = 0; col < Tile.COLUMNS; col++) {
                int i = r * Tile.COLUMNS + col;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                if (col > 0) lp.setMarginStart(gap);
                if (i >= keys.size()) {
                    row.addView(new Space(this), lp);
                    continue;
                }
                String key = keys.get(i);
                if("video".equals(key)){
                    TextView video=Lines.button(this,AppText.get(R.string.see_family),0xff16506a,()->{if(takeLaunchSlot())Lines.open(this);});
                    video.setCompoundDrawables(null,Ui.icon(this,R.drawable.ic_family_restroom,R.color.on_action,38),null,null);
                    video.setContentDescription(AppText.get(R.string.family_video_calls));
                    video.setAutoSizeTextTypeUniformWithConfiguration(16,24,1,1);
                    row.addView(video,lp);continue;
                }
                Tile tile = Tile.KEY_MORE.equals(key) ? Tile.more() : tiles.get(key);
                if (tile == null) {
                    row.addView(new Space(this), lp);
                    continue;
                }
                // SUENA on the tile that holds RADIO: RADIO itself, or MÁS COSAS when RADIO is on page 2 (D11).
                boolean chip = radioOn && ("radio".equals(key) || (Tile.KEY_MORE.equals(key) && radioOnSecondPage));
                row.addView(new TileView(this, tile, chip ? getString(R.string.home_chip_playing) : null,
                        () -> launchTile(tile)), lp);
            }
        }
    }

    private Map<String, Tile> tiles() {
        Map<String, Tile> map = new LinkedHashMap<>();
        for (Tile t : Tile.homeTiles(this)) map.put(t.key, t);
        return map;
    }

    private static List<String> tileKeys(Map<String, Tile> tiles) {
        return new ArrayList<>(tiles.keySet());
    }

    /** Everything the page draws from settings: faces, tiles and the radio chip. */
    private String contentKey() {
        StringBuilder k = new StringBuilder();
        for(Lines.Line l:Lines.all(this))k.append(l.id).append(l.name).append(l.contact).append(Lines.prefs(this).getString("symbol."+l.id,"")).append(new java.io.File(getFilesDir(),l.id+".jpg").lastModified());
        k.append(AbueloStore.isTileEnabled(this, "plain_labels", false));
        for (AbueloStore.ContactItem it : AbueloStore.faceContacts(this)) {
            k.append(it.id).append('|').append(it.name).append('|').append(it.phone)
                    .append('|').append(it.photoPath).append('|').append(it.avatarIndex).append(';');
        }
        for (Tile t : Tile.homeTiles(this)) {
            k.append(t.key).append('|').append(t.label(this)).append('|').append(t.target()).append(',');
        }
        k.append(RadioActivity.isOn() ? "radio-on" : "radio-off");
        k.append(LocationConsent.allowed(this)).append(LocationConsent.reachesFamily(this));
        k.append(ChurchQuiet.active(this));
        return k.toString();
    }

    private void showPage(int p) {
        handler.removeCallbacks(backToFirstPage);
        if (page == p) return;
        page = p;
        buildFrame();
        if (p >= PAGE_MORE) {
            VoiceSpeaker.speak(this, getString(R.string.home_more_spoken));
            restartPageTimer();
        }
    }

    private void restartPageTimer() {
        handler.removeCallbacks(backToFirstPage);
        handler.postDelayed(backToFirstPage, PAGE2_IDLE_MS);
    }

    /** 60 s without a touch on page 2: back to page 1 (not while a sheet is up). */
    private void onPageIdle() {
        if (page < PAGE_MORE) return;
        if (Sheet.showing(this) != null) {
            restartPageTimer();
            return;
        }
        showPage(PAGE_FIRST);
    }

    // =============================================================================================
    // Status slot (§5.7, §6.2)
    // =============================================================================================

    /** Re-reads the slot and swaps its content only when what it must show changed. */
    private void refreshSlot() {
        if (slotBox == null) return;
        // One CallLog read per refresh (it runs on every tick, sync and resume): the list feeds the
        // state, the key and the card. Same order as StatusCenter.current.
        List<NoticeCenter.NoticeItem> pending = pendingNoticesSafe();
        StatusCenter.Slot state = slotState(pending);
        String key = state + "/" + slotDetail(state, pending);
        if (key.equals(shownSlotKey)) return;
        boolean first = shownSlotKey == null;
        StatusCenter.Slot previous = shownSlot;
        boolean kindChanged = state != previous;
        shownSlotKey = key;
        shownSlot = state;
        View content;
        switch (state) {
            case CALL: content = callCard(); break;
            case NOTICE: content = noticeCard(pending); break;
            case MAINTENANCE: content = maintenanceCard(); break;
            default: content = facesRow(); break;
        }
        slotBox.removeAllViews();
        slotBox.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        if (first) return;
        Ui.crossfadeIn(content);
        boolean callChanged = state == StatusCenter.Slot.CALL || previous == StatusCenter.Slot.CALL;
        root.lockFor(callChanged ? Ui.LOCK_AFTER_CALL_STATE_MS : Ui.LOCK_AFTER_REBUILD_MS);
        // Only on the screen she is looking at; never back to the faces; a notice already chimed
        // from NoticeCenter when it arrived.
        if (kindChanged && hasWindowFocus() && state != StatusCenter.Slot.CALM
                && state != StatusCenter.Slot.NOTICE) {
            Ui.softChime(this);
        }
    }

    /** StatusCenter.current, fed with the notice list this refresh already read. */
    private StatusCenter.Slot slotState(List<NoticeCenter.NoticeItem> pending) {
        if (StatusCenter.isInCall(this)) return StatusCenter.Slot.CALL;
        if (!pending.isEmpty()) return StatusCenter.Slot.NOTICE;
        if (StatusCenter.isFamilyMaintenance(this)) return StatusCenter.Slot.MAINTENANCE;
        return StatusCenter.Slot.CALM;
    }

    /** NoticeCenter.pendingNotices, empty on failure (as StatusCenter.hasPendingNotice does). */
    private List<NoticeCenter.NoticeItem> pendingNoticesSafe() {
        try {
            return NoticeCenter.pendingNotices(this);
        } catch (RuntimeException e) {
            Log.w(TAG, "notices unreadable", e);
            return new ArrayList<>();
        }
    }

    /** What the slot's current state shows, so a change inside one state also redraws it. */
    private String slotDetail(StatusCenter.Slot state, List<NoticeCenter.NoticeItem> pending) {
        switch (state) {
            case CALL: {
                String[] lines = callLines();
                return lines[0] + "|" + lines[1] + (TelecomHelper.wayBack(this) == CallReturn.Way.SAY ? "|flat" : "");
            }
            case NOTICE: {
                if (pending.isEmpty()) return "";
                NoticeCenter.NoticeItem top = pending.get(0);
                String when = top.isEvent()
                        ? EventSayings.kickerOf(top.eventDate, top.eventTime, java.time.ZonedDateTime.now()) : "";
                // The count of a chat is not shown here: redrawing for it would lock her taps on every message.
                return top.id + "|" + (top.isWhatsApp() ? 0 : top.count) + "|" + pending.size() + "|" + NoticeCenter.senderLabel(this, top)
                        + "|" + when;
            }
            case MAINTENANCE:
                return "";
            default:
                return shownContentKey;
        }
    }

    /** «HABLANDO CON» / «Paco»; «LLAMANDO A» while it dials; «ESTÁS EN UNA» / «LLAMADA» without a call object. */
    private String[] callLines() {
        Call call = AbueloInCallService.currentCall();
        if (call == null) {
            return new String[]{getString(R.string.home_slot_call_1), getString(R.string.home_slot_call_2)};
        }
        int st = callState(call);
        String verb;
        if (st == Call.STATE_RINGING) {
            verb = getString(R.string.home_slot_ringing);
        } else if (st == Call.STATE_DIALING || st == Call.STATE_CONNECTING || st == Call.STATE_NEW
                || st == Call.STATE_SELECT_PHONE_ACCOUNT || st == Call.STATE_PULLING_CALL) {
            verb = getString(R.string.home_slot_calling);
        } else {
            verb = getString(R.string.home_slot_talking);
        }
        String number = AbueloInCallService.callerNumber(call);
        AbueloStore.ContactItem contact = AbueloStore.findContactByNumber(this, number);
        String who;
        if (contact != null) {
            who = shortName(contact);
        } else if (number == null || number.trim().isEmpty()) {
            who = getString(R.string.home_hidden_number);
        } else {
            who = PhoneFormat.display(number);
        }
        return new String[]{verb, who};
    }

    @SuppressWarnings("deprecation")
    private static int callState(Call call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && call.getDetails() != null) {
            return call.getDetails().getState();
        }
        return call.getState();
    }

    /**
     * A key back to whoever shows the call: our screen, the phone's own app (112) or WhatsApp. When
     * nobody can tell which app has it, it is flat information that speaks when touched, never a key
     * that does nothing.
     */
    private View callCard() {
        String[] lines = callLines();
        boolean wayBack = TelecomHelper.wayBack(this) != CallReturn.Way.SAY;
        return slotCard(R.color.action_go, R.color.action_go_lip, R.drawable.ic_call, R.color.on_action,
                lines[0], Ui.WEIGHT_BOLD, R.color.on_action, lines[1], R.color.on_action, true, null, () -> TelecomHelper.backToCall(this), wayBack);
    }

    private View noticeCard(List<NoticeCenter.NoticeItem> pending) {
        if (pending.isEmpty()) return facesRow();
        NoticeCenter.NoticeItem top = pending.get(0);
        boolean unknown = NoticeCenter.isUnknownSender(this, top);
        int icon;
        String kind;
        if (top.isEvent()) {
            // Her agenda: «MAÑANA 10:00» over the title.
            icon = R.drawable.ic_event;
            kind = EventSayings.kickerOf(top.eventDate, top.eventTime, java.time.ZonedDateTime.now());
        } else if (unknown) {
            icon = R.drawable.ic_shield;
            kind = getString(R.string.home_notice_unknown);
        } else if (top.isMissedCall()) {
            icon = R.drawable.ic_call_missed;
            kind = getString(R.string.home_notice_call);
        } else if (top.isWhatsApp()) {
            icon = R.drawable.ic_sms;
            kind = getString(R.string.home_notice_whatsapp);
        } else {
            icon = R.drawable.ic_sms;
            kind = getString(R.string.home_notice_sms);
        }
        String who = NoticeCenter.senderLabel(this, top);
        if (who.isEmpty()) who = getString(R.string.home_hidden_number);
        String count = pending.size() > 1 ? getString(R.string.kit_count_of, 1, pending.size()) : null;
        return slotCard(R.color.attention_bg, R.color.attention_edge, icon, R.color.attention_ink,
                kind, Ui.WEIGHT_HEAVY, R.color.attention_ink, who, R.color.ink, !top.isEvent(), count, this::openNotice, true);
    }

    /**
     * A slot key: icon (40 dp), two lines (22 sp over 30 sp, autosize 22, with an optional
     * «1 DE 3» on line 2) and a chevron (28 dp). The face, edge and lip colours come from one pair.
     * A name on line 2 is broken as on the faces; the title of an appointment keeps the autosize.
     * With asKey false it is flat information (no lip, no chevron) whose touch only speaks.
     */
    private View slotCard(int faceRes, int edgeRes, int iconRes, int iconColorRes, String line1, int line1Weight,
                          int line1ColorRes, String line2, int line2ColorRes, boolean line2IsName, String count,
                          Runnable onTap, boolean asKey) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int side = Ui.dp(this, SLOT_PAD_DP);
        int vert = Ui.dp(this, SLOT_VERT_DP);
        card.setPadding(side, vert, side, vert + (asKey ? Ui.dp(this, Ui.LIP_DP) : 0));

        ImageView icon = new ImageView(this);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setImageDrawable(Ui.icon(this, iconRes, iconColorRes, SLOT_ICON_DP));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, SLOT_ICON_DP), Ui.dp(this, SLOT_ICON_DP));
        ilp.setMarginEnd(Ui.dp(this, SLOT_ICON_GAP_DP));
        card.addView(icon, ilp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView first = fixedText(line1, SLOT_LINE_SP, line1Weight, line1ColorRes);
        texts.addView(first, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout second = new LinearLayout(this);
        second.setOrientation(LinearLayout.HORIZONTAL);
        second.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = fixedText(line2, SLOT_NAME_SP, Ui.WEIGHT_HEAVY, line2ColorRes);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        shrinkTo(name, SLOT_LINE_SP, SLOT_NAME_SP);
        second.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView countView = count == null ? null : fixedText(count, SLOT_LINE_SP, Ui.WEIGHT_BOLD, line2ColorRes);
        // «1 DE 2» only when the name still fits beside it at the 22 sp floor («NÚMERO OCULTO» does
        // not at 360); Aviso shows the count anyway.
        boolean showCount = countView != null && nameFitsBesideCount(name, line2, countView, asKey);
        if (showCount) {
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.setMarginStart(Ui.dp(this, SLOT_COUNT_GAP_DP));
            second.addView(countView, nlp);
        }
        if (line2IsName) fitName(name, line2, columnPx(asKey) - (showCount ? countPx(countView) : 0));
        texts.addView(second, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Ui.setDescription(card, line1 + " " + line2 + (showCount ? ", " + count : ""));
        if (!asKey) {
            card.setBackground(Ui.rounded(this, faceRes, Ui.RADIUS_KEY_DP));
            Ui.onRakuTap(card, onTap);
            return card;
        }
        card.addView(chevron(iconColorRes));
        bindKey(card, faceRes, edgeRes, edgeRes, onTap);
        return card;
    }

    /** Line 2's width at its 22 sp floor plus the gap and the count, against the card's text column. */
    private boolean nameFitsBesideCount(TextView name, String line2, TextView countView, boolean asKey) {
        android.text.TextPaint p = new android.text.TextPaint(name.getPaint());
        p.setTextSize(Ui.textPx(this, SLOT_LINE_SP, false));
        return p.measureText(line2) + countPx(countView) <= columnPx(asKey);
    }

    /** «1 DE 3» and the gap before it. */
    private float countPx(TextView countView) {
        return Ui.dp(this, SLOT_COUNT_GAP_DP) + countView.getPaint().measureText(countView.getText().toString());
    }

    /** The card's text column. */
    private int columnPx(boolean asKey) {
        boolean compact = Ui.isCompact(this);
        return Ui.dp(this, Ui.usableSizeDp(this)[0] - 2 * (compact ? PAGE_SIDE_COMPACT_DP : PAGE_SIDE_DP)
                - 2 * SLOT_PAD_DP - SLOT_ICON_DP - SLOT_ICON_GAP_DP
                - (asKey ? SLOT_CHEVRON_DP + SLOT_CHEVRON_GAP_DP : 0));
    }

    private int slotDp() {
        if (!Ui.isCompact(this)) return SLOT_DP;
        return featured && Ui.usableSizeDp(this)[1] < 620 ? 102 : SLOT_COMPACT_DP;
    }

    /** The name in the room that line 1 leaves on the card (ScreenRules.cardName). */
    private void fitName(TextView name, String who, float widthPx) {
        float heightDp = slotDp() - 2 * SLOT_VERT_DP - Ui.LIP_DP - SLOT_LINE_SP * ScreenRules.LINE - 1;
        android.text.TextPaint p = new android.text.TextPaint(name.getPaint());
        try {
            ScreenRules.Name fit = ScreenRules.cardName(who, widthPx, Ui.dp(this, heightDp), Ui.textPx(this, SLOT_NAME_SP, false),
                    Ui.textPx(this, SLOT_LINE_SP, false), Ui.textPx(this, SLOT_NAME_FLOOR_SP, false), (text, px) -> {
                        p.setTextSize(px);
                        return p.measureText(text);
                    });
            name.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
            name.setText(fit.text);
            name.setTextSize(TypedValue.COMPLEX_UNIT_PX, fit.px);
            name.setMaxLines(fit.lines);
        } catch (RuntimeException e) {
            drawPlain(name, who, Ui.textPx(this, SLOT_LINE_SP, false), e);
        }
    }

    /**
     * A stranger chooses the name his message brings, and Home must open with any: what nobody foresaw is drawn
     * plain, with an ellipsis. A net, not a way to fit names (StrangerTextSelfTest looks for what throws).
     */
    private static void drawPlain(TextView view, String name, float px, RuntimeException e) {
        Log.w(TAG, "a name was not fitted: " + e.getClass().getName()); // never her data
        view.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        view.setText(name);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        view.setMaxLines(2);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
    }

    /** «TU FAMILIA ESTÁ CON» / «EL MÓVIL» / «TOCA AQUÍ AL ACABAR»; the tap ends maintenance. */
    private View maintenanceCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int side = Ui.dp(this, 12);
        int vert = Ui.dp(this, 6);
        card.setPadding(side, vert, side, vert + Ui.dp(this, Ui.LIP_DP));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        String l1 = getString(R.string.home_maintenance_1);
        String l2 = getString(R.string.home_maintenance_2);
        String l3 = getString(R.string.home_maintenance_3);
        texts.addView(fixedText(l1, 22f, Ui.WEIGHT_HEAVY, R.color.info_ink));
        texts.addView(fixedText(l2, 22f, Ui.WEIGHT_HEAVY, R.color.info_ink));
        texts.addView(fixedText(l3, 22f, Ui.WEIGHT_BOLD, R.color.info_ink));
        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(chevron(R.color.info_ink));
        Ui.setDescription(card, l1 + " " + l2 + ". " + l3);
        bindKey(card, R.color.info_bg, R.color.info_ink, R.color.info_ink, this::endMaintenance);
        return card;
    }

    private void endMaintenance() {
        AbueloDeviceAdminReceiver.setFamilyMaintenanceMode(this, false);
        syncKioskLockState();
        refreshSlot();
        Sheet.confirm(this, R.drawable.ic_lock, getString(R.string.home_maintenance_done_title),
                getString(R.string.home_maintenance_done));
    }

    private ImageView chevron(int colorRes) {
        ImageView chev = new ImageView(this);
        chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chev.setImageDrawable(Ui.icon(this, R.drawable.ic_chevron_right, colorRes, SLOT_CHEVRON_DP));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, SLOT_CHEVRON_DP), Ui.dp(this, SLOT_CHEVRON_DP));
        lp.setMarginStart(Ui.dp(this, SLOT_CHEVRON_GAP_DP));
        chev.setLayoutParams(lp);
        return chev;
    }

    // =============================================================================================
    // Faces (§5.4)
    // =============================================================================================

    private View facesRow() {
        List<AbueloStore.ContactItem> faces = AbueloStore.faceContacts(this);
        if (faces.isEmpty()) {
            Key ask = Ui.key(this, Key.Kind.NEUTRAL, Key.Size.SECONDARY_2LINE, R.drawable.ic_family_restroom,
                    getString(R.string.home_no_faces_1), getString(R.string.home_no_faces_2),
                    () -> VoiceSpeaker.speak(this, getString(R.string.home_no_faces_spoken)));
            return ask;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int gap = Ui.dp(this, FACE_GAP_DP);
        for (int i = 0; i < faces.size(); i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.setMarginStart(gap);
            row.addView(faceKey(faces.get(i), i + 1), lp);
        }
        return row;
    }

    /** A white key: number badge (top-left), round photo with the green handset badge, the name. */
    View faceKey(AbueloStore.ContactItem c, int number) {
        boolean compact = Ui.isCompact(this);
        int avatarDp = compact ? 56 : 64;
        int handsetDp = compact ? 24 : 32;
        int numberDp = compact ? 20 : 28;
        String name = shortName(c);

        FrameLayout key = new FrameLayout(this);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
        int side = Ui.dp(this, 4);
        inner.setPadding(side, Ui.dp(this, 4), side, Ui.dp(this, Ui.LIP_DP + 4));

        FrameLayout photo = new FrameLayout(this);
        ImageView avatar = new ImageView(this);
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        avatar.setImageDrawable(Ui.avatarDrawableForName(this, c.name, c.photoPath, c.initials(), c.colorHex, avatarDp));
        photo.addView(avatar, new FrameLayout.LayoutParams(Ui.dp(this, avatarDp), Ui.dp(this, avatarDp), Gravity.CENTER));
        photo.addView(handsetBadge(handsetDp, compact ? 16 : 20), new FrameLayout.LayoutParams(
                Ui.dp(this, handsetDp), Ui.dp(this, handsetDp), Gravity.BOTTOM | Gravity.END));
        inner.addView(photo, new LinearLayout.LayoutParams(Ui.dp(this, avatarDp + handsetDp), Ui.dp(this, avatarDp)));

        TextView label = fixedText(name, compact ? 22f : 24f, Ui.WEIGHT_HEAVY, R.color.ink);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        label.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // Autosize alone can fit two lines by breaking a first name in the middle.
        int maxPx = Ui.dp(this, compact ? 22 : 24);
        android.text.TextPaint paint = new android.text.TextPaint(label.getPaint());
        float widest = 0;
        for (String word : name.split(" ")) widest = Math.max(widest, paint.measureText(word));
        float wordWidth = Math.max(1f, widest);
        label.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == or - ol) return;
            int floor = Math.round(Ui.textPx(this, 16f, false));
            int cap = Math.min(maxPx, (int) (maxPx * (r - l - 2) / wordWidth));
            // A single word that cannot fit at 16 sp takes both lines, with a hyphen.
            try {
                if (cap < floor) cap = hyphenate(label, name, r - l - 2, floor, maxPx);
            } catch (RuntimeException e) {
                drawPlain(label, name, floor, e);
                return;
            }
            if (cap > floor) {
                label.setAutoSizeTextTypeUniformWithConfiguration(floor, cap, 1, TypedValue.COMPLEX_UNIT_PX);
            } else {
                label.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
                label.setTextSize(TypedValue.COMPLEX_UNIT_PX, floor);
            }
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        tlp.topMargin = Ui.dp(this, 4);
        inner.addView(label, tlp);
        key.addView(inner, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        TextView badge = Ui.text(this, String.valueOf(number), Ui.Type.MICRO, R.color.on_action);
        badge.setTypeface(Ui.font(this, Ui.WEIGHT_HEAVY));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.textPx(this, compact ? 14 : 20, false));
        badge.setGravity(Gravity.CENTER);
        badge.setMaxLines(1);
        badge.setBackground(oval(R.color.ink, 0));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(Ui.dp(this, numberDp), Ui.dp(this, numberDp),
                Gravity.TOP | Gravity.START);
        blp.setMargins(Ui.dp(this, 7), Ui.dp(this, 7), 0, 0);
        key.addView(badge, blp);

        Ui.setDescription(key, getString(R.string.home_face_call, name));
        bindKey(key, R.color.surface, R.color.ink, R.color.ink, () -> callFace(c));
        return key;
    }

    /** Splits the longest word («Bienaven- / turada») and returns the largest size at which its parts fit. */
    private static int hyphenate(TextView label, String name, int width, int floor, int maxPx) {
        String longest = ScreenRules.longestWord(name);
        String halves = ScreenRules.hyphenated(longest);
        if (halves.equals(longest)) return maxPx;
        android.text.TextPaint paint = new android.text.TextPaint(label.getPaint());
        paint.setTextSize(maxPx);
        float widest = 0;
        for (String half : halves.split("\n")) widest = Math.max(widest, paint.measureText(half));
        label.setText(ScreenRules.hyphenated(name));
        return Math.max(floor, Math.min(maxPx, (int) (maxPx * width / widest)));
    }

    private View handsetBadge(int sizeDp, int iconDp) {
        ImageView b = new ImageView(this);
        b.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        b.setBackground(oval(R.color.action_go, 2));
        b.setImageDrawable(Ui.icon(this, R.drawable.ic_call, R.color.on_action, iconDp));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = Ui.dp(this, (sizeDp - iconDp) / 2f);
        b.setPadding(pad, pad, pad, pad);
        return b;
    }

    private GradientDrawable oval(int fillRes, int ringDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(getColor(fillRes));
        if (ringDp > 0) d.setStroke(Ui.dp(this, ringDp), getColor(R.color.on_action));
        return d;
    }

    /** The name as she calls them: no «hijo»/«hija» prefix, Title case. */
    private static String shortName(AbueloStore.ContactItem c) {
        return NoticeCenter.titleCase(NoticeCenter.shortFamilyName(c.name));
    }

    /** A face calls at once; the home debounce and the key guard stop a tremor's second call. */
    private void callFace(AbueloStore.ContactItem c) {
        if (!takeLaunchSlot()) return;
        // The slot shows the call during a call, but a tap may race the swap: never a second call.
        if (StatusCenter.isInCall(this)) {
            TelecomHelper.backToCall(this);
            return;
        }
        TelecomHelper.placeDirectCall(this, c.phone);
    }

    // =============================================================================================
    // Tiles
    // =============================================================================================

    /** The one 900 ms debounce for faces, tiles and URGENCIA. */
    private boolean takeLaunchSlot() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunchAt < Ui.HOME_LAUNCH_DEBOUNCE_MS) return false;
        lastLaunchAt = now;
        return true;
    }

    private void launchTile(Tile tile) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunchAt < Ui.HOME_LAUNCH_DEBOUNCE_MS) return;
        if (Tile.KEY_MORE.equals(tile.key)) { lastLaunchAt = now; showPage(page + 1); return; }
        if ("sos".equals(tile.key)) { lastLaunchAt = now; startUrgent(); return; }

        // Anti-vishing shield: the bank never opens during a phone call, on either page.
        if (tile.isBank() && StatusCenter.isInCall(this)) {
            lastLaunchAt = now;
            Sheet.message(this, R.drawable.ic_shield, null, getString(R.string.home_vishing_block));
            return;
        }

        Intent i = tile.launchIntent(this);
        if (i == null) {
            lastLaunchAt = now;
            Sheet.message(this, getString(R.string.home_app_missing, appName(tile)));
            return;
        }
        lastLaunchAt = now;
        if (tile.isExternalApp()) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            maybeTeachWayBack(tile);
        }
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(TAG, "cannot open " + tile.key, e);
            Sheet.message(this, getString(R.string.home_app_missing, appName(tile)));
        }
    }

    /** «WhatsApp», or the label in sentence case («Mi banco»), for the spoken messages. */
    private String appName(Tile tile) {
        if ("whatsapp".equals(tile.key)) return getString(R.string.home_whatsapp_name);
        String l = tile.label(this).trim();
        if (l.isEmpty()) return l;
        java.util.Locale es = new java.util.Locale("es", "ES");
        return l.substring(0, 1).toUpperCase(es) + l.substring(1).toLowerCase(es);
    }

    /** The first 3 times each outside app opens: «Para volver, toca el círculo de abajo.» */
    private void maybeTeachWayBack(Tile tile) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        String k = "way_back_" + tile.key;
        int told = p.getInt(k, 0);
        if (told >= EXTERNAL_HINT_TIMES) return;
        p.edit().putInt(k, told + 1).apply();
        VoiceSpeaker.speak(this, getString(R.string.home_external_hint));
    }

    /** Back home with the radio on: «La radio sigue puesta…», at most every 10 min, never in quiet mode. */
    private void maybeSayRadioIsOn() {
        if (!RadioActivity.isOn() || AbueloStore.isTemporaryQuietActive(this)) return;
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long last = p.getLong("radio_hint_at", 0L);
        if (now - last >= 0 && now - last < RADIO_HINT_EVERY_MS) return;
        p.edit().putLong("radio_hint_at", now).apply();
        VoiceSpeaker.speakAmbient(this, getString(R.string.home_radio_on));
    }

    // =============================================================================================
    // URGENCIA (§6.6)
    // =============================================================================================

    /**
     * URGENCIA: a 3 s countdown, then a call to the urgent contact (face 1 by default). With nobody
     * to call, a sheet offers LLAMAR AL 112, which needs her own tap. During a call it never starts
     * a second call: it says so and brings the call screen back, where COLGAR is.
     */
    private void startUrgent() {
        if (StatusCenter.isInCall(this)) {
            if (callIsInOtherApp()) {
                // A call in another app: no COLGAR of ours to bring back.
                VoiceSpeaker.speak(this, getString(R.string.home_urgent_in_other_call));
                return;
            }
            VoiceSpeaker.speak(this, getString(R.string.home_urgent_in_call));
            TelecomHelper.backToCall(this);
            return;
        }
        AbueloStore.ContactItem who = AbueloStore.urgentContact(this);
        if (who == null) {
            Sheet.error(this, R.drawable.ic_warning, getString(R.string.home_urgent_nobody_title),
                    getString(R.string.home_urgent_nobody), getString(R.string.home_urgent_112),
                    R.drawable.ic_call, () -> TelecomHelper.placeDirectCall(this, "112"));
            return;
        }
        String name = shortName(who);
        int side = Ui.isCompact(this) ? 104 : 140;
        Drawable avatar = Ui.avatarDrawableForName(this, who.name, who.photoPath, who.initials(), who.colorHex, side);
        Sheet.countdown(this, getString(R.string.btn_sos), name, avatar, Ui.COUNTDOWN_STEPS, () -> {
            if (StatusCenter.isInCall(this)) return;
            lastLaunchAt = SystemClock.elapsedRealtime();
            TelecomHelper.placeDirectCall(this, who.phone);
        }, null, this::tellNotCalled);
    }

    /**
     * Something that was not her ended the count (another screen in front, a window over Home): she
     * hears it at once and sees it here, now or as soon as Home is back.
     */
    private void tellNotCalled() {
        StatusCenter.NOT_CALLED.write(CountdownRules.From.URGENT, SystemClock.elapsedRealtime());
        if (!showNotCalled()) VoiceSpeaker.speak(this, getString(R.string.home_urgent_not_called));
    }

    private boolean notCalledIsUp() {
        return notCalledSheet != null && notCalledSheet.isShowing();
    }

    /**
     * Does what the note «not called» (URGENCIA's or PREGUNTAR's) asks of Home, and looks again every
     * second while it is owed: a call or a medicine may end, and so does the note. True with its sheet up.
     */
    private boolean showNotCalled() {
        handler.removeCallbacks(watchNotCalled);
        if (!inFront) return false;
        long now = SystemClock.elapsedRealtime();
        CountdownRules.From from = StatusCenter.NOT_CALLED.owed(now);
        CountdownRules.Do next = StatusCenter.NOT_CALLED.next(notCalledIsUp(), StatusCenter.callOnItsWay(this),
                ReminderActivity.isOnScreen(), now);
        if (next == CountdownRules.Do.HIDE) notCalledSheet.dismiss();
        if (next == CountdownRules.Do.SHOW) {
            // The sheet covers her tiles, so the key it speaks of is on the sheet itself.
            boolean ask = from != CountdownRules.From.URGENT;
            notCalledSheet = Sheet.error(this, R.drawable.ic_warning, null,
                    getString(ask ? R.string.ask_not_called : R.string.home_urgent_not_called),
                    getString(ask ? R.string.tile_ask : R.string.btn_sos), ask ? R.drawable.ic_mic : R.drawable.ic_call, () -> {
                        StatusCenter.NOT_CALLED.answered();
                        if (ask) openAsk(from == CountdownRules.From.ASK_112);
                        else startUrgent();
                    });
        }
        if (from != null) handler.postDelayed(watchNotCalled, CountdownRules.NOT_CALLED_WATCH_MS);
        return notCalledIsUp();
    }

    private void openAsk(boolean offer112) {
        startActivity(new Intent(this, AskActivity.class).putExtra(AskActivity.EXTRA_OFFER_112, offer112));
    }

    // =============================================================================================
    // Helpers
    // =============================================================================================

    /**
     * The system has a call that is not a SIM call of ours (WhatsApp and the like). A SIM call
     * between onCallRemoved and Telecom's own bookkeeping is still managed, so it is not this.
     */
    @SuppressWarnings("MissingPermission")
    private boolean callIsInOtherApp() {
        if (AbueloInCallService.currentCall() != null) return false;
        try {
            android.telecom.TelecomManager tm = getSystemService(android.telecom.TelecomManager.class);
            return tm != null && tm.isInCall() && !tm.isInManagedCall();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void openNotice() {
        startActivity(new Intent(this, NoticeActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    /** A view as a physical key with the kit's press machinery (55 ms filter, guard, lock). */
    private void bindKey(View v, int faceRes, int edgeRes, int lipRes, Runnable onTap) {
        int face = getColor(faceRes);
        int edge = getColor(edgeRes);
        int lip = getColor(lipRes);
        Ui.bindPress(v,
                Ui.keyDrawable(this, face, edge, Ui.EDGE_DP, lip, Ui.RADIUS_KEY_DP, false, false),
                Ui.keyDrawable(this, face, edge, Ui.EDGE_DP, lip, Ui.RADIUS_KEY_DP, true, false),
                0f, onTap);
    }

    /** Fixed chrome text (never follows the font scale), one line. */
    private TextView fixedText(String s, float sp, int weight, int colorRes) {
        TextView t = Ui.text(this, s, Ui.Type.CAPTION, colorRes);
        t.setTypeface(Ui.font(this, weight));
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.textPx(this, sp, false));
        t.setMaxLines(1);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }

    private void shrinkTo(TextView t, float floorSp, float maxSp) {
        t.setAutoSizeTextTypeUniformWithConfiguration(Math.round(Ui.textPx(this, floorSp, false)),
                Math.round(Ui.textPx(this, maxSp, false)), 1, TypedValue.COMPLEX_UNIT_PX);
    }

    private void syncKioskLockState() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (AbueloStore.isMaintenanceModeActive(this) && km != null && km.isKeyguardLocked()) {
            // If screen locked while maintenance was open, auto-relock so elder never hits PIN screen.
            AbueloStore.setMaintenanceMinutes(this, 0);
        }
        AbueloDeviceAdminReceiver.enforceKioskShield(this);
        boolean maintenance = AbueloStore.isMaintenanceModeActive(this);
        boolean isOwner = AbueloDeviceAdminReceiver.isDeviceOwner(this);
        refreshSlot();
        if (!isOwner) return;
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        int state = am == null ? ActivityManager.LOCK_TASK_MODE_NONE : am.getLockTaskModeState();
        if (maintenance) {
            if (state != ActivityManager.LOCK_TASK_MODE_NONE) {
                try {
                    stopLockTask();
                } catch (RuntimeException ignored) {}
            }
        } else {
            if (state == ActivityManager.LOCK_TASK_MODE_NONE && km!=null && !km.isKeyguardLocked()) {
                try {
                    startLockTask();
                } catch (RuntimeException e) {
                    Log.w(TAG, "startLockTask deferred", e);
                }
            }
        }
    }

    /** «Dejar de compartir» on the band: her own way out, so it never asks for the family's number. */
    private void askRingHere() {
        long visit = ChurchQuiet.visit(this);
        if (visit == 0 || !hasWindowFocus() || StatusCenter.privateLock(this) || CallBell.busy()) return;
        if (AbueloStore.otherQuietActive(this) || ChurchSound.interrupted(this)) {
            Sheet.message(this, R.drawable.ic_info, null, getString(R.string.church_other));
            return;
        }
        Sheet.ask(this, R.drawable.ic_info, getString(R.string.church_near),
                getString(R.string.church_explain), getString(R.string.church_yes), () -> {
                    if (!isFinishing() && !isDestroyed() && !StatusCenter.privateLock(this)
                            && !CallBell.busy() && !AbueloStore.otherQuietActive(this)
                            && !ChurchSound.interrupted(this)) ChurchQuiet.ringHere(this, visit);
                }, getString(R.string.church_no));
    }

    private void askStopSharing() {
        boolean shared = LocationConsent.sharing(this); // without a cloud it is only used on this phone
        Sheet.ask(this, R.drawable.ic_info,
                getString(shared ? R.string.home_sharing_stop_title : R.string.home_use_stop_title),
                getString(shared ? R.string.home_sharing_stop_sentence : R.string.home_use_stop_sentence),
                getString(shared ? R.string.home_sharing_stop_yes : R.string.home_use_stop_yes),
                this::stopSharing, getString(R.string.home_sharing_stop_no));
    }

    private void stopSharing() {
        boolean shared = LocationConsent.sharing(this);
        boolean saved = LocationConsent.stop(this);
        AbueloCoreService.requestSyncNow(this);
        buildFrame();
        if (saved) {
            Sheet.confirm(this, R.drawable.ic_check,
                    getString(shared ? R.string.home_sharing_stopped_title : R.string.home_use_stopped_title),
                    getString(shared ? R.string.home_sharing_stopped_sentence : R.string.home_use_stopped_sentence));
        } else {
            Sheet.message(this, R.drawable.ic_error, null, getString(R.string.location_save_failed));
        }
    }

    /** The hold on the band's right column; the panel never opens during a call. */
    private void onFamilyHoldStart() {
        handler.removeCallbacks(openFamily);
        handler.postDelayed(openFamily, FAMILY_HOLD_MS);
    }

    private void openFamily() {
        if (StatusCenter.callOnItsWay(this)) {
            // A direct answer to her own hold: plain speak(), never held for after the call (D22).
            if (StatusCenter.isInCall(this)) VoiceSpeaker.speak(this, getString(R.string.home_family_in_call));
            return; // without a call yet, it is a hold left over from before URGENCIA
        }
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        startActivity(new Intent(this, FamilyActivity.class));
    }

    private void maybeShowSplash() {
        if (splash != null) return;
        splash = Splash.build(this, () -> {
            if (splash != null) {
                root.removeView(splash);
                splash = null;
            }
        });
        root.addView(splash, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }
}
