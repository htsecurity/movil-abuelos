-- ============================================================================
-- Her agenda: rules test for 014 (run after 014_elder_events.sql)
--
--   psql "$DB_URL" -v ON_ERROR_STOP=1 -f backend/supabase/tests/elder_events_check.sql
--
-- One transaction, rolled back at the end. Own elders: casa_prueba in the family
-- of 002 and casa_otra in a family of its own. Cases run as anon; each DO block
-- raises 'Tn failed' on a wrong outcome. Prints AGENDA RULES OK.
-- The database cannot check a signature (it never sees the pairing code), so the
-- rows here carry a well-formed made-up sig; the phone does the real check.
-- ============================================================================

\set ON_ERROR_STOP 1
begin;

-- A well-formed signature (44 base64 characters) and a second one, for edits.
create temporary table agenda_sig (k int primary key, sig text);
insert into agenda_sig values
    (1, 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA='),
    (2, 'BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=');
grant select on agenda_sig to anon;

insert into public.families (id, name) values
    ('00000000-0000-0000-0000-000000000001', 'Casa'),
    ('00000000-0000-0000-0000-0000000000f8', 'Casa otra familia')
on conflict (id) do nothing;
insert into public.elders (id, family_id, name) values
    ('casa_prueba', '00000000-0000-0000-0000-000000000001', 'Prueba'),
    ('casa_otra',   '00000000-0000-0000-0000-0000000000f8', 'Otra');
insert into public.elder_events (id, elder_id, title, event_date, event_time, sig, signed_at) values
    (public.agenda_event_id('casa_otra', 'eeeeeeee-0000-4000-8000-0000000000f8'), 'casa_otra', 'Otra cita', current_date + 1, '10:00',
     'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=', 1);
-- Rows whose times only the owner can age (the guards keep them otherwise).
set local session_replication_role = replica;
insert into public.elder_events (id, elder_id, title, event_date, active, updated_at, schedule_changed_at, sig, signed_at) values
    (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000d1'), 'casa_prueba', 'Borrada hace mucho', current_date + 5, false,
     now() - interval '40 days', now() - interval '40 days', 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=', 1),
    (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000d2'), 'casa_prueba', 'Pasada hace mucho', current_date - 61, true,
     now() - interval '61 days', now() - interval '61 days', 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=', 1),
    (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1'), 'casa_prueba', 'Revisión de la vista', current_date + 1, true,
     now() - interval '2 days', now() - interval '2 days', 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=', 1),
    (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000a1'), 'casa_prueba', 'Gimnasia', current_date - 14, true,
     now() - interval '20 days', now() - interval '20 days', 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=', 1);
update public.elder_events set repeat = 'weekly' where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000a1');  -- triggers off
insert into public.elder_event_acks (event_id, occurrence_date, elder_id, day_before_at, event_version) values
    (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1'), current_date + 1, 'casa_prueba', now() - interval '1 day',
     now() - interval '2 days');
set local session_replication_role = origin;

set local role anon;

-- T1 a timed event, as the family app sends it (no active, no times; signed)
do $$
begin
    insert into public.elder_events (id, elder_id, title, place, event_date, event_time, repeat, lead_minutes, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001'), 'casa_prueba', 'Médico de cabecera', 'Centro de salud',
            current_date, '10:00', 'none', 60, (select sig from agenda_sig where k = 1), 1765900000000);
    if not exists (select 1 from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001') and active)
    then raise exception 'T1 failed: event not saved'; end if;
end $$;

-- T1b no signature, a malformed one, or no signed_at [not null / check]
do $$
begin
    begin
        insert into public.elder_events (id, elder_id, title, event_date, signed_at) values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Sin firma', current_date, 1);
        raise exception 'T1b failed: unsigned event accepted';
    exception when not_null_violation then null;
    end;
    begin
        insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at) values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Mala', current_date, 'abc', 1);
        raise exception 'T1b failed: malformed sig accepted';
    exception when check_violation then null;
    end;
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Sin hora de firma', current_date, (select sig from agenda_sig where k = 1), 0);
    raise exception 'T1b failed: signed_at 0 accepted';
exception when check_violation then null;
end $$;

-- T2 a link in the title [check]
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Mira www.timo.com', current_date, (select sig from agenda_sig where k = 1), 1);
    raise exception 'T2 failed: link accepted';
exception when check_violation then null;
end $$;

-- T3 a phone number in the place, and one cut between title and place [check]
do $$
begin
    begin
        insert into public.elder_events (id, elder_id, title, place, event_date, sig, signed_at)
        values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Banco', 'Llama al 612 34 56 78', current_date, (select sig from agenda_sig where k = 1), 1);
        raise exception 'T3 failed: phone number accepted';
    exception when check_violation then null;
    end;
    insert into public.elder_events (id, elder_id, title, place, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Llame urgente al 612 345', '678 (banco)', current_date, (select sig from agenda_sig where k = 1), 1);
    raise exception 'T3 failed: number cut in two accepted';
exception when check_violation then null;
end $$;

-- T4 an invisible right-to-left mark [check]
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', E'Cita\u202E', current_date, (select sig from agenda_sig where k = 1), 1);
    raise exception 'T4 failed: invisible character accepted';
exception when check_violation then null;
end $$;

-- T5 empty and 41-character titles [check]
do $$
begin
    begin
        insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
        values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', '   ', current_date, (select sig from agenda_sig where k = 1), 1);
        raise exception 'T5 failed: blank title accepted';
    exception when check_violation then null;
    end;
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', repeat('a', 41), current_date, (select sig from agenda_sig where k = 1), 1);
    raise exception 'T5 failed: 41 characters accepted';
exception when check_violation then null;
end $$;

-- T6 lead 45, a time with seconds, repeat daily [check]; a new event sent deleted [22023]
do $$
begin
    begin
        insert into public.elder_events (id, elder_id, title, event_date, lead_minutes, sig, signed_at)
        values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'X', current_date, 45, (select sig from agenda_sig where k = 1), 1);
        raise exception 'T6 failed: lead 45 accepted';
    exception when check_violation then null;
    end;
    begin
        insert into public.elder_events (id, elder_id, title, event_date, event_time, sig, signed_at)
        values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'X', current_date, '10:00:30', (select sig from agenda_sig where k = 1), 1);
        raise exception 'T6 failed: seconds accepted';
    exception when check_violation then null;
    end;
    begin
        insert into public.elder_events (id, elder_id, title, event_date, active, sig, signed_at)
        values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'X', current_date, false, (select sig from agenda_sig where k = 1), 1);
        raise exception 'T6 failed: inactive insert accepted';
    exception when invalid_parameter_value then null;
    end;
    insert into public.elder_events (id, elder_id, title, event_date, repeat, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'X', current_date, 'daily', (select sig from agenda_sig where k = 1), 1);
    raise exception 'T6 failed: daily accepted';
exception when check_violation then null;
end $$;

-- T7 an event cannot move to another elder [42501]
do $$
begin
    update public.elder_events set elder_id = 'casa_otra' where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001');
    raise exception 'T7 failed: moved';
exception when insufficient_privilege then null;
end $$;

-- T8 the other family: not visible, no insert [RLS]
do $$
begin
    if exists (select 1 from public.elder_events where elder_id = 'casa_otra') then
        raise exception 'T8 failed: other family visible';
    end if;
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_otra', gen_random_uuid()), 'casa_otra', 'X', current_date, (select sig from agenda_sig where k = 1), 1);
    raise exception 'T8 failed: insert for the other family accepted';
exception when insufficient_privilege then null;
end $$;

-- T9 no delete with the key [grant]
do $$
begin
    delete from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001');
    raise exception 'T9 failed: delete allowed';
exception when insufficient_privilege then null;
end $$;

-- T10 deleted stays deleted, also through an upsert that sends active = true
do $$
declare v boolean;
begin
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000002'), 'casa_prueba', 'Peluquería', current_date + 4,
            (select sig from agenda_sig where k = 1), 1);
    update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 2), signed_at = signed_at + 1 where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000002');
    update public.elder_events set active = true where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000002');
    insert into public.elder_events (id, elder_id, title, event_date, active, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000002'), 'casa_prueba', 'Peluquería', current_date + 4, true,
            (select sig from agenda_sig where k = 1), 1)
    on conflict (id) do update set title = excluded.title, event_date = excluded.event_date, active = excluded.active;
    select active into v from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000002');
    if v then raise exception 'T10 failed: deleted event came back'; end if;
end $$;

-- T10b a signed field changed without a new signature [22023]; with a new one it passes
do $$
begin
    begin
        update public.elder_events set title = 'Médico de familia' where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001');
        raise exception 'T10b failed: edit without a new signature accepted';
    exception when invalid_parameter_value then null;
    end;
    update public.elder_events set title = 'Médico de familia', sig = (select sig from agenda_sig where k = 2),
        signed_at = 1765900000002
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001');
    if not exists (select 1 from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001') and title = 'Médico de familia')
    then raise exception 'T10b failed: signed edit lost'; end if;
end $$;

-- T11 the phone's ack: elder_id comes from the event, whatever it sends
do $$
declare v text;
begin
    insert into public.elder_event_acks (event_id, occurrence_date, elder_id, day_before_at, event_version, phone_zone)
    select id, event_date, 'casa_otra', now(), schedule_changed_at, 'Atlantic/Canary'
    from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001');
    select elder_id into v from public.elder_event_acks where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001');
    if v is distinct from 'casa_prueba' then raise exception 'T11 failed: elder_id %', v; end if;
end $$;

-- T12 first time wins, a time ahead of the clock is cut to now, explicit nulls change nothing
do $$
declare r record;
begin
    insert into public.elder_event_acks (event_id, occurrence_date, elder_id, day_before_at, same_day_at, spoken_at,
                                         seen_at, event_version, phone_zone)
    select id, event_date, 'casa_prueba', now() - interval '1 hour', null, null, now() + interval '3 days',
           schedule_changed_at, ''
    from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001')
    on conflict (event_id, occurrence_date) do update
        set day_before_at = excluded.day_before_at, same_day_at = excluded.same_day_at,
            spoken_at = excluded.spoken_at, seen_at = excluded.seen_at,
            event_version = excluded.event_version, phone_zone = excluded.phone_zone;
    select * into r from public.elder_event_acks where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001');
    if r.day_before_at <> now() then raise exception 'T12 failed: first time overwritten (%)', r.day_before_at; end if;
    if r.seen_at > now() then raise exception 'T12 failed: future seen_at kept'; end if;
    if r.phone_zone <> 'Atlantic/Canary' then raise exception 'T12 failed: zone lost (%)', r.phone_zone; end if;
end $$;

-- T13 skipped, not refused: an older schedule, an unknown event, a day far ahead, a day that is
-- not an occurrence (weekly + 1 day), and an occurrence older than 7 days
do $$
declare n int;
begin
    insert into public.elder_event_acks (event_id, occurrence_date, elder_id, same_day_at, event_version) values
        (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1'), current_date + 1, 'casa_prueba', now(), now() - interval '9 days'),
        (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-00000000dead'), current_date, 'casa_prueba', now(), now()),
        (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001'), current_date + 30, 'casa_prueba', now(), now()),
        (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000a1'), current_date - 6, 'casa_prueba', now(), now()),
        (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000a1'), current_date - 14, 'casa_prueba', now(), now());
    select count(*) into n from public.elder_event_acks where same_day_at is not null;
    if n <> 0 then raise exception 'T13 failed: % stale rows written', n; end if;
    -- and a real occurrence inside the window is written
    insert into public.elder_event_acks (event_id, occurrence_date, elder_id, same_day_at, event_version)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000a1'), current_date - 7, 'casa_prueba', now(), now());
    if not exists (select 1 from public.elder_event_acks where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000a1'))
    then raise exception 'T13 failed: weekly occurrence refused'; end if;
end $$;

-- T14 an ack for the other family's event is skipped like one for a missing event: no row and no
-- error that would tell the public key the event exists
do $$
begin
    insert into public.elder_event_acks (event_id, occurrence_date, elder_id, seen_at, event_version)
    values (public.agenda_event_id('casa_otra', 'eeeeeeee-0000-4000-8000-0000000000f8'), current_date + 1, 'casa_prueba', now(), now());
    if exists (select 1 from public.elder_event_acks where event_id = public.agenda_event_id('casa_otra', 'eeeeeeee-0000-4000-8000-0000000000f8'))
    then raise exception 'T14 failed: ack for the other family written'; end if;
end $$;

-- T15 a title edit keeps the acks; a new time removes them from yesterday on
do $$
declare n int;
begin
    update public.elder_events set title = 'Revisión de los ojos', sig = (select sig from agenda_sig where k = 2), signed_at = 3
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1');
    select count(*) into n from public.elder_event_acks where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1');
    if n <> 1 then raise exception 'T15 failed: title edit removed acks'; end if;
    if (select schedule_changed_at from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1')) = now()
    then raise exception 'T15 failed: title edit changed the schedule'; end if;
    update public.elder_events set event_time = '12:00', sig = (select sig from agenda_sig where k = 1), signed_at = 4
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1');
    select count(*) into n from public.elder_event_acks where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1');
    if n <> 0 then raise exception 'T15 failed: new time kept old acks'; end if;
    if (select schedule_changed_at from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1')) <> now()
    then raise exception 'T15 failed: schedule_changed_at not set'; end if;
end $$;

-- T16 the family cannot set the database's times
do $$
begin
    update public.elder_events set created_at = now() - interval '5 years', schedule_changed_at = now() - interval '5 years'
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001');
    if (select created_at from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001')) <> now() then
        raise exception 'T16 failed: created_at changed'; end if;
    if (select schedule_changed_at from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001')) <> now() then
        raise exception 'T16 failed: schedule_changed_at changed'; end if;
end $$;

-- T17 old rows went with the inserts above (looked at as the owner: anon cannot see deleted rows' age)
reset role;
do $$
begin
    if exists (select 1 from public.elder_events where id in (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000d1'), public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000d2')))
    then raise exception 'T17 failed: old rows not pruned'; end if;
end $$;
set local role anon;

-- T18 refusals: elder_id and time from the database; unknown event skipped; other family refused;
-- no delete; only the known reasons
do $$
declare r record;
begin
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason, refused_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001'), 'casa_otra', (select sig from agenda_sig where k = 1), 'signature',
            now() + interval '5 days')
    on conflict (event_id) do update set sig = excluded.sig, reason = excluded.reason, refused_at = excluded.refused_at;
    select * into r from public.elder_event_refusals where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001');
    if r.elder_id <> 'casa_prueba' or r.refused_at <> now() then raise exception 'T18 failed: % %', r.elder_id, r.refused_at; end if;
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-0000000000c1'), 'casa_prueba', 'x', 'unpaired')
    on conflict (event_id) do update set sig = excluded.sig, reason = excluded.reason;
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-00000000dead'), 'casa_prueba', 'x', 'signature');
    if exists (select 1 from public.elder_event_refusals where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-00000000dead'))
    then raise exception 'T18 failed: refusal for an unknown event written'; end if;
    -- the other family's event reads as a missing one: skipped, no error
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (public.agenda_event_id('casa_otra', 'eeeeeeee-0000-4000-8000-0000000000f8'), 'casa_prueba', 'x', 'signature');
    if exists (select 1 from public.elder_event_refusals where event_id = public.agenda_event_id('casa_otra', 'eeeeeeee-0000-4000-8000-0000000000f8'))
    then raise exception 'T18 failed: refusal for the other family written'; end if;
    begin
        delete from public.elder_event_refusals;
        raise exception 'T18 failed: delete allowed';
    exception when insufficient_privilege then null;
    end;
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000002'), 'casa_prueba', 'x', 'because');
    raise exception 'T18 failed: unknown reason accepted';
exception when check_violation then null;
end $$;

-- T18b her phone accepted an event it had refused, or finds a refusal of a sig it verifies: the same
-- upsert with sig '' clears it (no delete needed), so the refusal no longer matches the event's sig and
-- the family apps stop showing it
do $$
declare n int;
begin
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001'), 'casa_prueba',
            (select sig from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001')), 'signature')
    on conflict (event_id) do update set sig = excluded.sig, reason = excluded.reason;
    select count(*) into n from public.elder_event_refusals r join public.elder_events e on e.id = r.event_id
    where r.event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001') and r.sig = e.sig;
    if n <> 1 then raise exception 'T18b failed: the refusal of this very sig does not count (%)', n; end if;
    -- her phone reads its elder's refusals with the key on every sync and clears one whose sig it verifies
    select count(*) into n from public.elder_event_refusals
    where elder_id = 'casa_prueba' and event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001') and sig <> '';
    if n <> 1 then raise exception 'T18b failed: the phone cannot read the refusal to clear it (%)', n; end if;
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001'), 'casa_prueba', '', 'signature')
    on conflict (event_id) do update set sig = excluded.sig, reason = excluded.reason;
    select count(*) into n from public.elder_event_refusals r join public.elder_events e on e.id = r.event_id
    where r.event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001') and r.sig = e.sig;
    if n <> 0 then raise exception 'T18b failed: a cleared refusal still matches'; end if;
    if not exists (select 1 from public.elder_event_refusals
                   where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001') and sig = '') then
        raise exception 'T18b failed: the clear was not kept';
    end if;
end $$;

-- T19 at most 300 active events (an upsert of one that exists still works at the cap); deleted
-- events never block a new one: past 600 tombstones the oldest make room
do $$
declare n int;
begin
    select count(*) into n from public.elder_events where elder_id = 'casa_prueba' and active;
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    select public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Cita ' || g, current_date + 10, (select sig from agenda_sig where k = 1), 1
    from generate_series(1, 300 - n) g;
    insert into public.elder_events (id, elder_id, title, place, event_date, event_time, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000001'), 'casa_prueba', 'Médico de familia', 'Centro de salud',
            current_date, '11:00', (select sig from agenda_sig where k = 1), 1765900000005)
    on conflict (id) do update set event_time = excluded.event_time, sig = excluded.sig, signed_at = excluded.signed_at;
    begin
        insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
        values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Una más', current_date, (select sig from agenda_sig where k = 1), 1);
        raise exception 'T19 failed: 301st active event accepted';
    exception when program_limit_exceeded then null;
    end;
    update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 2), signed_at = signed_at + 1 where elder_id = 'casa_prueba' and title like 'Cita %' and active;
    -- add and delete until the elder has 700 tombstones' worth of deletions, few events active
    for i in 1..3 loop
        insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
        select public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Otra ' || g, current_date + 11, (select sig from agenda_sig where k = 1), 1
        from generate_series(1, 250) g;
        update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 2), signed_at = signed_at + 1 where elder_id = 'casa_prueba' and title like 'Otra %' and active;
    end loop;
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Una más', current_date, (select sig from agenda_sig where k = 1), 1);
    if not exists (select 1 from public.elder_events where elder_id = 'casa_prueba' and title = 'Una más' and active) then
        raise exception 'T19 failed: tombstones blocked a new event';
    end if;
end $$;
reset role;
do $$
declare n int;
begin
    select count(*) into n from public.elder_events where elder_id = 'casa_prueba' and not active;
    if n > 600 then raise exception 'T19 failed: % tombstones kept', n; end if;
end $$;
set local role anon;

-- T20 real occurrences: 29 February falls on 28 February in a year without one
do $$
begin
    if not public.agenda_is_occurrence(date '1948-02-29', 'yearly', date '2027-02-28') then raise exception 'T20 failed: 2027-02-28'; end if;
    if public.agenda_is_occurrence(date '1948-02-29', 'yearly', date '2028-02-28') then raise exception 'T20 failed: 2028-02-28'; end if;
    if not public.agenda_is_occurrence(date '1948-02-29', 'yearly', date '2028-02-29') then raise exception 'T20 failed: 2028-02-29'; end if;
    if not public.agenda_is_occurrence(date '2026-12-01', 'weekly', date '2026-12-15') then raise exception 'T20 failed: weekly'; end if;
    if public.agenda_is_occurrence(date '2026-12-01', 'weekly', date '2026-12-16') then raise exception 'T20 failed: weekly +1'; end if;
    if public.agenda_is_occurrence(date '2026-12-01', 'none', date '2026-12-08') then raise exception 'T20 failed: one-off'; end if;
    if public.agenda_is_occurrence(date '2026-12-01', 'yearly', date '2025-12-01') then raise exception 'T20 failed: before'; end if;
end $$;

-- T21 the shared samples (docs/AGENDA.md §5, EventRulesSelfTest.TEXT_SAMPLES): same verdicts as the phone
do $$
declare r record;
begin
    for r in select * from (values
        (E'Médico de cabecera', true),
        (E'Dra. Martín', true),
        (E'Dra.Martín', true),
        (E'Cumple 80 años', true),
        (E'Misa 12:00', true),
        (E'Cita 2026-12-17', true),
        (E'Cita 17/12', true),
        (E'Ñandú & Cía.', true),
        (E'Revisión ojos (planta 2)', true),
        (E'Cita 2026-12-17 10:00', true),
        (E'ITV 17.12.2026 10.30', true),
        (E'Análisis 9.30 h, sala 612', true),
        (E'Calle Mayor 12, 28001', true),
        (E'Cumpleaños \U0001F382', true),
        (E'Cita en el banco con la tarjeta', true),
        (E'Rehabilitación 9.30 10.30 12.00', true),
        (E'Médico. Es a las 10', true),
        (E'Sr. De la Fuente', true),
        (E'Comida. Me recoge Paco', true),
        (E'Revisión 12 345 678', true),
        (E'Calle Alcalá 125, 3.º 2.ª, 28009', true),
        (E'timo.com/x', false),
        (E'Mira www.timo', false),
        (E'HTTPS://x', false),
        (E'correos.es', false),
        (E'Fiesta.Es el día', false),
        (E'Escriba a t.me/ayudabanco', false),
        (E'Verifique en caixa-seguridad.eu', false),
        (E'is.gd/abc123', false),
        (E'caixabank. com', false),
        (E'Banco 900 123 456', false),
        (E'Llama 612345678', false),
        (E'Llame al 612 - 345 - 678', false),
        (E'Llame al \uFF16\uFF11\uFF12\uFF13\uFF14\uFF15\uFF16\uFF17\uFF18', false),
        (E'612/345/678', false),
        (E'612.12.11.78', false),
        (E'Llame 12:30 612 34 56 78', false),
        (E'612\u00A0345\u00A0678', false),
        (E'612,345,678', false),
        (E'(612) 345 678', false),
        (E'612 \u2013 345 \u2013 678', false),
        (E'612\u00B7345\u00B7678', false),
        (E'612_345_678', false),
        (E'Llame 612 345  10:30  678', false),
        (E'Llame 612,12.11.78', false),
        (E'bbva. es', false),
        (E'caixabank .es', false),
        (E'caixa-ayuda.support', false),
        (E'santander.help', false),
        (E'bbva\u3002com', false),
        (E'bbva\uFF0Ees', false),
        (E'www .bbva', false),
        (E'7\U0001F382\u2013\uFF0E17/12/2026 88', false),
        (E'Tarta \U0001F382 de 7 velas, 17/12/2026', true),
        (E'Cita\u202E', false),
        (E'Tab\u0009here', false),
        (E'a\u0085b', false),
        (E'Sala \u2460', false),
        (E'   ', false)
    ) v(t, ok) loop
        if public.agenda_text_ok(r.t, 1, 40) is distinct from r.ok then
            raise exception 'T21 failed: %', r.t;
        end if;
    end loop;
    if not public.agenda_has_phone(E'Llame urgente al 612 345' || ' ' || E'678 (banco)') then
        raise exception 'T21 failed: number cut in two';
    end if;
end $$;

-- T22 the phone's real ack rows (EventStore.pendingAckRows): no elder_id, every key with explicit nulls,
-- one row of an unknown event in the same batch (skipped), then the same rows again (an upsert)
do $$
declare r record; v timestamptz;
begin
    insert into public.elder_events (id, elder_id, title, event_date, event_time, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000003'), 'casa_prueba', 'Podólogo', current_date, '09:30',
            (select sig from agenda_sig where k = 1), 1);
    select schedule_changed_at into v from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000003');
    for i in 1..2 loop
        insert into public.elder_event_acks (event_id, occurrence_date, event_version, phone_zone,
                                             day_before_at, same_day_at, spoken_at, seen_at)
        select (j->>'event_id')::uuid, (j->>'occurrence_date')::date, (j->>'event_version')::timestamptz,
               j->>'phone_zone', (j->>'day_before_at')::timestamptz, (j->>'same_day_at')::timestamptz,
               (j->>'spoken_at')::timestamptz, (j->>'seen_at')::timestamptz
        from jsonb_array_elements(jsonb_build_array(
            jsonb_build_object('event_id', public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000003'), 'occurrence_date', current_date,
                               'event_version', v, 'phone_zone', 'Europe/Madrid', 'day_before_at', now() - interval '1 hour',
                               'same_day_at', null, 'spoken_at', case when i = 2 then now() end, 'seen_at', null),
            jsonb_build_object('event_id', public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-00000000beef'), 'occurrence_date', current_date,
                               'event_version', v, 'phone_zone', 'Europe/Madrid', 'day_before_at', null,
                               'same_day_at', now(), 'spoken_at', null, 'seen_at', null))) j
        on conflict (event_id, occurrence_date) do update
            set day_before_at = excluded.day_before_at, same_day_at = excluded.same_day_at,
                spoken_at = excluded.spoken_at, seen_at = excluded.seen_at,
                event_version = excluded.event_version, phone_zone = excluded.phone_zone;
    end loop;
    select * into r from public.elder_event_acks where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000003');
    if r.elder_id <> 'casa_prueba' or r.day_before_at is null or r.spoken_at is null or r.phone_zone <> 'Europe/Madrid' then
        raise exception 'T22 failed: % % % %', r.elder_id, r.day_before_at, r.spoken_at, r.phone_zone;
    end if;
    if exists (select 1 from public.elder_event_acks where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-00000000beef')) then
        raise exception 'T22 failed: unknown event written';
    end if;
end $$;

-- T23 an older signed version cannot be put back, and signed_at is never more than a day
-- ahead [22023]
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, event_time, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000004'), 'casa_prueba', 'Médico', current_date + 3, '10:00',
            (select sig from agenda_sig where k = 1), 100);
    update public.elder_events set event_time = '11:00', sig = (select sig from agenda_sig where k = 2), signed_at = 200
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000004');
    begin
        update public.elder_events set event_time = '10:00', sig = (select sig from agenda_sig where k = 1), signed_at = 100
        where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000004');
        raise exception 'T23 failed: older version put back';
    exception when invalid_parameter_value then null;
    end;
    begin
        update public.elder_events set title = 'Banco', sig = (select sig from agenda_sig where k = 1),
            signed_at = 9223372036854775807
        where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000004');
        raise exception 'T23 failed: signed_at far ahead accepted';
    exception when invalid_parameter_value then null;
    end;
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Futura', current_date, (select sig from agenda_sig where k = 1),
            (extract(epoch from now()) * 1000)::bigint + 2 * 86400000);
    raise exception 'T23 failed: insert with signed_at two days ahead accepted';
exception when invalid_parameter_value then null;
end $$;

-- T24 (design): a deleted event keeps its content; a no-op PATCH changes nothing (updated_at
-- included); a re-signed deletion passes, keeps the content and renews updated_at; same or
-- smaller signed_at, or the same sig, is 22023
-- its own row: T23's DO block ends in an outer exception handler, which rolls back T23's row ...004
insert into public.elder_events (id, elder_id, title, event_date, event_time, sig, signed_at)
values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024'), 'casa_prueba', 'Médico', current_date + 3, '11:00',
        (select sig from agenda_sig where k = 2), 200);
update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 1), signed_at = 201
where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024');
reset role;
set local session_replication_role = replica;
update public.elder_events set updated_at = now() - interval '29 days' where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024');
set local session_replication_role = origin;
set local role anon;
do $$
begin
    -- G8: same sig and signed_at, content edits dropped, updated_at kept
    update public.elder_events set title = 'Otra cosa', event_date = current_date - 90
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024');
    update public.elder_events set active = false where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024');
    update public.elder_events set active = true where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024');
    begin  -- same sig, newer signed_at
        update public.elder_events set signed_at = 300 where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024');
        raise exception 'T24 failed: same sig re-sign accepted';
    exception when invalid_parameter_value then null;
    end;
    begin  -- new sig, same signed_at
        update public.elder_events set sig = (select sig from agenda_sig where k = 2) where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024');
        raise exception 'T24 failed: re-sign at the same signed_at accepted';
    exception when invalid_parameter_value then null;
    end;
    begin  -- new sig, older signed_at
        update public.elder_events set sig = (select sig from agenda_sig where k = 2), signed_at = 150 where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024');
        raise exception 'T24 failed: older re-sign accepted';
    exception when invalid_parameter_value then null;
    end;
end $$;
reset role;
do $$
begin
    if exists (select 1 from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024')
               and (active or title <> 'Médico' or updated_at > now() - interval '29 days' or event_date <> current_date + 3
                    or signed_at <> 201))
    then raise exception 'T24 failed: a deleted event changed without a new deletion signature'; end if;
end $$;
set local role anon;
do $$
begin
    -- G9: a re-signed deletion, content in the PATCH ignored
    update public.elder_events set title = 'Otra cosa', sig = (select sig from agenda_sig where k = 2), signed_at = 300
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024');
end $$;
reset role;
do $$
begin
    if not exists (select 1 from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000024')
               and not active and title = 'Médico' and signed_at = 300 and updated_at > now() - interval '1 minute'
               and sig = (select sig from agenda_sig where k = 2))
    then raise exception 'T24 failed: re-signed deletion not applied as designed'; end if;
end $$;
set local role anon;

-- T25 moving a one-off far into the past (as anyone with the key can) does not make it go at
-- the next insert: one-offs go 60 days after their date AND after their last schedule change
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000005'), 'casa_prueba', 'Análisis', current_date + 3,
            (select sig from agenda_sig where k = 1), 100);
    update public.elder_events set event_date = current_date - 90, sig = (select sig from agenda_sig where k = 2), signed_at = 101
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000005');
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Dispara la limpieza', current_date, (select sig from agenda_sig where k = 1), 1);
    if not exists (select 1 from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000005'))
    then raise exception 'T25 failed: re-dated event pruned at once'; end if;
end $$;

-- T26 an ack time before the evening before the occurrence is dropped (as if not sent), so a
-- made-up «seen» days early never blocks the phone's real one (the first time wins)
do $$
declare r record; v timestamptz;
begin
    insert into public.elder_events (id, elder_id, title, event_date, event_time, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000006'), 'casa_prueba', 'Visita', current_date + 2, '17:00',
            (select sig from agenda_sig where k = 1), 1);
    select schedule_changed_at into v from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000006');
    insert into public.elder_event_acks (event_id, occurrence_date, day_before_at, same_day_at, spoken_at, seen_at,
                                         event_version, phone_zone)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000006'), current_date + 2, now() - interval '2 days',
            now() - interval '2 days', now() - interval '2 days', now() - interval '2 days', v, 'Europe/Madrid');
    select * into r from public.elder_event_acks where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000006');
    if r.day_before_at is not null or r.same_day_at is not null or r.spoken_at is not null or r.seen_at is not null then
        raise exception 'T26 failed: early times kept';
    end if;
end $$;

-- T27 24:00 is not a time of day [check]
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, event_time, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', gen_random_uuid()), 'casa_prueba', 'Medianoche', current_date + 5, '24:00', (select sig from agenda_sig where k = 1), 1);
    raise exception 'T27 failed: 24:00 accepted';
exception when check_violation then null;
end $$;

-- T28 (design) S-B: a bare switch to deleted is 22023; a new sig at the same signed_at too; a new sig
-- with a newer signed_at passes and keeps the content even if the PATCH sent other content
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, event_time, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028'), 'casa_prueba', 'Dentista', current_date + 5, '09:00',
            (select sig from agenda_sig where k = 1), 500);
    begin
        update public.elder_events set active = false where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028');
        raise exception 'T28 failed: bare deactivation accepted';
    exception when invalid_parameter_value then null;
    end;
    begin
        update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 2)
        where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028');
        raise exception 'T28 failed: deactivation at the same signed_at accepted';
    exception when invalid_parameter_value then null;
    end;
    update public.elder_events set active = false, title = 'Cambiado', sig = (select sig from agenda_sig where k = 2), signed_at = 501
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028');
    if not exists (select 1 from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028')
                   and not active and title = 'Dentista' and signed_at = 501)
    then raise exception 'T28 failed: signed deletion not applied, or content changed'; end if;
end $$;

-- T29 (design) an edit with a new sig at the same signed_at is 22023
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000029'), 'casa_prueba', 'Farmacia', current_date + 5,
            (select sig from agenda_sig where k = 1), 600);
    update public.elder_events set title = 'Farmacia nueva', sig = (select sig from agenda_sig where k = 2)
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000029');
    raise exception 'T29 failed: edit at the same signed_at accepted';
exception when invalid_parameter_value then null;
end $$;

-- T30 (design) re-publish: after the owner purges a row, an insert of the old signed row with
-- on conflict do nothing puts it back active with a new schedule_changed_at; on an existing row it
-- changes nothing and raises nothing
reset role;
delete from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028');
set local role anon;
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, event_time, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028'), 'casa_prueba', 'Dentista', current_date + 5, '09:00',
            (select sig from agenda_sig where k = 1), 500)
    on conflict (id) do nothing;
    if not exists (select 1 from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028') and active
                   and signed_at = 500 and schedule_changed_at = now())
    then raise exception 'T30 failed: re-publish did not insert'; end if;
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028'), 'casa_prueba', 'Basura', current_date + 6,
            (select sig from agenda_sig where k = 2), 900)
    on conflict (id) do nothing;
    if not exists (select 1 from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028')
                   and title = 'Dentista' and signed_at = 500)
    then raise exception 'T30 failed: ignore-duplicates changed an existing row'; end if;
end $$;

-- T31 (design) the new refusal reasons
do $$
begin
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028'), 'casa_prueba', 'x', 'older')
    on conflict (event_id) do update set reason = excluded.reason;
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028'), 'casa_prueba', 'x', 'deletion')
    on conflict (event_id) do update set reason = excluded.reason;
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028'), 'casa_prueba', 'x', 'deleted')
    on conflict (event_id) do update set reason = excluded.reason;
    begin
        insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
        values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028'), 'casa_prueba', 'x', 'deleted2')
        on conflict (event_id) do update set reason = excluded.reason;
        raise exception 'T31 failed: unknown reason accepted';
    exception when check_violation then null;
    end;
end $$;

-- T34 (design) cascade: purging a tombstone removes its refusal row
update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 2), signed_at = 501
where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028');
reset role;
delete from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028');
do $$
begin
    if exists (select 1 from public.elder_event_refusals where event_id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028'))
    then raise exception 'T34 failed: refusal outlived its row'; end if;
end $$;
set local role anon;

-- T32 (design) replay: an old deletion (sig, signed_at) on a newer re-inserted active row is 22023
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028'), 'casa_prueba', 'Dentista', current_date + 5,
            (select sig from agenda_sig where k = 1), 700);
    update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 2), signed_at = 501
    where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000028');
    raise exception 'T32 failed: an old deletion replayed over a newer version';
exception when invalid_parameter_value then null;
end $$;

-- T33 (design) the cap and the re-publish: at 300 active rows an existing id still passes with on
-- conflict do nothing; the re-publish of a purged id is 54000, and lands once a row is deleted
reset role;
insert into public.elders (id, family_id, name) values ('casa_tope', '00000000-0000-0000-0000-000000000001', 'Tope');
set local role anon;
do $$
declare v_id uuid := public.agenda_event_id('casa_tope', 'eeeeeeee-0000-4000-8000-000000000033');
begin
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (v_id, 'casa_tope', 'Suya', current_date + 1, (select sig from agenda_sig where k = 1), 100);
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    select public.agenda_event_id('casa_tope', gen_random_uuid()), 'casa_tope', 'Relleno ' || g, current_date + 1, (select sig from agenda_sig where k = 2), 1
    from generate_series(1, 299) g;
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (v_id, 'casa_tope', 'Suya', current_date + 1, (select sig from agenda_sig where k = 1), 100)
    on conflict (id) do nothing;
    update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 2), signed_at = 101 where id = v_id;
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_tope', gen_random_uuid()), 'casa_tope', 'Relleno 300', current_date + 1, (select sig from agenda_sig where k = 2), 1);
end $$;
reset role;
delete from public.elder_events where id = public.agenda_event_id('casa_tope', 'eeeeeeee-0000-4000-8000-000000000033');
set local role anon;
do $$
declare v_id uuid := public.agenda_event_id('casa_tope', 'eeeeeeee-0000-4000-8000-000000000033');
begin
    if (select count(*) from public.elder_events where elder_id = 'casa_tope' and active) <> 300 then
        raise exception 'T33 failed: setup';
    end if;
    begin
        insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
        values (v_id, 'casa_tope', 'Suya', current_date + 1, (select sig from agenda_sig where k = 1), 100)
        on conflict (id) do nothing;
        raise exception 'T33 failed: re-publish accepted with the cap full';
    exception when program_limit_exceeded then null;
    end;
    update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 1), signed_at = 2 where elder_id = 'casa_tope' and title = 'Relleno 1';
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (v_id, 'casa_tope', 'Suya', current_date + 1, (select sig from agenda_sig where k = 1), 100)
    on conflict (id) do nothing;
    if not exists (select 1 from public.elder_events where id = v_id and active and signed_at = 100) then
        raise exception 'T33 failed: re-publish not inserted once there was room';
    end if;
end $$;

-- T35 (design) B1: with the key, a PATCH can move an active row before every window (junk sig, newer
-- signed_at); 014 cannot tell. Her phone's download and the family's (F7) have no date filter, so both
-- still get it; round 3's family filter did not. A junk deactivation then freezes the junk date into
-- the tombstone (G6), which is why no app may hide a tombstone by its own date.
do $$
declare v_id uuid := public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000035');
        n_all int; n_old_filter int;
begin
    insert into public.elder_events (id, elder_id, title, place, event_date, event_time, repeat, sig, signed_at)
    values (v_id, 'casa_prueba', 'Médico de cabecera', 'Centro de salud', current_date + 3, '10:00', 'weekly', (select sig from agenda_sig where k = 1), 1000);
    update public.elder_events set event_date = '2000-01-03', repeat = 'none', title = 'x', sig = (select sig from agenda_sig where k = 2),
           signed_at = signed_at + 1
    where id = v_id;
    select count(*) into n_all from public.elder_events where elder_id = 'casa_prueba' and active and id = v_id;
    select count(*) into n_old_filter from public.elder_events
    where elder_id = 'casa_prueba' and active and (repeat <> 'none' or event_date >= current_date - 7) and id = v_id;
    if n_all <> 1 or n_old_filter <> 0 then raise exception 'T35 failed: % %', n_all, n_old_filter; end if;
    update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 1), signed_at = signed_at + 1 where id = v_id;
    if not exists (select 1 from public.elder_events where id = v_id and not active and event_date = '2000-01-03'
                   and title = 'x') then
        raise exception 'T35 failed: the tombstone does not keep the last content';
    end if;
end $$;

-- T36 (design) B2: an id is bound to its elder: her event's id never fits under another pilot elder,
-- not even after her row is purged, an unbound id is refused, and her phone's re-publish lands
reset role;
insert into public.elders (id, family_id, name) values ('casa_prima', '00000000-0000-0000-0000-000000000001', 'Prima');
set local role anon;
do $$
declare v_id uuid := public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000036');
begin
    if public.agenda_event_id('casa_prueba', v_id) <> v_id then raise exception 'T36 failed: not idempotent'; end if;
    if public.agenda_event_id('casa_prima', v_id) = v_id then raise exception 'T36 failed: one id, two elders'; end if;
    insert into public.elder_events (id, elder_id, title, event_date, event_time, repeat, sig, signed_at)
    values (v_id, 'casa_prueba', 'Rehabilitación', current_date + 2, '09:30', 'weekly', (select sig from agenda_sig where k = 1), 1000);
    update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 2), signed_at = 1001 where id = v_id;
end $$;
reset role;
delete from public.elder_events where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000036');
set local role anon;
do $$
declare v_id uuid := public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000036');
begin
    begin
        insert into public.elder_events (id, elder_id, title, event_date, repeat, sig, signed_at)
        values (v_id, 'casa_prima', 'Basura', '2000-01-01', 'none', (select sig from agenda_sig where k = 2), 1);
        raise exception 'T36 failed: her id taken under another elder';
    exception when check_violation then null;
    end;
    begin
        insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
        values ('eeeeeeee-0000-4000-8000-000000000036', 'casa_prueba', 'Sin atar', current_date + 2, (select sig from agenda_sig where k = 1), 1);
        raise exception 'T36 failed: an unbound id accepted';
    exception when check_violation then null;
    end;
    insert into public.elder_events (id, elder_id, title, event_date, event_time, repeat, sig, signed_at)
    values (v_id, 'casa_prueba', 'Rehabilitación', current_date + 2, '09:30', 'weekly', (select sig from agenda_sig where k = 1), 1000)
    on conflict (id) do nothing;
    if not exists (select 1 from public.elder_events where id = v_id and elder_id = 'casa_prueba' and active
                   and signed_at = 1000) then
        raise exception 'T36 failed: re-publish did not land';
    end if;
end $$;

-- T37 (design) N1: with the key, an echo PATCH (nothing signed changed) renews nothing, so a family's
-- conditional PATCH on the updated_at it read still lands
do $$
begin
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000037'), 'casa_prueba', 'Peluquería',
            current_date + 4, (select sig from agenda_sig where k = 1), 1000);
end $$;
reset role;
set local session_replication_role = replica;
update public.elder_events set updated_at = now() - interval '1 day'
where id = public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000037');
set local session_replication_role = origin;
set local role anon;
do $$
declare v_id uuid := public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000037');
        v_seen timestamptz; n int;
begin
    select updated_at into v_seen from public.elder_events where id = v_id;
    update public.elder_events set title = title where id = v_id;
    update public.elder_events set active = true, sig = sig, signed_at = signed_at where id = v_id;
    if (select updated_at from public.elder_events where id = v_id) <> v_seen then
        raise exception 'T37 failed: an echo renewed updated_at';
    end if;
    update public.elder_events set active = false, sig = (select sig from agenda_sig where k = 2), signed_at = 1001 where id = v_id and updated_at = v_seen;
    get diagnostics n = row_count;
    if n <> 1 then raise exception 'T37 failed: the conditional deletion missed (% rows)', n; end if;
end $$;

-- T38 (design) N2: a no-op PATCH on a tombstone (G8) still answers with the row, unchanged: «one row
-- back» is not «landed»; a family app tells them apart by the sig it sent (F4)
do $$
declare v_id uuid := public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000037');
        r record; n int;
begin
    update public.elder_events set title = 'Otra' where id = v_id returning sig, signed_at, active, title into r;
    get diagnostics n = row_count;
    if n <> 1 or r.sig <> (select sig from agenda_sig where k = 2) or r.signed_at <> 1001 or r.active or r.title <> 'Peluquería' then
        raise exception 'T38 failed: % % % % %', n, r.sig, r.signed_at, r.active, r.title;
    end if;
end $$;

-- T39 (H1) an ack keeps its event and day: a PATCH that moves occurrence_date to an earlier real
-- occurrence (whose evening-before is earlier) cannot store a «seen» earlier than this occurrence
-- allows; the row stays on its own day
do $$
declare v_id uuid := public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000039');
        v timestamptz; r record; n int;
        v_earliest timestamptz := ((current_date)::timestamp + interval '6 hours') at time zone 'UTC';
begin
    insert into public.elder_events (id, elder_id, title, event_date, event_time, repeat, sig, signed_at)
    values (v_id, 'casa_prueba', 'Gimnasia', current_date - 6, '17:00', 'weekly', (select sig from agenda_sig where k = 1), 1);
    select schedule_changed_at into v from public.elder_events where id = v_id;
    insert into public.elder_event_acks (event_id, occurrence_date, event_version, phone_zone)
    values (v_id, current_date + 1, v, 'Europe/Madrid');
    update public.elder_event_acks set occurrence_date = current_date - 6, seen_at = now() - interval '3 days',
           day_before_at = now() - interval '3 days'
    where event_id = v_id and occurrence_date = current_date + 1;
    select count(*) into n from public.elder_event_acks where event_id = v_id;
    select * into r from public.elder_event_acks where event_id = v_id;
    if n <> 1 or r.occurrence_date <> current_date + 1 then
        raise exception 'T39 failed: the ack moved (% rows, %)', n, r.occurrence_date;
    end if;
    if r.seen_at < v_earliest or r.day_before_at < v_earliest then
        raise exception 'T39 failed: a time earlier than its occurrence allows: % %', r.seen_at, r.day_before_at;
    end if;
end $$;

-- T40 (H1) a refusal keeps its event: a PATCH that points it at another grandparent's event changes
-- neither its event nor its elder, so it never leaves her refusals GET
reset role;
insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
values (public.agenda_event_id('casa_prima', 'eeeeeeee-0000-4000-8000-000000000040'), 'casa_prima', 'De la prima',
        current_date + 3, (select sig from agenda_sig where k = 1), 1);
set local role anon;
do $$
declare v_id uuid := public.agenda_event_id('casa_prueba', 'eeeeeeee-0000-4000-8000-000000000040');
        v_other uuid := public.agenda_event_id('casa_prima', 'eeeeeeee-0000-4000-8000-000000000040');
        r record;
begin
    insert into public.elder_events (id, elder_id, title, event_date, sig, signed_at)
    values (v_id, 'casa_prueba', 'Podólogo', current_date + 3, (select sig from agenda_sig where k = 1), 1);
    insert into public.elder_event_refusals (event_id, elder_id, sig, reason)
    values (v_id, 'casa_prueba', (select sig from agenda_sig where k = 2), 'deletion');
    update public.elder_event_refusals set event_id = v_other where event_id = v_id;
    update public.elder_event_refusals set event_id = '00000000-0000-4000-8000-000000000000' where event_id = v_id;
    select * into r from public.elder_event_refusals where event_id = v_id;
    if r.event_id is null or r.elder_id <> 'casa_prueba' or r.reason <> 'deletion' then
        raise exception 'T40 failed: % %', r.event_id, r.elder_id;
    end if;
    if exists (select 1 from public.elder_event_refusals where event_id = v_other) then
        raise exception 'T40 failed: a refusal moved to another elder''s event';
    end if;
end $$;


reset role;
select 'AGENDA RULES OK' as result;
rollback;
