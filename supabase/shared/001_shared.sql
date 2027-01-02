-- Login, connected people and shared books. Everything lives in a schema the API cannot see;
-- the app reaches it only through the functions at the end, and each of them first asks who is calling.
create schema if not exists app;
revoke all on schema app from public;
grant usage on schema app to authenticated;

create table app.person(id uuid primary key references auth.users(id) on delete cascade, name text not null default '', picture text not null default '', seen timestamptz not null default now());
-- Two people who are connected, the smaller id first.
create table app.pair(a uuid not null references app.person(id) on delete cascade, b uuid not null references app.person(id) on delete cascade, made timestamptz not null default now(), primary key(a,b), check(a<b));
create index pair_b on app.pair(b);
create table app.code(code text primary key, person uuid not null unique references app.person(id) on delete cascade, until timestamptz not null);
create table app.try(person uuid not null references app.person(id) on delete cascade, at timestamptz not null default now());
create index try_person on app.try(person, at);
-- seq counts every change of a book; the app remembers how far it has read.
create table app.book(id uuid primary key default gen_random_uuid(), owner uuid not null references app.person(id) on delete cascade, title text not null, print text not null, pages int not null, look text not null default '', seq bigint not null default 0, made timestamptz not null default now());
create index book_owner on app.book(owner);
create table app.member(book uuid not null references app.book(id) on delete cascade, person uuid not null references app.person(id) on delete cascade, made timestamptz not null default now(), primary key(book, person));
create index member_person on app.member(person);
create table app.page(book uuid not null references app.book(id) on delete cascade, id text not null, pos float8 not null, data jsonb not null, gone boolean not null default false, seq bigint not null, primary key(book, id));
create index page_seq on app.page(book, seq);
-- One stroke, text, picture... by [hand]. What is gone keeps its name but not its content.
create table app.mark(book uuid not null references app.book(id) on delete cascade, id text not null, page text not null, hand uuid not null references app.person(id) on delete cascade, data bytea, gone boolean not null default false, seq bigint not null, primary key(book, id));
create index mark_seq on app.mark(book, seq);
create index mark_page on app.mark(book, page) where not gone;
create index mark_hand on app.mark(hand);

-- Nobody reads or writes the tables directly.
do $$ declare t text; begin foreach t in array array['person','pair','code','try','book','member','page','mark'] loop
  execute format('alter table app.%I enable row level security', t); execute format('revoke all on app.%I from public, anon, authenticated', t); end loop; end $$;

-- Who is calling. Only Google accounts count; there are no test users on this server.
create function app.me() returns uuid language plpgsql stable security definer set search_path = '' as $$
declare u uuid := auth.uid(); m jsonb := auth.jwt()->'app_metadata';
begin
  if u is null or not (coalesce(m->'providers','[]') ? 'google' or coalesce(m->>'provider','') = 'google') then raise exception 'login' using errcode = '28000'; end if;
  return u;
end $$;
create function app.tied(x uuid, y uuid) returns boolean language sql stable security definer set search_path = '' as $$
  select x = y or exists(select 1 from app.pair where a = least(x,y) and b = greatest(x,y)) $$;
create function app.card(x uuid) returns jsonb language sql stable security definer set search_path = '' as $$
  select jsonb_build_object('id', id, 'name', name, 'picture', picture) from app.person where id = x $$;
-- Whether the caller belongs to a book, by the name of its folder of pictures.
create function app.can(folder text) returns boolean language sql stable security definer set search_path = '' as $$
  select exists(select 1 from app.member where book::text = folder and person = auth.uid()) $$;
revoke all on all functions in schema app from public, anon, authenticated;
grant execute on function app.can(text) to authenticated;

-- Who I am, whom I am connected with, and the books I belong to. Keeps name and picture as Google has them.
create function public.hello() returns jsonb language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); m jsonb; begin
  select coalesce(raw_user_meta_data, '{}') into m from auth.users where id = u;
  insert into app.person(id, name, picture) values (u, left(coalesce(m->>'full_name', m->>'name', ''), 80), left(coalesce(m->>'avatar_url', m->>'picture', ''), 500))
    on conflict (id) do update set name = excluded.name, picture = excluded.picture, seen = now();
  return jsonb_build_object('me', app.card(u),
    'people', coalesce((select jsonb_agg(app.card(case when a = u then b else a end) order by made) from app.pair where a = u or b = u), '[]'),
    'books', coalesce((select jsonb_agg(jsonb_build_object('id', k.id, 'owner', k.owner, 'title', k.title, 'print', k.print, 'pages', k.pages, 'look', k.look, 'seq', k.seq,
      'members', (select jsonb_agg(app.card(x.person) order by x.made) from app.member x where x.book = k.id)) order by k.made) from app.book k join app.member mm on mm.book = k.id where mm.person = u), '[]'));
end $$;

-- A code for one person, for ten minutes, used once.
create function public.code_new() returns jsonb language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); c text; b bytea; begin
  delete from app.code where person = u or until < now();
  for n in 1..20 loop
    b := extensions.gen_random_bytes(4);
    c := lpad((((get_byte(b,0)::bigint << 24) + (get_byte(b,1)::bigint << 16) + (get_byte(b,2)::bigint << 8) + get_byte(b,3)) % 1000000)::text, 6, '0');
    insert into app.code(code, person, until) values (c, u, now() + interval '10 minutes') on conflict do nothing;
    if found then return jsonb_build_object('code', c, 'seconds', 600); end if;
  end loop;
  raise exception 'busy';
end $$;
-- Eight wrong codes, then a quarter of an hour's rest. A wrong one must not raise an error, or the count would be lost with it.
create function public.code_use(p_code text) returns jsonb language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); o uuid; begin
  perform pg_advisory_xact_lock(hashtextextended(u::text, 7));
  delete from app.try where at < now() - interval '1 day';
  if (select count(*) from app.try where person = u and at > now() - interval '15 minutes') >= 8 then return '{"wait":true}'; end if;
  if exists(select 1 from app.code where code = p_code and person = u) then return '{"own":true}'; end if;
  delete from app.code where code = p_code and until > now() returning person into o;
  if o is null then insert into app.try(person) values (u); return '{"wrong":true}'; end if;
  insert into app.pair(a, b) values (least(u,o), greatest(u,o)) on conflict do nothing;
  return jsonb_build_object('person', app.card(o));
end $$;
-- No longer connected: each leaves the books of the other. What is on their devices stays there.
create function public.untie(p_who uuid) returns void language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); begin
  delete from app.pair where a = least(u,p_who) and b = greatest(u,p_who);
  delete from app.member m using app.book k where k.id = m.book and ((k.owner = u and m.person = p_who) or (k.owner = p_who and m.person = u));
end $$;
create function public.tied(p_who uuid) returns boolean language plpgsql stable security definer set search_path = '' as $$
begin return app.tied(app.me(), p_who); end $$;

create function public.book_new(p_title text, p_print text, p_pages int, p_look text) returns uuid language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); k uuid; begin
  if p_print !~ '^[0-9a-f]{64}$' or p_pages not between 1 and 20000 or length(p_look) > 40000 then raise exception 'bad book'; end if;
  if (select count(*) from app.book where owner = u) >= 300 then raise exception 'too many books'; end if;
  insert into app.book(owner, title, print, pages, look) values (u, left(p_title, 200), p_print, p_pages, p_look) returning id into k;
  insert into app.member(book, person) values (k, u);
  return k;
end $$;
-- Only the owner invites, and only somebody he is connected with.
create function public.invite(p_book uuid, p_who uuid) returns void language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); begin
  if not exists(select 1 from app.book where id = p_book and owner = u) or not app.tied(u, p_who) then raise exception 'not allowed' using errcode = '42501'; end if;
  insert into app.member(book, person) values (p_book, p_who) on conflict do nothing;
end $$;
-- The owner ends a book for all, anybody else only leaves it.
create function public.leave(p_book uuid) returns void language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); begin
  delete from app.book where id = p_book and owner = u;
  if not found then delete from app.member where book = p_book and person = u; end if;
end $$;

-- Takes in what changed on one device and gives back what changed elsewhere since [p_since].
-- The book's row is locked while it is written to, so its numbers become visible in their order.
create function public.sync(p_book uuid, p_since bigint, p_pages jsonb default '[]', p_marks jsonb default '[]') returns jsonb language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); n bigint; r jsonb; got text[] := '{}'; gotp text[] := '{}'; top bigint; out_pages jsonb; out_marks jsonb; last bigint; cnt int; d bytea; begin
  if not exists(select 1 from app.member where book = p_book and person = u) then return '{"gone":true}'; end if;
  if jsonb_array_length(p_pages) > 500 or jsonb_array_length(p_marks) > 500 then raise exception 'too much'; end if;
  if jsonb_array_length(p_pages) + jsonb_array_length(p_marks) > 0 then
    select seq into n from app.book where id = p_book for update;
    -- Marks first: a page can only go once nothing of somebody else is on it.
    for r in select value from jsonb_array_elements(p_marks) loop
      n := n + 1;
      if length(r->>'i') not between 8 and 80 then continue; end if;
      if coalesce((r->>'g')::boolean, false) then
        update app.mark set gone = true, data = null, seq = n where book = p_book and id = r->>'i' and hand = u and not gone;
      else
        d := decode(r->>'d', 'base64'); if octet_length(d) > 1500000 then continue; end if;
        insert into app.mark(book, id, page, hand, data, seq) values (p_book, r->>'i', left(r->>'p', 80), u, d, n)
          on conflict (book, id) do update set page = excluded.page, data = excluded.data, gone = false, seq = excluded.seq where app.mark.hand = u;
      end if;
      got := got || (r->>'i');
    end loop;
    for r in select value from jsonb_array_elements(p_pages) loop
      n := n + 1;
      if length(r->>'i') not between 1 and 80 then continue; end if;
      if coalesce((r->>'g')::boolean, false) then
        if exists(select 1 from app.mark where book = p_book and page = r->>'i' and not gone and hand <> u) or exists(select 1 from app.page where book = p_book and id = r->>'i' and data ? 'n') then
          -- It stays; the new number sends it back to the one who tried.
          update app.page set seq = n where book = p_book and id = r->>'i';
        else
          update app.page set gone = true, seq = n where book = p_book and id = r->>'i' and not gone; gotp := gotp || (r->>'i');
        end if;
      else
        insert into app.page(book, id, pos, data, seq) values (p_book, r->>'i', (r->>'o')::float8, r->'d', n)
          on conflict (book, id) do update set pos = excluded.pos, data = excluded.data, gone = false, seq = excluded.seq;
        gotp := gotp || (r->>'i');
      end if;
    end loop;
    -- Somebody wrote on a page while another removed it: the page comes back.
    for r in select distinct to_jsonb(m.page) from app.mark m join app.page p on p.book = m.book and p.id = m.page where m.book = p_book and m.id = any(got) and not m.gone and p.gone loop
      n := n + 1; update app.page set gone = false, seq = n where book = p_book and id = r#>>'{}'; gotp := array_remove(gotp, r#>>'{}');
    end loop;
    update app.book set seq = n where id = p_book;
  end if;
  select seq into top from app.book where id = p_book;
  with l as (
    select p.seq s, jsonb_build_object('i', p.id, 'o', p.pos, 'd', p.data, 'g', p.gone) pg, null::jsonb mk from app.page p where p.book = p_book and p.seq > p_since and not p.id = any(gotp)
    union all select m.seq, null, jsonb_build_object('i', m.id, 'p', m.page, 'h', m.hand, 'g', m.gone, 'd', replace(encode(m.data, 'base64'), E'\n', '')) from app.mark m where m.book = p_book and m.seq > p_since and not m.id = any(got)
  ), cut as (select * from l order by s limit 400)
  select count(*), max(s), coalesce(jsonb_agg(pg order by s) filter (where pg is not null), '[]'), coalesce(jsonb_agg(mk order by s) filter (where mk is not null), '[]') into cnt, last, out_pages, out_marks from cut;
  return jsonb_build_object('seq', case when cnt = 400 then last else greatest(top, coalesce(last, 0)) end, 'more', cnt = 400, 'pages', out_pages, 'marks', out_marks);
end $$;

do $$ declare f text; begin foreach f in array array['hello()','code_new()','code_use(text)','untie(uuid)','tied(uuid)','book_new(text,text,int,text)','invite(uuid,uuid)','leave(uuid)','sync(uuid,bigint,jsonb,jsonb)'] loop
  execute format('revoke all on function public.%s from public, anon', f); execute format('grant execute on function public.%s to authenticated', f); end loop; end $$;

-- Small pictures of shared books, in a folder named after the book.
insert into storage.buckets(id, name, public, file_size_limit) values ('pics', 'pics', false, 2500000) on conflict (id) do nothing;
create policy "members see pictures" on storage.objects for select to authenticated using (bucket_id = 'pics' and app.can((storage.foldername(name))[1]));
create policy "members add pictures" on storage.objects for insert to authenticated with check (bucket_id = 'pics' and app.can((storage.foldername(name))[1]));
