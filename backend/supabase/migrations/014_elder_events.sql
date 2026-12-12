-- ============================================================================
-- 014 — Her agenda: events from the family, notices on her phone
--
-- The contract is docs/AGENDA.md (it wins over this comment). In short:
--
-- 1. elder_events: what the family writes in «Agenda» (a doctor's appointment, a
--    birthday, a visit). event_date and event_time are HER wall clock, with no time
--    zone: her phone reads them in its own zone, as a paper calendar would.
--    event_time null = all day. repeat: none, weekly or yearly (a 29 February falls
--    on 28 February in other years). Deleting is a signed tombstone: active = false
--    with a deletion signature (docs/AGENDA.md §3, «Firma de un borrado») and a newer
--    signed_at; nobody with the key can set it back to true. The id is bound to its
--    elder (agenda_event_id): no event id of one grandparent fits under another, even
--    after its row is gone.
--    Every row is SIGNED by a family app with the phone's pairing code (sig,
--    signed_at; canonical text in docs/AGENDA.md §3). The database cannot check the
--    signature (it never sees the code): her phone shows, schedules and speaks only
--    the events whose signature it can verify. Here every signed change, the switch
--    to deleted included, must come with a new sig and a strictly newer signed_at.
-- 2. elder_event_acks: what her phone did, one row per event and day: when it gave
--    the evening notice and the notice on the day, when the voice finished saying
--    one, when she opened it, and the phone's time zone. The phone never writes
--    elder_events; the family apps only read these rows.
-- 3. elder_event_refusals: one row per event her phone would not show (a signature
--    that does not verify, a phone not paired yet, data it cannot read, an older
--    version than the one it holds, a deletion it cannot verify, or an old copy of an
--    event it saw deleted), with the refused sig. A row only counts while its sig equals the event's sig, so saving
--    the event again (a new sig) clears it without the phone deleting anything.
-- 4. Guards. Phone and family use the same key, so table grants cannot tell them
--    apart (as in 010); these triggers hold for every caller with that key:
--    * events: id, elder and created_at never change, and the id is bound to the
--      elder; a new event starts active; a deleted event never comes back and keeps
--      its content; only its deletion can be signed again (a newer signed_at), which
--      restarts its 30 days; a PATCH that changes nothing signed changes nothing at
--      all, not even updated_at; signed_at rises on every signed change (an older
--      signed version cannot be put back) and is never more than a day ahead of the
--      database clock; the database sets
--      schedule_changed_at when the date, time or repeat change, and then removes
--      that event's acks from yesterday on (the phone sends them again for notices
--      it already gave).
--    * acks: elder_id is copied from the event; only real occurrences of the event,
--      from 7 days ago to 2 days ahead; times are never ahead of the database clock
--      nor before the evening before the occurrence (20:00 of the day before in the
--      easternmost zone), and, once written, never change; an ack made for an older
--      schedule is skipped, not refused, so one stale row never makes the phone's
--      batch fail.
--    * text (a second layer under the signature): title 1-40 characters, place up
--      to 40, no control, invisible or look-alike digit characters, no links, and
--      no phone-shaped number of 9 or more digits joined by anything but letters in
--      the title and place together (dates such as 17/12/2026 and times such as
--      10:30 do not count).
--    * at most 300 active events per elder; a deleted event is kept as a tombstone,
--      at most 600 per elder (a new event makes room by removing the oldest
--      tombstones, so deleted rows never block new events); tombstones go after 30
--      days, one-off events 60 days after their date and after their last change of
--      date, time or repeat, acks after 400 days.
--
-- Privacy: whoever has the anon key can read the titles and places (for example a
-- medical specialty), exactly as with the medicine reminders. docs/AGENDA.md §9.
--
-- Same trust model as 002: the anon key ships inside the apps and works like a
-- family password; it reaches only the elders of the family in 002.
--
-- Safe to run more than once.
-- ============================================================================

-- ---- The text rule (docs/AGENDA.md §5). The apps and the phone run the same rule. ----

-- Control, invisible and look-alike digit characters (011's list, plus C1 controls and
-- digits that are not 0-9: full-width, superscript, circled, Arabic-Indic, mathematical).
create or replace function public.agenda_has_odd_char(p_text text)
returns boolean
language sql
immutable
as $$
    select p_text ~ '[[:cntrl:]\u0080-\u009F\u00AD\u034F\u061C\u115F\u1160\u17B4\u17B5\u180E\u200B-\u200F\u2028\u2029\u202A-\u202E\u2060-\u206F\u2800\u3164\uFEFF\uFFA0\uFFF9-\uFFFB\U000E0000-\U000E007F\u00B2\u00B3\u00B9\u0660-\u0669\u06F0-\u06F9\u0966-\u096F\u2070-\u2079\u2080-\u2089\u2460-\u249B\u24EA-\u24FF\u2776-\u2793\uFF10-\uFF19\U0001D7CE-\U0001D7FF]';
$$;

-- A link: a scheme, www., a domain with a path, or a known ending after a dot (also the
-- full-width and ideographic dots). Endings that are never Spanish words count with spaces
-- around the dot («caixabank. com»); any ending counts glued after the dot («x.es»,
-- «caixabank .es») or, with spaces after the dot, at the end of the text («bbva. es»), so
-- «Médico. Es a las 10» still passes.
create or replace function public.agenda_has_link(p_text text)
returns boolean
language sql
immutable
as $$
    select p_text ~* '([a-z]{2,10}://|www[ \u00A0\u202F]{0,2}[.\u3002\uFF0E\uFF61]|[a-z0-9-][.\u3002\uFF0E\uFF61][a-z]{2,}/|[a-z0-9-][ \u00A0\u202F]{0,2}[.\u3002\uFF0E\uFF61][ \u00A0\u202F]{0,2}(com|net|org|xyz|io|eu|gd|tk|ws|biz|icu|buzz|ru|cn|uk|ly|cf|gq|support|help|shop|store|click|bank|secure|services)(?![a-z0-9])|[a-z0-9-][ \u00A0\u202F]{0,2}[.\u3002\uFF0E\uFF61](com|net|org|es|info|xyz|top|ly|me|io|eu|gd|co|cc|tk|ws|biz|pro|click|link|online|site|app|shop|store|live|vip|bank|cat|gal|eus|fr|pt|uk|de|it|ru|cn|us|tv|to|be|ch|nl|ml|ga|cf|gq|buzz|icu|fun|club|bit|lat|mx|ar|cl|support|help|page|web|tech|center|services|secure|pay|cash|email|mobi|digital|cloud|news|today|space|website)(?![a-z0-9])|[a-z0-9-][ \u00A0\u202F]{0,2}[.\u3002\uFF0E\uFF61][ \u00A0\u202F]{1,2}(com|net|org|es|info|xyz|top|ly|me|io|eu|gd|co|cc|tk|ws|biz|pro|click|link|online|site|app|shop|store|live|vip|bank|cat|gal|eus|fr|pt|uk|de|it|ru|cn|us|tv|to|be|ch|nl|ml|ga|cf|gq|buzz|icu|fun|club|bit|lat|mx|ar|cl|support|help|page|web|tech|center|services|secure|pay|cash|email|mobi|digital|cloud|news|today|space|website)(?![a-z0-9 \u00A0\u202F]))';
$$;

-- A phone-shaped number: 9 or more digits joined by anything that is not a letter (spaces,
-- dots, commas, dashes, brackets, emoji...), once the dates and then the times are taken out.
-- A date or time glued to more digits (within 3 such characters) stays, so it still counts.
create or replace function public.agenda_has_phone(p_text text)
returns boolean
language sql
immutable
as $$
    select regexp_replace(
               regexp_replace(p_text,
                   '(?<![0-9])(?<![0-9][^0-9A-Za-z\u00AA\u00BA\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F]{1,3})((19|20)[0-9]{2}[./-](0?[1-9]|1[0-2])[./-](0?[1-9]|[12][0-9]|3[01])|(0?[1-9]|[12][0-9]|3[01])[./-](0?[1-9]|1[0-2])[./-]((19|20)[0-9]{2}|[0-9]{2})|(0?[1-9]|[12][0-9]|3[01])/(0?[1-9]|1[0-2]))(?![0-9])(?![^0-9A-Za-z\u00AA\u00BA\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F]{1,3}[0-9]{3})',
                   ' # ', 'g'),
               '(?<![0-9])(?<![0-9][^0-9A-Za-z\u00AA\u00BA\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F]{1,3})([01]?[0-9]|2[0-3])[.:hH][0-5][0-9](?![0-9])(?![^0-9A-Za-z\u00AA\u00BA\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F]{1,3}[0-9]{3})',
               ' # ', 'g')
           ~ '[0-9](?:[^0-9A-Za-z\u00AA\u00BA\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F]*[0-9]){8,}';
$$;

create or replace function public.agenda_text_ok(p_text text, p_min int, p_max int)
returns boolean
language sql
immutable
as $$
    select p_text is not null
       and char_length(p_text) <= p_max
       and char_length(btrim(p_text)) >= p_min
       and not public.agenda_has_odd_char(p_text)
       and not public.agenda_has_link(p_text)
       and not public.agenda_has_phone(p_text);
$$;

-- 1. Events ---------------------------------------------------------------------

-- An event id is bound to its elder (docs/AGENDA.md §2): its first 16 hex digits (8-4-4) are the
-- first 16 of sha256(elder_id || '/' || its last 17 characters, 4-12 with the dash). The family
-- apps make every new id this way; the id itself carries the binding, so it holds after a purge too
-- and needs no registry. 64 bits: no elder name can be searched to fit someone else's id.
-- agenda_event_id(elder, x) is x bound to elder (x already bound: x itself). convert_to is stable
-- only because conversions can be redefined; UTF8 to UTF8 never converts, so immutable holds.
create or replace function public.agenda_event_id(p_elder text, p_seed uuid)
returns uuid
language sql
immutable
as $$
    select (substr(h, 1, 8) || '-' || substr(h, 9, 4) || '-' || substr(h, 13, 4) || substr(p_seed::text, 19))::uuid
    from (select encode(sha256(convert_to(p_elder || '/' || substr(p_seed::text, 20), 'UTF8')), 'hex') as h) b;
$$;
create table if not exists public.elder_events (
    id uuid primary key default gen_random_uuid(),
    elder_id text not null references public.elders(id) on delete cascade,
    title text not null,
    place text not null default '',
    event_date date not null,
    event_time time,                       -- her wall clock; null = all day
    repeat text not null default 'none',
    remind_day_before boolean not null default true,
    remind_same_day boolean not null default true,
    lead_minutes smallint not null default 60,
    sig text not null,                     -- HMAC-SHA256, docs/AGENDA.md §3
    signed_at bigint not null,             -- epoch ms when a family app signed it
    active boolean not null default true,
    schedule_changed_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);
create index if not exists elder_events_elder_active_date
    on public.elder_events (elder_id, active, event_date);
alter table public.elder_events enable row level security;

alter table public.elder_events drop constraint if exists elder_events_title_ok;
alter table public.elder_events add constraint elder_events_title_ok check (public.agenda_text_ok(title, 1, 40));
alter table public.elder_events drop constraint if exists elder_events_place_ok;
alter table public.elder_events add constraint elder_events_place_ok check (public.agenda_text_ok(place, 0, 40));
-- A number cut in two between the title and the place.
alter table public.elder_events drop constraint if exists elder_events_together_ok;
alter table public.elder_events add constraint elder_events_together_ok
    check (not public.agenda_has_phone(title || ' ' || place));
alter table public.elder_events drop constraint if exists elder_events_repeat_ok;
alter table public.elder_events add constraint elder_events_repeat_ok check (repeat in ('none', 'weekly', 'yearly'));
alter table public.elder_events drop constraint if exists elder_events_lead_ok;
alter table public.elder_events add constraint elder_events_lead_ok check (lead_minutes in (15, 30, 60, 120, 180));
alter table public.elder_events drop constraint if exists elder_events_time_ok;
alter table public.elder_events add constraint elder_events_time_ok
    check (event_time is null or (extract(second from event_time) = 0 and event_time < time '24:00'));
alter table public.elder_events drop constraint if exists elder_events_date_ok;
alter table public.elder_events add constraint elder_events_date_ok
    check (event_date between date '1900-01-01' and date '2200-12-31');
alter table public.elder_events drop constraint if exists elder_events_id_ok;
alter table public.elder_events add constraint elder_events_id_ok
    check (id = public.agenda_event_id(elder_id, id));
alter table public.elder_events drop constraint if exists elder_events_sig_ok;
alter table public.elder_events add constraint elder_events_sig_ok
    check (sig ~ '^[A-Za-z0-9+/]{43}=$' and signed_at > 0);

-- id, elder and created_at are fixed; new events start active; every signed change (the switch to
-- deleted included) carries a new signature with a strictly newer signed_at (G5, G6, G9), at most a
-- day ahead; a deleted event never comes back and keeps its content (G7, G8); its deletion may be
-- signed again, which restarts its 30 days (G9); with the key, a PATCH that changes nothing signed
-- changes nothing at all, not even updated_at (G10); the database keeps the times.
create or replace function public.elder_events_guard()
returns trigger
language plpgsql
as $$
declare
    v_latest bigint := (extract(epoch from now()) * 1000)::bigint + 86400000;
begin
    if new.signed_at > v_latest then
        raise exception 'signed_at is ahead of the clock' using errcode = '22023';
    end if;
    if tg_op = 'INSERT' then
        if not new.active then
            raise exception 'a new event starts active' using errcode = '22023';
        end if;
        new.created_at := now();
        new.schedule_changed_at := now();
        new.updated_at := now();
        return new;
    end if;
    if current_user in ('anon', 'authenticated') then
        if new.id is distinct from old.id or new.elder_id is distinct from old.elder_id then
            raise exception 'an event cannot move to another elder' using errcode = '42501';
        end if;
        -- G7, G8: never back to active; a deleted row changes only by a new deletion signature
        if not old.active and (new.active or (new.sig = old.sig and new.signed_at = old.signed_at)) then
            return old;
        end if;
        -- G10: an echo (nothing signed changed) renews nothing: no updated_at for a conditional PATCH to trip on
        if old.active and new.active
           and (new.sig, new.signed_at, new.title, new.place, new.event_date, new.event_time, new.repeat,
                new.remind_day_before, new.remind_same_day, new.lead_minutes)
               is not distinct from
               (old.sig, old.signed_at, old.title, old.place, old.event_date, old.event_time, old.repeat,
                old.remind_day_before, old.remind_same_day, old.lead_minutes) then
            return old;
        end if;
    end if;
    if (new.active, new.sig, new.signed_at, new.title, new.place, new.event_date, new.event_time, new.repeat,
        new.remind_day_before, new.remind_same_day, new.lead_minutes)
       is distinct from
       (old.active, old.sig, old.signed_at, old.title, old.place, old.event_date, old.event_time, old.repeat,
        old.remind_day_before, old.remind_same_day, old.lead_minutes) then
        if new.signed_at <= old.signed_at then
            raise exception 'an older version of the event' using errcode = '22023';
        end if;
        if new.sig = old.sig then
            raise exception 'the event changed: sign it again' using errcode = '22023';
        end if;
    end if;
    if not new.active then
        -- G6, G9: a deletion signs (elder, id, signed_at) only; the row keeps the content it had
        new.title := old.title;
        new.place := old.place;
        new.event_date := old.event_date;
        new.event_time := old.event_time;
        new.repeat := old.repeat;
        new.remind_day_before := old.remind_day_before;
        new.remind_same_day := old.remind_same_day;
        new.lead_minutes := old.lead_minutes;
    end if;
    new.created_at := old.created_at;
    if (new.event_date, new.event_time, new.repeat) is distinct from (old.event_date, old.event_time, old.repeat) then
        new.schedule_changed_at := now();
    else
        new.schedule_changed_at := old.schedule_changed_at;
    end if;
    new.updated_at := now();
    return new;
end;
$$;

drop trigger if exists elder_events_guard on public.elder_events;
create trigger elder_events_guard
    before insert or update on public.elder_events
    for each row execute function public.elder_events_guard();

-- At most 300 active events per elder. Deleted events (tombstones) never block a new one:
-- past 600 tombstones, the oldest go to make room. An upsert of an event that already
-- exists is an update.
create or replace function public.elder_events_cap()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
    v_tombstones int;
begin
    -- RLS runs after BEFORE triggers: refuse other families' elders here first, so this
    -- definer function never counts, looks up or deletes their rows for the public key.
    if current_setting('role', true) in ('anon', 'authenticated')
       and not public.abuelo_is_pilot_elder(new.elder_id) then
        raise exception 'not allowed' using errcode = '42501';
    end if;
    if exists (select 1 from public.elder_events where id = new.id) then
        return new;
    end if;
    perform pg_advisory_xact_lock(hashtext('elder_events:' || new.elder_id));
    if (select count(*) from public.elder_events where elder_id = new.elder_id and active) >= 300 then
        raise exception 'too many events for this elder' using errcode = '54000';
    end if;
    select count(*) into v_tombstones from public.elder_events where elder_id = new.elder_id and not active;
    if v_tombstones >= 600 then
        delete from public.elder_events
        where id in (select id from public.elder_events
                     where elder_id = new.elder_id and not active
                     order by updated_at, id
                     limit v_tombstones - 599);
    end if;
    return new;
end;
$$;
revoke all on function public.elder_events_cap() from public;

drop trigger if exists elder_events_cap on public.elder_events;
create trigger elder_events_cap
    before insert on public.elder_events
    for each row execute function public.elder_events_cap();

-- 2. What her phone did -------------------------------------------------------------
create table if not exists public.elder_event_acks (
    event_id uuid not null references public.elder_events(id) on delete cascade,
    occurrence_date date not null,          -- the day of the event this row is about
    elder_id text not null references public.elders(id) on delete cascade,
    day_before_at timestamptz,              -- the evening notice was given
    same_day_at timestamptz,                -- the notice on the day was given
    spoken_at timestamptz,                  -- the voice first finished saying one
    seen_at timestamptz,                    -- she first opened it
    event_version timestamptz not null,     -- the schedule_changed_at the phone worked from
    phone_zone text not null default '',    -- her phone's time zone (IANA id), for the family's pill
    updated_at timestamptz not null default now(),
    primary key (event_id, occurrence_date)
);
create index if not exists elder_event_acks_elder_date on public.elder_event_acks (elder_id, occurrence_date);
alter table public.elder_event_acks enable row level security;
alter table public.elder_event_acks drop constraint if exists elder_event_acks_zone_ok;
alter table public.elder_event_acks add constraint elder_event_acks_zone_ok
    check (phone_zone ~ '^[A-Za-z0-9_+/-]{0,64}$');

-- Is p_day one of the days of an event (first day p_first, repeat p_repeat)?
-- Weekly: every 7 days from the first. Yearly: the same month and day, and a 29 February
-- falls on 28 February in years without one (java.time MonthDay.atYear).
create or replace function public.agenda_is_occurrence(p_first date, p_repeat text, p_day date)
returns boolean
language sql
immutable
as $$
    select case
        when p_day < p_first then false
        when p_repeat = 'none' then p_day = p_first
        when p_repeat = 'weekly' then (p_day - p_first) % 7 = 0
        when p_repeat = 'yearly' then
            (extract(month from p_day) = extract(month from p_first)
             and extract(day from p_day) = extract(day from p_first))
            or (extract(month from p_first) = 2 and extract(day from p_first) = 29
                and extract(month from p_day) = 2 and extract(day from p_day) = 28
                and extract(day from (make_date(extract(year from p_day)::int, 3, 1) - 1)) = 28)
        else false
    end;
$$;

-- A new date, time or repeat: what her phone said about the old one no longer counts.
create or replace function public.elder_events_reset_acks()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
    if new.schedule_changed_at is distinct from old.schedule_changed_at then
        delete from public.elder_event_acks
        where event_id = new.id and occurrence_date >= current_date - 1;
    end if;
    return null;
end;
$$;
revoke all on function public.elder_events_reset_acks() from public;

drop trigger if exists elder_events_reset_acks on public.elder_events;
create trigger elder_events_reset_acks
    after update on public.elder_events
    for each row execute function public.elder_events_reset_acks();

-- event and day fixed; elder_id from the event; real occurrences in a short window only; never ahead of the
-- clock and never before the evening before the occurrence (a time before that is dropped,
-- as if not sent); first time wins; stale rows skipped.
create or replace function public.elder_event_acks_guard()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
    v_elder text;
    v_first date;
    v_repeat text;
    v_version timestamptz;
    -- 20:00 of the day before, in the easternmost zone (UTC+14): no notice of this
    -- occurrence can be given, spoken or opened earlier, in any zone.
    v_earliest timestamptz;
begin
    -- A row keeps its event and day: copied first, so the lookup, the occurrence and version
    -- checks and the earliest time below are always those of the row's own occurrence (a PATCH
    -- that moves occurrence_date to an earlier day cannot store a time too early for this one).
    if tg_op = 'UPDATE' then
        new.event_id := old.event_id;
        new.occurrence_date := old.occurrence_date;
    end if;
    select e.elder_id, e.event_date, e.repeat, e.schedule_changed_at into v_elder, v_first, v_repeat, v_version
    from public.elder_events e where e.id = new.event_id;
    -- Another family's event reads as a missing one: no error that tells it exists.
    if not found or (current_setting('role', true) in ('anon', 'authenticated')
                     and not public.abuelo_is_pilot_elder(v_elder)) then
        return null;
    end if;
    if date_trunc('second', new.event_version) < date_trunc('second', v_version)
       or new.occurrence_date < greatest(v_first, current_date - 7)
       or new.occurrence_date > current_date + 2
       or not public.agenda_is_occurrence(v_first, v_repeat, new.occurrence_date) then
        return null;
    end if;
    new.elder_id := v_elder;
    v_earliest := ((new.occurrence_date - 1)::timestamp + interval '6 hours') at time zone 'UTC';
    -- least() skips nulls (least(null, now()) is now()), hence the case.
    new.day_before_at := case when new.day_before_at >= v_earliest then least(new.day_before_at, now()) end;
    new.same_day_at := case when new.same_day_at >= v_earliest then least(new.same_day_at, now()) end;
    new.spoken_at := case when new.spoken_at >= v_earliest then least(new.spoken_at, now()) end;
    new.seen_at := case when new.seen_at >= v_earliest then least(new.seen_at, now()) end;
    new.phone_zone := coalesce(new.phone_zone, '');
    if tg_op = 'UPDATE' then
        new.day_before_at := coalesce(old.day_before_at, new.day_before_at);
        new.same_day_at := coalesce(old.same_day_at, new.same_day_at);
        new.spoken_at := coalesce(old.spoken_at, new.spoken_at);
        new.seen_at := coalesce(old.seen_at, new.seen_at);
        new.event_version := greatest(old.event_version, new.event_version);
        if new.phone_zone = '' then
            new.phone_zone := old.phone_zone;
        end if;
    end if;
    new.updated_at := now();
    return new;
end;
$$;
revoke all on function public.elder_event_acks_guard() from public;

drop trigger if exists elder_event_acks_guard on public.elder_event_acks;
create trigger elder_event_acks_guard
    before insert or update on public.elder_event_acks
    for each row execute function public.elder_event_acks_guard();

-- 3. Events her phone would not show ------------------------------------------------
create table if not exists public.elder_event_refusals (
    event_id uuid primary key references public.elder_events(id) on delete cascade,
    elder_id text not null references public.elders(id) on delete cascade,
    sig text not null,                      -- the signature the phone refused
    reason text not null,                   -- signature | unpaired | invalid | older | deletion | deleted
    refused_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);
create index if not exists elder_event_refusals_elder on public.elder_event_refusals (elder_id);
alter table public.elder_event_refusals enable row level security;
alter table public.elder_event_refusals drop constraint if exists elder_event_refusals_reason_ok;
alter table public.elder_event_refusals add constraint elder_event_refusals_reason_ok
    check (reason in ('signature', 'unpaired', 'invalid', 'older', 'deletion', 'deleted') and char_length(sig) <= 64);

-- the event is fixed; elder_id from the event; the database's clock.
create or replace function public.elder_event_refusals_guard()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
    v_elder text;
begin
    -- A refusal keeps its event: copied first, so elder_id always comes from its own event.
    if tg_op = 'UPDATE' then
        new.event_id := old.event_id;
    end if;
    select e.elder_id into v_elder from public.elder_events e where e.id = new.event_id;
    -- Another family's event reads as a missing one: no error that tells it exists.
    if not found or (current_setting('role', true) in ('anon', 'authenticated')
                     and not public.abuelo_is_pilot_elder(v_elder)) then
        return null;
    end if;
    new.elder_id := v_elder;
    new.refused_at := now();
    new.updated_at := now();
    return new;
end;
$$;
revoke all on function public.elder_event_refusals_guard() from public;

drop trigger if exists elder_event_refusals_guard on public.elder_event_refusals;
create trigger elder_event_refusals_guard
    before insert or update on public.elder_event_refusals
    for each row execute function public.elder_event_refusals_guard();

-- Old rows go on every new event: deleted ones 30 days after they were last deleted (a deleted
-- row changes only when its deletion is signed again), one-off ones 60 days after their date and after their last
-- change of date, time or repeat (so moving an event into the past cannot make it go at
-- once; their acks and refusals with them), and acks older than 400 days.
create or replace function public.elder_events_prune()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
    delete from public.elder_events
    where (not active and updated_at < now() - interval '30 days')
       or (repeat = 'none' and event_date < current_date - 60 and schedule_changed_at < now() - interval '60 days');
    delete from public.elder_event_acks where occurrence_date < current_date - 400;
    return null;
end;
$$;
revoke all on function public.elder_events_prune() from public;

drop trigger if exists elder_events_prune on public.elder_events;
create trigger elder_events_prune
    after insert on public.elder_events
    for each statement execute function public.elder_events_prune();

-- 4. Access: the family of 002 only. Nobody deletes with the key. --------------------
drop policy if exists pilot_events_select on public.elder_events;
create policy pilot_events_select on public.elder_events
    for select to anon, authenticated
    using (public.abuelo_is_pilot_elder(elder_id));

drop policy if exists pilot_events_insert on public.elder_events;
create policy pilot_events_insert on public.elder_events
    for insert to anon, authenticated
    with check (public.abuelo_is_pilot_elder(elder_id));

drop policy if exists pilot_events_update on public.elder_events;
create policy pilot_events_update on public.elder_events
    for update to anon, authenticated
    using (public.abuelo_is_pilot_elder(elder_id))
    with check (public.abuelo_is_pilot_elder(elder_id));

-- The phone adds and updates acks (POST elder_event_acks?on_conflict=event_id,occurrence_date
-- with resolution=merge-duplicates); the family apps read.
drop policy if exists pilot_event_acks_select on public.elder_event_acks;
create policy pilot_event_acks_select on public.elder_event_acks
    for select to anon, authenticated
    using (public.abuelo_is_pilot_elder(elder_id));

drop policy if exists pilot_event_acks_insert on public.elder_event_acks;
create policy pilot_event_acks_insert on public.elder_event_acks
    for insert to anon, authenticated
    with check (public.abuelo_is_pilot_elder(elder_id));

drop policy if exists pilot_event_acks_update on public.elder_event_acks;
create policy pilot_event_acks_update on public.elder_event_acks
    for update to anon, authenticated
    using (public.abuelo_is_pilot_elder(elder_id))
    with check (public.abuelo_is_pilot_elder(elder_id));

-- The phone adds and updates refusals (POST elder_event_refusals?on_conflict=event_id with
-- resolution=merge-duplicates); the family apps read.
drop policy if exists pilot_event_refusals_select on public.elder_event_refusals;
create policy pilot_event_refusals_select on public.elder_event_refusals
    for select to anon, authenticated
    using (public.abuelo_is_pilot_elder(elder_id));

drop policy if exists pilot_event_refusals_insert on public.elder_event_refusals;
create policy pilot_event_refusals_insert on public.elder_event_refusals
    for insert to anon, authenticated
    with check (public.abuelo_is_pilot_elder(elder_id));

drop policy if exists pilot_event_refusals_update on public.elder_event_refusals;
create policy pilot_event_refusals_update on public.elder_event_refusals
    for update to anon, authenticated
    using (public.abuelo_is_pilot_elder(elder_id))
    with check (public.abuelo_is_pilot_elder(elder_id));

revoke all on public.elder_events from anon, authenticated;
grant select, insert, update on public.elder_events to anon, authenticated;
revoke all on public.elder_event_acks from anon, authenticated;
grant select, insert, update on public.elder_event_acks to anon, authenticated;
revoke all on public.elder_event_refusals from anon, authenticated;
grant select, insert, update on public.elder_event_refusals to anon, authenticated;

-- PostgREST picks up the new tables without a restart.
notify pgrst, 'reload schema';
