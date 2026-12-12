package org.abueloos.os;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

/**
 * The browser's only way out to another app (InternetActivity): a WhatsApp chat with one of her
 * saved contacts, built from the checked number alone. Also the spoken hint for links that came
 * from WhatsApp.
 */
final class WebHandOff {
    static final String WHATSAPP = "com.whatsapp";
    private static final String PREFS = "internet_screen";
    private static final String HINT_KEY = "way_back_whatsapp";
    private static final int HINT_TIMES = 3;

    private WebHandOff() {}

    /** The number of a one-person chat link when it is one of her contacts, else null. */
    static String contactNumber(Context c, String url) {
        String number = WebRules.whatsAppNumber(url);
        if (number == null || number.isEmpty()) return null;
        for (AbueloStore.ContactItem item : AbueloStore.contacts(c)) {
            if (!item.phone.isEmpty() && WebRules.samePhone(number, item.phone)) return number;
        }
        return null;
    }

    /** The chat with that number in WhatsApp; nothing else from the page's link goes along. */
    static Intent chat(String number) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(WebRules.whatsAppChatUrl(number))).setPackage(WHATSAPP)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** The first 3 links from WhatsApp: «Para volver a WhatsApp, toca ATRÁS.» */
    static void maybeSayWayBack(Activity a) {
        Uri ref = a.getReferrer();
        if (ref == null || !WHATSAPP.equals(ref.getHost())) return;
        SharedPreferences p = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int told = p.getInt(HINT_KEY, 0);
        if (told >= HINT_TIMES) return;
        p.edit().putInt(HINT_KEY, told + 1).apply();
        VoiceSpeaker.speak(a, a.getString(R.string.web_hint_whatsapp));
    }
}
