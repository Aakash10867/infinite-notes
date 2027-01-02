-- 3.0.1: the file that is sent is the invitation. No codes any more, and every kind of note can be shared.
-- Nobody had used the earlier version yet, so its codes and fingerprints simply go.
drop function public.code_new(); drop function public.code_use(text); drop function public.book_new(text, text, int, text);
drop table app.code; drop table app.try;
-- kind: 0 an infinite canvas, 1 pages. free: everybody may change everything; otherwise each only what he made himself.
alter table app.book drop column print, drop column pages, drop column look, add column kind int not null default 1, add column free boolean not null default false, add column paper int not null default 0, add column tint int not null default -1;
-- One invitation lets one person in. Only a print of it is kept.
create table app.invite(print text primary key, book uuid not null references app.book(id) on delete cascade, made timestamptz not null default now(), used uuid references app.person(id) on delete cascade);
create index invite_book on app.invite(book); create index invite_used on app.invite(used);
alter table app.invite enable row level security;
revoke all on app.invite from public, anon, authenticated;

create function public.note_new(p_title text, p_kind int, p_free boolean, p_paper int, p_tint int) returns uuid language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); k uuid; begin
  if p_kind not in (0, 1) then raise exception 'bad note'; end if;
  if (select count(*) from app.book where owner = u) >= 1000 then raise exception 'too many notes'; end if;
  insert into app.book(owner, title, kind, free, paper, tint) values (u, left(p_title, 200), p_kind, p_free, p_paper, p_tint) returning id into k;
  insert into app.member(book, person) values (k, u);
  return k;
end $$;

create function public.invite_new(p_book uuid) returns text language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); t text := encode(extensions.gen_random_bytes(24), 'hex'); begin
  if not exists(select 1 from app.book where id = p_book and owner = u) then raise exception 'not allowed' using errcode = '42501'; end if;
  if (select count(*) from app.invite where book = p_book) >= 200 then delete from app.invite where book = p_book and used is null and made < now() - interval '1 day'; end if;
  insert into app.invite(print, book) values (encode(extensions.digest(t, 'sha256'), 'hex'), p_book);
  return t;
end $$;
-- Who opens the file first is in, and is known to the owner from then on. Opening it again, or on another device of the same person, is fine.
create function public.join_note(p_token text) returns jsonb language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); i app.invite; o uuid; begin
  select * into i from app.invite where print = encode(extensions.digest(p_token, 'sha256'), 'hex') for update;
  if i.print is null then return '{"wrong":true}'; end if;
  if exists(select 1 from app.member where book = i.book and person = u) then return jsonb_build_object('book', i.book); end if;
  if i.used is not null then return '{"used":true}'; end if;
  if i.made < now() - interval '60 days' then return '{"wrong":true}'; end if;
  update app.invite set used = u where print = i.print;
  insert into app.member(book, person) values (i.book, u) on conflict do nothing;
  select owner into o from app.book where id = i.book;
  insert into app.pair(a, b) values (least(u,o), greatest(u,o)) on conflict do nothing;
  return jsonb_build_object('book', i.book);
end $$;

create or replace function public.hello() returns jsonb language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); m jsonb; begin
  select coalesce(raw_user_meta_data, '{}') into m from auth.users where id = u;
  insert into app.person(id, name, picture) values (u, left(coalesce(m->>'full_name', m->>'name', ''), 80), left(coalesce(m->>'avatar_url', m->>'picture', ''), 500))
    on conflict (id) do update set name = excluded.name, picture = excluded.picture, seen = now();
  return jsonb_build_object('me', app.card(u),
    'people', coalesce((select jsonb_agg(app.card(case when a = u then b else a end) order by made) from app.pair where a = u or b = u), '[]'),
    'books', coalesce((select jsonb_agg(jsonb_build_object('id', k.id, 'owner', k.owner, 'title', k.title, 'kind', k.kind, 'free', k.free, 'paper', k.paper, 'tint', k.tint,
      'members', (select jsonb_agg(app.card(x.person) order by x.made) from app.member x where x.book = k.id)) order by k.made) from app.book k join app.member mm on mm.book = k.id where mm.person = u), '[]'));
end $$;

-- As before, but in a free note everybody may take away what others made, and it says how many people there are.
create or replace function public.sync(p_book uuid, p_since bigint, p_pages jsonb default '[]', p_marks jsonb default '[]') returns jsonb language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); f boolean; n bigint; r jsonb; got text[] := '{}'; gotp text[] := '{}'; top bigint; out_pages jsonb; out_marks jsonb; last bigint; cnt int; d bytea; begin
  select free into f from app.book where id = p_book and exists(select 1 from app.member where book = p_book and person = u);
  if f is null then return '{"gone":true}'; end if;
  if jsonb_array_length(p_pages) > 500 or jsonb_array_length(p_marks) > 500 then raise exception 'too much'; end if;
  if jsonb_array_length(p_pages) + jsonb_array_length(p_marks) > 0 then
    select seq into n from app.book where id = p_book for update;
    for r in select value from jsonb_array_elements(p_marks) loop
      n := n + 1;
      if length(r->>'i') not between 8 and 80 then continue; end if;
      if coalesce((r->>'g')::boolean, false) then
        update app.mark set gone = true, data = null, seq = n where book = p_book and id = r->>'i' and (hand = u or f) and not gone;
      else
        d := decode(r->>'d', 'base64'); if octet_length(d) > 1500000 then continue; end if;
        -- What comes back by Undo still belongs to the one who made it.
        insert into app.mark(book, id, page, hand, data, seq) values (p_book, r->>'i', left(r->>'p', 80), u, d, n)
          on conflict (book, id) do update set page = excluded.page, data = excluded.data, gone = false, seq = excluded.seq where app.mark.hand = u or f;
      end if;
      got := got || (r->>'i');
    end loop;
    for r in select value from jsonb_array_elements(p_pages) loop
      n := n + 1;
      if length(r->>'i') not between 1 and 80 then continue; end if;
      if coalesce((r->>'g')::boolean, false) then
        if exists(select 1 from app.mark where book = p_book and page = r->>'i' and not gone and hand <> u) or not f and exists(select 1 from app.page where book = p_book and id = r->>'i' and data ? 'n') then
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
  return jsonb_build_object('seq', case when cnt = 400 then last else greatest(top, coalesce(last, 0)) end, 'more', cnt = 400, 'pages', out_pages, 'marks', out_marks, 'people', (select count(*) from app.member where book = p_book));
end $$;

do $$ declare f text; begin foreach f in array array['hello()','note_new(text,int,boolean,int,int)','invite_new(uuid)','join_note(text)','sync(uuid,bigint,jsonb,jsonb)'] loop
  execute format('revoke all on function public.%s from public, anon', f); execute format('grant execute on function public.%s to authenticated', f); end loop; end $$;
