const DAY_MS = 24 * 60 * 60 * 1000;

export interface SprintTime {
  daysLeft: number;
  overdueDays: number;
  totalDays: number;
  timePercent: number;
}

/** Parse a date-only value (YYYY-MM-DD) as a local calendar day, not UTC. */
function parseLocalDate(value: string): Date {
  const [year, month, day] = value.split('-').map(Number);
  return new Date(year, (month || 1) - 1, day || 1);
}

/**
 * Sprint timing from local calendar days, shared by the header timer and the metrics card.
 * totalDays counts both the start and the end date.
 * daysLeft counts today through the end date; overdueDays counts days past the end date.
 */
export function computeSprintTime(startDate: string, endDate: string, nowMs: number = Date.now()): SprintTime {
  const start = parseLocalDate(startDate);
  const end = parseLocalDate(endDate);
  const endExclusive = new Date(end.getFullYear(), end.getMonth(), end.getDate() + 1);
  const totalDays = Math.max(1, Math.round((endExclusive.getTime() - start.getTime()) / DAY_MS));
  const msLeft = endExclusive.getTime() - nowMs;
  const daysLeft = msLeft <= 0 ? 0 : Math.ceil(msLeft / DAY_MS);
  const overdueDays = msLeft < 0 ? Math.ceil(-msLeft / DAY_MS) : 0;
  const timePercent = Math.min(100, Math.max(0, ((totalDays - daysLeft) / totalDays) * 100));
  return { daysLeft, overdueDays, totalDays, timePercent };
}
