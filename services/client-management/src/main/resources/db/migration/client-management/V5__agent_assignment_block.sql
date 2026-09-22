create table agent_assignment_block (
    transition_id uuid primary key,
    agent_user_id uuid not null,
    active boolean not null default true,
    created_at timestamptz not null default now()
);

create index ix_agent_assignment_block_agent on agent_assignment_block(agent_user_id) where active;

-- Serialize a new assignment against the promotion block, including when no block row exists yet.
create or replace function reject_blocked_agent_assignment() returns trigger language plpgsql as $$
begin
    perform pg_advisory_xact_lock(hashtextextended(new.owning_agent_id, 0));
    if exists (select 1 from agent_assignment_block
               where agent_user_id::text = new.owning_agent_id and active) then
        raise exception 'agent assignments are blocked during promotion' using errcode = '23514';
    end if;
    return new;
end;
$$;

create trigger trg_reject_blocked_agent_assignment
before insert on client for each row execute function reject_blocked_agent_assignment();
