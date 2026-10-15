import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Archive, Pencil, Plus } from 'lucide-react';
import type { ChatSummary } from '@/api/types';
import { Button } from '@/components/ui/Button';
import { SearchInput } from '@/components/ui/Field';

const GROUPS = ['Today', 'Yesterday', 'Previous 7 days', 'Older'] as const;
type Group = (typeof GROUPS)[number];

const DAY = 86_400_000;

function groupOf(iso: string): Group {
  const todayStart = new Date();
  todayStart.setHours(0, 0, 0, 0);
  const at = new Date(iso).getTime();
  if (at >= todayStart.getTime()) return 'Today';
  if (at >= todayStart.getTime() - DAY) return 'Yesterday';
  if (at >= todayStart.getTime() - 7 * DAY) return 'Previous 7 days';
  return 'Older';
}

function RenameField({ initial, onCommit, onCancel }: { initial: string; onCommit: (title: string) => void; onCancel: () => void }) {
  const input = useRef<HTMLInputElement>(null);
  const cancelled = useRef(false);
  useEffect(() => {
    input.current?.focus();
    input.current?.select();
  }, []);
  const commit = (event?: FormEvent) => {
    event?.preventDefault();
    if (cancelled.current) return;
    const title = input.current?.value.trim() ?? '';
    if (title && title !== initial) onCommit(title);
    else onCancel();
  };
  return (
    <form onSubmit={commit} className="px-1 py-1">
      <input
        ref={input}
        aria-label="Chat title"
        defaultValue={initial}
        maxLength={80}
        onBlur={() => commit()}
        onKeyDown={(e) => {
          if (e.key === 'Escape') {
            cancelled.current = true;
            onCancel();
          }
        }}
        className="h-8 w-full rounded-lg border border-line bg-white px-2 text-[13px] focus-visible:outline-2 focus-visible:outline-slate-900"
      />
    </form>
  );
}

interface ChatRailProps {
  chats: ChatSummary[];
  activeId: string | null;
  creating: boolean;
  onSelect: (id: string) => void;
  onNew: () => void;
  onRename: (id: string, title: string) => void;
  onArchive: (id: string) => void;
}

/** A client's chat history, newest first and grouped by day, with the controls people expect from a chat app. */
export function ChatRail({ chats, activeId, creating, onSelect, onNew, onRename, onArchive }: ChatRailProps) {
  const [search, setSearch] = useState('');
  const [editing, setEditing] = useState<string | null>(null);
  const matching = chats.filter((chat) => chat.title.toLowerCase().includes(search.trim().toLowerCase()));
  const grouped = GROUPS.map((group) => [group, matching.filter((chat) => groupOf(chat.updatedAt) === group)] as const).filter(
    ([, items]) => items.length > 0,
  );

  return (
    <nav aria-label="Chat history" className="flex min-h-0 flex-col gap-3">
      <Button variant="primary" icon={<Plus className="size-4" />} loading={creating} onClick={onNew} className="w-full justify-start">
        New chat
      </Button>
      <SearchInput label="Search chats" placeholder="Search chats" value={search} onChange={setSearch} />
      {grouped.length === 0 && <p className="px-1 text-xs text-ink-muted">No chats found.</p>}
      {grouped.map(([group, items]) => (
        <section key={group} aria-label={group}>
          <h3 className="mb-1 px-2 text-[11px] font-semibold tracking-wide text-ink-muted uppercase">{group}</h3>
          <ul className="space-y-0.5">
            {items.map((chat) => (
              <li key={chat.id} className="group relative">
                {editing === chat.id ? (
                  <RenameField
                    initial={chat.title}
                    onCancel={() => setEditing(null)}
                    onCommit={(title) => {
                      setEditing(null);
                      onRename(chat.id, title);
                    }}
                  />
                ) : (
                  <>
                    <button
                      type="button"
                      onClick={() => onSelect(chat.id)}
                      aria-current={chat.id === activeId ? 'true' : undefined}
                      className={`block w-full rounded-lg px-2 py-1.5 pr-14 text-left hover:bg-slate-100 focus-visible:outline-2 focus-visible:outline-slate-900 ${chat.id === activeId ? 'bg-slate-100' : ''}`}
                    >
                      <span className="block truncate text-[13px] font-medium text-ink">{chat.title}</span>
                      <span className="block truncate text-[11px] text-ink-muted">
                        {chat.messageCount === 0 ? 'Empty' : `${chat.messageCount} messages`}
                      </span>
                    </button>
                    <span className="absolute top-1/2 right-1 flex -translate-y-1/2 gap-0.5 opacity-0 transition-opacity group-focus-within:opacity-100 group-hover:opacity-100 [@media(hover:none)]:opacity-100">
                      <button
                        type="button"
                        aria-label={`Rename chat ${chat.title}`}
                        onClick={() => setEditing(chat.id)}
                        className="inline-flex size-6 items-center justify-center rounded-md text-ink-muted hover:bg-white hover:text-ink"
                      >
                        <Pencil className="size-3" aria-hidden />
                      </button>
                      <button
                        type="button"
                        aria-label={`Archive chat ${chat.title}`}
                        onClick={() => onArchive(chat.id)}
                        className="inline-flex size-6 items-center justify-center rounded-md text-ink-muted hover:bg-white hover:text-ink"
                      >
                        <Archive className="size-3" aria-hidden />
                      </button>
                    </span>
                  </>
                )}
              </li>
            ))}
          </ul>
        </section>
      ))}
    </nav>
  );
}
