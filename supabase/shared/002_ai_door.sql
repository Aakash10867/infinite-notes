-- Who may use the AI: the tablet that was let in first, whoever is signed in on it, and the people connected with that person.
create table app.owner(one boolean primary key default true check(one), person uuid not null references app.person(id) on delete cascade);
alter table app.owner enable row level security;
revoke all on app.owner from public, anon, authenticated;

-- Asked with the login of a person and the print of a device. The first tablet tells the server who its owner is.
create function public.door(p_hash text) returns boolean language plpgsql security definer set search_path = '' as $$
declare u uuid := app.me(); o uuid; begin
  if exists(select 1 from public.device where hash = p_hash) then
    insert into app.owner(person) select u where exists(select 1 from app.person where id = u) on conflict (one) do update set person = excluded.person where app.owner.person <> excluded.person;
    return true;
  end if;
  select person into o from app.owner;
  return o is not null and app.tied(u, o);
end $$;
revoke all on function public.door(text) from public, anon;
grant execute on function public.door(text) to authenticated;
