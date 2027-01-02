-- What Supabase has by itself, as far as our rules need it. Only for the tests' own server.
create role anon nologin; create role authenticated nologin; create role authenticator login password 'test' noinherit; grant anon, authenticated to authenticator;
create role service_role nologin bypassrls; create role supabase_admin login superuser replication bypassrls password 'test'; create role dashboard_user nologin; create schema _realtime; create schema realtime;
create schema auth; create schema storage; create schema extensions; create extension pgcrypto schema extensions;
create table auth.users(id uuid primary key default gen_random_uuid(), raw_user_meta_data jsonb);
create function auth.jwt() returns jsonb language sql stable as $$ select coalesce(nullif(current_setting('request.jwt.claims',true),''),'{}')::jsonb $$;
create function auth.uid() returns uuid language sql stable as $$ select (auth.jwt()->>'sub')::uuid $$;
grant usage on schema auth, storage to authenticated;
create table storage.buckets(id text primary key, name text, public bool, file_size_limit bigint);
create table storage.objects(bucket_id text, name text); alter table storage.objects enable row level security;
create function storage.foldername(n text) returns text[] language sql as $$ select string_to_array(n,'/') $$;
create table public.device(hash text primary key);
insert into auth.users values ('00000000-0000-4000-8000-00000000000a','{"full_name":"Asha Test"}'),('00000000-0000-4000-8000-00000000000b','{"full_name":"Ben Test"}'),('00000000-0000-4000-8000-00000000000c','{"full_name":"Cid Test"}');
