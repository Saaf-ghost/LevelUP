import React, { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Check, Search, UserRound } from 'lucide-react';
import type { User } from '../../context/SprintContext';

interface Props {
  taskId: number;
  assignee: User | null;
  members: User[];
  disabled?: boolean;
  onAssign?: (taskId: number, assigneeId: number | null) => Promise<void> | void;
}

interface PopoverPosition {
  left: number;
  width: number;
  top?: number;
  bottom?: number;
}

const POPOVER_WIDTH = 264;

const initialsOf = (name: string) => {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  const first = parts[0].charAt(0);
  const last = parts.length > 1 ? parts[parts.length - 1].charAt(0) : '';
  return `${first}${last}`.toUpperCase();
};

const AssigneePicker: React.FC<Props> = ({ taskId, assignee, members, disabled, onAssign }) => {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [position, setPosition] = useState<PopoverPosition | null>(null);
  const buttonRef = useRef<HTMLButtonElement>(null);
  const popoverRef = useRef<HTMLDivElement>(null);

  const filteredMembers = useMemo(() => {
    const needle = query.trim().toLowerCase();
    if (!needle) return members;
    return members.filter(
      member =>
        member.fullName.toLowerCase().includes(needle) || member.email.toLowerCase().includes(needle),
    );
  }, [members, query]);

  useEffect(() => {
    if (!open) return;

    const handlePointerDown = (event: MouseEvent) => {
      const target = event.target as Node;
      if (popoverRef.current?.contains(target)) return;
      if (buttonRef.current?.contains(target)) return;
      setOpen(false);
    };

    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOpen(false);
        buttonRef.current?.focus();
      }
    };

    const handleScroll = (event: Event) => {
      if (popoverRef.current?.contains(event.target as Node)) return;
      setOpen(false);
    };

    const handleResize = () => setOpen(false);

    document.addEventListener('mousedown', handlePointerDown);
    document.addEventListener('keydown', handleKeyDown);
    window.addEventListener('scroll', handleScroll, true);
    window.addEventListener('resize', handleResize);
    return () => {
      document.removeEventListener('mousedown', handlePointerDown);
      document.removeEventListener('keydown', handleKeyDown);
      window.removeEventListener('scroll', handleScroll, true);
      window.removeEventListener('resize', handleResize);
    };
  }, [open]);

  if (disabled || !onAssign) {
    return assignee ? (
      <span
        className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-gradient-to-br from-brand to-[#f6b544] text-[9px] font-bold uppercase text-white"
        title={`Assigned to ${assignee.fullName}`}
      >
        {initialsOf(assignee.fullName)}
      </span>
    ) : (
      <span
        className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full border border-dashed border-line-strong text-[9px] text-ink-faint"
        title="Unassigned"
      >
        –
      </span>
    );
  }

  const togglePicker = () => {
    if (open) {
      setOpen(false);
      return;
    }
    const rect = buttonRef.current?.getBoundingClientRect();
    if (!rect) return;
    const spaceBelow = window.innerHeight - rect.bottom;
    const openUp = spaceBelow < 300 && rect.top > spaceBelow;
    setPosition({
      left: Math.min(Math.max(8, rect.right - POPOVER_WIDTH), window.innerWidth - POPOVER_WIDTH - 8),
      width: POPOVER_WIDTH,
      top: openUp ? undefined : rect.bottom + 8,
      bottom: openUp ? window.innerHeight - rect.top + 8 : undefined,
    });
    setQuery('');
    setOpen(true);
  };

  const handlePick = async (nextAssigneeId: number | null) => {
    setOpen(false);
    if ((assignee?.id ?? null) === nextAssigneeId) return;
    await onAssign(taskId, nextAssigneeId);
  };

  return (
    <>
      <button
        ref={buttonRef}
        type="button"
        onPointerDown={event => event.stopPropagation()}
        onKeyDown={event => event.stopPropagation()}
        onClick={event => {
          event.stopPropagation();
          togglePicker();
        }}
        aria-haspopup="dialog"
        aria-expanded={open}
        aria-label={assignee ? `Assigned to ${assignee.fullName}. Change assignee` : 'Assign task'}
        title={assignee ? `Assigned to ${assignee.fullName}` : 'Assign task'}
        className={
          assignee
            ? 'group/assign flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-gradient-to-br from-brand to-[#f6b544] text-[9px] font-bold uppercase text-white ring-offset-2 ring-offset-surface transition hover:scale-105 hover:ring-2 hover:ring-brand/40'
            : 'group/assign flex h-6 w-6 shrink-0 items-center justify-center rounded-full border border-dashed border-line-strong bg-surface text-[10px] text-ink-faint transition hover:border-brand hover:bg-brand-soft hover:text-brand'
        }
      >
        {assignee ? (
          initialsOf(assignee.fullName)
        ) : (
          <>
            <span className="group-hover/assign:hidden">–</span>
            <UserRound size={12} className="hidden group-hover/assign:block" />
          </>
        )}
      </button>

      {open &&
        position &&
        createPortal(
          <div
            ref={popoverRef}
            role="dialog"
            aria-label="Assign task"
            style={{
              position: 'fixed',
              left: position.left,
              top: position.top,
              bottom: position.bottom,
              width: position.width,
              zIndex: 130,
            }}
            className="animate-scale-in overflow-hidden rounded-xl border border-line bg-surface shadow-2xl"
            onPointerDown={event => event.stopPropagation()}
          >
            <div className="border-b border-line bg-surface-2 px-3.5 py-2.5">
              <p className="label-xs">Assign task</p>
              <p className="mt-0.5 truncate text-xs font-semibold text-ink">Pick a project member</p>
            </div>

            <div className="p-2">
              {members.length > 4 && (
                <div className="relative mb-1.5">
                  <Search
                    size={12}
                    className="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-ink-faint"
                  />
                  <input
                    autoFocus
                    type="text"
                    value={query}
                    onChange={event => setQuery(event.target.value)}
                    placeholder="Search people…"
                    className="input py-1.5 pl-7 text-xs"
                  />
                </div>
              )}

              <div className="max-h-60 overflow-y-auto">
                <button
                  type="button"
                  onClick={() => void handlePick(null)}
                  className="flex w-full items-center gap-2.5 rounded-lg px-2 py-2 text-left transition hover:bg-surface-2"
                >
                  <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full border border-dashed border-line-strong text-xs text-ink-faint">
                    –
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-xs font-semibold text-ink">Unassigned</span>
                    <span className="block truncate text-[10px] text-ink-faint">Clear the assignee</span>
                  </span>
                  {!assignee && <Check size={14} className="shrink-0 text-brand" />}
                </button>

                {filteredMembers.map(member => {
                  const isCurrent = assignee?.id === member.id;
                  return (
                    <button
                      key={member.id}
                      type="button"
                      onClick={() => void handlePick(member.id)}
                      title={member.email}
                      className="flex w-full items-center gap-2.5 rounded-lg px-2 py-2 text-left transition hover:bg-surface-2"
                    >
                      <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-gradient-to-br from-brand to-[#f6b544] text-[10px] font-bold uppercase text-white">
                        {initialsOf(member.fullName)}
                      </span>
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-xs font-semibold text-ink">{member.fullName}</span>
                        <span className="block truncate text-[10px] text-ink-faint tnum">
                          {member.role === 'OWNER' ? 'Project owner' : 'Collaborator'} · {member.capacityPoints} SP
                          capacity
                        </span>
                      </span>
                      {isCurrent && <Check size={14} className="shrink-0 text-brand" />}
                    </button>
                  );
                })}

                {filteredMembers.length === 0 && (
                  <p className="px-2 py-4 text-center text-[11px] text-ink-faint">No matching member.</p>
                )}
              </div>
            </div>
          </div>,
          document.body,
        )}
    </>
  );
};

export default AssigneePicker;
