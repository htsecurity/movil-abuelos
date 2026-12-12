package org.abueloos.familia;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Her agenda in the family app (docs/AGENDA.md §4), owned by FamilyStore: the cloud's version of
 * each event, the changes made here and not confirmed yet, the changes the cloud would not take,
 * and what her phone wrote back (acks and refusals).
 *
 * Every change is signed here with her pairing code and sent by FamilyStore's refresh, before it
 * reads anything: a new event is an upsert, a change is a PATCH of the changed fields with
 * updated_at=eq.<the version it was made on>, a deletion is the same PATCH with active=false. Zero
 * rows back means the cloud row changed first: the change is held, never sent over it; saved
 * again, only the columns changed here go on top of what the cloud has. A deletion is signed too
 * («agenda-delete-v1», docs/AGENDA.md §3) and sent as {active:false, sig, signed_at}. Offline, changes wait
 * here (persisted in FamilyStore's snapshot) and go with the next refresh.
 *
 * Trust (docs/AGENDA.md §4.3): anyone with the app's public key can write a row, so a cloud row is
 * the family's only when it verifies with the pairing code (or is exactly the last version verified
 * here, signed before a new pairing). Any other row is never signed here: it can be deleted, or
 * saved again from the last verified version (or an empty form), sending every column.
 *
 * Threading: like FamilyStore, every instance method runs on the main thread; the static
 * *Blocking methods run on FamilyStore's network thread and only see immutable copies.
 */
final class AgendaStore {
    static final String T_EVENTS = "elder_events";
    private static final String T_ACKS = "elder_event_acks";
    private static final String T_REFUSALS = "elder_event_refusals";
    private static final String EVENT_COLUMNS = "id,elder_id,title,place,event_date,event_time,repeat,"
            + "remind_day_before,remind_same_day,lead_minutes,sig,signed_at,active,schedule_changed_at,updated_at";
    /** A create sent again (its answer was lost) must never overwrite a newer version: ON CONFLICT DO NOTHING. */
    private static final String CREATE_PREFER = "resolution=ignore-duplicates,return=representation";
    private static final String PATCH_PREFER = "return=representation";

    static final int CREATE = 0;
    static final int PATCH = 1;
    static final int DELETE = 2;

    static final int HELD_CONFLICT = 0;
    static final int HELD_REFUSED = 1;

    /** The cloud's version of one event: what was last read from it or written to it. */
    static final class Cloud {
        final AgendaRules.Row row;
        /** updated_at exactly as PostgREST wrote it (microseconds and all): the PATCH filter. */
        final String updatedAt;
        /** schedule_changed_at in epoch ms: notices before it are never given. */
        final long scheduleChangedMs;

        Cloud(AgendaRules.Row row, String updatedAt, long scheduleChangedMs) {
            this.row = row;
            this.updatedAt = updatedAt == null ? "" : updatedAt;
            this.scheduleChangedMs = scheduleChangedMs;
        }
    }

    /** A change made here that the cloud has not confirmed yet. */
    static final class Edit {
        final int kind;
        /** The signed row to send (for DELETE: the row deleted, with the deletion's sig and signed_at). */
        final AgendaRules.Row row;
        /** The cloud version it was made on; null for CREATE. */
        final Cloud base;
        final int seq;
        /** The family was already told it is waiting (no second toast on every refresh). */
        final boolean reported;
        /** Every signed column is sent (the cloud row was not the family's: nothing of it may stay). */
        final boolean full;

        Edit(int kind, AgendaRules.Row row, Cloud base, int seq, boolean reported, boolean full) {
            this.kind = kind;
            this.row = row;
            this.base = base;
            this.seq = seq;
            this.reported = reported;
            this.full = full;
        }
    }

    /** A change the cloud did not take: another relative was first (CONFLICT), or it was refused. */
    static final class Held {
        final int kind;
        final AgendaRules.Row row;
        final String why;
        /** CONFLICT: the cloud version the change was made on (what I changed is measured from it). */
        final Cloud base;

        /**
         * row is kept without its signed_at: a change the cloud refused or that met a conflict did not
         * land, and its signed_at (a clock ahead, 22023) must never set the time of the next save.
         */
        Held(int kind, AgendaRules.Row row, String why, Cloud base) {
            this.kind = kind;
            this.row = row.withoutSignedAt();
            this.why = why == null ? "" : why;
            this.base = base;
        }
    }

    /** One row of the Agenda tab. */
    static final class Item {
        final AgendaRules.Row row;
        final LocalDate occ;
        final int section;
        final AgendaRules.Pill pill;
        /** Tapping opens the change held here (conflict or refused), not the cloud version. */
        final boolean held;
        /** A listed tombstone (F2): AgendaRules.TOMB_*, else TOMB_HIDDEN for an active row. */
        final int tomb;
        /** «Para revisar»: the date line it shows (F7), "" elsewhere. */
        final String dateLine;

        Item(AgendaRules.Row row, LocalDate occ, int section, AgendaRules.Pill pill, boolean held) {
            this(row, occ, section, pill, held, AgendaRules.TOMB_HIDDEN, "");
        }

        Item(AgendaRules.Row row, LocalDate occ, int section, AgendaRules.Pill pill, boolean held, int tomb,
             String dateLine) {
            this.row = row;
            this.occ = occ;
            this.section = section;
            this.pill = pill;
            this.held = held;
            this.tomb = tomb;
            this.dateLine = dateLine == null ? "" : dateLine;
        }
    }

    // ---- requests and answers handed between the threads (immutable) ----

    static final class Req {
        final String id;
        final int seq;
        final int kind;
        final String title;
        final String method;
        final String path;
        final String body;
        final String prefer;

        /** The sig sent (a deletion's: the landed test, F4). */
        final String sig;

        Req(Edit e, String method, String path, String body, String prefer) {
            this.sig = e.row.sig;
            this.id = e.row.id;
            this.seq = e.seq;
            this.kind = e.kind;
            this.title = e.row.title;
            this.method = method;
            this.path = path;
            this.body = body;
            this.prefer = prefer;
        }
    }

    static final class Sent {
        final Req req;
        final CloudClient.Response response;

        Sent(Req req, CloudClient.Response response) {
            this.req = req;
            this.response = response;
        }
    }

    /** Per grandparent (F1): active rows, refusals and (paired here only) tombstones; acks for all. */
    static final class Fetched {
        final Map<String, CloudClient.Response> events = new LinkedHashMap<>();
        final Map<String, CloudClient.Response> refusals = new LinkedHashMap<>();
        final Map<String, CloudClient.Response> tombs = new LinkedHashMap<>();
        CloudClient.Response acks;

        /** Every active GET answered (the tab shows an error otherwise). */
        boolean eventsOk() {
            if (events.isEmpty()) return false;
            for (CloudClient.Response r : events.values()) if (r == null || !r.ok()) return false;
            return true;
        }

        CloudClient.Response firstEvents() {
            for (CloudClient.Response r : events.values()) if (r == null || !r.ok()) return r;
            return events.isEmpty() ? null : events.values().iterator().next();
        }
    }

    /** F1: 014 keeps at most 300 active rows per elder; one more back means the answer is incomplete. */
    static final int ACTIVE_LIMIT = AgendaRules.MAX_ACTIVE + 1;
    /** F1: refusals and tombstones per elder fit in 900; this many back is treated as incomplete. */
    static final int READ_LIMIT = 1000;

    private final FamilyStore store;
    private final Context app;
    private final Map<String, Cloud> cloud = new LinkedHashMap<>();
    private final Map<String, Edit> pending = new LinkedHashMap<>();
    private final Map<String, Held> held = new LinkedHashMap<>();
    /** "eventId|yyyy-MM-dd" → what her phone did; elder id kept for the merge. */
    private final Map<String, AgendaRules.Ack> acks = new HashMap<>();
    private final Map<String, String> ackElder = new HashMap<>();
    /** eventId → {sig, reason, elder id}. */
    private final Map<String, String[]> refusals = new HashMap<>();
    /** eventId → the newest version this app saw verify with her pairing code (§4.3). */
    private final Map<String, AgendaRules.Row> verified = new HashMap<>();
    /** eventId → the newest deletion this app saw verify (F5): one record per id, here or in verified. */
    private final Map<String, AgendaRules.Row> deletions = new HashMap<>();
    /** eventId → its tombstone as last read (F1), for the grandparents paired here. */
    private final Map<String, Cloud> tombs = new LinkedHashMap<>();
    /** Grandparents whose last read came back incomplete (F1): nothing is decided from an absence. */
    private final Set<String> incomplete = new HashSet<>();
    /** N-10: HMAC checks are cached per (code, signed text, sig): the tab redraws often. */
    private final Map<String, Boolean> verifyCache = new HashMap<>();
    private static final int VERIFY_CACHE_MAX = 4000;
    /** The data cloud this agenda belongs to ("" = not known yet): another one clears it. */
    private String cloudUrl = "";
    private boolean missingMigration;
    private String loadError = "";
    private int seq;

    AgendaStore(FamilyStore store, Context app) {
        this.store = store;
        this.app = app;
    }

    // ==========================================================================================
    // Reading

    boolean missingMigration() {
        return missingMigration;
    }

    /** Spanish reason the agenda could not be read last time ("" when it was). */
    String loadError() {
        return loadError;
    }

    /**
     * The rows of one grandparent's tab, sorted by day (all-day first), then time and title. A row
     * whose date is past or unreadable goes to «Para revisar» unless this app trusts it (F7), and so
     * does every listed tombstone (F2); a row it trusts and whose date is past stays hidden.
     */
    List<Item> itemsFor(Models.Elder e, long nowMs) {
        String phoneZone = phoneZoneText(e.id);
        ZoneId zone = AgendaRules.zoneOr(phoneZone, ZoneId.systemDefault());
        boolean zoneKnown = !phoneZone.isEmpty() && zone.getId().equals(phoneZone);
        LocalDate today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        long phoneSeen = e.telemetryIsSample ? 0 : e.telemetryUpdatedAt;
        List<Item> out = new ArrayList<>();
        for (String id : idsOf(e.id)) {
            Edit edit = pending.get(id);
            if (edit != null && edit.kind == DELETE) continue;
            Held h = held.get(id);
            Cloud c = cloud.get(id);
            AgendaRules.Row row = edit != null ? edit.row : c != null ? c.row : h != null ? h.row : null;
            if (row == null) {
                Item t = tombItem(id, today);
                if (t != null) out.add(t);
                continue;
            }
            AgendaRules.Sched s = row.sched();
            LocalDate occ = s == null ? null : AgendaRules.shownOccurrence(s, today);
            int section = occ == null ? -1 : AgendaRules.section(occ, today);
            int trust = c == null ? AgendaRules.TRUST_UNKNOWN : trustOf(c);
            boolean refused = c != null && AgendaRules.refusalCounts(refusals.get(id), c.row.sig);
            int listing = edit != null || h != null ? (section >= 0 ? AgendaRules.LIST_NORMAL : AgendaRules.LIST_REVIEW)
                    : AgendaRules.listing(trust, refused, section);
            if (listing == AgendaRules.LIST_HIDDEN) continue;
            boolean review = listing == AgendaRules.LIST_REVIEW;
            AgendaRules.Pill pill;
            if (edit != null) {
                pill = new AgendaRules.Pill(AgendaRules.PENDING_TEXT, AgendaRules.TONE_MUTED);
            } else if (h != null && h.kind == HELD_CONFLICT) {
                pill = new AgendaRules.Pill(AgendaRules.CONFLICT_TEXT, AgendaRules.TONE_WARN);
            } else if (h != null) {
                pill = new AgendaRules.Pill((c != null ? "No se guardó tu cambio: " : "No se guardó: ") + h.why,
                        AgendaRules.TONE_BAD);
            } else {
                pill = AgendaRules.trustPill(trust, refusals.get(id), row.sig);
                if (pill == null && s != null) {
                    pill = AgendaRules.status(s, occ, acks.get(id + "|" + occ), nowMs, zone, zoneKnown, phoneSeen,
                            c == null ? 0 : c.scheduleChangedMs);
                }
                if (pill == null) pill = new AgendaRules.Pill(AgendaRules.TAMPERED_TEXT, AgendaRules.TONE_BAD);
            }
            out.add(new Item(row, occ == null ? today : occ, review ? AgendaRules.SEC_REVIEW : section, pill, h != null,
                    AgendaRules.TOMB_HIDDEN, review ? AgendaRules.cloudDate(row, today) : ""));
        }
        if (incomplete.contains(e.id)) {
            AgendaRules.Row note = new AgendaRules.Row("", e.id, AgendaRules.INCOMPLETE_TEXT, "", today.toString(), "",
                    AgendaRules.REPEAT_NONE, false, false, AgendaRules.DEFAULT_LEAD, "", 0);
            out.add(new Item(note, LocalDate.MIN, AgendaRules.SEC_REVIEW,
                    new AgendaRules.Pill(AgendaRules.INCOMPLETE_TEXT, AgendaRules.TONE_WARN), false));
        }
        Collections.sort(out, (a, b) -> {
            int c = a.occ.compareTo(b.occ);
            if (c == 0) c = a.row.time.compareTo(b.row.time);
            if (c == 0) c = a.row.title.compareToIgnoreCase(b.row.title);
            return c != 0 ? c : a.row.id.compareTo(b.row.id);
        });
        return out;
    }

    /** A tombstone of this grandparent as «Para revisar» lists it (F2), or null when it is not listed. */
    private Item tombItem(String id, LocalDate today) {
        Cloud t = tombs.get(id);
        if (t == null) return null;
        int state = tombState(id);
        if (!AgendaRules.tombListed(state)) return null;
        AgendaRules.Row last = verified.get(id);
        String line = last != null ? AgendaRules.lastKnown(last, today) : AgendaRules.cloudSaid(t.row, today);
        AgendaRules.Row shown = last != null ? last : t.row;
        return new Item(shown, today, AgendaRules.SEC_REVIEW, AgendaRules.tombPill(state), false, state, line);
    }

    /** F2 for the tombstone read for this id (TOMB_HIDDEN when none). */
    int tombState(String id) {
        Cloud t = tombs.get(id);
        if (t == null) return AgendaRules.TOMB_HIDDEN;
        String code = RemotePairing.code(app, t.row.elderId);
        if (code == null || RemoteSigning.normalizeCode(code) == null) return AgendaRules.TOMB_HIDDEN;
        return AgendaRules.tombstoneState(t.row, deletionVerifiesCached(t.row, code), verified.get(id),
                deletions.containsKey(id), refusals.get(id));
    }

    /** Her phone's 'deletion' refusal names the very sig of this tombstone (the sheet's wording, B-3). */
    boolean tombRefusedHere(String id) {
        Cloud t = tombs.get(id);
        String[] r = refusals.get(id);
        return t != null && AgendaRules.refusalCounts(r, t.row.sig) && "deletion".equals(r[1]);
    }

    /** The tombstone row as the cloud has it (for showing only), or null. */
    AgendaRules.Row tombRow(String id) {
        Cloud t = tombs.get(id);
        return t == null ? null : t.row;
    }

    /**
     * The row an editor opens for this event: the change held here, else the one waiting, else the
     * cloud's. A cloud row no relative signed is never the start of an edit: the last version
     * verified here is, or an empty form for that event (§4.3). A row that verifies here (OLDER, or
     * CAME_BACK after a deletion this app saw) is a genuine version and opens as it is, as on iOS.
     */
    AgendaRules.Row editableRow(String id) {
        Held h = held.get(id);
        if (h != null) return h.row;
        Edit e = pending.get(id);
        if (e != null && e.kind != DELETE) return e.row;
        Cloud c = cloud.get(id);
        if (c == null) return null;
        int trust = trustOf(c);
        if (trust != AgendaRules.TRUST_TAMPERED) return c.row;
        AgendaRules.Row last = verified.get(id);
        if (last != null) return last;
        return new AgendaRules.Row(c.row.id, c.row.elderId, "", "", LocalDate.now().toString(), "10:00",
                AgendaRules.REPEAT_NONE, true, true, AgendaRules.DEFAULT_LEAD, "", 0);
    }

    /**
     * This app verified a version of this event once: there is one to put back. Only this app's memory
     * (lost on a reinstall, never shared with other relatives), so never «nobody of the family saved it».
     */
    boolean hasFamilyVersion(String id) {
        return verified.containsKey(id);
    }

    /** The last active version this app verified (null when none). */
    AgendaRules.Row lastVerified(String id) {
        return verified.get(id);
    }

    /** The row as the cloud has it now, whoever wrote it (null when not downloaded): for showing only. */
    AgendaRules.Row cloudRow(String id) {
        Cloud c = cloud.get(id);
        return c == null ? null : c.row;
    }

    /** Her phone refused, for its signature, a row of this elder that this app verifies (AgendaRules.oldCodeHint). */
    boolean oldCodeHere(String elderId) {
        for (Cloud c : cloud.values()) {
            if (c.row.elderId.equals(elderId) && AgendaRules.oldCodeHint(trustOf(c), refusals.get(c.row.id), c.row.sig)) {
                return true;
            }
        }
        return false;
    }

    /** How far the cloud's version of this event is the family's (AgendaRules.TRUST_*). */
    int trust(String id) {
        Cloud c = cloud.get(id);
        return c == null ? AgendaRules.TRUST_UNKNOWN : trustOf(c);
    }

    private int trustOf(Cloud c) {
        String code = RemotePairing.code(app, c.row.elderId);
        if (code == null) return AgendaRules.TRUST_UNKNOWN;
        boolean ver = verifiesCached(c.row, code);
        AgendaRules.Row last = verified.get(c.row.id);
        AgendaRules.Row del = deletions.get(c.row.id);
        if (ver) {
            if (del != null && del.signedAt > c.row.signedAt) return AgendaRules.TRUST_CAME_BACK;
            if (last != null && last.signedAt > c.row.signedAt) return AgendaRules.TRUST_OLDER;
            return AgendaRules.TRUST_OK;
        }
        return AgendaRules.identical(c.row, last) ? AgendaRules.TRUST_OLD_CODE : AgendaRules.TRUST_TAMPERED;
    }

    /** AgendaRules.verifies, cached (N-10): the same answer for the same code, signed text and sig. */
    private boolean verifiesCached(AgendaRules.Row r, String code) {
        String k = code + "\u0000" + r.canonical() + "\u0000" + r.sig;
        Boolean v = verifyCache.get(k);
        if (v != null) return v;
        if (verifyCache.size() >= VERIFY_CACHE_MAX) verifyCache.clear();
        boolean ok = AgendaRules.verifies(r, code);
        verifyCache.put(k, ok);
        return ok;
    }

    /**
     * AgendaRules.verifiesDeletion, cached like verifiesCached (review L2): every refresh and every redraw
     * checks each tombstone, and the key can make 600 of them per grandparent.
     */
    private boolean deletionVerifiesCached(AgendaRules.Row tomb, String code) {
        if (code == null) return false;
        String k = code + "\u0000" + AgendaRules.deletionCanonical(tomb.elderId, tomb.id, tomb.signedAt) + "\u0000"
                + tomb.sig;
        Boolean v = verifyCache.get(k);
        if (v != null) return v;
        if (verifyCache.size() >= VERIFY_CACHE_MAX) verifyCache.clear();
        boolean ok = AgendaRules.verifiesDeletion(code, tomb.elderId, tomb.id, tomb.signedAt, tomb.sig);
        verifyCache.put(k, ok);
        return ok;
    }

    /** The last record verified here: an active version or a deletion (F5), null when none. */
    private AgendaRules.Row record(String id) {
        AgendaRules.Row d = deletions.get(id);
        return d != null ? d : verified.get(id);
    }

    /** The cloud row this app may build on: the cloud's if it verifies (or this app cannot check), else the last verified one (or null). */
    private AgendaRules.Row trustedRow(Cloud c) {
        if (c == null) return null;
        return trustOf(c) == AgendaRules.TRUST_TAMPERED ? verified.get(c.row.id) : c.row;
    }

    /** A held conflict: the cloud's version now (the family's, or the last verified one), for the editor's card. */
    AgendaRules.Row heldTheirs(String id) {
        Held h = held.get(id);
        return h == null || h.kind != HELD_CONFLICT ? null : trustedRow(cloud.get(id));
    }

    /** A held conflict: the columns both relatives changed (mine wins there when saved). */
    List<String> heldChangedByBoth(String id) {
        Held h = held.get(id);
        AgendaRules.Row theirs = heldTheirs(id);
        if (h == null || h.base == null || theirs == null) return Collections.emptyList();
        return AgendaRules.changedByBoth(h.base.row, h.row, theirs);
    }

    /** A change of this event is held here (conflict or refused). */
    boolean isHeld(String id) {
        return held.containsKey(id);
    }

    /** Events that count against the cloud's cap of 300 for this grandparent. */
    int activeCount(String elderId) {
        int n = 0;
        for (String id : idsOf(elderId)) {
            Edit e = pending.get(id);
            if (e != null) {
                if (e.kind != DELETE) n++;
            } else if (cloud.containsKey(id)) {
                n++;
            }
        }
        return n;
    }

    private Set<String> idsOf(String elderId) {
        Set<String> ids = new LinkedHashSet<>();
        for (Cloud c : cloud.values()) if (c.row.elderId.equals(elderId)) ids.add(c.row.id);
        for (Edit e : pending.values()) if (e.row.elderId.equals(elderId)) ids.add(e.row.id);
        for (Held h : held.values()) if (h.row.elderId.equals(elderId)) ids.add(h.row.id);
        for (Cloud t : tombs.values()) if (t.row.elderId.equals(elderId)) ids.add(t.row.id);
        return ids;
    }

    /** Her phone's zone from its latest ack ("" when no ack carried one). */
    private String phoneZoneText(String elderId) {
        long best = -1;
        String zone = "";
        for (Map.Entry<String, AgendaRules.Ack> en : acks.entrySet()) {
            AgendaRules.Ack a = en.getValue();
            if (a.zone.isEmpty() || !elderId.equals(ackElder.get(en.getKey()))) continue;
            long t = Math.max(a.seenAt, Math.max(a.sameDayAt, a.dayBeforeAt));
            if (t > best) {
                best = t;
                zone = a.zone;
            }
        }
        return zone;
    }

    // ==========================================================================================
    // Changes made here

    /**
     * Signs draft with her pairing code and queues it; FamilyStore's refresh sends it at once (or
     * when the network is back). Returns null when queued (or nothing changed), else a Spanish reason.
     */
    String save(AgendaRules.Row draft) {
        if (!store.isCloudConfigured()) return "Conecta la nube para apuntar cosas en su agenda.";
        String code = RemotePairing.code(app, draft.elderId);
        if (code == null) return "Falta vincular su móvil con esta app.";
        String id = draft.id;
        Edit e = pending.get(id);
        Held h = held.get(id);
        Cloud c = cloud.get(id);
        AgendaRules.Row content = draft;
        if (h != null && h.kind == HELD_CONFLICT && h.base != null && c != null) {
            // Another relative was first: only what I changed goes on top of their version.
            AgendaRules.Row theirs = trustedRow(c);
            if (theirs != null) content = AgendaRules.mergeOnto(h.base.row, draft, theirs);
        }
        // signed_at must pass the cloud's, even when the cloud row is not the family's (014 refuses lower);
        // a change held here (refused or in conflict) never counts: it did not land.
        long signedAt = AgendaRules.signedAtForSave(System.currentTimeMillis(), c == null ? null : c.row,
                e == null ? null : e.row, record(id));
        AgendaRules.Row signed = content.signed(code, signedAt);
        if (signed == null) return "Falta vincular su móvil con esta app.";
        Cloud base = e != null && e.base != null ? e.base : c;
        held.remove(id);
        if (base != null) {
            // The cloud row may not be the family's: then every column goes, nothing of it stays.
            boolean full = (e != null && e.full) || trustOf(base) != AgendaRules.TRUST_OK
                    || (c != null && trustOf(c) != AgendaRules.TRUST_OK);
            boolean refused = AgendaRules.refusalCounts(refusals.get(id), base.row.sig);
            if (!full && !AgendaRules.needsSend(base.row, signed, code, refused)) {
                pending.remove(id); // edited back to what the cloud has, still valid: nothing to send
            } else {
                pending.put(id, new Edit(PATCH, signed, base, ++seq, false, full));
            }
        } else {
            pending.put(id, new Edit(CREATE, signed, null, ++seq, false, false));
        }
        store.agendaEdited();
        return null;
    }

    /**
     * Deletes the event in the cloud: a signed deletion (F4) sent as {active:false, sig, signed_at}
     * with the same updated_at check; on a listed tombstone it is the same PATCH, signed again (G9).
     * Returns null when queued, else a Spanish reason (not paired here: a deletion must be signed, F9).
     */
    String delete(String id) {
        Edit e = pending.get(id);
        Cloud c = cloud.get(id);
        Cloud t = tombs.get(id);
        Cloud base = e != null && e.base != null ? e.base : c != null ? c : t;
        if (base == null) {
            held.remove(id);
            if (pending.remove(id) != null) store.agendaEdited(); // never reached the cloud
            return null;
        }
        String code = RemotePairing.code(app, base.row.elderId);
        if (code == null) return "Falta vincular su móvil con esta app.";
        AgendaRules.Row now = c != null ? c.row : t != null ? t.row : null;
        long at = AgendaRules.signedAtForSave(System.currentTimeMillis(), now, e == null ? null : e.row, record(id));
        String sig = AgendaRules.signDeletion(code, base.row.elderId, id, at);
        if (sig == null) return "Falta vincular su móvil con esta app.";
        AgendaRules.Row r = base.row;
        AgendaRules.Row signed = new AgendaRules.Row(r.id, r.elderId, r.title, r.place, r.date, r.time, r.repeat,
                r.dayBefore, r.sameDay, r.lead, sig, at);
        held.remove(id);
        pending.put(id, new Edit(DELETE, signed, base, ++seq, false, false));
        store.agendaEdited();
        return null;
    }

    /** «Descartar mi cambio»: forgets the change held here; the cloud's version stays. */
    void discardHeld(String id) {
        if (held.remove(id) != null) store.agendaEdited();
    }

    // ==========================================================================================
    // Sending (FamilyStore.refresh)

    /** Main thread: the requests for every change waiting, in the order they were made. */
    List<Req> prepare() {
        List<Req> out = new ArrayList<>();
        for (Iterator<Edit> it = pending.values().iterator(); it.hasNext(); ) {
            Edit e = it.next();
            try {
                if (e.kind == CREATE) {
                    out.add(new Req(e, "POST", T_EVENTS + "?on_conflict=id", payload(e.row).toString(), CREATE_PREFER));
                } else if (e.kind == DELETE) {
                    JSONObject body = new JSONObject().put("active", false).put("sig", e.row.sig)
                            .put("signed_at", e.row.signedAt);
                    out.add(new Req(e, "PATCH", AgendaRules.conditionalPath(e.row.id, e.base.updatedAt),
                            body.toString(), PATCH_PREFER));
                } else {
                    JSONObject body = patchBody(e.base.row, e.row, e.full);
                    if (body == null) {
                        it.remove(); // nothing left to change
                        continue;
                    }
                    out.add(new Req(e, "PATCH", AgendaRules.conditionalPath(e.row.id, e.base.updatedAt),
                            body.toString(), PATCH_PREFER));
                }
            } catch (JSONException ex) {
                it.remove(); // cannot happen with these value types; never loop on it
            }
        }
        return out;
    }

    /** Network thread: sends the changes one after another. */
    static List<Sent> sendBlocking(String url, String key, List<Req> reqs) {
        List<Sent> out = new ArrayList<>();
        for (Req r : reqs) out.add(new Sent(r, CloudClient.request(url, key, r.method, r.path, r.body, r.prefer)));
        return out;
    }

    /**
     * Network thread (F1): per grandparent its active rows (no date filter, limit 301) and its
     * refusals (limit 1000), and for those paired here its tombstones (limit 1000); the acks of all
     * (idsIn = "in.(a,b)"). paired: whether this app has the grandparent's pairing code.
     */
    static Fetched fetchBlocking(String url, String key, List<String> elderIds,
                                 java.util.function.Predicate<String> paired, String idsIn, LocalDate today) {
        Fetched f = new Fetched();
        for (String id : elderIds) {
            String e = CloudClient.enc(id);
            CloudClient.Response ev = CloudClient.request(url, key, "GET", T_EVENTS + "?select=" + EVENT_COLUMNS
                    + "&elder_id=eq." + e + "&active=is.true&order=event_date.asc,id.asc&limit=" + ACTIVE_LIMIT, null, null);
            f.events.put(id, ev);
            if (isMissing(ev)) return f;
            if (!ev.ok()) continue;
            f.refusals.put(id, CloudClient.request(url, key, "GET", T_REFUSALS + "?select=event_id,elder_id,sig,reason,"
                    + "refused_at&elder_id=eq." + e + "&order=refused_at.desc&limit=" + READ_LIMIT, null, null));
            if (paired.test(id)) {
                f.tombs.put(id, CloudClient.request(url, key, "GET", T_EVENTS + "?select=" + EVENT_COLUMNS
                        + "&elder_id=eq." + e + "&active=is.false&order=updated_at.desc,id.asc&limit=" + READ_LIMIT,
                        null, null));
            }
        }
        if (!f.eventsOk()) return f;
        f.acks = CloudClient.request(url, key, "GET", T_ACKS + "?select=event_id,elder_id,occurrence_date,day_before_at,"
                + "same_day_at,spoken_at,seen_at,phone_zone&elder_id=" + idsIn + "&occurrence_date=gte."
                + AgendaRules.daysBefore(today, AgendaRules.PAST_DAYS + 1), null, null);
        return f;
    }

    // ==========================================================================================
    // Answers (main thread)

    /**
     * Applies what the refresh sent and read. sent may be empty, fetched null (the grandparents
     * could not be read). cloudIds: the grandparents the cloud listed (empty when unknown).
     */
    void apply(List<Sent> sent, Fetched fetched, Set<String> cloudIds) {
        List<String[]> deleteConflicts = new ArrayList<>();
        Map<String, Integer> echoes = new HashMap<>();
        if (sent != null) for (Sent s : sent) applySent(s, deleteConflicts, echoes);
        Set<String> settled = fetched == null ? Collections.<String>emptySet() : mergeFetched(fetched, cloudIds);
        for (Map.Entry<String, Integer> en : echoes.entrySet()) settleEcho(en.getKey(), en.getValue(), settled);
        // F8: a change held against an event this refresh shows inactive, or with no row at all.
        for (Iterator<Map.Entry<String, Held>> it = held.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Held> en = it.next();
            Held h = en.getValue();
            if (h.kind != HELD_CONFLICT || cloud.containsKey(en.getKey())) continue;
            String gone = goneText(en.getKey(), h.row, settled);
            if (gone == null) continue;
            it.remove();
            store.showToast(gone, FamilyStore.TOAST_WARNING);
        }
        for (String[] dc : deleteConflicts) {
            Cloud t = tombs.get(dc[0]);
            if (t != null && t.row.sig.equals(dc[2])) {
                // N-3: the tombstone carries the very deletion this app sent: it landed.
                noteDeletion(t.row);
                store.showToast("«" + dc[1] + "» borrada en la nube.", FamilyStore.TOAST_SUCCESS);
            } else if (cloud.containsKey(dc[0]) || t != null) {
                store.showToast("«" + dc[1] + "» cambió en la nube antes de que llegara tu borrado. Mírala y bórrala"
                        + " otra vez si quieres.", FamilyStore.TOAST_WARNING);
            }
        }
    }

    /**
     * F8: why a change of this event cannot be saved any more, or null while it is not known: this
     * refresh's tombstone read found it inactive, or the active and tombstone reads (both complete)
     * show no row at all. settled: the grandparents whose reads came back complete.
     */
    private String goneText(String id, AgendaRules.Row row, Set<String> settled) {
        if (!settled.contains(row.elderId)) return null;
        if (tombs.containsKey(id)) {
            return "«" + row.title + "» ya no está activa en la nube. Tu cambio no se guardó: mírala en la lista.";
        }
        return "«" + row.title + "» ya no está en la nube. Tu cambio no se guardó.";
    }

    /**
     * A create answered with no row: the id was already there. It is this very change only if the
     * cloud's version has its signature (it landed before and the answer was lost). Otherwise the
     * change is held for a person to look at, never dropped; an id with no active row drops it with a
     * warning once the reads show why (F8). Without a fresh read it is sent again later.
     */
    private void settleEcho(String id, int seq, Set<String> settled) {
        Edit e = pending.get(id);
        if (e == null || e.seq != seq) return;
        Cloud c = cloud.get(id);
        if (c == null) {
            String gone = goneText(id, e.row, settled);
            if (gone != null) {
                pending.remove(id);
                store.showToast(gone, FamilyStore.TOAST_WARNING);
            }
            return;
        }
        pending.remove(id);
        if (c.row.sig.equals(e.row.sig)) {
            store.showToast((e.reported ? "Se subió «" : "Guardado «") + e.row.title + "».", FamilyStore.TOAST_SUCCESS);
            return;
        }
        held.put(id, new Held(HELD_CONFLICT, e.row, "", null));
        store.showToast("«" + e.row.title + "» ya estaba en la nube con otra versión. Tu cambio no se ha mandado: "
                + "mira cómo está y decide.", FamilyStore.TOAST_WARNING);
    }

    private void applySent(Sent s, List<String[]> deleteConflicts, Map<String, Integer> echoes) {
        Req q = s.req;
        CloudClient.Response r = s.response;
        String code = errorCode(r);
        int verdict = AgendaRules.classify(r.error == null, r.status, code);
        Models.Outcome outcome = verdict == AgendaRules.SENT ? Models.Outcome.OK
                : verdict == AgendaRules.REFUSED ? Models.Outcome.refused(AgendaRules.refusedWhy(r.status, code, errorField(r, "message"),
                        q.kind == DELETE))
                : Models.Outcome.failed(verdict == AgendaRules.MISSING ? "falta la migración 014 en la nube."
                : r.error != null ? r.error : "HTTP " + r.status + ".");
        Edit now = pending.get(q.id);
        boolean same = now != null && now.seq == q.seq;
        if (!outcome.isFailed()) {
            JSONArray rows = r.rows();
            if (q.kind != CREATE && rows.length() == 0) {
                conflict(q, now, same, deleteConflicts);
                return;
            }
            if (rows.length() == 0) {
                // A create with no row back: the id was already there and nothing was overwritten.
                // Settled after the read below (settleEcho).
                if (same) echoes.put(q.id, q.seq);
                return;
            }
            JSONObject first = CloudClient.Response.row(rows, 0);
            Cloud landed = cloudOf(first);
            boolean active = first.optBoolean("active", true);
            if (q.kind == DELETE) {
                // N2: landed only when exactly one row came back, inactive, with the sig sent; any other
                // answer (a no-op on a tombstone someone else signed) goes to the conflict path.
                if (landed == null || !AgendaRules.deleteLanded(rows.length(), active, landed.row.sig, q.sig)) {
                    conflict(q, now, same, deleteConflicts);
                    return;
                }
                cloud.remove(q.id);
                tombs.put(q.id, landed);
                noteDeletion(landed.row);
                if (same) pending.remove(q.id);
                store.showToast("«" + q.title + "» borrada en la nube.", FamilyStore.TOAST_SUCCESS);
                return;
            }
            if (landed != null) noteVerified(landed.row);
            if (!active) {
                cloud.remove(q.id);
                if (landed != null) tombs.put(q.id, landed);
            } else if (landed != null) {
                cloud.put(q.id, landed);
            }
            if (same) {
                pending.remove(q.id);
                if (!active) {
                    store.showToast("«" + q.title + "» ya no está activa en la nube. Tu cambio no se guardó: mírala en"
                            + " la lista.", FamilyStore.TOAST_WARNING);
                } else {
                    store.showToast((now.reported ? "Se subió «" : "Guardado «") + q.title + "».",
                            FamilyStore.TOAST_SUCCESS);
                }
            } else if (now != null && landed != null && active) {
                // Changed again while this one was on its way: the newer change now starts from what landed.
                if (now.kind == DELETE) {
                    pending.put(q.id, new Edit(DELETE, now.row, landed, now.seq, now.reported, now.full));
                } else {
                    pending.put(q.id, new Edit(PATCH, now.row, landed, now.seq, now.reported, now.full));
                }
            }
            return;
        }
        if (outcome.isRefused()) {
            if (!same) return; // a newer change replaced it; that one gets its own answer
            pending.remove(q.id);
            if (q.kind != DELETE) held.put(q.id, new Held(HELD_REFUSED, now.row, outcome.why, now.base));
            store.showToast("No se pudo " + (q.kind == DELETE ? "borrar" : "guardar") + " «" + q.title + "»: " + outcome.why,
                    FamilyStore.TOAST_WARNING);
            return;
        }
        if (verdict == AgendaRules.MISSING) missingMigration = true;
        if (same && !now.reported) {
            pending.put(q.id, new Edit(now.kind, now.row, now.base, now.seq, true, now.full));
            store.showToast((q.kind == DELETE ? "Borrada «" : "Guardado «") + q.title + "» en esta app. Se mandará en cuanto"
                    + " se pueda (" + stripDot(outcome.why) + ").", FamilyStore.TOAST_INFO);
        }
    }

    /** No row (or, for a deletion, not the one sent): the cloud row changed first. */
    private void conflict(Req q, Edit now, boolean same, List<String[]> deleteConflicts) {
        if (now == null) return;
        if (!same && now.base != null && !now.base.updatedAt.equals(pathVersion(q.path))) return; // already rebased
        pending.remove(q.id);
        if (now.kind == DELETE) {
            deleteConflicts.add(new String[]{q.id, q.title, q.sig});
            return;
        }
        held.put(q.id, new Held(HELD_CONFLICT, now.row, "", now.base));
        store.showToast("«" + q.title + "» cambió en la nube antes de que llegara tu cambio. Tu cambio no se ha"
                + " guardado: mira cómo está y decide.", FamilyStore.TOAST_WARNING);
    }

    private static String pathVersion(String path) {
        int at = path.indexOf("&updated_at=eq.");
        if (at < 0) return "";
        try {
            return java.net.URLDecoder.decode(path.substring(at + "&updated_at=eq.".length()), "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return "";
        }
    }

    /**
     * Merges the reads per grandparent (F1). A grandparent whose active read failed keeps what this
     * app had; an incomplete one (301 rows, or 1000 refusals or tombstones) adds what it read and
     * drops nothing (F8). Returns the grandparents whose reads were complete, tombstones included
     * when paired here (the ones F8 may decide from an absence).
     */
    private Set<String> mergeFetched(Fetched f, Set<String> cloudIds) {
        Set<String> settled = new HashSet<>();
        CloudClient.Response firstBad = f.firstEvents();
        if (isMissing(firstBad)) {
            missingMigration = true;
            loadError = "";
            return settled;
        }
        if (!f.eventsOk()) {
            loadError = firstBad == null ? "error inesperado." : firstBad.error != null ? firstBad.error
                    : "HTTP " + firstBad.status + ".";
        } else {
            missingMigration = false;
            loadError = "";
        }
        for (Map.Entry<String, CloudClient.Response> en : f.events.entrySet()) {
            String elder = en.getKey();
            CloudClient.Response ev = en.getValue();
            if (ev == null || !ev.ok() || !cloudIds.contains(elder)) continue;
            JSONArray rows = ev.rows();
            boolean complete = rows.length() < ACTIVE_LIMIT;
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < Math.min(rows.length(), AgendaRules.MAX_ACTIVE); i++) {
                Cloud c = cloudOf(CloudClient.Response.row(rows, i));
                if (c == null || !elder.equals(c.row.elderId)) continue;
                seen.add(c.row.id);
                cloud.put(c.row.id, c);
                tombs.remove(c.row.id);
                noteVerified(c.row);
                // Held as a conflict, but the version there is my own change: its answer was lost on
                // the way (a timeout), and the PATCH sent again found a newer updated_at.
                Held h = held.get(c.row.id);
                if (h != null && h.kind == HELD_CONFLICT && h.row.sig.equals(c.row.sig)) held.remove(c.row.id);
            }
            if (complete) {
                cloud.values().removeIf(c -> elder.equals(c.row.elderId) && !seen.contains(c.row.id));
            }
            boolean refusalsComplete = mergeRefusals(elder, f.refusals.get(elder));
            boolean tombsComplete = mergeTombs(elder, f.tombs.get(elder), seen);
            // The banner: an answer that came back cut. F8's «settled»: every read complete (an unpaired
            // elder has no tombstone read, so it never settles). Two flags, so the banner never sticks.
            CloudClient.Response ref = f.refusals.get(elder);
            CloudClient.Response tomb = f.tombs.get(elder);
            boolean cut = !complete || (ref != null && ref.ok() && !refusalsComplete)
                    || (tomb != null && tomb.ok() && !tombsComplete);
            if (cut) incomplete.add(elder);
            else incomplete.remove(elder);
            if (complete && refusalsComplete && tombsComplete) settled.add(elder);
        }
        // The last verified records stay after an event leaves the download (a deleted version put
        // back, or an older one, must not count as the family's), pruned by their own dates (N7).
        Map<String, AgendaRules.Row> keep = AgendaRules.keepVerified(verified, LocalDate.now());
        verified.clear();
        verified.putAll(keep);
        Map<String, AgendaRules.Row> keepDel = AgendaRules.keepVerified(deletions, LocalDate.now());
        deletions.clear();
        deletions.putAll(keepDel);
        if (f.acks != null && f.acks.ok()) {
            acks.keySet().removeIf(k -> cloudIds.contains(ackElder.get(k)));
            ackElder.keySet().retainAll(acks.keySet());
            JSONArray a = f.acks.rows();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = CloudClient.Response.row(a, i);
                String k = FamilyStore.str(o, "event_id", "") + "|" + FamilyStore.str(o, "occurrence_date", "");
                acks.put(k, new AgendaRules.Ack(ts(o, "day_before_at"), ts(o, "same_day_at"), ts(o, "spoken_at"),
                        ts(o, "seen_at"), FamilyStore.str(o, "phone_zone", "")));
                ackElder.put(k, FamilyStore.str(o, "elder_id", ""));
            }
        }
        return settled;
    }

    /** One grandparent's refusals; returns whether the answer was complete (and read at all). */
    private boolean mergeRefusals(String elder, CloudClient.Response r) {
        if (r == null || !r.ok()) return false;
        JSONArray a = r.rows();
        boolean complete = a.length() < READ_LIMIT;
        if (complete) refusals.values().removeIf(v -> elder.equals(v[2]));
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = CloudClient.Response.row(a, i);
            if (!elder.equals(FamilyStore.str(o, "elder_id", ""))) continue;
            refusals.put(FamilyStore.str(o, "event_id", ""), new String[]{FamilyStore.str(o, "sig", ""),
                    FamilyStore.str(o, "reason", ""), elder});
        }
        return complete;
    }

    /**
     * One grandparent's tombstones (F1; not paired here: none are read, F9, and none are kept).
     * activeIds: the ids of its active download. Returns whether the answer was complete.
     */
    private boolean mergeTombs(String elder, CloudClient.Response r, Set<String> activeIds) {
        if (r == null) {
            // Not paired here: nothing read (F9), so nothing is kept, and no absence decides anything (F8).
            tombs.values().removeIf(t -> elder.equals(t.row.elderId));
            return false;
        }
        if (!r.ok()) return false;
        JSONArray a = r.rows();
        boolean complete = a.length() < READ_LIMIT;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < a.length(); i++) {
            Cloud t = cloudOf(CloudClient.Response.row(a, i));
            if (t == null || !elder.equals(t.row.elderId) || activeIds.contains(t.row.id)) continue;
            seen.add(t.row.id);
            tombs.put(t.row.id, t);
            cloud.remove(t.row.id);
            noteDeletion(t.row);
        }
        if (complete) tombs.values().removeIf(t -> elder.equals(t.row.elderId) && !seen.contains(t.row.id));
        return complete;
    }

    /**
     * F5: remembers row as the newest verified record of its event when it verifies and is newer: not
     * older than the active version kept, strictly newer than the deletion kept.
     */
    private void noteVerified(AgendaRules.Row row) {
        String code = RemotePairing.code(app, row.elderId);
        if (code == null || !verifiesCached(row, code)) return;
        AgendaRules.Row last = verified.get(row.id);
        AgendaRules.Row del = deletions.get(row.id);
        if (del != null && row.signedAt <= del.signedAt) return;
        if (last != null && row.signedAt < last.signedAt) return;
        verified.put(row.id, row);
        deletions.remove(row.id);
    }

    /** F5/N7: remembers a tombstone's deletion when it verifies here and is newer than the record kept. */
    private void noteDeletion(AgendaRules.Row tomb) {
        String code = RemotePairing.code(app, tomb.elderId);
        if (!deletionVerifiesCached(tomb, code)) return;
        AgendaRules.Row rec = record(tomb.id);
        if (rec != null && tomb.signedAt <= rec.signedAt) return;
        deletions.put(tomb.id, AgendaRules.deletionRecord(tomb, verified.get(tomb.id), LocalDate.now()));
        verified.remove(tomb.id);
    }

    private static boolean isMissing(CloudClient.Response r) {
        if (r == null || r.error != null || r.status != 404) return false;
        String c = errorCode(r);
        return "PGRST205".equals(c) || "42P01".equals(c);
    }

    /** PostgREST's error code (SQLSTATE or PGRSTxxx) from an error body, "" when none. */
    static String errorCode(CloudClient.Response r) {
        return errorField(r, "code");
    }

    /** One field of a PostgREST error body («code», «message»), "" when none. */
    static String errorField(CloudClient.Response r, String field) {
        if (r == null || r.error != null || r.body == null) return "";
        String b = r.body.trim();
        if (!b.startsWith("{")) return "";
        try {
            return FamilyStore.str(new JSONObject(b), field, "");
        } catch (JSONException e) {
            return "";
        }
    }

    private static String stripDot(String s) {
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    private static long ts(JSONObject o, String k) {
        return o.isNull(k) ? 0 : Models.parseTimestamp(o.optString(k, ""));
    }

    // ==========================================================================================
    // JSON: cloud rows, payloads and the snapshot

    /** A PostgREST row as a Cloud version; null when it is not a usable event. */
    private static Cloud cloudOf(JSONObject o) {
        String id = FamilyStore.str(o, "id", "");
        String elderId = FamilyStore.str(o, "elder_id", "");
        if (id.isEmpty() || elderId.isEmpty()) return null;
        AgendaRules.Row row = new AgendaRules.Row(id, elderId, FamilyStore.str(o, "title", ""),
                FamilyStore.str(o, "place", ""), FamilyStore.str(o, "event_date", ""), FamilyStore.str(o, "event_time", ""),
                FamilyStore.str(o, "repeat", AgendaRules.REPEAT_NONE), o.optBoolean("remind_day_before", true),
                o.optBoolean("remind_same_day", true), o.optInt("lead_minutes", AgendaRules.DEFAULT_LEAD),
                FamilyStore.str(o, "sig", ""), o.optLong("signed_at", 0));
        return new Cloud(row, FamilyStore.str(o, "updated_at", ""), ts(o, "schedule_changed_at"));
    }

    /** Every column a new event sends (docs/AGENDA.md §4): no active, nothing the database sets. */
    static JSONObject payload(AgendaRules.Row r) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", r.id);
        o.put("elder_id", r.elderId);
        o.put("title", r.title);
        o.put("place", r.place);
        o.put("event_date", r.date);
        o.put("event_time", r.allDay() ? JSONObject.NULL : r.time);
        o.put("repeat", r.repeat);
        o.put("remind_day_before", r.dayBefore);
        o.put("remind_same_day", r.sameDay);
        o.put("lead_minutes", r.lead);
        o.put("sig", r.sig);
        o.put("signed_at", r.signedAt);
        return o;
    }

    /** Every signed column a PATCH may set. */
    private static final String[] SIGNED_COLUMNS = {"title", "place", "event_date", "event_time", "repeat",
            "remind_day_before", "remind_same_day", "lead_minutes"};

    /** The changed columns (every one when all) plus the new signature; null when nothing changed. */
    static JSONObject patchBody(AgendaRules.Row base, AgendaRules.Row now, boolean all) throws JSONException {
        List<String> cols = all ? java.util.Arrays.asList(SIGNED_COLUMNS) : AgendaRules.changedColumns(base, now);
        if (cols.isEmpty() && base.sig.equals(now.sig)) return null;
        JSONObject full = payload(now);
        JSONObject o = new JSONObject();
        for (String c : cols) o.put(c, full.get(c));
        o.put("sig", now.sig);
        o.put("signed_at", now.signedAt);
        return o;
    }

    private static JSONObject rowJson(AgendaRules.Row r) throws JSONException {
        JSONObject o = payload(r);
        o.put("event_time", r.time); // "" for all day: a snapshot keeps it as text
        return o;
    }

    private static AgendaRules.Row rowFrom(JSONObject o) {
        if (o == null) return null;
        return new AgendaRules.Row(o.optString("id", ""), o.optString("elder_id", ""), o.optString("title", ""),
                o.optString("place", ""), o.optString("event_date", ""), o.optString("event_time", ""),
                o.optString("repeat", AgendaRules.REPEAT_NONE), o.optBoolean("remind_day_before", true),
                o.optBoolean("remind_same_day", true), o.optInt("lead_minutes", AgendaRules.DEFAULT_LEAD),
                o.optString("sig", ""), o.optLong("signed_at", 0));
    }

    private static JSONObject cloudJson(Cloud c) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("row", rowJson(c.row));
        o.put("updated_at", c.updatedAt);
        o.put("schedule_changed_ms", c.scheduleChangedMs);
        return o;
    }

    private static Cloud cloudFrom(JSONObject o) {
        AgendaRules.Row r = o == null ? null : rowFrom(o.optJSONObject("row"));
        if (r == null || r.id.isEmpty()) return null;
        return new Cloud(r, o.optString("updated_at", ""), o.optLong("schedule_changed_ms", 0));
    }

    /** Everything above, for FamilyStore's snapshot (and its fingerprint). */
    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        JSONArray a = new JSONArray();
        for (Cloud c : cloud.values()) a.put(cloudJson(c));
        o.put("events", a);
        a = new JSONArray();
        for (Edit e : pending.values()) {
            JSONObject x = new JSONObject();
            x.put("kind", e.kind);
            x.put("row", rowJson(e.row));
            if (e.base != null) x.put("base", cloudJson(e.base));
            x.put("seq", e.seq);
            x.put("reported", e.reported);
            x.put("full", e.full);
            a.put(x);
        }
        o.put("pending", a);
        a = new JSONArray();
        for (Held h : held.values()) {
            JSONObject x = new JSONObject();
            x.put("kind", h.kind);
            x.put("row", rowJson(h.row));
            x.put("why", h.why);
            if (h.base != null) x.put("base", cloudJson(h.base));
            a.put(x);
        }
        o.put("held", a);
        a = new JSONArray();
        for (AgendaRules.Row r : verified.values()) a.put(rowJson(r));
        o.put("verified", a);
        a = new JSONArray();
        for (AgendaRules.Row r : deletions.values()) a.put(rowJson(r));
        o.put("deletions", a);
        a = new JSONArray();
        for (Cloud t : tombs.values()) a.put(cloudJson(t));
        o.put("tombs", a);
        o.put("incomplete", new JSONArray(new ArrayList<>(incomplete)));
        o.put("cloud_url", cloudUrl);
        a = new JSONArray();
        for (Map.Entry<String, AgendaRules.Ack> en : acks.entrySet()) {
            AgendaRules.Ack k = en.getValue();
            a.put(new JSONObject().put("key", en.getKey()).put("elder_id", ackElder.get(en.getKey()))
                    .put("day_before_at", k.dayBeforeAt).put("same_day_at", k.sameDayAt).put("spoken_at", k.spokenAt)
                    .put("seen_at", k.seenAt).put("zone", k.zone));
        }
        o.put("event_acks", a);
        a = new JSONArray();
        for (Map.Entry<String, String[]> en : refusals.entrySet()) {
            String[] v = en.getValue();
            a.put(new JSONObject().put("event_id", en.getKey()).put("sig", v[0]).put("reason", v[1]).put("elder_id", v[2]));
        }
        o.put("refusals", a);
        o.put("seq", seq);
        o.put("missing", missingMigration);
        o.put("load_error", loadError);
        return o;
    }

    /** Reads what toJson wrote (null or an older snapshot without it: an empty agenda). */
    void load(JSONObject o) {
        clearState();
        if (o == null) return;
        JSONArray a = o.optJSONArray("events");
        for (int i = 0; a != null && i < a.length(); i++) {
            Cloud c = cloudFrom(a.optJSONObject(i));
            if (c != null) cloud.put(c.row.id, c);
        }
        a = o.optJSONArray("pending");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            AgendaRules.Row r = x == null ? null : rowFrom(x.optJSONObject("row"));
            if (r == null || r.id.isEmpty()) continue;
            int kind = x.optInt("kind", CREATE);
            Cloud base = cloudFrom(x.optJSONObject("base"));
            if (kind != CREATE && base == null) continue;
            pending.put(r.id, new Edit(kind, r, base, x.optInt("seq", 0), x.optBoolean("reported", false),
                    x.optBoolean("full", false)));
        }
        a = o.optJSONArray("held");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            AgendaRules.Row r = x == null ? null : rowFrom(x.optJSONObject("row"));
            if (r != null && !r.id.isEmpty()) {
                // Held drops its signed_at, also as saved by an older version of this app.
                held.put(r.id, new Held(x.optInt("kind", HELD_REFUSED), r, x.optString("why", ""),
                        cloudFrom(x.optJSONObject("base"))));
            }
        }
        a = o.optJSONArray("verified");
        for (int i = 0; a != null && i < a.length(); i++) {
            AgendaRules.Row r = rowFrom(a.optJSONObject(i));
            if (r != null && !r.id.isEmpty()) verified.put(r.id, r);
        }
        a = o.optJSONArray("deletions");
        for (int i = 0; a != null && i < a.length(); i++) {
            AgendaRules.Row r = rowFrom(a.optJSONObject(i));
            if (r != null && !r.id.isEmpty()) deletions.put(r.id, r);
        }
        a = o.optJSONArray("tombs");
        for (int i = 0; a != null && i < a.length(); i++) {
            Cloud t = cloudFrom(a.optJSONObject(i));
            if (t != null) tombs.put(t.row.id, t);
        }
        a = o.optJSONArray("incomplete");
        for (int i = 0; a != null && i < a.length(); i++) incomplete.add(a.optString(i, ""));
        cloudUrl = o.optString("cloud_url", "");
        a = o.optJSONArray("event_acks");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            String k = x.optString("key", "");
            acks.put(k, new AgendaRules.Ack(x.optLong("day_before_at", 0), x.optLong("same_day_at", 0),
                    x.optLong("spoken_at", 0), x.optLong("seen_at", 0), x.optString("zone", "")));
            ackElder.put(k, x.optString("elder_id", ""));
        }
        a = o.optJSONArray("refusals");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null) refusals.put(x.optString("event_id", ""), new String[]{x.optString("sig", ""),
                    x.optString("reason", ""), x.optString("elder_id", "")});
        }
        seq = o.optInt("seq", 0);
        for (Edit e : pending.values()) seq = Math.max(seq, e.seq);
        missingMigration = o.optBoolean("missing", false);
        loadError = o.optString("load_error", "");
    }

    /** Another cloud or the example family: nothing of the old agenda may be sent or shown. */
    void clear() {
        clearState();
    }

    /** The data cloud this agenda was read from and is sent to ("" = not known: an older snapshot). */
    String cloudUrl() {
        return cloudUrl;
    }

    void setCloudUrl(String url) {
        cloudUrl = url == null ? "" : url;
    }

    private void clearState() {
        cloud.clear();
        pending.clear();
        held.clear();
        acks.clear();
        ackElder.clear();
        refusals.clear();
        verified.clear();
        deletions.clear();
        tombs.clear();
        incomplete.clear();
        verifyCache.clear();
        cloudUrl = "";
        missingMigration = false;
        loadError = "";
    }

    /** What the screens draw from, for FamilyStore.fingerprint(). */
    String fingerprint() {
        try {
            return toJson().toString();
        } catch (JSONException e) {
            return "";
        }
    }
}
