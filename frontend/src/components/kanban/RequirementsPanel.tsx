import React from 'react';
import { CheckCircle2, Circle, CircleDot, ListChecks } from 'lucide-react';
import { useSprint } from '../../context/SprintContext';
import type { Subtask } from '../../context/SprintContext';

interface Props {
  tasks: Subtask[];
}

const STATUS_META = {
  TODO: { label: 'To Do', chip: 'border-line bg-surface-2 text-ink-soft', Icon: Circle },
  IN_PROGRESS: { label: 'In Progress', chip: 'border-brand/25 bg-brand-soft text-brand', Icon: CircleDot },
  DONE: { label: 'Done', chip: 'border-leaf/25 bg-leaf-soft text-leaf', Icon: CheckCircle2 },
} as const;

const initialsOf = (name: string) => {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  const first = parts[0].charAt(0);
  const last = parts.length > 1 ? parts[parts.length - 1].charAt(0) : '';
  return `${first}${last}`.toUpperCase();
};

const RequirementsPanel: React.FC<Props> = ({ tasks }) => {
  const { sprint } = useSprint();
  if (!sprint) return null;

  const requirements = sprint.requirements;
  const allPoints = tasks.reduce((sum, task) => sum + task.effortPoints, 0);
  const allDonePoints = tasks
    .filter(task => task.status === 'DONE')
    .reduce((sum, task) => sum + task.effortPoints, 0);
  const overallProgress = allPoints > 0 ? Math.round((allDonePoints / allPoints) * 100) : 0;

  return (
    <section
      className="mb-4 overflow-hidden rounded-xl border border-line bg-surface-2/60"
      aria-label="Sprint requirements"
    >
      <header className="flex flex-wrap items-center justify-between gap-3 border-b border-line bg-surface px-4 py-3">
        <div className="flex min-w-0 items-center gap-2.5">
          <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-brand-soft text-brand">
            <ListChecks size={16} />
          </span>
          <div className="min-w-0">
            <h3 className="text-sm font-semibold text-ink">Sprint requirements</h3>
            <p className="text-[11px] text-ink-faint">
              What this sprint delivers, traced from the tasks linked to each requirement.
            </p>
          </div>
        </div>
        <div className="flex shrink-0 items-center gap-1.5">
          <span className="chip border-line bg-surface-2 text-ink-soft tnum">
            {requirements.length} requirement{requirements.length === 1 ? '' : 's'}
          </span>
          <span className="chip border-leaf/25 bg-leaf-soft text-leaf tnum">{overallProgress}% done</span>
        </div>
      </header>

      {requirements.length === 0 ? (
        <div className="flex flex-col items-center gap-1 px-4 py-8 text-center">
          <ListChecks size={22} className="text-ink-faint" />
          <p className="text-xs font-medium text-ink-soft">No requirements in this sprint</p>
          <p className="text-[11px] text-ink-faint">Scope requirements in the Backlog tab before starting a sprint.</p>
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-3 p-3 md:grid-cols-2 xl:grid-cols-3">
          {requirements.map(requirement => {
            const linked = tasks.filter(task => task.requirementId === requirement.id);
            const totalPoints = linked.reduce((sum, task) => sum + task.effortPoints, 0);
            const donePoints = linked
              .filter(task => task.status === 'DONE')
              .reduce((sum, task) => sum + task.effortPoints, 0);
            const doneCount = linked.filter(task => task.status === 'DONE').length;
            const progress = totalPoints > 0 ? Math.round((donePoints / totalPoints) * 100) : 0;

            let status: keyof typeof STATUS_META = 'TODO';
            if (linked.length > 0 && linked.every(task => task.status === 'DONE')) status = 'DONE';
            else if (linked.some(task => task.status === 'IN_PROGRESS')) status = 'IN_PROGRESS';
            const statusMeta = STATUS_META[status];

            const assignees = Array.from(
              new Map(
                linked
                  .filter(task => task.assignee)
                  .map(task => [task.assignee!.id, task.assignee!] as const),
              ).values(),
            );

            const accent = requirement.color || 'var(--brand)';

            return (
              <article
                key={requirement.id}
                className="group relative flex flex-col overflow-hidden rounded-xl border border-line bg-surface p-4 pl-[18px] transition hover:-translate-y-0.5 hover:border-line-strong hover:shadow-md"
              >
                <span className="absolute inset-y-0 left-0 w-[4px]" style={{ backgroundColor: accent }} />

                <div className="mb-2 flex items-start justify-between gap-2">
                  <div className="flex min-w-0 items-center gap-2">
                    <span className="h-2 w-2 shrink-0 rounded-full" style={{ backgroundColor: accent }} />
                    <h4 className="truncate text-[13px] font-semibold text-ink" title={requirement.title}>
                      {requirement.title}
                    </h4>
                  </div>
                  <span className={`chip shrink-0 ${statusMeta.chip}`}>
                    <statusMeta.Icon size={11} />
                    {statusMeta.label}
                  </span>
                </div>

                <p
                  className="mb-3 line-clamp-2 min-h-[32px] text-[11px] leading-relaxed text-ink-soft"
                  title={requirement.description || undefined}
                >
                  {requirement.description || 'No description added for this requirement.'}
                </p>

                <div className="mt-auto space-y-1.5">
                  <div className="flex items-center justify-between text-[10px]">
                    <span className="font-semibold uppercase tracking-[0.08em] text-ink-faint">Progress</span>
                    <span className="font-bold text-ink tnum">{progress}%</span>
                  </div>
                  <div
                    className="h-2 overflow-hidden rounded-full bg-paper-2"
                    role="progressbar"
                    aria-valuenow={progress}
                    aria-valuemin={0}
                    aria-valuemax={100}
                    aria-label={`${requirement.title} progress`}
                  >
                    <div
                      className="h-full rounded-full transition-all duration-500"
                      style={{ width: `${progress}%`, backgroundColor: accent }}
                    />
                  </div>
                  <div className="flex items-center justify-between text-[10px] text-ink-faint">
                    <span className="tnum">
                      {linked.length === 0
                        ? 'No tasks in this sprint yet'
                        : `${doneCount} of ${linked.length} task${linked.length === 1 ? '' : 's'} done`}
                    </span>
                    <span className="tnum">
                      {donePoints}/{totalPoints} SP
                    </span>
                  </div>
                </div>

                <div className="mt-3 flex items-center justify-between gap-2 border-t border-line pt-2.5">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="flex items-center gap-1 rounded-full border border-line bg-surface-2 px-2 py-0.5 text-[10px] font-semibold text-ink-soft tnum">
                      <ListChecks size={10} />
                      {linked.length} task{linked.length === 1 ? '' : 's'}
                    </span>
                    <span className="rounded-full border border-line bg-surface-2 px-2 py-0.5 text-[10px] font-semibold text-ink-soft tnum">
                      {totalPoints} SP
                    </span>
                  </div>

                  {assignees.length > 0 ? (
                    <div
                      className="flex shrink-0 items-center -space-x-1.5"
                      title={assignees.map(person => person.fullName).join(', ')}
                    >
                      {assignees.slice(0, 4).map(person => (
                        <span
                          key={person.id}
                          className="flex h-5 w-5 items-center justify-center rounded-full border border-surface bg-gradient-to-br from-brand to-[#f6b544] text-[8px] font-bold uppercase text-white"
                          title={person.fullName}
                        >
                          {initialsOf(person.fullName)}
                        </span>
                      ))}
                      {assignees.length > 4 && (
                        <span className="flex h-5 w-5 items-center justify-center rounded-full border border-surface bg-surface-2 text-[8px] font-bold text-ink-soft tnum">
                          +{assignees.length - 4}
                        </span>
                      )}
                    </div>
                  ) : (
                    <span className="text-[10px] italic text-ink-faint">
                      {linked.length === 0 ? 'No tasks yet' : 'Unassigned'}
                    </span>
                  )}
                </div>
              </article>
            );
          })}
        </div>
      )}
    </section>
  );
};

export default RequirementsPanel;
