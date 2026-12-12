package org.abueloos.os;

import android.content.Context;

/**
 * The set_volume order (docs/REMOTE_ORDERS.md §3): the family's minimum levels for «Timbre y
 * avisos», «Llamadas» and «Radio y voz». The levels are stored first and AbueloCoreService then
 * sets them; in quiet mode (church, clinic or 1 h silence) they wait until it ends.
 */
final class RemoteVolume {
    private RemoteVolume() {}

    static RemoteOrder.Outcome set(Context c, RemoteOrder cmd) {
        if (!cmd.target.isEmpty() || !cmd.label.isEmpty()) {
            return RemoteOrder.Outcome.rejected(VolumeLevels.INVALID_PREFIX + "esta orden no lleva app ni texto.");
        }
        VolumeLevels.Parsed parsed = VolumeLevels.parse(cmd.args);
        if (parsed.levels == null) return RemoteOrder.Outcome.rejected(parsed.error);

        RemoteStore.setVolumeLevels(c, parsed.levels);
        AbueloCoreService.enforceSafeState(c, "remote_volume");
        // The flag is still set when quiet mode is on (or the phone has no audio service right now).
        return RemoteOrder.Outcome.done(VolumeLevels.resultSentence(parsed.levels,
                RemoteStore.volumeApplyPending(c), AbueloStore.isTemporaryQuietActive(c)));
    }
}
