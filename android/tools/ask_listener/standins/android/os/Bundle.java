package android.os;

import java.util.ArrayList;

/** Only the guesses of a recognizer. */
public final class Bundle {
    private final ArrayList<String> guesses;

    public Bundle(ArrayList<String> guesses) {
        this.guesses = guesses;
    }

    public ArrayList<String> getStringArrayList(String key) {
        return guesses;
    }
}
