create extension if not exists pgcrypto;

create table if not exists public.transactions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  kind text not null check (kind in ('expense', 'income')),
  amount_cents bigint not null check (amount_cents > 0),
  category text not null check (char_length(category) between 1 and 40),
  note text check (note is null or char_length(note) <= 500),
  occurred_at timestamptz not null,
  created_by text not null default 'user' check (created_by in ('user', 'agent')),
  idempotency_key text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz,
  constraint transactions_idempotency_key_length check (
    idempotency_key is null or char_length(idempotency_key) between 8 and 100
  )
);

create unique index if not exists transactions_user_idempotency_key_idx
  on public.transactions(user_id, idempotency_key)
  where idempotency_key is not null;

create index if not exists transactions_user_occurred_at_idx
  on public.transactions(user_id, occurred_at desc)
  where deleted_at is null;

create table if not exists public.audit_logs (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  action text not null check (action in ('create', 'update', 'soft_delete', 'restore')),
  target_type text not null,
  target_id uuid not null,
  before_data jsonb,
  after_data jsonb,
  trace_id text,
  created_at timestamptz not null default now()
);

create index if not exists audit_logs_user_created_at_idx
  on public.audit_logs(user_id, created_at desc);

create or replace function public.set_updated_at()
returns trigger
language plpgsql
security invoker
set search_path = ''
as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

drop trigger if exists transactions_set_updated_at on public.transactions;
create trigger transactions_set_updated_at
before update on public.transactions
for each row execute function public.set_updated_at();

alter table public.transactions enable row level security;
alter table public.audit_logs enable row level security;

create policy "users read own transactions"
  on public.transactions for select
  to authenticated
  using ((select auth.uid()) = user_id);

create policy "users create own transactions"
  on public.transactions for insert
  to authenticated
  with check ((select auth.uid()) = user_id);

create policy "users update own transactions"
  on public.transactions for update
  to authenticated
  using ((select auth.uid()) = user_id)
  with check ((select auth.uid()) = user_id);

-- No DELETE policy is intentional: normal users cannot hard-delete personal records.

create policy "users read own audit logs"
  on public.audit_logs for select
  to authenticated
  using ((select auth.uid()) = user_id);

create policy "users append own audit logs"
  on public.audit_logs for insert
  to authenticated
  with check ((select auth.uid()) = user_id);
