-- ============================================================================
-- ABUELOOS & ABUELOOS FAMILIA — Family cloud schema (Supabase)
-- Family #1 pre-seeded for: Carmen, Paco, Manolo y Pilar (familia de ejemplo)
-- ============================================================================

create extension if not exists "pgcrypto";

-- 1. Families
create table if not exists public.families (
    id uuid primary key default gen_random_uuid(),
    name text not null,
    invite_code text unique not null default encode(gen_random_bytes(4), 'hex'),
    created_at timestamptz not null default now()
);

-- 2. Family Members (Children / Grandchildren using the native SwiftUI iOS App)
create table if not exists public.family_members (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families(id) on delete cascade,
    user_id uuid not null, -- Supabase Auth UID
    role text not null default 'admin' check (role in ('admin', 'viewer')),
    display_name text not null,
    apns_voip_token text,
    apns_push_token text,
    created_at timestamptz not null default now(),
    unique (family_id, user_id)
);

-- 3. Elders (One row per grandparent & phone)
create table if not exists public.elders (
    id text primary key,
    family_id uuid not null references public.families(id) on delete cascade,
    name text not null,
    age int,
    secret_family_word text not null default '',
    show_radio_tile boolean not null default true,
    show_bank_tile boolean not null default false,
    show_whatsapp_tile boolean not null default false,
    auto_speakerphone boolean not null default true,
    block_unknown_callers boolean not null default false,
    doctor_window_until timestamptz,
    created_at timestamptz not null default now()
);

-- 4. Favorite Contacts & Speed-Dial Faces ([1], [2], [3] + Paginated Phonebook)
create table if not exists public.elder_contacts (
    id uuid primary key default gen_random_uuid(),
    elder_id text not null references public.elders(id) on delete cascade,
    name text not null,
    relation text not null default 'Familia',
    phone text not null,
    photo_url text,
    sort_order int not null default 0,
    is_speed_dial boolean not null default false,
    auto_answer boolean not null default false,
    created_at timestamptz not null default now()
);

-- 5. Contextual Post-Call Medication Reminders & Fasting Lab Alerts
create table if not exists public.elder_reminders (
    id uuid primary key default gen_random_uuid(),
    elder_id text not null references public.elders(id) on delete cascade,
    time_hm text not null,               -- e.g. '20:00'
    title text not null,                 -- e.g. 'Pastilla de la tensión'
    pillbox_photo_url text,              -- Real photo of the pharmacy box
    family_voice_audio_url text,         -- Real 4-sec voice clip recorded by daughter/grandson
    is_fasting_alert boolean not null default false, -- 'Analítica en ayunas - no desayunar'
    confirmed_date text not null default '',         -- 'YYYY-MM-DD' when elder taps SÍ
    active boolean not null default true,
    created_at timestamptz not null default now()
);

-- 6. Automatic Quiet Geofences (Church / Mass & Health Center automatic vibrate mode)
create table if not exists public.elder_geofences (
    id uuid primary key default gen_random_uuid(),
    elder_id text not null references public.elders(id) on delete cascade,
    name text not null,                  -- e.g. 'Parroquia San Pedro'
    kind text not null default 'church' check (kind in ('church', 'clinic', 'home')),
    latitude double precision not null,
    longitude double precision not null,
    radius_m double precision not null default 90.0,
    created_at timestamptz not null default now()
);

-- 7. Live Telemetry (GPS, Battery %, Charging Dock state, Morning 'Buenos días' Check-in)
create table if not exists public.elder_telemetry (
    elder_id text primary key references public.elders(id) on delete cascade,
    battery_percent int not null default 100,
    is_charging boolean not null default false,
    in_quiet_mode boolean not null default false,
    morning_checkin_date text not null default '',
    latitude double precision,
    longitude double precision,
    accuracy_m double precision,
    updated_at timestamptz not null default now()
);

-- Row-Level Security (RLS)
alter table public.families enable row level security;
alter table public.family_members enable row level security;
alter table public.elders enable row level security;
alter table public.elder_contacts enable row level security;
alter table public.elder_reminders enable row level security;
alter table public.elder_geofences enable row level security;
alter table public.elder_telemetry enable row level security;

-- Seed Family #1: Familia de ejemplo (Carmen, Paco, Manolo y Pilar)
with fam as (
    insert into public.families (id, name, invite_code)
    values ('00000000-0000-0000-0000-000000000001', 'Familia de ejemplo', 'ABUELO01')
    on conflict (id) do update set name = excluded.name
    returning id
)
insert into public.elders (id, family_id, name, age, show_bank_tile)
values
    ('carmen', '00000000-0000-0000-0000-000000000001', 'Carmen', 78, false),
    ('paco', '00000000-0000-0000-0000-000000000001', 'Paco', 81, false),
    ('manolo', '00000000-0000-0000-0000-000000000001', 'Manolo', 83, false),
    ('pilar', '00000000-0000-0000-0000-000000000001', 'Pilar', 80, false)
on conflict (id) do nothing;
