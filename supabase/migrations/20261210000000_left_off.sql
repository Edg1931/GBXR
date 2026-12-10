-- Spatial memory: which bot the wearer was last talking to, and a short "left off" note.
create table if not exists left_off (
  user_id uuid primary key references auth.users (id) on delete cascade,
  bot_id text not null,
  note text not null default '',
  updated_at timestamptz not null default now()
);
alter table left_off enable row level security;
create policy own on left_off for all using (user_id = auth.uid()) with check (user_id = auth.uid());
