package org.abueloos.os;

import android.content.Context;
import android.graphics.Rect;
import android.util.Log;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.FrameLayout;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * A frame around the browser's page and its search field that cleans their text toolbar: only
 * Copy, Cut, Paste and Select all stay. Share, web search, translate, assistant, read aloud,
 * Autofill and every item that carries an Intent are removed, after both create and prepare
 * (the page rebuilds its menu when the selection changes). Nothing there may open another app.
 */
final class WebToolbarGuard extends FrameLayout {
    private static final Set<Integer> KEEP_IDS = new HashSet<>(Arrays.asList(
            android.R.id.copy, android.R.id.cut, android.R.id.paste, android.R.id.selectAll,
            android.R.id.pasteAsPlainText));
    /** The page's own menu uses its own ids: its four items are known by their titles. */
    private static final Set<String> KEEP_TITLES = new HashSet<>(Arrays.asList(
            "copiar", "cortar", "pegar", "seleccionar todo", "copy", "cut", "paste", "select all"));

    WebToolbarGuard(Context c) {
        super(c);
    }

    @Override
    public ActionMode startActionModeForChild(View originalView, ActionMode.Callback callback, int type) {
        return super.startActionModeForChild(originalView, new Filter(callback), type);
    }

    @Override
    public ActionMode startActionModeForChild(View originalView, ActionMode.Callback callback) {
        return super.startActionModeForChild(originalView, new Filter(callback));
    }

    /** Removes every item but Copy, Cut, Paste and Select all. */
    static void strip(Menu menu) {
        if (menu == null) return;
        for (int i = menu.size() - 1; i >= 0; i--) {
            MenuItem item = menu.getItem(i);
            if (item == null || keep(item)) continue;
            Log.i(WebShield.TAG, "toolbar item removed: " + item.getItemId() + " " + item.getTitle());
            menu.removeItem(item.getItemId());
        }
    }

    private static boolean keep(MenuItem item) {
        if (item.getIntent() != null) return false;
        if (KEEP_IDS.contains(item.getItemId())) return true;
        CharSequence t = item.getTitle();
        return t != null && KEEP_TITLES.contains(t.toString().trim().toLowerCase(Locale.ROOT));
    }

    private static final class Filter extends ActionMode.Callback2 {
        private final ActionMode.Callback inner;

        Filter(ActionMode.Callback inner) {
            this.inner = inner;
        }

        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            boolean show = inner.onCreateActionMode(mode, menu);
            strip(menu);
            return show;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            boolean changed = inner.onPrepareActionMode(mode, menu);
            strip(menu);
            return changed;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            if (!keep(item)) return true; // swallowed, never run
            return inner.onActionItemClicked(mode, item);
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
            inner.onDestroyActionMode(mode);
        }

        @Override
        public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
            if (inner instanceof ActionMode.Callback2) {
                ((ActionMode.Callback2) inner).onGetContentRect(mode, view, outRect);
            } else {
                super.onGetContentRect(mode, view, outRect);
            }
        }
    }
}
