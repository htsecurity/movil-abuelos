-- ============================================================================
-- AbueloOS: lista de espera de la web (GitHub Pages)
--
-- Pega este script entero en el SQL Editor de un proyecto NUEVO de Supabase
-- y pulsa Run. Se puede ejecutar otra vez: no borra las filas que ya haya.
--
-- No lo ejecutes en el proyecto de la app de la familia. Ahí la clave anon
-- puede leer y cambiar los datos de esa familia (migración 002), incluida la
-- última posición del móvil. Tampoco lo mezcles con backend/waitlist/waitlist.sql:
-- ese script cierra el INSERT y el formulario de la web dejaría de guardar.
--
-- La web (docs/assets/waitlist.js) inserta una fila en public.waitlist.
-- No llama a ninguna función. Las columnas son las que envía el formulario,
-- más id y created_at, que rellena la base de datos:
--   email, phone, contact_pref, name, province, for_whom, has_android,
--   source, consent, consent_version, created_at
-- El campo oculto contra robots no es una columna: si viene relleno, la web
-- no envía nada.
--
-- La clave anon (pública) solo puede INSERTAR. No puede SELECT, UPDATE ni
-- DELETE. Por eso se puede publicar en docs/config.js. La clave service_role
-- no: esa se salta estas reglas.
--
-- La web pide respuesta vacía (Prefer: return=minimal). Si pidiera la fila
-- de vuelta, haría falta SELECT, la lectura fallaría y Supabase desharía el alta.
--
-- Ver las altas: Table Editor → waitlist.
-- Exportar: SQL Editor, ejecuta el select del final de este archivo y descarga
-- el CSV.
-- ============================================================================

do $guard$
begin
  if not exists (select 1 from pg_roles where rolname = 'anon')
     or not exists (select 1 from pg_roles where rolname = 'authenticated') then
    raise exception 'Faltan los roles anon o authenticated. Ejecuta este script en el SQL Editor de Supabase.';
  end if;

  -- El script antiguo guarda el consentimiento en consent_at, no en consent.
  if exists (
    select 1 from information_schema.columns
     where table_schema = 'public' and table_name = 'waitlist' and column_name = 'consent_at'
  ) and not exists (
    select 1 from information_schema.columns
     where table_schema = 'public' and table_name = 'waitlist' and column_name = 'consent'
  ) then
    raise exception 'Este proyecto ya tiene la lista antigua (backend/waitlist/waitlist.sql). Crea un proyecto nuevo y ejecuta solo este archivo.';
  end if;
end
$guard$;

create table if not exists public.waitlist (
  id              uuid primary key default gen_random_uuid(),
  created_at      timestamptz not null default now(),
  email           text,
  phone           text,
  contact_pref    text,
  name            text,
  province        text,
  for_whom        text,
  has_android     text,
  source          text not null default 'directo',
  consent         boolean not null,
  consent_version text not null default 'v3-2026-12',
  constraint waitlist_email_unique unique (email),
  constraint waitlist_email_or_phone check (email is not null or phone is not null),
  constraint waitlist_consent_true check (consent is true),
  constraint waitlist_email_shape check (
    email is null or (
      char_length(email) between 3 and 254
      and email = lower(email)
      and email ~ '^[a-z0-9._%+''-]{1,64}@([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$'
      and email !~ '\.\.'
      and email !~ '^\.'
      and email !~ '\.@'
    )
  ),
  constraint waitlist_phone_shape check (
    phone is null or (
      phone ~ '^\+[1-9][0-9]{7,14}$'
      and (phone !~ '^\+34' or phone ~ '^\+34[6789][0-9]{8}$')
    )
  ),
  constraint waitlist_contact_pref_ok check (
    contact_pref is null or contact_pref in ('correo', 'llamada', 'whatsapp')
  ),
  constraint waitlist_name_len check (
    name is null or (char_length(name) between 1 and 80 and name !~ '[[:cntrl:]]')
  ),
  constraint waitlist_province_len check (
    province is null or (char_length(province) between 1 and 60 and province !~ '[[:cntrl:]]')
  ),
  constraint waitlist_for_whom_ok check (
    for_whom is null or for_whom in ('madre_padre', 'abuela_abuelo', 'otra_persona')
  ),
  constraint waitlist_has_android_ok check (
    has_android is null or has_android in ('usa_el_suyo', 'quiere_uno_nuevo', 'no_lo_se')
  ),
  constraint waitlist_source_shape check (
    char_length(source) between 1 and 60
    and source ~ '^[A-Za-z0-9_.-]+$'
  ),
  constraint waitlist_consent_version_len check (
    char_length(consent_version) between 1 and 40
  )
);

comment on table public.waitlist is
  'Altas de la web de AbueloOS. La clave anon solo puede insertar.';
comment on column public.waitlist.email is
  'Correo en minúsculas. Único. Vacío si la persona solo dejó el teléfono (varios vacíos sí caben).';
comment on column public.waitlist.phone is
  'Teléfono internacional, por ejemplo +34600111222. La web convierte el móvil español de 9 cifras.';
comment on column public.waitlist.consent_version is
  'Versión del aviso de privacidad que aceptó. La base la fija en v3-2026-12.';
comment on column public.waitlist.source is
  'De dónde llegó la visita (ref, utm_source o el dominio). Como mucho 60 caracteres.';

create index if not exists waitlist_created_at_idx on public.waitlist (created_at desc);

-- Normaliza antes de las comprobaciones. Así "Ana@Correo.es" y "ana@correo.es"
-- chocan con la misma clave única, y nadie elige la fecha ni la versión del aviso.
create schema if not exists waitlist_private;
revoke all on schema waitlist_private from public;
comment on schema waitlist_private is
  'Funciones internas de la lista. No está en la API (solo el esquema public).';

create or replace function waitlist_private.waitlist_prepare()
returns trigger
language plpgsql
set search_path = pg_catalog
as $$
begin
  new.id := gen_random_uuid();
  new.created_at := now();
  new.consent_version := 'v3-2026-12';

  new.email := nullif(lower(btrim(coalesce(new.email, ''))), '');
  new.phone := nullif(btrim(coalesce(new.phone, '')), '');
  new.contact_pref := nullif(btrim(coalesce(new.contact_pref, '')), '');
  new.for_whom := nullif(btrim(coalesce(new.for_whom, '')), '');
  new.has_android := nullif(btrim(coalesce(new.has_android, '')), '');
  new.name := nullif(btrim(regexp_replace(coalesce(new.name, ''), '[[:space:][:cntrl:]]+', ' ', 'g')), '');
  new.province := nullif(btrim(regexp_replace(coalesce(new.province, ''), '[[:space:][:cntrl:]]+', ' ', 'g')), '');
  new.source := nullif(regexp_replace(coalesce(new.source, ''), '[^A-Za-z0-9_.-]', '', 'g'), '');
  if new.source is null then
    new.source := 'directo';
  end if;

  return new;
end;
$$;

revoke all on function waitlist_private.waitlist_prepare() from public;
grant usage on schema waitlist_private to anon;
grant execute on function waitlist_private.waitlist_prepare() to anon;

drop trigger if exists waitlist_prepare_row on public.waitlist;
create trigger waitlist_prepare_row
  before insert on public.waitlist
  for each row execute function waitlist_private.waitlist_prepare();

-- Cerrado por defecto. Solo se abre el INSERT para anon.
alter table public.waitlist enable row level security;
revoke all on table public.waitlist from public, anon, authenticated;
grant insert on table public.waitlist to anon;

drop policy if exists waitlist_insert_anon on public.waitlist;
create policy waitlist_insert_anon
  on public.waitlist
  for insert
  to anon
  with check (true);

-- Sin políticas de SELECT, UPDATE ni DELETE: anon no puede hacer nada de eso.
-- service_role (el panel de Supabase) se salta estas reglas y sí puede leer.

notify pgrst, 'reload schema';

-- Para exportar, ejecuta solo esto y descarga el CSV. No borra nada.
-- select created_at, email, phone, contact_pref, name, province,
--        for_whom, has_android, source, consent_version
--   from public.waitlist
--  order by created_at desc;
