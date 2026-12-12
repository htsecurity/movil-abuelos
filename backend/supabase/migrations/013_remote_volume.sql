-- ============================================================================
-- 013 — Remote volume from the family apps
--
-- 1. elder_commands.kind also accepts 'set_volume': the family sets the minimum
--    volume of her phone in three groups (ring and notices, calls, radio and
--    voice). args is exactly {"ring":R,"call":C,"media":M}, signed like every
--    other order; the alarm (medicine reminders) always stays at the top.
--    Format and rules: docs/REMOTE_ORDERS.md §3.
--
-- The kinds already allowed are read from the current check constraint and kept
-- as they are, so this works on any earlier version of the table. Without the
-- table or the constraint it only raises a notice. If 'set_volume' is already
-- there it changes nothing.
--
-- Safe to run more than once.
-- ============================================================================

do $$
declare
    def text;
    kinds text[];
begin
    if to_regclass('public.elder_commands') is null then
        raise notice '013: public.elder_commands does not exist yet; run 010 first';
        return;
    end if;

    select pg_get_constraintdef(oid) into def
    from pg_constraint
    where conrelid = to_regclass('public.elder_commands')
      and conname = 'elder_commands_kind_check';
    if def is null then
        raise notice '013: elder_commands_kind_check not found; nothing changed';
        return;
    end if;

    select array_agg(m[1]) into kinds
    from regexp_matches(def, '''([a-z_]+)''', 'g') as m;
    if kinds is null or array_length(kinds, 1) is null then
        raise notice '013: no kinds found in elder_commands_kind_check; nothing changed';
        return;
    end if;
    if 'set_volume' = any(kinds) then
        return; -- already allowed
    end if;

    kinds := kinds || 'set_volume'::text;
    alter table public.elder_commands drop constraint elder_commands_kind_check;
    -- An "in (...)" list, like 010: Postgres shows it with each kind quoted, so the
    -- regexp above still finds them on the next run (and in later migrations).
    execute format('alter table public.elder_commands add constraint elder_commands_kind_check '
                   'check (kind in (%s))',
                   (select string_agg(quote_literal(k), ', ') from unnest(kinds) as k));
end
$$;
