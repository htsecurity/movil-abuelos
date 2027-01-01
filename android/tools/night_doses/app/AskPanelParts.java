package org.abueloos.os;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * What AskPanel needs around the methods it takes from AskActivity (prepare.py): what its card says,
 * the keys under it and the count before a call are kept here instead of drawn. AskBrain is the real one.
 */
abstract class AskPanelParts extends Activity {
    static AskMisses MISSES = new AskMisses();
    /** The warning of the count and its three numbers. */
    static final long COUNT_MS = 7_000L;

    final NightPhone phone;
    final Handler handler = new Handler(Looper.getMainLooper());
    final AskScreen screen;
    final AskListener listener = new AskListener();
    final Runnable torchAutoOff = () -> {};
    final Runnable openRadio = () -> {};
    String lastReply = "";
    int turn;
    boolean visible;
    boolean notCalled;
    boolean offers112;
    Runnable onReturn;
    boolean aboutPills;
    boolean helpUp;
    /** NO LLAMAR, while it counts. */
    Runnable no;

    AskPanelParts(NightPhone phone) {
        super(phone);
        this.phone = phone;
        screen = new AskScreen(phone);
        MISSES = new AskMisses();
        AskDevice.torch = false;
    }

    abstract void ask(List<String> guesses);

    abstract void onTalkPressed();

    /** The name of the text, which is enough here. */
    @Override
    public String getString(int id) {
        try {
            for (Field f : R.string.class.getFields()) if (f.getInt(null) == id) return f.getName();
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        return "";
    }

    @Override
    public String getString(int id, Object... args) {
        return getString(id);
    }

    int checkSelfPermission(String permission) {
        return 0;
    }

    void requestPermissions(String[] which, int code) {}

    void runOnUiThread(Runnable work) {
        work.run();
    }

    /** The keys she can touch, by what they say. */
    List<String> keys() {
        List<String> out = new ArrayList<>();
        for (Key k : screen.keys) out.add(k.label);
        return out;
    }

    void touch(String label) {
        for (Key k : screen.keys) {
            if (!k.label.equals(label)) continue;
            k.press.run();
            return;
        }
        throw new IllegalStateException("no key " + label + " in " + keys());
    }

    static final class Key {
        enum Kind { GO, NEUTRAL, STOP }

        final String label;
        final Runnable press;

        Key(String label, Runnable press) {
            this.label = label;
            this.press = press;
        }
    }

    static final class AskScreen {
        private final NightPhone phone;
        String card = "";
        boolean listening;
        List<Key> keys = new ArrayList<>();

        AskScreen(NightPhone phone) {
            this.phone = phone;
        }

        String text() {
            return card;
        }

        void showMessage(String text) {
            card = text;
        }

        void showAnswer(String text, AskForecast.Day weather, boolean tomorrow) {
            card = text;
        }

        void read() {
            phone.heard(card);
        }

        void stopReading() {}

        void setListening(boolean on) {
            listening = on;
        }

        void setThinking(boolean on) {}

        void showQuestions() {
            keys = new ArrayList<>();
        }

        void showLightOff(Runnable off) {
            keys = new ArrayList<>(List.of(new Key("light off", off)));
        }

        void showOffer(Key first, Key second) {
            keys = new ArrayList<>(second == null ? List.of(first) : List.of(first, second));
        }

        void showChoices(List<List<AskChoices.Face>> faces, IntConsumer onCall, Key last) {
            keys = new ArrayList<>();
            for (List<AskChoices.Face> row : faces) for (AskChoices.Face f : row) keys.add(new Key(f.name, () -> onCall.accept(f.who)));
            if (last != null) keys.add(last);
        }

        Key callKey(AbueloStore.ContactItem who, Runnable press) {
            return new Key(who.name, press);
        }

        Key emergencyKey() {
            return new Key("ask_call_112", () -> phone.callBegins());
        }

        Key offerKey(Key.Kind kind, int icon, CharSequence label, Runnable press) {
            return new Key(label.toString(), press);
        }

        AskChoices.Room room() {
            return new AskChoices.Room() {
                @Override
                public boolean low() {
                    return false;
                }

                @Override
                public boolean fitsHalf(String line, float size) {
                    return true;
                }
            };
        }

        static void callNow(AskPanelParts a, String number) {
            a.phone.callBegins();
        }

        static boolean inCallOrEndCard(AskPanelParts a) {
            return StatusCenter.isInCall(a);
        }
    }

    static final class AskListener {
        private boolean on;

        static boolean isAvailable(AskPanelParts a) {
            return true;
        }

        boolean start() {
            on = true;
            return true;
        }

        boolean isListening() {
            return on;
        }

        void finish() {
            on = false;
        }

        void destroy() {
            on = false;
        }
    }

    static final class AskDevice {
        static boolean torch;

        static boolean isTorchOn() {
            return torch;
        }

        static boolean setTorch(android.content.Context c, boolean on) {
            torch = on;
            return true;
        }

        static void stopSlow() {}

        static void speakSlowly(AskPanelParts a, String text) {
            a.phone.heard(text);
        }
    }

    static final class TelecomHelper {
        static void placeDirectCall(AskPanelParts a, String number) {
            a.phone.callBegins();
        }
    }

    static final class Ui {
        static final int COUNTDOWN_STEPS = 3;

        static Drawable avatarDrawableForName(AskPanelParts a, Object... person) {
            return null;
        }
    }

    static final class Sheet {
        static void countdown(AskPanelParts a, CharSequence name, Drawable avatar, int steps, Runnable go, Runnable cancel, Runnable cut) {
            StatusCenter.counting = true;
            Runnable end = () -> {
                StatusCenter.counting = false;
                a.no = null;
                go.run();
            };
            a.no = () -> {
                a.handler.removeCallbacks(end);
                StatusCenter.counting = false;
                a.no = null;
                if (cancel != null) cancel.run();
            };
            a.handler.postDelayed(end, COUNT_MS);
        }

        static void countdownTo112(AskPanelParts a, int steps, Runnable go, Runnable cut) {
            countdown(a, "112", null, steps, go, null, cut);
        }
    }

    /** The answer is thought on another thread, and may need the internet. */
    final class Thread {
        private final Runnable work;

        Thread(Runnable work, String name) {
            this.work = work;
        }

        void start() {
            phone.later(phone.thinksMs, work);
        }
    }
}
