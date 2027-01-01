package org.abueloos.os;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.widget.Button;

/** Android's own dialogs, whose yes and no would answer to a brush: they go through Press like every other key. */
final class GuardedDialog extends AlertDialog.Builder {
    private static final int[] KEYS = {DialogInterface.BUTTON_POSITIVE, DialogInterface.BUTTON_NEGATIVE,
            DialogInterface.BUTTON_NEUTRAL};

    GuardedDialog(Context c) {
        super(c);
    }

    @Override
    public AlertDialog create() {
        AlertDialog dialog = super.create();
        dialog.create(); // its buttons do not exist until then
        for (int which : KEYS) {
            Button key = dialog.getButton(which);
            if (key != null) Press.onPlainKey(key);
        }
        return dialog;
    }
}
