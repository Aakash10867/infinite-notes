-- Reading together, live: pen movements and places go straight from one device to the other and are never kept.
-- Each shared note has one private channel, "note:" and its id. Only its members can listen or speak there.
create policy "members of a note listen" on realtime.messages for select to authenticated
  using (realtime.messages.extension = 'broadcast' and split_part((select realtime.topic()), ':', 1) = 'note' and (select app.can(split_part((select realtime.topic()), ':', 2))));
create policy "members of a note speak" on realtime.messages for insert to authenticated
  with check (realtime.messages.extension = 'broadcast' and split_part((select realtime.topic()), ':', 1) = 'note' and (select app.can(split_part((select realtime.topic()), ':', 2))));
