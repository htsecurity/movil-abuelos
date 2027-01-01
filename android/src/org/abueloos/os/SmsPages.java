package org.abueloos.os;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * The pages of a text message, without Android types (tools/screen_rules_selftest.sh): what each one
 * shows and what the voice says with it, always the same page. The first page also says who wrote,
 * and the last what to do when it is a stranger.
 */
final class SmsPages {
    private static final class Page {
        final String shown;
        final String spoken;
        final boolean warning;

        Page(String shown, String spoken, boolean warning) {
            this.shown = shown;
            this.spoken = spoken;
            this.warning = warning;
        }
    }

    private final List<Page> pages;

    private SmsPages(List<Page> pages) {
        this.pages = Collections.unmodifiableList(pages);
    }

    /**
     * lineStarts: where each line of the text begins, and at the end where the last one stops.
     * intro: who wrote, before the text of the first page. caution: the warning of a stranger, "" for
     * her contacts; cautionOnCard when it is seen under the text and has no page.
     */
    static SmsPages of(String text, int[] lineStarts, List<ScreenRules.Page> cuts, UnaryOperator<String> intro,
                       String caution, boolean cautionOnCard) {
        List<Page> pages = new ArrayList<>();
        for (ScreenRules.Page cut : cuts) {
            if (cut.isWarning()) {
                pages.add(new Page(caution, caution, true));
                continue;
            }
            String part = text.substring(lineStarts[cut.first], lineStarts[cut.end]).trim();
            if (part.isEmpty()) continue;
            pages.add(new Page(part, pages.isEmpty() ? intro.apply(part) : part, false));
        }
        if (cautionOnCard && !pages.isEmpty()) {
            Page last = pages.remove(pages.size() - 1);
            pages.add(new Page(last.shown, sentence(last.spoken) + " " + caution, false));
        }
        return new SmsPages(pages);
    }

    int count() {
        return pages.size();
    }

    int page(int wanted) {
        return Math.max(0, Math.min(wanted, pages.size() - 1));
    }

    String shown(int index) {
        return pages.get(page(index)).shown;
    }

    String spoken(int index) {
        return pages.get(page(index)).spoken;
    }

    boolean isWarning(int index) {
        return pages.get(page(index)).warning;
    }

    /** «Hola mamá» → «Hola mamá.» so the next spoken sentence does not run into it. */
    static String sentence(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return t;
        char last = t.charAt(t.length() - 1);
        return ".!?…:;".indexOf(last) >= 0 ? t : t + ".";
    }
}
