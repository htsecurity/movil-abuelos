package org.abueloos.os;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Replays the exhaustive search of the agenda deletion design model (agenda round 4, H2: migration
 * 014's guard, the family apps A and B and her phone, docs/AGENDA.md §6) with her phone played by the
 * REAL classes: EventHold.apply decides what she holds, EventHold.requeueLost, EventHold.noLongerRefused,
 * EventHold.notesNoLongerTrue and EventRefusals.staleInCloud decide what her refusal notes do, with
 * real HMAC signatures.
 *
 * The model's symbolic tokens are rendered as real rows: a pairing-code generation is a real pairing
 * code, JUNK is a code nobody pairs with (its signatures never verify), a version's content is its
 * title, and «dated before the windows» (PASTBIT, or the per-id PAST step) is a one-off dated long
 * ago. What the real classes return is mapped back by signature. The 014 guard, the family apps and
 * the invariants P1-P6 are the model's, unchanged: a violation means the real phone class breaks
 * an invariant the design holds.
 *
 * Run: tools/event_hold_replay_selftest.sh (scenarios, every sequence up to the gate depth, and the
 * mutants of EventHold.java, each of which must be caught). REPLAY_DEPTH=8 runs the deep search once.
 */
public final class EventHoldReplaySelfTest {

    // ============================================================================================
    // Configuration

    /** 014's 300 active rows per elder, scaled down: the family's rows plus junk rows of other ids. */
    static final int CAP = 2;
    /** signed_at may be at most DAY ahead of the database clock (014: one day). */
    static final int DAY = 2;
    /** Relative B's clock runs this much ahead of the database (A's is right). */
    static final int B_AHEAD = 1;
    /** Rounds of the honest suffix that must end every event her phone holds (P3). */
    static final int HEAL_ROUNDS = 6;
    static final int G_MAX = 10;
    static final int REL_A = 0, REL_B = 1, NREL = 2;

    static int nIds = 1;
    /** Fixpoint mode: at most this many family actions and pairing-code generations (0 = no bound). */
    static int famBudget = 0;
    static int genBudget = 0;
    /**
     * Fixpoint mode drops the steps that cannot change what her phone holds or that an exhaustive
     * search already makes redundant: «offline» is the same as not syncing; forged or hidden refusals,
     * re-pairing to another elder, a date passing and an evicted phone memory are covered by the depth runs.
     */
    static boolean lean = false;
    static boolean progress = false;

    /** Deliberate mistakes; each must be caught by the invariant named in design.md §8. */
    static final Set<String> MUT = new HashSet<>();
    static final List<String> MUTANTS = Arrays.asList(
            "DROP_MISSING",     // PH5 as in round 3: missing from the active download = gone      -> P1
            "ANY_INACTIVE",     // PH7 without the signature: any inactive row deletes               -> P1
            "DOMAIN",           // D3 broken: an ACTIVE token verifies as a deletion                  -> P1
            "DEL_ANY_AGE",      // PH7 without signed_at > held                                       -> P1
            "FROZEN",           // G8/G9 as in round 3: a deleted row never changes again             -> P3
            "NO_REPUBLISH",     // PH9/PH11 missing: a vanished row stays vanished                    -> P3
            "NO_TOMB_REFUSAL",  // PH7 never tells the family it kept the event                       -> P5
            "NO_DEL_CLEAR",     // PH16 without deletion sigs                                         -> P5
            "SAMESIG_FLIP",     // G6 as in round 3: active=false with the same sig and signed_at    -> P4
            "KEEP_NOTE_ON_VANISH", // PH9 without forgetting the refusal note                        -> P5
            "CLOUD_DATE_INUSE", // B1 phone: in use judged on the cloud row, `continue` first         -> P1
            "FAMILY_DATE_FILTER", // B1/N3 family: hidden by the cloud row's own date (as today)      -> P5
            "OLDER_AS_TAMPERED", // B3: a valid older version labelled «firma que no reconoce»       -> P6
            "REASON_SIG_FOR_OLDER", // B3 phone: a floor failure reported as 'signature'             -> P6
            "FLOOR_MEM_ONLY",   // N6: the floor from the memory only, not from what she holds        -> P4
            "NO_REQUEUE",       // N4: a refusal hidden by the key is not sent again (24 h)           -> P5
            "NO_ID_BINDING",    // B2: an id freed by a purge can be taken under another elder        -> P3
            "F1_MEMORY_ONLY",   // F1/N5: tombstones read only for remembered ids, not refusal ids     -> P5
            "LIST_ALL");        // no false alarm: an aged one-off of the family's is listed          -> P6

    static boolean m(String name) {
        return MUT.contains(name);
    }

    // ============================================================================================
    // Tokens (signatures), packed in an int

    static final int ACT = 0, DEL = 1;
    static final int JUNK = 3;
    static final int NONE = -1, CLEARED = -2;
    /** Content bit: this version's own date is before her phone's in-use window (and the list's). */
    static final int PASTBIT = 32;
    static final int JUNK_CONTENT = 31, JUNK_PAST = JUNK_CONTENT | PASTBIT;

    static int tok(int dom, int key, int id, int sat, int content) {
        if (sat < 0 || sat > 63 || content < 0 || content > 63) throw new IllegalStateException("token out of range");
        return dom | key << 1 | id << 3 | sat << 4 | content << 10;
    }

    static int dom(int t) { return t & 1; }
    static int key(int t) { return (t >> 1) & 3; }
    static int tid(int t) { return (t >> 3) & 1; }
    static int sat(int t) { return (t >> 4) & 63; }
    static int cont(int t) { return (t >> 10) & 63; }
    static boolean pastContent(int c) { return (c & PASTBIT) != 0; }

    static int genuineContent(int t, boolean past) {
        if (t < 0 || t >= JUNK_CONTENT) throw new IllegalStateException("content out of range");
        return past ? t | PASTBIT : t;
    }

    static String tokText(int t) {
        if (t == NONE) return "-";
        if (t == CLEARED) return "''";
        String k = key(t) == JUNK ? "junk" : "k" + key(t);
        return (dom(t) == ACT ? "ACT" : "DEL") + "(" + k + ",E" + (tid(t) + 1) + ",t" + sat(t)
                + (dom(t) == ACT && pastContent(cont(t)) ? ",past" : "") + ")";
    }

    // Refusal reasons (RF1)
    static final int R_SIGNATURE = 0, R_OLDER = 2, R_DELETION = 3, R_DELETED = 4;

    static String reasonText(int r) {
        switch (r) {
            case R_SIGNATURE: return "signature";
            case R_OLDER: return "older";
            case R_DELETION: return "deletion";
            case R_DELETED: return "deleted";
            default: return "?";
        }
    }

    // ============================================================================================
    // State: one int[] (hashable, cheap to copy)

    static final int NOW = 0, JUNKROWS = 1, JUNKPAST = 2, PCODE = 3, PONLINE = 4, FAMACTS = 5, GENS = 6, FCODE = 7;
    static final int HDR = FCODE + NREL;
    // per id
    static final int R_PRES = 0, R_ACT = 1, R_TOK = 2, R_SAT = 3, R_CONT = 4, CREATED = 5, PAST = 6, REF_TOK = 7,
            REF_REASON = 8, H_TOK = 9, M_SAT = 10, M_DEL = 11, M_DELTOK = 12, N_TOK = 13, N_REASON = 14, N_CLEAR = 15,
            N_SENT = 16,   // only the NO_REQUEUE mutant reads it (the design re-sends while the cloud differs, N4)
            SQUAT = 17,    // only the NO_ID_BINDING mutant sets it: the id is taken under another elder
            F_MEM = 18;    // F_MEM + rel
    static final int PER_ID = F_MEM + NREL;

    static int idBase(int id) { return HDR + id * PER_ID; }
    static int gBase() { return HDR + nIds * PER_ID; }
    static int size() { return gBase() + G_MAX; }

    static final class S {
        final int[] v;
        private int hash;

        S(int[] v) { this.v = v; }

        S copy() { return new S(v.clone()); }

        int g(int id, int f) { return v[idBase(id) + f]; }
        void p(int id, int f, int x) { v[idBase(id) + f] = x; hash = 0; }
        int h(int f) { return v[f]; }
        void ph(int f, int x) { v[f] = x; hash = 0; }
        int mem(int rel, int id) { return g(id, F_MEM + rel); }
        void mem(int rel, int id, int t) { p(id, F_MEM + rel, t); }

        @Override public boolean equals(Object o) {
            return o instanceof S && Arrays.equals(v, ((S) o).v);
        }

        @Override public int hashCode() {
            if (hash == 0) hash = Arrays.hashCode(v) | 1;
            return hash;
        }
    }

    static S initial() {
        S s = new S(new int[size()]);
        Arrays.fill(s.v, 0);
        s.ph(PCODE, 0);
        s.ph(PONLINE, 1);
        s.ph(GENS, 1);
        for (int r = 0; r < NREL; r++) s.ph(FCODE + r, 0);
        for (int id = 0; id < nIds; id++) {
            for (int f : new int[]{R_TOK, REF_TOK, H_TOK, M_DELTOK, N_TOK}) s.p(id, f, NONE);
            s.p(id, M_SAT, -1);
            for (int r = 0; r < NREL; r++) s.mem(r, id, NONE);
        }
        for (int i = 0; i < G_MAX; i++) s.v[gBase() + i] = NONE;
        return s;
    }

    /** The genuine tokens the anon key has read in the table (what it can replay). */
    static void addGenuine(S s, int t) {
        int b = gBase();
        for (int i = 0; i < G_MAX; i++) if (s.v[b + i] == t) return;
        int[] g = Arrays.copyOfRange(s.v, b, b + G_MAX);
        if (g[0] != NONE) throw new IllegalStateException("G_MAX too small"); // NONE (-1) sorts first
        g[0] = t;
        Arrays.sort(g);
        System.arraycopy(g, 0, s.v, b, G_MAX);
        s.hash = 0;
    }

    static List<Integer> genuine(S s) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < G_MAX; i++) if (s.v[gBase() + i] != NONE) out.add(s.v[gBase() + i]);
        return out;
    }

    static boolean isGenuine(S s, int t) {
        return t >= 0 && key(t) != JUNK && genuine(s).contains(t);
    }

    static int activeRows(S s) {
        int n = s.h(JUNKROWS) + s.h(JUNKPAST);
        for (int id = 0; id < nIds; id++) if (s.g(id, R_PRES) == 1 && s.g(id, R_ACT) == 1) n++;
        return n;
    }

    // ============================================================================================
    // Verification (D1-D3): the phone and the family apps check the same way

    /** agenda-v1 over the row's content and signed_at, with this code generation. */
    static boolean verifyAct(S s, int id, int k) {
        int t = s.g(id, R_TOK);
        return s.g(id, R_PRES) == 1 && s.g(id, R_ACT) == 1 && t >= 0 && key(t) != JUNK && key(t) == k
                && dom(t) == ACT && tid(t) == id && sat(t) == s.g(id, R_SAT) && cont(t) == s.g(id, R_CONT);
    }

    /** agenda-delete-v1 over (elder, id, signed_at) only: a tombstone's content is not signed (D4). */
    static boolean verifyDel(S s, int id, int k, boolean phone) {
        int t = s.g(id, R_TOK);
        boolean domainOk = dom(t) == DEL || (phone && m("DOMAIN"));
        return s.g(id, R_PRES) == 1 && s.g(id, R_ACT) == 0 && t >= 0 && key(t) != JUNK && key(t) == k
                && domainOk && tid(t) == id && sat(t) == s.g(id, R_SAT);
    }

    // ============================================================================================
    // 014: insert and update of elder_events by the anon key (G1-G9, G10)

    static final int OK = 0, IGNORED = 1, REJECTED = 2, NOROW = 3;

    /** POST ?on_conflict=id with resolution=ignore-duplicates (the family's create, the phone's re-publish). */
    static int insert(S s, int id, int t, int sat, int content) {
        if (s.g(id, R_PRES) == 1) return IGNORED;                 // ON CONFLICT DO NOTHING (C1)
        if (s.g(id, SQUAT) == 1) return IGNORED;                  // (NO_ID_BINDING: the id lives under another elder)
        if (sat > s.h(NOW) + DAY) return REJECTED;                // G2
        if (activeRows(s) >= CAP) return REJECTED;                // C1: 54000
        s.p(id, R_PRES, 1);                                       // G1: active (default true)
        s.p(id, R_ACT, 1);
        s.p(id, R_TOK, t);
        s.p(id, R_SAT, sat);
        s.p(id, R_CONT, content);
        return OK;
    }

    /** PATCH elder_events?id=eq.<id> (the updated_at condition is the caller's business). */
    static int update(S s, int id, boolean active, int t, int sat, int content) {
        if (s.g(id, R_PRES) == 0) return NOROW;
        if (sat > s.h(NOW) + DAY) return REJECTED;                // G4
        boolean oldActive = s.g(id, R_ACT) == 1;
        int oldTok = s.g(id, R_TOK), oldSat = s.g(id, R_SAT), oldCont = s.g(id, R_CONT);
        if (!oldActive) {
            if (active) return IGNORED;                           // G7: a deleted event never comes back
            if (t == oldTok && sat == oldSat) return IGNORED;     // G8: content frozen, updated_at kept
            if (m("FROZEN")) return IGNORED;                      // (round 3: frozen for good)
            if (sat <= oldSat || t == oldTok) return REJECTED;    // G9
            s.p(id, R_TOK, t);                                    // G9: a re-signed deletion
            s.p(id, R_SAT, sat);
            return OK;
        }
        if (!active) {                                            // G6: the deletion
            boolean sameSigFlip = t == oldTok && sat == oldSat && m("SAMESIG_FLIP");
            if (!sameSigFlip && (sat <= oldSat || t == oldTok)) return REJECTED;
            s.p(id, R_ACT, 0);
            s.p(id, R_TOK, t);
            s.p(id, R_SAT, sat);
            s.p(id, R_CONT, oldCont);                             // content frozen as it was (a junk past date too)
            return OK;
        }
        boolean changed = t != oldTok || sat != oldSat || content != oldCont;
        if (!changed) return IGNORED;                             // G10: an echo changes nothing (N1)
        if (sat <= oldSat) return REJECTED;                       // G5 (P4: strictly up)
        if (t == oldTok) return REJECTED;                         // G5: changed, same sig
        s.p(id, R_TOK, t);
        s.p(id, R_SAT, sat);
        s.p(id, R_CONT, content);
        return OK;
    }

    /** A row leaves the table (30-day prune, flood of tombstones): its refusal goes with it (FK cascade). */
    static void removeRow(S s, int id) {
        s.p(id, R_PRES, 0);
        s.p(id, R_ACT, 0);
        s.p(id, R_TOK, NONE);
        s.p(id, R_SAT, 0);
        s.p(id, R_CONT, 0);
        s.p(id, REF_TOK, NONE);
        s.p(id, REF_REASON, 0);
    }

    // ============================================================================================
    // The family apps (F1-F7)

    static final int V_HIDDEN = 0, V_OK = 1, V_TAMPERED = 2, V_OLDER = 3, V_OLD_CODE = 4, V_CAME_BACK = 5,
            V_DELETED = 6, V_DEL_REFUSED = 7, V_UNCONFIRMED = 8, V_STALE_DELETION = 9;
    static final String[] VIEW = {"hidden", "ok", "tampered", "older", "old-code", "came-back", "deleted",
            "deletion-refused", "unconfirmed", "stale-deletion"};

    static boolean refusalCounts(S s, int id) {
        int r = s.g(id, REF_TOK);
        return r != NONE && r != CLEARED && r == s.g(id, R_TOK);
    }

    /** The cloud row's own date is before the list's window (or time moved past every version). */
    static boolean rowPast(S s, int id) {
        return s.g(id, PAST) == 1 || pastContent(s.g(id, R_CONT));
    }

    /** F3 + B3: how far relative rel trusts an active row. */
    static int trust(S s, int rel, int id) {
        int k = s.h(FCODE + rel), mem = s.mem(rel, id), rs = s.g(id, R_SAT);
        boolean ver = verifyAct(s, id, k);
        if (ver && mem != NONE && dom(mem) == DEL && sat(mem) > rs) return V_CAME_BACK;
        if (ver && mem != NONE && dom(mem) == ACT && sat(mem) > rs) return m("OLDER_AS_TAMPERED") ? V_TAMPERED : V_OLDER;
        if (ver) return V_OK;
        if (mem == s.g(id, R_TOK)) return V_OLD_CODE;           // exactly the last version verified here
        return V_TAMPERED;
    }

    /** F1 (N5): tombstones are read by id for refusal ids with a sig and for remembered active versions. */
    static boolean tombFetched(S s, int rel, int id) {
        int mem = s.mem(rel, id);
        if (m("F1_MEMORY_ONLY")) return mem != NONE;
        return s.g(id, REF_TOK) >= 0 || (mem != NONE && dom(mem) == ACT);
    }

    /** F2/F3/F7: how relative rel lists the event, from the cloud row, her phone's refusal and its memory. */
    static int view(S s, int rel, int id) {
        if (s.g(id, R_PRES) == 0) return V_HIDDEN;               // F1: a vanished row cannot be listed
        if (m("FAMILY_DATE_FILTER") && rowPast(s, id)) return V_HIDDEN;
        boolean ref = refusalCounts(s, id);
        if (s.g(id, R_ACT) == 1) {
            int t = trust(s, rel, id);
            // F7: every active row is downloaded; an aged one it trusts, with no refusal, stays hidden
            boolean attention = t == V_TAMPERED || t == V_OLDER || t == V_CAME_BACK || ref || m("LIST_ALL");
            if (rowPast(s, id) && !attention) return V_HIDDEN;
            return t;
        }
        if (!tombFetched(s, rel, id)) return V_HIDDEN;
        int k = s.h(FCODE + rel);
        int mem = s.mem(rel, id);
        boolean ver = verifyDel(s, id, k, false);
        if (ver && mem != NONE && dom(mem) == ACT && sat(mem) > s.g(id, R_SAT)) return V_STALE_DELETION;
        if (ver && !ref) return V_DELETED;
        if (ver) return V_DEL_REFUSED;
        if ((mem != NONE && dom(mem) == ACT) || ref) return V_UNCONFIRMED;
        if (m("F1_MEMORY_ONLY") && mem != NONE) return V_UNCONFIRMED;
        return V_HIDDEN;                                          // a junk tombstone nobody here knew
    }

    static boolean deletable(int view) {
        return view != V_HIDDEN && view != V_DELETED;
    }

    /** F5: the last verified record (an active version or a deletion), never an older one. */
    static void refresh(S s, int rel) {
        int k = s.h(FCODE + rel);
        for (int id = 0; id < nIds; id++) {
            if (s.g(id, R_PRES) == 0) continue;
            if (m("FAMILY_DATE_FILTER") && rowPast(s, id)) continue; // not downloaded
            int mem = s.mem(rel, id);
            int rs = s.g(id, R_SAT);
            if (verifyAct(s, id, k)) {
                boolean newer = mem == NONE || (dom(mem) == ACT ? rs >= sat(mem) : rs > sat(mem));
                if (newer) s.mem(rel, id, s.g(id, R_TOK));
            } else if (s.g(id, R_ACT) == 0 && tombFetched(s, rel, id) && verifyDel(s, id, k, false)) {
                if (mem == NONE || rs > sat(mem)) s.mem(rel, id, s.g(id, R_TOK));
            }
        }
    }

    /** F4: signed_at of a new signature: max(its clock, the cloud row + 1, its last verified record + 1). */
    static int signTime(S s, int rel, int id) {
        int t = s.h(NOW) + (rel == REL_B ? B_AHEAD : 0);
        if (s.g(id, R_PRES) == 1) t = Math.max(t, s.g(id, R_SAT) + 1);
        int mem = s.mem(rel, id);
        if (mem != NONE) t = Math.max(t, sat(mem) + 1);
        return t;
    }

    /**
     * «Guardar»: a new event (POST, ignore-duplicates) or an edit of an active row (PATCH). past: the
     * version is dated before the windows. Over-approximation: an edit of any active row is allowed,
     * also one this app hides (more power to the family can only make P3 easier, never P1/P2/P4 fail).
     */
    static S famSave(S s0, int rel, int id, boolean past) {
        S s = s0.copy();
        s.ph(NOW, s.h(NOW) + 1);
        s.ph(FAMACTS, s.h(FAMACTS) + 1);
        refresh(s, rel);
        int k = s.h(FCODE + rel);
        if (s.g(id, R_PRES) == 0) {
            if (s.g(id, CREATED) == 1) return s;                  // nothing listed to edit
            int t = s.h(NOW) + (rel == REL_B ? B_AHEAD : 0);
            int c = genuineContent(t, past);
            int tk = tok(ACT, k, id, t, c);
            if (insert(s, id, tk, t, c) == OK) {
                s.p(id, CREATED, 1);
                addGenuine(s, tk);
                s.mem(rel, id, tk);
            }
            return s;
        }
        if (s.g(id, R_ACT) == 0) return null;                    // a removed row is not editable (F6)
        int t = signTime(s, rel, id);
        int c = genuineContent(t, past);
        int tk = tok(ACT, k, id, t, c);
        if (update(s, id, true, tk, t, c) == OK) {
            addGenuine(s, tk);
            s.mem(rel, id, tk);
        }
        return s;
    }

    /** «Borrar de su agenda» (F4): a signed tombstone; on a listed tombstone, the same PATCH re-signs it. */
    static S famDelete(S s0, int rel, int id, boolean tick) {
        S s = s0.copy();
        if (tick) {
            s.ph(NOW, s.h(NOW) + 1);
            s.ph(FAMACTS, s.h(FAMACTS) + 1);
            refresh(s, rel);
        }
        if (!deletable(view(s, rel, id))) return tick ? null : s;
        int t = signTime(s, rel, id);
        int tk = tok(DEL, s.h(FCODE + rel), id, t, 0);
        if (update(s, id, false, tk, t, s.g(id, R_CONT)) == OK) {
            addGenuine(s, tk);
            s.mem(rel, id, tk);
        }
        return s;
    }

    // ============================================================================================
    // Her phone (PH1-PH18)

    /** PH12 (B1): what she holds is in use by its OWN date, never by the cloud row's. */
    static boolean heldInUse(S s, int id) {
        int h = s.g(id, H_TOK);
        return h != NONE && s.g(id, PAST) == 0 && !pastContent(cont(h));
    }

    static boolean rowInUse(S s, int id) {
        return s.g(id, PAST) == 0 && !pastContent(s.g(id, R_CONT));
    }

    /** PH2 + N6: the oldest signed_at it takes: max(the memory's floor, the version it holds). */
    static boolean floorOk(S s, int id, int rowSat) {
        int ms = s.g(id, M_SAT);
        int floor = ms < 0 ? 0 : s.g(id, M_DEL) == 1 ? ms + 1 : ms;
        int h = s.g(id, H_TOK);
        if (h != NONE && !m("FLOOR_MEM_ONLY")) floor = Math.max(floor, sat(h));
        return rowSat >= floor;
    }

    static void noteRefused(S s, int id, int t, int reason) {
        if (s.g(id, N_TOK) != t || s.g(id, N_REASON) != reason) {
            s.p(id, N_TOK, t);
            s.p(id, N_REASON, reason);
            s.p(id, N_SENT, 0);
        }
        s.p(id, N_CLEAR, 0);
    }

    static void forgetNote(S s, int id) {
        s.p(id, N_TOK, NONE);
        s.p(id, N_REASON, 0);
        s.p(id, N_SENT, 0);
    }

    static void noteAccepted(S s, int id) {
        if (s.g(id, N_TOK) != NONE) {                             // EventRefusals.accepted: a clear to send
            forgetNote(s, id);
            s.p(id, N_CLEAR, 1);
        }
    }

    // ============================================================================================
    // Her phone: the REAL classes (EventHold, EventRefusals), on real rows with real signatures

    static final String ELDER = "demo";
    /** Pairing-code generations k0..k2, and JUNK (index 3): a code nobody pairs with. */
    static final String[] CODES = {"ABCD-EFGH-JKLM-NPQR", "BCDE-FGHJ-KLMN-PQRS", "CDEF-GHJK-LMNP-QRST",
            "WXYZ-WXYZ-WXYZ-WXYZ"};
    /** Event ids bound to «demo» (docs/AGENDA.md §3: ID-1, and the binding of D-2's id). */
    static final String[] IDS = {"0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b", "c18b2b62-14f6-7447-8c9d-0e1f2a3b4c5d"};
    static final LocalDate TODAY = LocalDate.of(2026, 12, 20);
    static final LocalDate IN_USE = LocalDate.of(2027, 1, 15);
    /** A one-off dated before her phone's in-use window and the family list's window. */
    static final LocalDate LONG_AGO = LocalDate.of(2026, 11, 1);
    static final LocalTime TEN = LocalTime.of(10, 0);
    static final long SAT_BASE = 1_765_000_000_000L;
    static final long NOW_MS = 1_766_000_000_000L;
    static final Map<Long, String> SIGS = new HashMap<>();
    static final Map<String, Integer> TOKENS = new HashMap<>();
    static long realSyncs = 0;

    static int idIndex(String id) {
        for (int i = 0; i < nIds; i++) if (IDS[i].equals(id)) return i;
        throw new IllegalStateException("unknown id " + id);
    }

    /** A version's own date: long ago when its content says so, or when time moved past every version. */
    static boolean longAgo(S s, int id, int content) {
        return s.g(id, PAST) == 1 || pastContent(content);
    }

    /** The whole content (with its PASTBIT): two versions never render the same once time passed both. */
    static String title(int content) {
        return "Cita " + content;
    }

    /** The real signature of a token (an active version's depends on its own date, a deletion's not). */
    static String sigOf(S s, int t) {
        boolean past = dom(t) == ACT && longAgo(s, tid(t), cont(t));
        long k = ((long) t << 1) | (past ? 1L : 0L);
        String sig = SIGS.get(k);
        if (sig != null) return sig;
        String code = CODES[key(t)];
        String id = IDS[tid(t)];
        long sat = SAT_BASE + sat(t);
        sig = dom(t) == DEL ? EventSigning.signDeletion(code, ELDER, id, sat)
                : EventSigning.sign(code, EventSigning.canonical(ELDER, id, title(cont(t)), "",
                        past ? LONG_AGO : IN_USE, TEN, "none", true, true, 60, sat));
        if (sig == null) throw new IllegalStateException("cannot sign " + tokText(t));
        SIGS.put(k, sig);
        TOKENS.put(sig, t);
        return sig;
    }

    static int tokenOf(String sig) {
        Integer t = TOKENS.get(sig);
        if (t == null) throw new IllegalStateException("a sig the model never made: " + sig);
        return t;
    }

    /** The cloud row of id as PostgREST sends it. */
    static EventHold.Row cloudRow(S s, int id) {
        int t = s.g(id, R_TOK), c = s.g(id, R_CONT);
        return new EventHold.Row(IDS[id], title(c), "", (longAgo(s, id, c) ? LONG_AGO : IN_USE).toString(), "10:00:00",
                "none", true, true, 60, "v", sigOf(s, t), SAT_BASE + s.g(id, R_SAT), s.g(id, R_ACT) == 1);
    }

    /** The version she holds as EventStore keeps it. */
    static EventRules.Event heldEvent(S s, int id, int h) {
        return new EventRules.Event(IDS[id], title(cont(h)), "", longAgo(s, id, cont(h)) ? LONG_AGO : IN_USE, TEN,
                EventRules.Repeat.NONE, true, true, 60, "v", sigOf(s, h), SAT_BASE + sat(h));
    }

    static String reasonOf(int r) {
        return reasonText(r);
    }

    static int reasonCode(String reason) {
        switch (reason) {
            case EventRules.REFUSED_SIGNATURE: return R_SIGNATURE;
            case EventRules.REFUSED_OLDER: return R_OLDER;
            case EventRules.REFUSED_DELETION: return R_DELETION;
            case EventRules.REFUSED_DELETED: return R_DELETED;
            default: throw new IllegalStateException("reason the model has no code for: " + reason);
        }
    }

    /** Her refusal notes as EventStore keeps them (pending = not sent yet). */
    static Map<String, EventRefusals.Note> notes(S s) {
        Map<String, EventRefusals.Note> out = new LinkedHashMap<>();
        for (int id = 0; id < nIds; id++) {
            int n = s.g(id, N_TOK);
            if (n != NONE) {
                boolean sent = s.g(id, N_SENT) == 1;
                out.put(IDS[id], new EventRefusals.Note(sigOf(s, n), reasonOf(s.g(id, N_REASON)), !sent, NOW_MS,
                        sent ? NOW_MS : 0L));
            } else if (s.g(id, N_CLEAR) == 1) {
                out.put(IDS[id], new EventRefusals.Note(EventRefusals.CLEARED_SIG, "signature", true, NOW_MS, 0L));
            }
        }
        return out;
    }

    /**
     * One sync (EventSync.sync), with her phone online and paired, played by the real classes: the
     * active download (complete), the by-id reads EventHold asks for, EventHold.apply, EventStore's
     * storing of the result (applyDownload), the re-publish, the refusals read (staleInCloud,
     * requeueLost) and the upload of the notes.
     */
    static void phoneSync(S s) {
        if (s.h(PONLINE) == 0) return;
        realSyncs++;
        String code = CODES[s.h(PCODE)];
        List<EventRules.Event> held = new ArrayList<>();
        for (int id = 0; id < nIds; id++) if (s.g(id, H_TOK) != NONE) held.add(heldEvent(s, id, s.g(id, H_TOK)));
        Map<String, EventRules.Seen> memory = new HashMap<>();
        for (int id = 0; id < nIds; id++) {
            if (s.g(id, M_SAT) < 0) continue;
            boolean del = s.g(id, M_DEL) == 1;
            memory.put(IDS[id], new EventRules.Seen(SAT_BASE + s.g(id, M_SAT), del,
                    del ? sigOf(s, s.g(id, M_DELTOK)) : "", NOW_MS, 0L));
        }
        List<EventHold.Row> download = new ArrayList<>();
        List<String> downloadIds = new ArrayList<>();
        for (int id = 0; id < nIds; id++) {
            if (s.g(id, R_PRES) == 1 && s.g(id, R_ACT) == 1) {
                download.add(cloudRow(s, id));
                downloadIds.add(IDS[id]);
            }
        }
        // EventSync.readById: the ids EventHold asks for, answered from the cloud
        Map<String, EventHold.ById> byId = new HashMap<>();
        for (String id : EventHold.byIdBatch(EventHold.missing(held, downloadIds, true, TODAY), memory)) {
            int x = idIndex(id);
            byId.put(id, s.g(x, R_PRES) == 1 ? EventHold.ById.of(cloudRow(s, x)) : EventHold.ById.NO_ROW);
        }
        EventHold.Result res = EventHold.apply(ELDER, code, held, memory, download, true, byId, TODAY, NOW_MS);
        if (!res.paired) throw new IllegalStateException("her phone is always paired in the model");
        // EventStore.applyDownload: the agenda, the memory, then forgotten, accepted and refused notes
        for (int id = 0; id < nIds; id++) s.p(id, H_TOK, NONE);
        for (EventRules.Event e : res.held) {
            int t = tokenOf(e.sig);
            if (tid(t) != idIndex(e.id) || dom(t) != ACT) throw new IllegalStateException("held " + tokText(t));
            s.p(idIndex(e.id), H_TOK, t);
        }
        for (int id = 0; id < nIds; id++) {
            EventRules.Seen m = res.memory.get(IDS[id]);
            s.p(id, M_SAT, m == null ? -1 : (int) (m.signedAt - SAT_BASE));
            s.p(id, M_DEL, m != null && m.deleted ? 1 : 0);
            s.p(id, M_DELTOK, m != null && m.deleted ? tokenOf(m.delSig) : NONE);
        }
        for (String id : res.forgotten) {
            forgetNote(s, idIndex(id));
            s.p(idIndex(id), N_CLEAR, 0);
        }
        for (String id : res.accepted) noteAccepted(s, idIndex(id));
        for (String[] ref : res.refused) noteRefused(s, idIndex(ref[0]), tokenOf(ref[1]), reasonCode(ref[2]));
        // EventSync.republish (no back-off in the model: a sync is at least 10 minutes apart)
        for (EventRules.Event e : EventHold.republishBatch(res.republish, Collections.<String, Long>emptyMap(), 0L,
                NOW_MS)) {
            int t = tokenOf(e.sig);
            insert(s, idIndex(e.id), t, sat(t), cont(t));
        }
        // EventSync.readRefusals: clear the cloud rows of a sig she verified, queue again what was lost
        Map<String, EventRefusals.Note> notes = notes(s);
        if (EventHold.refusalsReadNeeded(notes, res.verifiedSigs)) {
            List<String[]> cloud = new ArrayList<>();
            for (int id = 0; id < nIds; id++) {
                int r = s.g(id, REF_TOK);
                if (s.g(id, R_PRES) == 0 || r == NONE) continue;
                cloud.add(new String[]{IDS[id], r == CLEARED ? EventRefusals.CLEARED_SIG : sigOf(s, r),
                        reasonOf(s.g(id, REF_REASON))});
            }
            for (String[] stale : EventRefusals.staleInCloud(res.verifiedSigs, cloud)) {
                int id = idIndex(stale[0]);
                if (s.g(id, N_TOK) == NONE && s.g(id, N_CLEAR) == 1) continue; // a clear already waits
                forgetNote(s, id);
                s.p(id, N_CLEAR, 1);
            }
            // and those of an event she neither holds nor refused now; her notes of such events are forgotten
            Set<String> standing = EventHold.standing(res);
            for (String[] gone : EventHold.noLongerRefused(cloud, standing)) {
                int id = idIndex(gone[0]);
                if (s.g(id, N_TOK) == NONE && s.g(id, N_CLEAR) == 1) continue; // a clear already waits
                forgetNote(s, id);
                s.p(id, N_CLEAR, 1);
            }
            for (String id : EventHold.notesNoLongerTrue(notes, cloud, standing)) forgetNote(s, idIndex(id));
            for (String lost : EventHold.requeueLost(notes, cloud, res.withRow)) {
                int id = idIndex(lost);
                if (s.g(id, N_TOK) != NONE && s.g(id, N_SENT) == 1) s.p(id, N_SENT, 0);
            }
        }
        // the upload: pending notes go; the refusals guard skips the rows of an event with no row
        for (int id = 0; id < nIds; id++) {
            if (s.g(id, R_PRES) == 0) {
                s.p(id, N_CLEAR, 0);
                continue;
            }
            if (s.g(id, N_TOK) != NONE) {
                if (s.g(id, N_SENT) == 0) {
                    s.p(id, REF_TOK, s.g(id, N_TOK));
                    s.p(id, REF_REASON, s.g(id, N_REASON));
                    s.p(id, N_SENT, 1);
                }
            } else if (s.g(id, N_CLEAR) == 1) {
                if (s.g(id, REF_TOK) != NONE) {
                    s.p(id, REF_TOK, CLEARED);
                    s.p(id, REF_REASON, 0);
                }
                s.p(id, N_CLEAR, 0);
            }
        }
    }

    /** PH13 (EventScheduler.reverify): what no longer verifies with her code of now leaves her cards. */
    static void reverify(S s) {
        int k = s.h(PCODE);
        for (int id = 0; id < nIds; id++) {
            int h = s.g(id, H_TOK);
            if (h != NONE && key(h) != k) s.p(id, H_TOK, NONE);
        }
    }

    // ============================================================================================
    // Actions

    interface Step {
        S apply(S s);
    }

    static final class Action {
        final String name;
        final int kind;
        final Step step;

        Action(String name, int kind, Step step) {
            this.name = name;
            this.kind = kind;
            this.step = step;
        }
    }

    static final int K_FAMILY = 0, K_ANON = 1, K_SYNC = 2, K_NEWCODE = 3, K_RESET = 4, K_OTHER = 5;

    static List<Action> actions(S s) {
        List<Action> out = new ArrayList<>();
        boolean famOk = famBudget == 0 || s.h(FAMACTS) < famBudget;
        for (int id0 = 0; id0 < nIds; id0++) {
            final int id = id0;
            String e = "E" + (id + 1);
            // family (F4): A has her code of now; B may be stale (after a new code) and its clock is ahead
            if (famOk) {
                for (int rel0 = 0; rel0 < NREL; rel0++) {
                    final int rel = rel0;
                    String who = rel == REL_A ? "A" : "B";
                    out.add(new Action(who + ".save(" + e + ")", K_FAMILY, x -> famSave(x, rel, id, false)));
                    out.add(new Action(who + ".delete(" + e + ")", K_FAMILY, x -> famDelete(x, rel, id, true)));
                }
                // a version dated before the windows (a one-off created or moved into the past)
                out.add(new Action("A.save-past(" + e + ")", K_FAMILY, x -> famSave(x, REL_A, id, true)));
            }
            boolean pres = s.g(id, R_PRES) == 1, act = s.g(id, R_ACT) == 1;
            int rs = s.g(id, R_SAT), rc = s.g(id, R_CONT), rt = s.g(id, R_TOK);
            if (pres && act) {
                out.add(new Action("anon.deactivate-same-sig(" + e + ")", K_ANON, x -> {
                    S y = x.copy(); update(y, id, false, rt, rs, rc); return y; }));
                for (int far = 0; far < 2; far++) {
                    final int sat = far == 0 ? rs + 1 : s.h(NOW) + DAY;
                    if (sat > 63 || (far == 1 && sat <= rs + 1)) continue;
                    String w = far == 0 ? "+1" : "+day";
                    out.add(new Action("anon.deactivate-junk" + w + "(" + e + ")", K_ANON, x -> {
                        S y = x.copy(); update(y, id, false, tok(DEL, JUNK, id, sat, 0), sat, rc); return y; }));
                    out.add(new Action("anon.junk-edit" + w + "(" + e + ")", K_ANON, x -> {
                        S y = x.copy(); update(y, id, true, tok(ACT, JUNK, id, sat, JUNK_CONTENT), sat, JUNK_CONTENT);
                        return y; }));
                    // B1 (attack A1): a junk edit that moves the row before the windows
                    out.add(new Action("anon.junk-edit-past" + w + "(" + e + ")", K_ANON, x -> {
                        S y = x.copy(); update(y, id, true, tok(ACT, JUNK, id, sat, JUNK_PAST), sat, JUNK_PAST);
                        return y; }));
                }
            }
            if (pres && !act) {
                out.add(new Action("anon.reactivate(" + e + ")", K_ANON, x -> {
                    S y = x.copy(); update(y, id, true, rt, rs, rc); return y; }));
                for (int far = 0; far < 2; far++) {
                    final int sat = far == 0 ? rs + 1 : s.h(NOW) + DAY;
                    if (sat > 63 || (far == 1 && sat <= rs + 1)) continue;
                    String w = far == 0 ? "+1" : "+day";
                    out.add(new Action("anon.resign-tombstone-junk" + w + "(" + e + ")", K_ANON, x -> {
                        S y = x.copy(); update(y, id, false, tok(DEL, JUNK, id, sat, 0), sat, rc); return y; }));
                }
                out.add(new Action("anon.flood-purge(" + e + ")", K_ANON, x -> {
                    S y = x.copy(); removeRow(y, id); return y; }));
            }
            if (!pres) {
                out.add(new Action("anon.junk-insert(" + e + ")", K_ANON, x -> {
                    S y = x.copy(); int t = y.h(NOW);
                    insert(y, id, tok(ACT, JUNK, id, t, JUNK_CONTENT), t, JUNK_CONTENT); return y; }));
                out.add(new Action("anon.junk-insert-past(" + e + ")", K_ANON, x -> {
                    S y = x.copy(); int t = y.h(NOW);
                    insert(y, id, tok(ACT, JUNK, id, t, JUNK_PAST), t, JUNK_PAST); return y; }));
                if (m("NO_ID_BINDING") && s.g(id, SQUAT) == 0) {
                    // B2 (attack A2): the freed id inserted under another pilot elder, then kept alive
                    out.add(new Action("anon.squat-under-another-elder(" + e + ")", K_ANON, x -> {
                        S y = x.copy(); y.p(id, SQUAT, 1); return y; }));
                }
            }
            // replay of genuine tokens it read (old active versions, old deletions)
            for (int g : genuine(s)) {
                if (tid(g) != id) continue;
                final int gt = g;
                if (dom(g) == ACT) {
                    out.add(new Action("anon.replay-row " + tokText(g), K_ANON, x -> {
                        S y = x.copy();
                        if (y.g(id, R_PRES) == 0) insert(y, id, gt, sat(gt), cont(gt));
                        else update(y, id, y.g(id, R_ACT) == 1, gt, sat(gt), cont(gt));
                        return y; }));
                }
                if (pres) {
                    out.add(new Action("anon.apply-as-tombstone " + tokText(g), K_ANON, x -> {
                        S y = x.copy(); update(y, id, false, gt, sat(gt), y.g(id, R_CONT)); return y; }));
                    if (!act && dom(g) == ACT) {
                        out.add(new Action("anon.reactivate-with " + tokText(g), K_ANON, x -> {
                            S y = x.copy(); update(y, id, true, gt, sat(gt), cont(gt)); return y; }));
                    }
                }
            }
            // refusals (anyone with the key inserts and updates them)
            if (pres && !lean) {
                out.add(new Action("anon.forge-refusal(" + e + ")", K_ANON, x -> {
                    S y = x.copy();
                    y.p(id, REF_TOK, y.g(id, R_TOK));
                    y.p(id, REF_REASON, y.g(id, R_ACT) == 1 ? R_SIGNATURE : R_DELETION);
                    return y; }));
            }
            if (s.g(id, REF_TOK) >= 0 && !lean) {
                out.add(new Action("anon.hide-refusal(" + e + ")", K_ANON, x -> {
                    S y = x.copy(); y.p(id, REF_TOK, CLEARED); y.p(id, REF_REASON, 0); return y; }));
            }
            if (s.g(id, PAST) == 0 && s.g(id, CREATED) == 1 && !lean) {
                out.add(new Action("date-passes(" + e + ")", K_OTHER, x -> {
                    S y = x.copy(); y.p(id, PAST, 1); return y; }));
            }
            if (s.g(id, M_SAT) >= 0 && !lean) {
                // N6: the phone's memory of this id is forgotten (400 days unseen, or past 2000 entries)
                out.add(new Action("phone.memory-evicted(" + e + ")", K_OTHER, x -> {
                    S y = x.copy(); y.p(id, M_SAT, -1); y.p(id, M_DEL, 0); y.p(id, M_DELTOK, NONE); return y; }));
            }
        }
        boolean anyTomb = false;
        for (int id = 0; id < nIds; id++) anyTomb |= s.g(id, R_PRES) == 1 && s.g(id, R_ACT) == 0;
        if (anyTomb) {
            out.add(new Action("anon.purge-30-days", K_ANON, x -> {
                S y = x.copy();
                for (int j = 0; j < nIds; j++) if (y.g(j, R_PRES) == 1 && y.g(j, R_ACT) == 0) removeRow(y, j);
                return y; }));
        }
        int famActive = 0;
        for (int id = 0; id < nIds; id++) if (s.g(id, R_PRES) == 1 && s.g(id, R_ACT) == 1) famActive++;
        final int fill = CAP - famActive;
        if (s.h(JUNKROWS) + s.h(JUNKPAST) < fill) {
            out.add(new Action("anon.fill-cap-with-junk", K_ANON, x -> {
                S y = x.copy(); y.ph(JUNKROWS, fill - y.h(JUNKPAST)); return y; }));
            // attack A6: junk one-offs dated long ago, which a date-filtered family fetch never sees
            out.add(new Action("anon.fill-cap-with-junk-past", K_ANON, x -> {
                S y = x.copy(); y.ph(JUNKPAST, fill - y.h(JUNKROWS)); return y; }));
        }
        out.add(new Action("phone.sync", K_SYNC, x -> { S y = x.copy(); phoneSync(y); return y; }));
        if (!lean) {
            out.add(new Action(s.h(PONLINE) == 1 ? "phone.offline" : "phone.online", K_OTHER, x -> {
                S y = x.copy(); y.ph(PONLINE, 1 - y.h(PONLINE)); return y; }));
        }
        if (s.h(PCODE) < 2 && (genBudget == 0 || s.h(GENS) < genBudget)) {
            out.add(new Action("phone.new-code (A takes it, B stays stale)", K_NEWCODE, x -> {
                S y = x.copy();
                y.ph(PCODE, y.h(PCODE) + 1);
                y.ph(GENS, y.h(GENS) + 1);
                y.ph(FCODE + REL_A, y.h(PCODE));
                reverify(y);
                return y; }));
        }
        if (!lean) out.add(new Action("phone.re-pair-another-elder (reset)", K_RESET, x -> {
            S y = x.copy();
            for (int id = 0; id < nIds; id++) {
                y.p(id, H_TOK, NONE); y.p(id, M_SAT, -1); y.p(id, M_DEL, 0); y.p(id, M_DELTOK, NONE);
                forgetNote(y, id); y.p(id, N_CLEAR, 0);
            }
            return y; }));
        if (!SKIP.isEmpty()) out.removeIf(a -> SKIP.stream().anyMatch(a.name::startsWith));
        return out;
    }

    /** -Dskip=A.delete,B.delete drops actions by name prefix, to look for other witnesses of a mutant. */
    static final List<String> SKIP = System.getProperty("skip", "").isEmpty() ? List.of()
            : List.of(System.getProperty("skip").split(","));

    // ============================================================================================
    // Invariants

    static final class Report {
        final Map<String, Long> violations = new LinkedHashMap<>();
        final Map<String, S> firstBad = new LinkedHashMap<>();
        final Map<String, String> firstBadAction = new LinkedHashMap<>();
        final Map<String, String> firstBadWhy = new LinkedHashMap<>();
        final Map<String, Long> coverage = new LinkedHashMap<>();
        final Map<String, S> coverageWitness = new LinkedHashMap<>();
        final Map<String, String> coverageWhy = new LinkedHashMap<>();

        void bad(String inv, S from, String action, String why) {
            violations.merge(inv, 1L, Long::sum);
            if (!firstBad.containsKey(inv)) {
                firstBad.put(inv, from);
                firstBadAction.put(inv, action);
                firstBadWhy.put(inv, why);
            }
        }

        void cover(String what, S s, String why) {
            coverage.merge(what, 1L, Long::sum);
            if (!coverageWitness.containsKey(what)) {
                coverageWitness.put(what, s);
                coverageWhy.put(what, why);
            }
        }
    }

    static boolean newestGenuine(S s, int id, int sat) {
        for (int g : genuine(s)) if (tid(g) == id && sat(g) > sat) return false;
        return true;
    }

    /** P1, P2, P4, P5, P6 (phone side) on one transition. */
    static void checkEdge(S a, Action act, S b, Report rep) {
        int k = a.h(PCODE);
        for (int id = 0; id < nIds; id++) {
            int h = a.g(id, H_TOK), h2 = b.g(id, H_TOK);
            String e = "E" + (id + 1);
            // ---- P1: only a verified newer version or a verified deletion moves what her phone holds
            if (h != h2) {
                if (act.kind == K_RESET) {
                    // re-pairing to another elder resets (allowed)
                } else if (act.kind == K_NEWCODE) {
                    if (h2 != NONE || key(h) == b.h(PCODE)) rep.bad("P1", a, act.name, e + ": a new code changed a version it still verifies");
                } else if (act.kind != K_SYNC) {
                    rep.bad("P1", a, act.name, e + ": held changed outside a sync");
                } else if (h != NONE && h2 == NONE) {
                    boolean ownDatePassed = b.g(id, PAST) == 1 || pastContent(cont(h));
                    int d = b.g(id, M_DELTOK);
                    boolean byDeletion = b.g(id, M_DEL) == 1 && d >= 0 && isGenuine(b, d) && dom(d) == DEL
                            && key(d) == k && tid(d) == id && sat(d) > sat(h);
                    boolean byPastVersion = verifyAct(a, id, k) && isGenuine(a, a.g(id, R_TOK))
                            && a.g(id, R_SAT) >= sat(h) && pastContent(a.g(id, R_CONT));
                    if (!ownDatePassed && !byDeletion && !byPastVersion) {
                        rep.bad("P1", a, act.name, e + ": dropped " + tokText(h) + " without a verified newer deletion"
                                + " or version (row " + rowText(b, id) + ")");
                    } else if (byDeletion) {
                        // a genuine deletion the family had since superseded with a newer version (residual)
                        for (int g : genuine(b)) {
                            if (dom(g) == ACT && tid(g) == id && key(g) == k && sat(g) > sat(d)) {
                                rep.cover("R-superseded-deletion-replayed", a, act.name + " drops " + tokText(h)
                                        + " by " + tokText(d) + " though " + tokText(g) + " exists");
                                break;
                            }
                        }
                    }
                } else if (h2 != NONE) {
                    boolean ok = isGenuine(b, h2) && dom(h2) == ACT && key(h2) == k && tid(h2) == id
                            && (h == NONE || sat(h2) >= sat(h));
                    if (!ok) rep.bad("P1", a, act.name, e + ": held moved " + tokText(h) + " -> " + tokText(h2));
                }
            }
            // ---- P4 (her phone): what she holds never goes back in signed_at
            if (h != NONE && h2 != NONE && sat(h2) < sat(h)) rep.bad("P4", a, act.name, e + ": held went back");
            // ---- P4 (014): a row that changes gets a strictly newer signed_at; never inactive -> active
            if (a.g(id, R_PRES) == 1 && b.g(id, R_PRES) == 1) {
                boolean changed = a.g(id, R_ACT) != b.g(id, R_ACT) || a.g(id, R_TOK) != b.g(id, R_TOK)
                        || a.g(id, R_SAT) != b.g(id, R_SAT) || a.g(id, R_CONT) != b.g(id, R_CONT);
                if (changed && b.g(id, R_SAT) <= a.g(id, R_SAT)) {
                    rep.bad("P4", a, act.name, e + ": row changed without a newer signed_at");
                }
                if (a.g(id, R_ACT) == 0 && b.g(id, R_ACT) == 1) rep.bad("P4", a, act.name, e + ": a deleted row came back");
            }
        }
        // ---- P2 (state after the step): a remembered deletion is a verified, genuine deletion
        for (int id = 0; id < nIds; id++) {
            if (b.g(id, M_DEL) == 1) {
                int d = b.g(id, M_DELTOK);
                if (d < 0 || !isGenuine(b, d) || dom(d) != DEL || tid(d) != id) {
                    rep.bad("P2", a, act.name, "E" + (id + 1) + ": her phone counts " + tokText(d) + " as a deletion");
                }
            }
        }
        if (act.kind != K_SYNC || b.h(PONLINE) == 0) return;
        // ---- right after a sync
        for (int id = 0; id < nIds; id++) {
            String e = "E" + (id + 1);
            boolean pres = b.g(id, R_PRES) == 1, act1 = b.g(id, R_ACT) == 1;
            int held = b.g(id, H_TOK), rt = b.g(id, R_TOK);
            // P5: a tombstone of an event she keeps carries her 'deletion' refusal and is listed
            if (held != NONE && pres && !act1) {
                if (b.g(id, REF_TOK) != rt || b.g(id, REF_REASON) != R_DELETION) {
                    rep.bad("P5", a, act.name, e + ": she keeps it, the tombstone " + tokText(rt)
                            + " has no 'deletion' refusal (refusal " + tokText(b.g(id, REF_TOK)) + ")");
                }
            }
            // P5 (B1): an active row she refused while keeping her version carries that refusal
            if (held != NONE && pres && act1 && rt != held && b.g(id, REF_TOK) != rt) {
                rep.bad("P5", a, act.name, e + ": she keeps " + tokText(held) + ", the active row " + tokText(rt)
                        + " has no refusal (refusal " + tokText(b.g(id, REF_TOK)) + ")");
            }
            // P5: whatever stands in the cloud in place of what she keeps, both relatives list it with «Borrar»
            if (held != NONE && pres && rt != held) {
                for (int rel = 0; rel < NREL; rel++) {
                    if (!deletable(view(b, rel, id))) {
                        rep.bad("P5", a, act.name, e + ": she keeps it, relative " + (rel == 0 ? "A" : "B")
                                + " sees " + VIEW[view(b, rel, id)] + " (row " + rowText(b, id) + ")");
                    }
                }
            }
            int ref = b.g(id, REF_TOK);
            if (ref >= 0 && pres) {
                if (act1 && held == rt && ref == rt) {
                    rep.bad("P5", a, act.name, e + ": a refusal of the version she verified stays");
                }
                if (b.g(id, M_DEL) == 1 && ref == b.g(id, M_DELTOK)) {
                    rep.bad("P5", a, act.name, e + ": a refusal of the deletion she verified stays");
                }
            }
            // P5 (round 4 verify bug 3): a refusal of hers stands only for an event she holds or a row she
            // refuses now (an active row in use she did not take); one she sent before is cleared in the cloud
            boolean refusesNow = pres && act1 && !rowPast(b, id) && b.g(id, N_TOK) == rt;
            if (held == NONE && !refusesNow) {
                if (b.g(id, N_TOK) != NONE) {
                    rep.bad("P5", a, act.name, e + ": her refusal note " + tokText(b.g(id, N_TOK))
                            + " stays for an event she does not hold");
                }
                int before = a.g(id, N_TOK);
                if (pres && before != NONE && a.g(id, N_SENT) == 1 && b.g(id, REF_TOK) == before) {
                    rep.bad("P5", a, act.name, e + ": her refusal " + tokText(before)
                            + " stays in the cloud for an event she does not hold");
                }
            }
            // P6 (B3, phone side): 'signature' only when the row does not verify with her code
            if (b.g(id, N_TOK) != NONE && b.g(id, N_TOK) == rt && pres && act1
                    && b.g(id, N_REASON) == R_SIGNATURE && verifyAct(b, id, b.h(PCODE))) {
                rep.bad("P6", a, act.name, e + ": her phone says 'signature' for " + tokText(rt) + ", which verifies");
            }
            // P6 (no false alarm): the family's newest version, aged, with every code current: no refusal
            // from her phone, and hidden by every relative unless a (forged) refusal names it
            if (pres && act1 && rowPast(b, id) && isGenuine(b, rt) && key(rt) == b.h(PCODE)
                    && newestGenuine(b, id, b.g(id, R_SAT)) && b.g(id, M_DEL) == 0) {
                if (b.g(id, N_TOK) == rt) rep.bad("P6", a, act.name, e + ": her phone refused the family's aged newest version");
                for (int rel = 0; rel < NREL; rel++) {
                    if (b.h(FCODE + rel) == b.h(PCODE) && !refusalCounts(b, id) && view(b, rel, id) != V_HIDDEN) {
                        rep.bad("P6", a, act.name, e + ": relative " + (rel == 0 ? "A" : "B") + " lists an aged event"
                                + " of the family's as " + VIEW[view(b, rel, id)]);
                    }
                }
            }
        }
    }

    static boolean noneHeld(S s) {
        for (int id = 0; id < nIds; id++) if (s.g(id, H_TOK) != NONE) return false;
        return true;
    }

    /**
     * P3: from this state, with no anon writes any more, relative A (pairing again first if its code
     * is stale) can end everything her phone holds by what its app lists: delete the junk rows it lists
     * (every active row is downloaded, F7, so junk of any date is listed), delete every listed row.
     * Returns the rounds needed, or -1.
     */
    static int heal(S s0) {
        S s = s0.copy();
        s.ph(PONLINE, 1);
        s.ph(FCODE + REL_A, s.h(PCODE));
        for (int round = 0; round < HEAL_ROUNDS; round++) {
            phoneSync(s);
            if (noneHeld(s)) return round;
            s.ph(NOW, s.h(NOW) + 1);
            refresh(s, REL_A);
            s.ph(JUNKROWS, 0);
            if (!m("FAMILY_DATE_FILTER")) s.ph(JUNKPAST, 0);    // past-dated junk is listed too (F7)
            for (int id = 0; id < nIds; id++) s = famDelete(s, REL_A, id, false);
        }
        phoneSync(s);
        return noneHeld(s) ? HEAL_ROUNDS : -1;
    }

    static void checkState(S s, Report rep) {
        // P6 (B3, family side): «firma que esta app no reconoce» only on a row this app does not verify
        for (int id = 0; id < nIds; id++) {
            for (int rel = 0; rel < NREL; rel++) {
                if (view(s, rel, id) == V_TAMPERED && verifyAct(s, id, s.h(FCODE + rel))) {
                    rep.bad("P6", s, "(labels)", "E" + (id + 1) + ": relative " + (rel == 0 ? "A" : "B")
                            + " says the signature is not recognized on " + tokText(s.g(id, R_TOK)) + ", which verifies");
                }
            }
        }
        if (noneHeld(s)) return;
        int rounds = heal(s);
        if (rounds < 0) {
            rep.bad("P3", s, "(honest suffix)", "relative A cannot end what her phone holds within " + HEAL_ROUNDS + " rounds");
        } else {
            rep.cover("P3 rounds needed = " + rounds, s, "");
        }
        // coverage: the situations the search must reach for the checks to mean something
        for (int id = 0; id < nIds; id++) {
            if (s.g(id, H_TOK) == NONE) continue;
            boolean pres = s.g(id, R_PRES) == 1, act = s.g(id, R_ACT) == 1;
            if (!pres) rep.cover("she holds it, its row vanished", s, "");
            if (pres && !act && !verifyDel(s, id, s.h(PCODE), false)) rep.cover("she holds it, row deactivated without a valid deletion", s, "");
            if (pres && !act && verifyDel(s, id, s.h(PCODE), false)) rep.cover("she holds it, a valid deletion she has not seen", s, "");
            if (pres && act && !verifyAct(s, id, s.h(PCODE))) rep.cover("she holds it, the cloud row is junk or another code", s, "");
            if (pres && rowPast(s, id)) rep.cover("she holds it, the cloud row is dated in the past (B1)", s, "");
            if (pres && act && rowPast(s, id) && isGenuine(s, s.g(id, R_TOK))) rep.cover("she holds it, an older genuine past-dated version stands", s, "");
            if (activeRows(s) >= CAP && s.h(JUNKROWS) + s.h(JUNKPAST) > 0) rep.cover("she holds it, the cap is full of junk", s, "");
            if (activeRows(s) >= CAP && s.h(JUNKPAST) > 0) rep.cover("she holds it, the cap is full of past-dated junk (A6)", s, "");
            if (!pres && activeRows(s) >= CAP) rep.cover("she holds it, row vanished and cap full", s, "");
            if (s.h(FCODE + REL_B) != s.h(PCODE)) rep.cover("she holds it, relative B has a stale code", s, "");
            if (s.g(id, REF_TOK) >= 0 && s.g(id, REF_REASON) == R_OLDER) rep.cover("she holds it, her refusal 'older'", s, "");
            if (s.g(id, M_SAT) < 0) rep.cover("she holds it, her memory of it was evicted (N6)", s, "");
            for (int rel = 0; rel < NREL; rel++) {
                int v = view(s, rel, id);
                if (v != V_HIDDEN && v != V_OK && v != V_DELETED) rep.cover("she holds it, a relative sees " + VIEW[v], s, "");
            }
        }
    }

    static String rowText(S s, int id) {
        if (s.g(id, R_PRES) == 0) return "absent";
        return (s.g(id, R_ACT) == 1 ? "active " : "inactive ") + tokText(s.g(id, R_TOK)) + " signed_at=t" + s.g(id, R_SAT)
                + (pastContent(s.g(id, R_CONT)) ? " dated in the past" : "");
    }

    static String stateText(S s) {
        StringBuilder b = new StringBuilder("now=" + s.h(NOW) + " junkRows=" + s.h(JUNKROWS) + "+" + s.h(JUNKPAST)
                + "past phoneCode=k" + s.h(PCODE) + (s.h(PONLINE) == 1 ? " online" : " offline") + " A=k" + s.h(FCODE)
                + " B=k" + s.h(FCODE + 1));
        for (int id = 0; id < nIds; id++) {
            b.append(" | E").append(id + 1).append(": row ").append(rowText(s, id))
                    .append(", refusal ").append(tokText(s.g(id, REF_TOK)))
                    .append(s.g(id, REF_TOK) >= 0 ? "/" + reasonText(s.g(id, REF_REASON)) : "")
                    .append(", she holds ").append(tokText(s.g(id, H_TOK)))
                    .append(s.g(id, M_DEL) == 1 ? ", she deleted at t" + s.g(id, M_SAT) : "")
                    .append(s.g(id, PAST) == 1 ? ", date past" : "")
                    .append(s.g(id, SQUAT) == 1 ? ", id taken under another elder" : "")
                    .append(", A sees ").append(VIEW[view(s, REL_A, id)])
                    .append(", B sees ").append(VIEW[view(s, REL_B, id)]);
        }
        return b.toString();
    }

    // ============================================================================================
    // Search

    static final class Result {
        long states, edges, sequences;
        int depthReached;
        boolean fixpoint;
        Report rep = new Report();
        Map<S, S> parent = new HashMap<>();
        Map<S, String> via = new HashMap<>();
        S init;

        boolean seen(S s) {
            return parent.containsKey(s) || s.equals(init);
        }
    }

    /** Action names, interned: millions of states point at a few hundred strings. */
    static final Map<String, String> NAMES = new HashMap<>();

    static String intern(String n) {
        String k = NAMES.putIfAbsent(n, n);
        return k == null ? n : k;
    }

    /**
     * Breadth first: every state is checked once, at its smallest depth, with all its transitions.
     * The number of sequences of length <= maxDepth is counted exactly by carrying path counts per
     * layer. maxDepth < 0: run to the fixpoint (needs famBudget and genBudget).
     */
    static Result search(int maxDepth) {
        Result res = new Result();
        S init = initial();
        res.init = init;
        Map<S, Long> layer = new HashMap<>();
        layer.put(init, 1L);
        checkState(init, res.rep);
        res.states = 1;
        res.sequences = 1; // the empty sequence
        int depth = 0;
        Set<S> expanded = maxDepth < 0 ? null : new HashSet<>();
        while (!layer.isEmpty() && (maxDepth < 0 || depth < maxDepth)) {
            Map<S, Long> next = new HashMap<>();
            boolean anyNew = false;
            for (Map.Entry<S, Long> en : layer.entrySet()) {
                S s = en.getKey();
                boolean first = expanded == null || expanded.add(s); // fixpoint layers hold new states only
                if (maxDepth < 0 && !first) continue; // fixpoint mode: no path counts needed
                for (Action act : actions(s)) {
                    S t = act.step.apply(s);
                    if (t == null) continue;
                    if (first) {
                        res.edges++;
                        checkEdge(s, act, t, res.rep);
                    }
                    if (stopEarly && !res.rep.violations.isEmpty()) {
                        res.depthReached = depth;
                        return res;
                    }
                    if (!res.seen(t)) {
                        res.parent.put(t, s);
                        res.via.put(t, intern(act.name));
                        res.states++;
                        checkState(t, res.rep);
                        anyNew = true;
                        next.merge(t, en.getValue(), Long::sum);
                    } else if (maxDepth >= 0) {
                        next.merge(t, en.getValue(), Long::sum);
                    }
                }
            }
            depth++;
            if (maxDepth >= 0) for (long c : next.values()) res.sequences += c;
            if (progress) System.err.println("   layer " + depth + ": " + next.size() + " states, total " + res.states);
            layer = next;
            if (maxDepth < 0 && !anyNew) break;
        }
        res.depthReached = depth;
        res.fixpoint = layer.isEmpty() || maxDepth < 0;
        return res;
    }

    static List<String> trace(Result res, S s) {
        List<String> steps = new ArrayList<>();
        S cur = s;
        while (res.parent.containsKey(cur)) {
            steps.add(0, res.via.get(cur));
            cur = res.parent.get(cur);
        }
        return steps;
    }

    static void printResult(String title, Result res, boolean printCoverage) {
        System.out.println("== " + title);
        System.out.println("   states " + res.states + ", transitions checked " + res.edges
                + (res.fixpoint && famBudget > 0 ? "" : ", sequences of length <= " + res.depthReached + ": " + res.sequences)
                + ", depth " + res.depthReached + (res.fixpoint ? " (fixpoint)" : ""));
        if (res.rep.violations.isEmpty()) {
            System.out.println("   violations: none");
        } else {
            for (Map.Entry<String, Long> en : res.rep.violations.entrySet()) {
                String inv = en.getKey();
                S from = res.rep.firstBad.get(inv);
                List<String> tr = trace(res, from);
                String act = res.rep.firstBadAction.get(inv);
                if (!act.startsWith("(")) tr.add(act);
                System.out.println("   VIOLATION " + inv + " x" + en.getValue() + ": " + res.rep.firstBadWhy.get(inv));
                System.out.println("     shortest trace (" + tr.size() + " steps): " + String.join(" ; ", tr));
                System.out.println("     state before the last step: " + stateText(from));
            }
        }
        if (printCoverage) {
            for (Map.Entry<String, Long> en : res.rep.coverage.entrySet()) {
                S w = res.rep.coverageWitness.get(en.getKey());
                List<String> tr = trace(res, w);
                String why = res.rep.coverageWhy.get(en.getKey());
                System.out.println("   covered: " + en.getKey() + " (" + en.getValue() + " states); e.g. "
                        + String.join(" ; ", tr) + (why.isEmpty() ? "" : " ; " + why));
            }
        }
    }

    // ============================================================================================
    // Hand-written scenarios (design.md §8.1): readable checks of the rules themselves, and the
    // attacker's exact traces (agenda4-attack/model/attack-run.log, orig-model/republish-older.log)

    static int scenarioFailures = 0;

    static S run(S s, String... names) {
        S cur = s;
        for (String n : names) {
            Action chosen = null;
            for (Action a : actions(cur)) if (a.name.equals(n)) chosen = a;
            if (chosen == null) throw new IllegalStateException("no action " + n + " in " + stateText(cur));
            S next = chosen.step.apply(cur);
            if (next == null) throw new IllegalStateException("action " + n + " not applicable");
            Report r = new Report();
            checkEdge(cur, chosen, next, r);
            checkState(next, r);
            if (!r.violations.isEmpty()) throw new IllegalStateException(n + ": " + r.firstBadWhy);
            cur = next;
        }
        return cur;
    }

    static void expect(String what, boolean ok, S s) {
        System.out.println((ok ? "   ok   " : "   FAIL ") + what);
        if (!ok) {
            scenarioFailures++;
            System.out.println("        " + stateText(s));
        }
    }

    static void scenarios() {
        System.out.println("== scenarios (one event E1)");
        nIds = 1;
        MUT.clear();
        S s = run(initial(), "A.save(E1)", "phone.sync");
        expect("a family save reaches her phone", s.g(0, H_TOK) != NONE, s);
        S sb = run(s, "anon.deactivate-same-sig(E1)");
        expect("S-B: active=false with the same sig is refused by 014 (G6)", sb.g(0, R_ACT) == 1, sb);
        S junk = run(s, "anon.deactivate-junk+1(E1)", "phone.sync");
        expect("S-B: a junk deactivation leaves her phone reminding her (PH7)", junk.g(0, H_TOK) != NONE, junk);
        expect("... and her phone says so: refusal 'deletion' with the tombstone's sig (RF1)",
                junk.g(0, REF_TOK) == junk.g(0, R_TOK) && junk.g(0, REF_REASON) == R_DELETION, junk);
        expect("... and the family lists it as unconfirmed (F2)", view(junk, REL_A, 0) == V_UNCONFIRMED, junk);
        S healed = run(junk, "A.delete(E1)", "phone.sync");
        expect("P3a: relative A re-signs the tombstone (G9) and her phone drops it", healed.g(0, H_TOK) == NONE, healed);
        expect("... and clears its refusal (PH7 accepted)", healed.g(0, REF_TOK) == CLEARED, healed);
        S del = run(s, "A.delete(E1)", "phone.sync");
        expect("a signed deletion ends it within one sync (PH6-PH7)", del.g(0, H_TOK) == NONE && del.g(0, M_DEL) == 1, del);
        S van = run(s, "phone.offline", "A.delete(E1)", "anon.purge-30-days", "phone.online", "phone.sync");
        expect("P2/P3b: a vanished row is not a deletion: she keeps it and re-publishes it (PH9, PH11)",
                van.g(0, H_TOK) != NONE && van.g(0, R_PRES) == 1 && van.g(0, R_ACT) == 1, van);
        expect("... and relative A, who deleted it, lists it as came-back (F3)", view(van, REL_A, 0) == V_CAME_BACK, van);
        S van2 = run(van, "A.delete(E1)", "phone.sync");
        expect("... deleting it again ends it", van2.g(0, H_TOK) == NONE, van2);
        S replay = run(van2, "anon.purge-30-days", "anon.replay-row " + tokText(s.g(0, R_TOK)), "phone.sync");
        expect("an old signed row put back after its deletion is refused as 'deleted' (PH2)",
                replay.g(0, H_TOK) == NONE && replay.g(0, REF_REASON) == R_DELETED, replay);
        S cap = run(s, "phone.offline", "anon.deactivate-junk+1(E1)", "anon.purge-30-days", "anon.fill-cap-with-junk",
                "phone.online", "phone.sync");
        expect("cap full of junk: the re-publish fails, she keeps it (known residual R1)",
                cap.g(0, H_TOK) != NONE && cap.g(0, R_PRES) == 0, cap);
        expect("... and the honest suffix still ends it (delete junk, then re-publish, then delete)", heal(cap) >= 0, cap);
        S capPast = run(s, "phone.offline", "anon.deactivate-junk+1(E1)", "anon.purge-30-days",
                "anon.fill-cap-with-junk-past", "phone.online", "phone.sync");
        expect("A6: the cap full of junk dated long ago: she keeps it, and the family lists that junk (F7) and heals",
                capPast.g(0, H_TOK) != NONE && heal(capPast) >= 0, capPast);
        S stale = run(s, "phone.new-code (A takes it, B stays stale)", "A.save(E1)", "phone.sync", "B.delete(E1)",
                "phone.sync");
        expect("P5: a stale-code deletion is refused and she keeps it", stale.g(0, H_TOK) != NONE
                && stale.g(0, REF_REASON) == R_DELETION && stale.g(0, REF_TOK) == stale.g(0, R_TOK), stale);
        expect("... B (whose own check passes) sees deletion-refused, A sees unconfirmed",
                view(stale, REL_B, 0) == V_DEL_REFUSED && view(stale, REL_A, 0) == V_UNCONFIRMED, stale);
        S resign = run(s, "A.save(E1)", "anon.deactivate-junk+day(E1)", "A.delete(E1)", "phone.sync");
        expect("a deletion over a junk signed_at a day ahead still lands (F4: cloud + 1) and ends it",
                resign.g(0, H_TOK) == NONE, resign);
        S reac = run(del, "anon.reactivate(E1)");
        expect("G7: a deleted row never comes back", reac.g(0, R_ACT) == 0, reac);

        System.out.println("== the attacker's traces, revision 2");
        S b1 = run(initial(), "B.save(E1)", "phone.sync", "anon.junk-edit-past+1(E1)", "phone.sync");
        expect("B1 (attack-run [design] P1): a junk edit into the past leaves her phone holding B's version",
                b1.g(0, H_TOK) != NONE && key(b1.g(0, H_TOK)) != JUNK, b1);
        expect("... her phone refuses it ('signature') because what she holds is in use (PH4)",
                b1.g(0, REF_TOK) == b1.g(0, R_TOK) && b1.g(0, REF_REASON) == R_SIGNATURE, b1);
        expect("... both relatives list it (F7: never hidden by the cloud row's date) as tampered",
                view(b1, REL_A, 0) == V_TAMPERED && view(b1, REL_B, 0) == V_TAMPERED, b1);
        S b1c = run(initial(), "B.save(E1)", "phone.sync", "anon.junk-edit-past+1(E1)");
        expect("B1 (attack-run [phonefix] P3): the honest suffix ends it", heal(b1c) >= 0, b1c);
        S b1b = run(initial(), "A.save(E1)", "phone.sync", "anon.junk-edit-past+1(E1)", "anon.deactivate-junk+1(E1)",
                "phone.sync");
        expect("B1 (attack-run P5): a junk past-dated tombstone: she keeps it with a 'deletion' refusal",
                b1b.g(0, H_TOK) != NONE && b1b.g(0, REF_TOK) == b1b.g(0, R_TOK) && b1b.g(0, REF_REASON) == R_DELETION, b1b);
        expect("... and both relatives list it as unconfirmed, whatever its frozen date",
                view(b1b, REL_A, 0) == V_UNCONFIRMED && view(b1b, REL_B, 0) == V_UNCONFIRMED, b1b);
        S b3 = run(initial(), "A.save(E1)", "phone.sync", "phone.offline", "A.save(E1)", "anon.deactivate-junk+1(E1)",
                "anon.flood-purge(E1)", "phone.online", "phone.sync");
        expect("B3 (republish-older.log): her phone re-publishes v1, which A sees as older, not tampered",
                b3.g(0, R_PRES) == 1 && b3.g(0, R_TOK) == b3.g(0, H_TOK) && view(b3, REL_A, 0) == V_OLDER, b3);
        expect("... and A can end it", heal(b3) >= 0, b3);
        S nfa = run(initial(), "A.save-past(E1)", "phone.sync");
        expect("no false alarm: the family's aged one-off is hidden by both and never refused",
                view(nfa, REL_A, 0) == V_HIDDEN && view(nfa, REL_B, 0) == V_HIDDEN && nfa.g(0, REF_TOK) == NONE
                        && nfa.g(0, H_TOK) == NONE, nfa);
        S v1 = run(initial(), "A.save-past(E1)", "phone.sync");
        int oldPast = v1.g(0, R_TOK);
        S rp = run(v1, "A.save(E1)", "phone.sync", "anon.deactivate-junk+1(E1)", "anon.flood-purge(E1)",
                "anon.replay-row " + tokText(oldPast), "phone.sync");
        expect("old genuine past-dated version replayed over a vanished row: she keeps the newer one",
                rp.g(0, H_TOK) != NONE && sat(rp.g(0, H_TOK)) > sat(oldPast), rp);
        expect("... and refuses the replay as 'older' (B3 phone reason)",
                rp.g(0, REF_TOK) == oldPast && rp.g(0, REF_REASON) == R_OLDER, rp);
        expect("... A (which knows the newer one) lists it as older; B (no memory) lists it by her refusal",
                view(rp, REL_A, 0) == V_OLDER && view(rp, REL_B, 0) == V_OK, rp);
        expect("... and A can end it", heal(rp) >= 0, rp);
        S ev = run(initial(), "A.save(E1)", "B.save(E1)", "phone.sync", "phone.memory-evicted(E1)",
                "anon.deactivate-junk+1(E1)", "anon.flood-purge(E1)");
        int aOld = -1;
        for (int g : genuine(ev)) if (key(g) == 0 && sat(g) == 1) aOld = g;
        S ev2 = run(ev, "anon.replay-row " + tokText(aOld), "phone.sync");
        expect("N6: with her memory evicted, an older genuine version is refused by the floor of what she holds",
                ev2.g(0, H_TOK) == ev.g(0, H_TOK) && ev2.g(0, REF_TOK) == aOld && ev2.g(0, REF_REASON) == R_OLDER, ev2);
        System.out.println("   scenario failures: " + scenarioFailures);
    }

    // ============================================================================================

    // ============================================================================================
    // The replay

    static boolean stopEarly = false;

    static void reset(int ids) {
        nIds = ids;
        famBudget = 0;
        genBudget = 0;
        lean = false;
        MUT.clear();
    }

    /**
     * mode «gate» (default): the model's scenarios, then every sequence up to REPLAY_DEPTH (default 7)
     * with one event id and up to REPLAY_DEPTH2 (default 5) with two; exit 0 only with no violation.
     * mode «mutant»: the same search, stopping at the first violation; exit 0 only when one is found
     * (the script runs it on a mutated copy of EventHold.java). mode «fixpoint»: the design's bounded
     * fixpoint search (run once, it needs a large heap).
     */
    public static void main(String[] args) {
        String mode = args.length > 0 ? args[0] : "gate";
        int depth = Integer.parseInt(System.getenv().getOrDefault("REPLAY_DEPTH", "7"));
        int depth2 = Integer.parseInt(System.getenv().getOrDefault("REPLAY_DEPTH2", "5"));
        long t0 = System.currentTimeMillis();
        if ("mutant".equals(mode)) {
            reset(1);
            stopEarly = true;
            Result r = search(depth);
            printResult("MUTANT " + (args.length > 1 ? args[1] : "?") + ": depth " + depth + ", one event id", r, false);
            System.out.println("   real syncs " + realSyncs + ", time " + (System.currentTimeMillis() - t0) + " ms");
            System.exit(r.rep.violations.isEmpty() ? 1 : 0);
        }
        if ("fixpoint".equals(mode)) {
            // The design model's fixpoint: one id, at most 3 family actions and 2 code generations, any
            // number of anon and phone steps (the model's «lean» action set).
            reset(1);
            famBudget = 3;
            genBudget = 2;
            lean = true;
            Result r = search(-1);
            printResult("REAL EventHold: fixpoint, one event id, <= 3 family actions, <= 2 code generations", r, true);
            System.out.println("   real syncs " + realSyncs + ", time " + (System.currentTimeMillis() - t0) + " ms");
            System.exit(r.rep.violations.isEmpty() ? 0 : 1);
        }
        reset(1);
        scenarios();
        boolean ok = scenarioFailures == 0;
        reset(1);
        Result r = search(depth);
        printResult("REAL EventHold: every sequence of length <= " + depth + ", one event id", r, true);
        ok &= r.rep.violations.isEmpty();
        r = null;
        if (depth2 > 0) {
            reset(2);
            r = search(depth2);
            printResult("REAL EventHold: every sequence of length <= " + depth2 + ", two event ids", r, false);
            ok &= r.rep.violations.isEmpty();
        }
        System.out.println("   real syncs " + realSyncs + ", signatures made " + SIGS.size() + ", time "
                + (System.currentTimeMillis() - t0) + " ms");
        System.out.println("== replay " + (ok ? "PASSED" : "FAILED"));
        System.exit(ok ? 0 : 1);
    }
}
