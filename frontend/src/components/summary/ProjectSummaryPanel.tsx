import React, { useCallback, useEffect, useState } from 'react';
import {
  Activity,
  AlertTriangle,
  Check,
  Clock,
  FileText,
  Lightbulb,
  Loader2,
  RefreshCw,
  Sparkles,
} from 'lucide-react';
import api from '../../api/axios';

interface QuickSummary {
  projectId: number;
  projectName: string;
  generatedAt: string;
  overallStatus: string;
  healthScore: number | null;
  healthLabel: string | null;
  headline: string;
  summary: string;
  totalTasks: number;
  doneTasks: number;
  inProgressTasks: number;
  todoTasks: number;
  totalPoints: number;
  donePoints: number;
  completionPct: number;
  requirementsTotal: number;
  requirementsDone: number;
  sprintTotalDays: number | null;
  sprintDaysLeft: number | null;
  sprintOverdueDays: number | null;
  highlights: string[];
  risks: string[];
  recommendations: string[];
  estimatedSprintsRemaining: number | null;
  estimatedCompletionDate: string | null;
  averageVelocityPoints: number | null;
  completedSprintCount: number | null;
  etaNote: string | null;
}

interface SprintReport {
  sprintId: number;
  projectId: number;
  objective: string;
  status: string;
  startDate: string;
  endDate: string;
  plannedPoints: number;
  scopePoints: number;
  completedPoints: number;
  remainingPoints: number;
  taskCount: number;
  doneTasks: number;
  openTasks: number;
  healthScore: number;
  healthLabel: string;
  baselineAvailable: boolean;
  baselineScopePoints: number | null;
  baselineTaskCount: number | null;
  unfinishedTasks: string[];
  highlights: string[];
  risks: string[];
  recommendations: string[];
}

interface SummaryContent {
  headline: string;
  overallStatus: string;
  overview: string;
  healthAssessment: string;
  progressAssessment: string;
  risks: string[];
  recommendations: string[];
}

interface SummaryJob {
  jobId: string;
  projectId: number;
  status: 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED';
  message?: string | null;
  result?: SummaryContent | null;
  createdAt?: string;
}

const STATUS_META: Record<string, { label: string; chip: string; text: string }> = {
  ON_TRACK: { label: 'On track', chip: 'border-leaf/25 bg-leaf-soft text-leaf', text: 'text-leaf' },
  AT_RISK: { label: 'At risk', chip: 'border-brand/25 bg-brand-soft text-brand', text: 'text-brand' },
  OFF_TRACK: { label: 'Off track', chip: 'border-danger/30 bg-danger-soft text-danger', text: 'text-danger' },
  NO_ACTIVE_SPRINT: { label: 'No active sprint', chip: 'border-line bg-surface-2 text-ink-soft', text: 'text-ink-soft' },
};

const statusMeta = (status?: string | null) => STATUS_META[status || ''] ?? STATUS_META.NO_ACTIVE_SPRINT;

const errorText = (err: any, fallback: string) =>
  err?.response?.data?.error || err?.response?.data?.message || fallback;

const formatDateTime = (value?: string | null) => {
  if (!value) return '';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '';
  return date.toLocaleString('en-US', { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
};

const formatDateOnly = (value?: string | null) => {
  if (!value) return '';
  const date = new Date(`${value}T00:00:00`);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' });
};

const StatCard: React.FC<{ label: string; value: string; hint: string; tone?: string }> = ({
  label,
  value,
  hint,
  tone,
}) => (
  <section className="card p-4">
    <span className="label-xs">{label}</span>
    <p className={`mt-2 font-display text-2xl font-semibold tnum ${tone || 'text-ink'}`}>{value}</p>
    <p className="mt-1 text-[10px] text-ink-faint">{hint}</p>
  </section>
);

const SummaryListCard: React.FC<{
  title: string;
  icon: React.ReactNode;
  items: string[];
  empty: string;
  chipClass: string;
}> = ({ title, icon, items, empty, chipClass }) => (
  <section className="card p-5">
    <h3 className="flex items-center gap-2 text-sm font-semibold text-ink">
      <span className={`flex h-6 w-6 items-center justify-center rounded-lg ${chipClass}`}>{icon}</span>
      {title}
    </h3>
    {items.length > 0 ? (
      <ul className="mt-3 space-y-2">
        {items.map((item, index) => (
          <li key={index} className="flex items-start gap-2 text-[11px] leading-relaxed text-ink-soft">
            <span className="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-line-strong" />
            <span>{item}</span>
          </li>
        ))}
      </ul>
    ) : (
      <p className="mt-3 text-[11px] italic text-ink-faint">{empty}</p>
    )}
  </section>
);

const ProjectSummaryPanel: React.FC<{ projectId: number; sprintId?: number | null }> = ({ projectId, sprintId }) => {
  const [mode, setMode] = useState<'quick' | 'indepth'>('quick');
  const [sprintReport, setSprintReport] = useState<SprintReport | null>(null);

  const [quick, setQuick] = useState<QuickSummary | null>(null);
  const [quickLoading, setQuickLoading] = useState(true);
  const [quickError, setQuickError] = useState('');

  const [latest, setLatest] = useState<SummaryJob | null>(null);
  const [job, setJob] = useState<SummaryJob | null>(null);
  const [requesting, setRequesting] = useState(false);
  const [indepthError, setIndepthError] = useState('');

  const loadQuick = useCallback(
    async (showLoading: boolean) => {
      if (showLoading) setQuickLoading(true);
      try {
        const res = await api.get<QuickSummary>(`/projects/${projectId}/summary/quick`);
        setQuick(res.data);
        setQuickError('');
      } catch (err: any) {
        setQuickError(errorText(err, 'Could not load the project summary.'));
      } finally {
        if (showLoading) setQuickLoading(false);
      }
    },
    [projectId],
  );

  useEffect(() => {
    setMode('quick');
    setQuick(null);
    setQuickError('');
    setQuickLoading(true);
    setLatest(null);
    setJob(null);
    setRequesting(false);
    setIndepthError('');
    void loadQuick(true);

    let active = true;
    api
      .get<SummaryJob | ''>(`/projects/${projectId}/summary/latest`)
      .then(res => {
        if (!active) return;
        const data = res.data;
        if (res.status !== 204 && data && typeof data === 'object' && 'jobId' in data) {
          setLatest(data);
        }
      })
      .catch(() => {
        // No completed summary yet, or the request failed; the quick view still works.
      });
    return () => {
      active = false;
    };
  }, [projectId, loadQuick]);

  useEffect(() => {
    if (!sprintId) {
      setSprintReport(null);
      return;
    }
    let active = true;
    setSprintReport(null);
    api
      .get<SprintReport>(`/sprints/${sprintId}/report/quick`)
      .then(res => {
        if (active) setSprintReport(res.data);
      })
      .catch(() => {
        if (active) setSprintReport(null);
      });
    return () => {
      active = false;
    };
  }, [sprintId]);

  const activeJobId = job && (job.status === 'PENDING' || job.status === 'RUNNING') ? job.jobId : null;

  useEffect(() => {
    if (!activeJobId) return;
    let cancelled = false;
    let inFlight = false;

    const poll = async () => {
      if (inFlight) return;
      inFlight = true;
      try {
        const res = await api.get<SummaryJob>(`/projects/${projectId}/summary/jobs/${activeJobId}`);
        if (cancelled) return;
        const next = res.data;
        setJob(next);
        if (next.status === 'COMPLETED') {
          setLatest(next);
          setIndepthError('');
        } else if (next.status === 'FAILED') {
          setIndepthError(next.message || 'The in-depth summary could not be generated. Try again.');
        }
      } catch (err: any) {
        if (cancelled) return;
        const status = err?.response?.status;
        if (status === 404 || status === 403) {
          setIndepthError(errorText(err, 'This summary job is no longer available.'));
          setJob(null);
        }
        // Other errors are usually transient; the next poll tries again.
      } finally {
        inFlight = false;
      }
    };

    void poll();
    const timer = window.setInterval(poll, 3000);
    return () => {
      cancelled = true;
      window.clearInterval(timer);
    };
  }, [activeJobId, projectId]);

  const generateInDepth = async () => {
    setIndepthError('');
    setRequesting(true);
    setMode('indepth');
    try {
      const res = await api.post<SummaryJob>(`/projects/${projectId}/summary`);
      setJob(res.data);
      if (res.data.status === 'COMPLETED') setLatest(res.data);
    } catch (err: any) {
      setIndepthError(errorText(err, 'Could not start the in-depth summary.'));
    } finally {
      setRequesting(false);
    }
  };

  const renderQuick = () => {
    if (quickLoading && !quick) {
      return (
        <div className="card flex items-center justify-center gap-2 py-16 text-xs text-ink-faint">
          <Loader2 size={15} className="animate-spin" />
          Building quick summary…
        </div>
      );
    }
    if (quickError && !quick) {
      return (
        <div className="card flex flex-col items-center gap-3 px-6 py-12 text-center">
          <AlertTriangle size={24} className="text-danger" />
          <p className="text-xs text-danger">{quickError}</p>
          <button type="button" onClick={() => loadQuick(true)} className="btn-quiet">
            <RefreshCw size={14} />
            Try again
          </button>
        </div>
      );
    }
    if (!quick) return null;

    const meta = statusMeta(quick.overallStatus);
    const overdue = quick.sprintOverdueDays ?? 0;
    const sprintValue =
      quick.sprintTotalDays === null
        ? '—'
        : overdue > 0
          ? `${overdue} d late`
          : `${quick.sprintDaysLeft ?? 0} d left`;
    const sprintHint =
      quick.sprintTotalDays === null
        ? 'No active sprint'
        : `${quick.sprintDaysLeft ?? 0} of ${quick.sprintTotalDays} days left`;

    return (
      <>
        <section className="card p-5">
          <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
            <div className="min-w-0">
              <span className={`chip uppercase tracking-[0.08em] ${meta.chip}`}>{meta.label}</span>
              <h3 className="mt-2 font-display text-xl font-semibold text-ink">{quick.headline}</h3>
              <p className="mt-2 max-w-3xl text-xs leading-relaxed text-ink-soft">{quick.summary}</p>
              <p className="mt-3 text-[10px] text-ink-faint">
                Updated {formatDateTime(quick.generatedAt)} · Based on stored project data
              </p>
            </div>
            <div className="flex shrink-0 items-center gap-3 rounded-xl border border-line bg-surface-2 px-4 py-3">
              <span className={`font-display text-3xl font-semibold tnum ${meta.text}`}>
                {quick.healthScore === null ? '—' : quick.healthScore}
              </span>
              <div className="leading-tight">
                <p className="text-[11px] font-semibold text-ink">Health score</p>
                <p className="text-[10px] text-ink-faint">
                  {quick.healthLabel ? quick.healthLabel.replace('_', ' ') : 'Not scored'}
                </p>
              </div>
            </div>
          </div>
        </section>

        {quickError && (
          <div className="rounded-lg border border-danger/30 bg-danger-soft px-3 py-2 text-xs text-danger">
            {quickError}
          </div>
        )}

        <div className="grid grid-cols-2 gap-4 lg:grid-cols-5">
          <StatCard
            label="Tasks done"
            value={`${quick.doneTasks}/${quick.totalTasks}`}
            hint={`${quick.completionPct}% of story points done`}
          />
          <StatCard
            label="Story points"
            value={`${quick.donePoints}/${quick.totalPoints}`}
            hint={`${quick.inProgressTasks} in progress · ${quick.todoTasks} to do`}
          />
          <StatCard
            label="Requirements"
            value={`${quick.requirementsDone}/${quick.requirementsTotal}`}
            hint="Complete when all tasks are done"
          />
          <StatCard
            label="Sprint time"
            value={sprintValue}
            hint={sprintHint}
            tone={overdue > 0 ? 'text-danger' : 'text-ink'}
          />
          <StatCard
            label="Estimated finish"
            value={quick.estimatedCompletionDate ? formatDateOnly(quick.estimatedCompletionDate) : '—'}
            hint={quick.etaNote || 'No ETA available yet.'}
          />
        </div>

        {sprintReport && (
          <section className="card p-5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h3 className="flex items-center gap-2 text-sm font-semibold text-ink">
                <Check size={15} className="text-brand" />
                Sprint report · {sprintReport.objective}
              </h3>
              <span className="chip border-line bg-surface-2 uppercase text-ink-soft">{sprintReport.status}</span>
            </div>
            <div className="mt-4 grid grid-cols-2 gap-3 sm:grid-cols-4">
              <div className="rounded-xl border border-line bg-surface-2 p-3">
                <span className="label-xs">Points done</span>
                <p className="mt-1 font-display text-xl font-semibold text-ink tnum">
                  {sprintReport.completedPoints}/{sprintReport.scopePoints}
                </p>
                <p className="mt-0.5 text-[10px] text-ink-faint tnum">Planned {sprintReport.plannedPoints} SP</p>
              </div>
              <div className="rounded-xl border border-line bg-surface-2 p-3">
                <span className="label-xs">Points left</span>
                <p className="mt-1 font-display text-xl font-semibold text-ink tnum">{sprintReport.remainingPoints}</p>
                <p className="mt-0.5 text-[10px] text-ink-faint tnum">{sprintReport.openTasks} open tasks</p>
              </div>
              <div className="rounded-xl border border-line bg-surface-2 p-3">
                <span className="label-xs">Tasks done</span>
                <p className="mt-1 font-display text-xl font-semibold text-ink tnum">
                  {sprintReport.doneTasks}/{sprintReport.taskCount}
                </p>
                <p className="mt-0.5 text-[10px] text-ink-faint tnum">
                  {sprintReport.baselineAvailable
                    ? `Baseline ${sprintReport.baselineScopePoints} SP · ${sprintReport.baselineTaskCount} tasks`
                    : 'No baseline stored'}
                </p>
              </div>
              <div className="rounded-xl border border-line bg-surface-2 p-3">
                <span className="label-xs">Health</span>
                <p className="mt-1 font-display text-xl font-semibold text-ink tnum">{sprintReport.healthScore}/100</p>
                <p className="mt-0.5 text-[10px] text-ink-faint">{sprintReport.healthLabel.replace('_', ' ')}</p>
              </div>
            </div>
            {sprintReport.unfinishedTasks.length > 0 && (
              <div className="mt-3 rounded-lg border border-line bg-surface-2 px-3 py-2">
                <span className="label-xs">Unfinished tasks</span>
                <ul className="mt-1 flex flex-wrap gap-1.5">
                  {sprintReport.unfinishedTasks.map((title, index) => (
                    <li
                      key={`${title}-${index}`}
                      className="rounded border border-brand/25 bg-brand-soft px-1.5 py-0.5 text-[10px] text-brand"
                    >
                      {title}
                    </li>
                  ))}
                </ul>
              </div>
            )}
            {(sprintReport.risks.length > 0 || sprintReport.recommendations.length > 0) && (
              <div className="mt-3 space-y-1 text-[10px] leading-relaxed text-ink-soft">
                {sprintReport.risks.map((risk, index) => (
                  <p key={`risk-${index}`}>Risk: {risk}</p>
                ))}
                {sprintReport.recommendations.map((rec, index) => (
                  <p key={`rec-${index}`}>Next: {rec}</p>
                ))}
              </div>
            )}
          </section>
        )}

        <div className="grid grid-cols-1 gap-5 lg:grid-cols-3">
          <SummaryListCard
            title="Going well"
            icon={<Check size={14} />}
            items={quick.highlights || []}
            empty="No highlights yet."
            chipClass={quick.highlights?.length ? 'bg-leaf-soft text-leaf' : 'bg-surface-2 text-ink-faint'}
          />
          <SummaryListCard
            title="Risks"
            icon={<AlertTriangle size={14} />}
            items={quick.risks || []}
            empty="No risks detected."
            chipClass={quick.risks?.length ? 'bg-danger-soft text-danger' : 'bg-surface-2 text-ink-faint'}
          />
          <SummaryListCard
            title="Recommended actions"
            icon={<Lightbulb size={14} />}
            items={quick.recommendations || []}
            empty="No actions needed right now."
            chipClass={quick.recommendations?.length ? 'bg-brand-soft text-brand' : 'bg-surface-2 text-ink-faint'}
          />
        </div>
      </>
    );
  };

  const renderInDepth = () => {
    const generating = requesting || job?.status === 'PENDING' || job?.status === 'RUNNING';
    const activeJob = job?.status === 'COMPLETED' && job.result ? job : latest;
    const content = activeJob?.result ?? null;
    const stage = requesting
      ? 'Starting the summary job'
      : job?.status === 'RUNNING'
        ? 'The AI is reading your project data and writing the summary'
        : job?.status === 'PENDING'
          ? 'The summary is queued for the AI worker'
          : 'Generating the in-depth summary';

    return (
      <>
        <section className="card p-5">
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div>
              <h3 className="flex items-center gap-2 text-sm font-semibold text-ink">
                <Sparkles size={15} className="text-brand" />
                AI in-depth summary
              </h3>
              <p className="mt-1 text-[11px] text-ink-faint">
                The local AI model reads the project facts and writes the summary. It can take about a minute.
              </p>
            </div>
            <button type="button" onClick={generateInDepth} disabled={generating} className="btn-primary">
              {generating ? <Loader2 size={14} className="animate-spin" /> : <Sparkles size={14} />}
              {generating ? 'Generating…' : content ? 'Regenerate' : 'Generate in-depth summary'}
            </button>
          </div>
        </section>

        {generating && (
          <section className="card flex flex-col items-center gap-3 px-6 py-12 text-center">
            <Loader2 size={28} className="animate-spin text-brand" />
            <p className="text-sm font-semibold text-ink">{stage}…</p>
            <p className="max-w-md text-[11px] leading-relaxed text-ink-faint">
              You can keep this tab open, or come back later. A notification appears in the bell when the summary is ready.
            </p>
          </section>
        )}

        {indepthError && (
          <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-danger/30 bg-danger-soft px-3 py-2 text-xs text-danger">
            <span>{indepthError}</span>
            {!generating && (
              <button type="button" onClick={generateInDepth} className="btn-quiet px-2.5 py-1 text-[11px]">
                Try again
              </button>
            )}
          </div>
        )}

        {!generating && content && activeJob && (
          <>
            <section className="card p-5">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <span className={`chip uppercase tracking-[0.08em] ${statusMeta(content.overallStatus).chip}`}>
                  {statusMeta(content.overallStatus).label}
                </span>
                <span className="text-[10px] text-ink-faint">
                  Generated {formatDateTime(activeJob.createdAt)} by the local AI model
                </span>
              </div>
              <h3 className="mt-3 font-display text-xl font-semibold text-ink">{content.headline}</h3>
              <p className="mt-2 max-w-4xl text-xs leading-relaxed text-ink-soft">{content.overview}</p>
            </section>

            <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
              <section className="card p-5">
                <h3 className="flex items-center gap-2 text-sm font-semibold text-ink">
                  <Activity size={15} className="text-brand" />
                  Health assessment
                </h3>
                <p className="mt-3 text-xs leading-relaxed text-ink-soft">
                  {content.healthAssessment || 'No health assessment was returned.'}
                </p>
              </section>
              <section className="card p-5">
                <h3 className="flex items-center gap-2 text-sm font-semibold text-ink">
                  <Clock size={15} className="text-leaf" />
                  Progress assessment
                </h3>
                <p className="mt-3 text-xs leading-relaxed text-ink-soft">
                  {content.progressAssessment || 'No progress assessment was returned.'}
                </p>
              </section>
            </div>

            <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
              <SummaryListCard
                title="Risks"
                icon={<AlertTriangle size={14} />}
                items={content.risks || []}
                empty="No risks were identified."
                chipClass={content.risks?.length ? 'bg-danger-soft text-danger' : 'bg-surface-2 text-ink-faint'}
              />
              <SummaryListCard
                title="Recommendations"
                icon={<Lightbulb size={14} />}
                items={content.recommendations || []}
                empty="No recommendations were returned."
                chipClass={content.recommendations?.length ? 'bg-brand-soft text-brand' : 'bg-surface-2 text-ink-faint'}
              />
            </div>

            <p className="text-[10px] leading-relaxed text-ink-faint">
              This text is written by the local AI model from live project data. Compare its numbers with the Metrics tab.
            </p>
          </>
        )}

        {!generating && !content && !indepthError && (
          <section className="card flex flex-col items-center justify-center px-6 py-12 text-center">
            <span className="flex h-12 w-12 items-center justify-center rounded-full bg-brand-soft text-brand">
              <Sparkles size={22} />
            </span>
            <p className="mt-3 text-sm font-semibold text-ink">No in-depth summary yet</p>
            <p className="mt-1 max-w-sm text-[11px] leading-relaxed text-ink-faint">
              Generate an AI summary of this project's health, progress, risks and next steps. It uses the same live data
              as the Metrics tab.
            </p>
            <button type="button" onClick={generateInDepth} className="btn-primary mt-4">
              <Sparkles size={14} />
              Generate in-depth summary
            </button>
          </section>
        )}
      </>
    );
  };

  return (
    <div className="space-y-5">
      <section className="card p-5">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 className="flex items-center gap-2 font-display text-lg font-semibold text-ink">
              <FileText size={17} className="text-brand" />
              Project summary
            </h2>
            <p className="mt-1 text-[11px] text-ink-faint">
              Quick uses live project data. In-depth uses the local AI model to explain health, progress and risks.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            {mode === 'quick' && (
              <button
                type="button"
                onClick={() => loadQuick(false)}
                disabled={quickLoading}
                className="btn-quiet"
                title="Refresh quick summary"
              >
                <RefreshCw size={14} className={quickLoading ? 'animate-spin' : ''} />
                Refresh
              </button>
            )}
            <div className="flex shrink-0 gap-1 rounded-xl border border-line bg-surface-2 p-1">
              <button
                type="button"
                onClick={() => setMode('quick')}
                data-active={mode === 'quick'}
                className="tab"
              >
                Quick
              </button>
              <button
                type="button"
                onClick={() => setMode('indepth')}
                data-active={mode === 'indepth'}
                className="tab"
              >
                In-depth
              </button>
            </div>
          </div>
        </div>
      </section>

      {mode === 'quick' ? renderQuick() : renderInDepth()}
    </div>
  );
};

export default ProjectSummaryPanel;
