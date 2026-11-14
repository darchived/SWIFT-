-- ============================================================================
-- SWIFT ACCOUNT SYSTEM REBUILD - SUPABASE POSTGRES SCHEMA, RLS & RPC FUNCTIONS
-- Run in Supabase SQL Editor or via `supabase db push`
-- ============================================================================

create extension if not exists pgcrypto;

-- 1. PROFILES TABLE
create table if not exists public.profiles (
    id uuid primary key references auth.users(id) on delete cascade,
    username text not null,
    username_lower text generated always as (lower(trim(username))) stored,
    display_name text not null default 'Swift User',
    email text not null,
    email_verified boolean not null default false,
    bio text not null default 'Using SWIFT AI on Android',
    avatar_type text not null default 'builtin' check (avatar_type in ('builtin', 'custom')),
    builtin_avatar_id text not null default 'neural_core',
    avatar_url text,
    avatar_bg_hex text not null default '#1E293B',
    avatar_accent_hex text not null default '#38BDF8',
    avatar_decoration text not null default 'Pulse Ring',
    profile_theme text not null default 'Midnight Slate',
    last_username_change_at timestamptz,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint profiles_username_format check (username ~ '^[a-zA-Z0-9_]{3,24}$'),
    constraint profiles_display_name_len check (char_length(display_name) <= 60),
    constraint profiles_bio_len check (char_length(bio) <= 300)
);

create unique index if not exists idx_profiles_username_lower_unique
    on public.profiles(username_lower);

-- 2. USER PREFERENCES TABLE
create table if not exists public.user_preferences (
    user_id uuid primary key references public.profiles(id) on delete cascade,
    theme_mode text not null default 'dark',
    reduced_motion boolean not null default false,
    privacy_profile_visibility text not null default 'private' check (privacy_profile_visibility in ('private', 'friends', 'public')),
    privacy_show_stats boolean not null default true,
    privacy_show_bio boolean not null default true,
    privacy_chat_history_cloud_sync boolean not null default true,
    privacy_save_memory boolean not null default true,
    privacy_allow_diagnostics boolean not null default false,
    voice_provider text not null default 'android_tts' check (voice_provider in ('android_tts', 'elevenlabs')),
    voice_id text not null default 'default_male',
    voice_name text not null default 'Deep Masculine Default',
    voice_gender text not null default 'male',
    voice_style text not null default 'Natural',
    voice_speed double precision not null default 1.0,
    voice_pitch double precision not null default 0.58,
    voice_volume double precision not null default 1.0,
    voice_language text not null default 'en-US',
    voice_accent text not null default 'US English',
    elevenlabs_voice_id text not null default 'pNInz6obpgDQGcFmaJgB',
    app_settings_json jsonb not null default '{}'::jsonb,
    module_settings_json jsonb not null default '{}'::jsonb,
    floating_studio_json jsonb not null default '{}'::jsonb,
    updated_at timestamptz not null default now()
);

-- 3. ACCOUNT STATISTICS TABLE (Strictly isolated from conversations/memories; starts at 0)
create table if not exists public.account_statistics (
    user_id uuid primary key references public.profiles(id) on delete cascade,
    commands_count bigint not null default 0 check (commands_count >= 0),
    conversation_count bigint not null default 0 check (conversation_count >= 0),
    message_count bigint not null default 0 check (message_count >= 0),
    activity_count bigint not null default 0 check (activity_count >= 0),
    days_active bigint not null default 0 check (days_active >= 0),
    hours_saved double precision not null default 0 check (hours_saved >= 0),
    daily_commands bigint not null default 0 check (daily_commands >= 0),
    stats_reset_at timestamptz,
    updated_at timestamptz not null default now()
);

-- 4. CONVERSATIONS & MESSAGES TABLES
create table if not exists public.conversations (
    id text primary key,
    user_id uuid not null references public.profiles(id) on delete cascade,
    title text not null default 'New Chat',
    source text not null default 'app',
    is_deleted boolean not null default false,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create index if not exists idx_conversations_user_updated
    on public.conversations(user_id, updated_at desc);

create table if not exists public.messages (
    id text primary key,
    conversation_id text not null references public.conversations(id) on delete cascade,
    user_id uuid not null references public.profiles(id) on delete cascade,
    sender text not null check (sender in ('user', 'swift')),
    content text not null,
    source_label text,
    is_error boolean not null default false,
    is_local_fallback boolean not null default false,
    attached_file_name text,
    created_at timestamptz not null default now()
);

create index if not exists idx_messages_conversation_created
    on public.messages(conversation_id, created_at asc);

-- 5. LONG-TERM USER MEMORIES & KNOWLEDGE LIBRARY
create table if not exists public.user_memories (
    id text primary key,
    user_id uuid not null references public.profiles(id) on delete cascade,
    memory_key text not null,
    memory_value text not null,
    category text not null default 'PREFERENCE',
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create index if not exists idx_user_memories_user
    on public.user_memories(user_id, updated_at desc);

-- 6. CONNECTED ACCOUNTS (No passwords stored; OAuth metadata & scopes only)
create table if not exists public.connected_accounts (
    id text primary key,
    user_id uuid not null references public.profiles(id) on delete cascade,
    provider text not null,
    external_account_name text,
    external_account_email text,
    status text not null default 'disconnected',
    scopes text[] not null default '{}',
    sync_status text not null default 'Not synced',
    last_synced_at timestamptz,
    updated_at timestamptz not null default now(),
    constraint connected_accounts_user_provider_unique unique (user_id, provider)
);

-- 7. SYNC METADATA
create table if not exists public.sync_metadata (
    user_id uuid primary key references public.profiles(id) on delete cascade,
    device_id text not null default '',
    last_synced_at timestamptz,
    last_backup_status text not null default 'Synced',
    pending_ops_count int not null default 0,
    updated_at timestamptz not null default now()
);

-- ============================================================================
-- ROW LEVEL SECURITY (RLS) POLICIES
-- ============================================================================

alter table public.profiles enable row level security;
alter table public.user_preferences enable row level security;
alter table public.account_statistics enable row level security;
alter table public.conversations enable row level security;
alter table public.messages enable row level security;
alter table public.user_memories enable row level security;
alter table public.connected_accounts enable row level security;
alter table public.sync_metadata enable row level security;

-- Profiles: Strictly own row read/write/delete
drop policy if exists "profiles_select_own" on public.profiles;
create policy "profiles_select_own" on public.profiles
    for select to authenticated using (auth.uid() = id);

drop policy if exists "profiles_insert_own" on public.profiles;
create policy "profiles_insert_own" on public.profiles
    for insert to authenticated with check (auth.uid() = id);

drop policy if exists "profiles_update_own" on public.profiles;
create policy "profiles_update_own" on public.profiles
    for update to authenticated using (auth.uid() = id) with check (auth.uid() = id);

drop policy if exists "profiles_delete_own" on public.profiles;
create policy "profiles_delete_own" on public.profiles
    for delete to authenticated using (auth.uid() = id);

-- User Preferences
drop policy if exists "prefs_own_all" on public.user_preferences;
create policy "prefs_own_all" on public.user_preferences
    for all to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

-- Account Statistics
drop policy if exists "stats_own_all" on public.account_statistics;
create policy "stats_own_all" on public.account_statistics
    for all to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

-- Conversations
drop policy if exists "conversations_own_all" on public.conversations;
create policy "conversations_own_all" on public.conversations
    for all to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

-- Messages (also enforces parent conversation belongs to user)
drop policy if exists "messages_own_all" on public.messages;
create policy "messages_own_all" on public.messages
    for all to authenticated
    using (
        auth.uid() = user_id
        and exists (
            select 1 from public.conversations c
            where c.id = conversation_id and c.user_id = auth.uid()
        )
    )
    with check (
        auth.uid() = user_id
        and exists (
            select 1 from public.conversations c
            where c.id = conversation_id and c.user_id = auth.uid()
        )
    );

-- User Memories
drop policy if exists "memories_own_all" on public.user_memories;
create policy "memories_own_all" on public.user_memories
    for all to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

-- Connected Accounts
drop policy if exists "connections_own_all" on public.connected_accounts;
create policy "connections_own_all" on public.connected_accounts
    for all to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

-- Sync Metadata
drop policy if exists "sync_own_all" on public.sync_metadata;
create policy "sync_own_all" on public.sync_metadata
    for all to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

-- ============================================================================
-- STORAGE BUCKET & RLS POLICIES FOR CUSTOM AVATARS
-- ============================================================================

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('avatars', 'avatars', false, 2097152, array['image/jpeg', 'image/png', 'image/webp'])
on conflict (id) do update
set public = excluded.public,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "avatars_select_own" on storage.objects;
create policy "avatars_select_own" on storage.objects
    for select to authenticated
    using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);

drop policy if exists "avatars_insert_own" on storage.objects;
create policy "avatars_insert_own" on storage.objects
    for insert to authenticated
    with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);

drop policy if exists "avatars_update_own" on storage.objects;
create policy "avatars_update_own" on storage.objects
    for update to authenticated
    using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text)
    with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);

drop policy if exists "avatars_delete_own" on storage.objects;
create policy "avatars_delete_own" on storage.objects
    for delete to authenticated
    using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);

-- ============================================================================
-- DIRECT USERNAME MUTATION GUARD TRIGGER
-- Prevents bypassing the 30-day rule + stats reset via raw PostgREST UPDATE
-- ============================================================================

create or replace function public.protect_profile_username_mutation()
returns trigger
language plpgsql
as $$
begin
    if (new.username is distinct from old.username or new.last_username_change_at is distinct from old.last_username_change_at)
       and current_setting('swift.allow_username_change', true) is distinct from 'true' then
        raise exception 'USERNAME_MUTATION_FORBIDDEN: Use change_username_and_reset_stats RPC';
    end if;
    return new;
end;
$$;

drop trigger if exists trg_protect_profile_username on public.profiles;
create trigger trg_protect_profile_username
    before update on public.profiles
    for each row
    execute function public.protect_profile_username_mutation();

-- ============================================================================
-- SECURITY DEFINER RPC FUNCTIONS
-- ============================================================================

-- A. Safe username availability check (never exposes table rows)
create or replace function public.check_username_available(requested_username text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
    clean text := trim(coalesce(requested_username, ''));
begin
    if clean !~ '^[a-zA-Z0-9_]{3,24}$' then
        return false;
    end if;
    return not exists (
        select 1 from public.profiles
        where username_lower = lower(clean)
          and (auth.uid() is null or id <> auth.uid())
    );
end;
$$;

revoke all on function public.check_username_available(text) from public;
grant execute on function public.check_username_available(text) to anon, authenticated;

-- B. Safe server-side username -> email lookup for login ONLY
create or replace function public.lookup_login_email(identifier text)
returns text
language plpgsql
security definer
set search_path = public
as $$
declare
    clean text := lower(trim(coalesce(identifier, '')));
    found_email text;
begin
    if clean = '' then
        return null;
    end if;

    if position('@' in clean) > 0 then
        return clean;
    end if;

    select p.email into found_email
    from public.profiles p
    where p.username_lower = clean
    limit 1;

    return found_email;
end;
$$;

revoke all on function public.lookup_login_email(text) from public;
grant execute on function public.lookup_login_email(text) to anon, authenticated;

-- C. Idempotent Initial Profile Setup after Email Verification or Google OAuth
create or replace function public.create_initial_profile(
    p_username text,
    p_display_name text default null,
    p_builtin_avatar_id text default 'neural_core',
    p_avatar_url text default null,
    p_avatar_type text default 'builtin'
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    uid uuid := auth.uid();
    u_email text;
    u_verified boolean;
    clean_username text := trim(coalesce(p_username, ''));
    clean_display text := coalesce(nullif(trim(p_display_name), ''), clean_username);
    existing_profile public.profiles%rowtype;
begin
    if uid is null then
        raise exception 'UNAUTHENTICATED';
    end if;

    select email, (email_confirmed_at is not null)
    into u_email, u_verified
    from auth.users
    where id = uid;

    if clean_username !~ '^[a-zA-Z0-9_]{3,24}$' then
        raise exception 'INVALID_USERNAME: Username must be 3-24 characters (letters, numbers, underscore)';
    end if;

    if exists (select 1 from public.profiles where username_lower = lower(clean_username) and id <> uid) then
        raise exception 'USERNAME_TAKEN';
    end if;

    insert into public.profiles (
        id, username, display_name, email, email_verified,
        avatar_type, builtin_avatar_id, avatar_url, last_username_change_at
    ) values (
        uid, clean_username, left(clean_display, 60), coalesce(u_email, ''), coalesce(u_verified, false),
        case when p_avatar_type in ('builtin', 'custom') then p_avatar_type else 'builtin' end,
        coalesce(nullif(p_builtin_avatar_id, ''), 'neural_core'),
        p_avatar_url,
        null
    )
    on conflict (id) do update
    set display_name = coalesce(nullif(trim(excluded.display_name), ''), profiles.display_name),
        email = coalesce(nullif(excluded.email, ''), profiles.email),
        email_verified = excluded.email_verified,
        updated_at = now()
    returning * into existing_profile;

    insert into public.user_preferences (user_id)
    values (uid)
    on conflict (user_id) do nothing;

    insert into public.account_statistics (
        user_id, commands_count, conversation_count, message_count, activity_count, days_active, hours_saved, daily_commands
    ) values (uid, 0, 0, 0, 0, 0, 0, 0)
    on conflict (user_id) do nothing;

    insert into public.sync_metadata (user_id, last_synced_at, last_backup_status, pending_ops_count)
    values (uid, now(), 'Synced', 0)
    on conflict (user_id) do nothing;

    return to_jsonb(existing_profile);
end;
$$;

revoke all on function public.create_initial_profile(text, text, text, text, text) from public;
grant execute on function public.create_initial_profile(text, text, text, text, text) to authenticated;

-- D. ATOMIC 30-DAY USERNAME CHANGE + FULL STATS RESET TO ZERO (PRESERVING CHAT HISTORY & MEMORIES)
create or replace function public.change_username_and_reset_stats(new_username text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    uid uuid := auth.uid();
    clean text := trim(coalesce(new_username, ''));
    curr public.profiles%rowtype;
    next_allowed timestamptz;
    updated_stats public.account_statistics%rowtype;
begin
    if uid is null then
        raise exception 'UNAUTHENTICATED';
    end if;

    if clean !~ '^[a-zA-Z0-9_]{3,24}$' then
        raise exception 'INVALID_USERNAME: Use 3-24 characters (letters, numbers, or underscore)';
    end if;

    select * into curr from public.profiles where id = uid for update;
    if not found then
        raise exception 'PROFILE_NOT_FOUND';
    end if;

    if lower(curr.username) = lower(clean) then
        raise exception 'USERNAME_UNCHANGED';
    end if;

    if curr.last_username_change_at is not null then
        next_allowed := curr.last_username_change_at + interval '30 days';
        if now() < next_allowed then
            raise exception 'USERNAME_COOLDOWN_ACTIVE:%', to_char(next_allowed at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"');
        end if;
    end if;

    if exists (select 1 from public.profiles where username_lower = lower(clean) and id <> uid) then
        raise exception 'USERNAME_TAKEN';
    end if;

    perform set_config('swift.allow_username_change', 'true', true);

    update public.profiles
    set username = clean,
        last_username_change_at = now(),
        updated_at = now()
    where id = uid
    returning * into curr;

    -- Reset all account statistics strictly to 0; NEVER delete conversations, messages, memories, or files
    insert into public.account_statistics (
        user_id, commands_count, conversation_count, message_count,
        activity_count, days_active, hours_saved, daily_commands, stats_reset_at, updated_at
    ) values (
        uid, 0, 0, 0, 0, 0, 0, 0, now(), now()
    )
    on conflict (user_id) do update
    set commands_count = 0,
        conversation_count = 0,
        message_count = 0,
        activity_count = 0,
        days_active = 0,
        hours_saved = 0,
        daily_commands = 0,
        stats_reset_at = now(),
        updated_at = now()
    returning * into updated_stats;

    return jsonb_build_object(
        'profile', to_jsonb(curr),
        'statistics', to_jsonb(updated_stats)
    );
end;
$$;

revoke all on function public.change_username_and_reset_stats(text) from public;
grant execute on function public.change_username_and_reset_stats(text) to authenticated;

-- E. PERMANENT ACCOUNT DELETION (Profile, DB data, storage refs, and auth.users)
create or replace function public.delete_my_account()
returns void
language plpgsql
security definer
set search_path = public, auth, storage
as $$
declare
    uid uuid := auth.uid();
begin
    if uid is null then
        raise exception 'UNAUTHENTICATED';
    end if;

    delete from storage.objects where bucket_id = 'avatars' and (storage.foldername(name))[1] = uid::text;
    delete from public.connected_accounts where user_id = uid;
    delete from public.sync_metadata where user_id = uid;
    delete from public.user_memories where user_id = uid;
    delete from public.messages where user_id = uid;
    delete from public.conversations where user_id = uid;
    delete from public.account_statistics where user_id = uid;
    delete from public.user_preferences where user_id = uid;
    delete from public.profiles where id = uid;
    delete from auth.users where id = uid;
end;
$$;

revoke all on function public.delete_my_account() from public;
grant execute on function public.delete_my_account() to authenticated;
