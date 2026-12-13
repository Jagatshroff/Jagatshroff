/**
 * Break the Cycle insights. Pure and deterministic so they can be tested and so
 * every statement shown to the user is traceable to their own logs. Copy is
 * deliberately non-judgemental: a lapse is information, not failure.
 */

export type LogKind = "urge" | "resisted" | "lapse";
export type Tool = "delay_timer" | "breathing" | "alternative_activity" | "goal_reminder" | "reflection" | "progress_review";

export interface BehaviourLog {
  occurredAt: Date;
  localDate: string;
  localHour: number;
  kind: LogKind;
  triggerKinds: string[];
  toolUsed: Tool | null;
}

export interface BehaviourInsights {
  from: string;
  to: string;
  urges: number;
  resisted: number;
  lapses: number;
  /** resisted / (resisted + lapses); null with fewer than 3 outcomes. */
  resistanceRate: number | null;
  daysSinceLastLapse: number | null;
  longestLapseFreeDays: number;
  topTriggers: { kind: string; count: number }[];
  riskiestTimeOfDay: { band: string; share: number } | null;
  mostHelpfulTool: { tool: Tool; resisted: number; uses: number } | null;
  perWeek: { weekStart: string; urges: number; resisted: number; lapses: number }[];
  messages: string[];
}

const BAND_LABEL: Record<string, string> = {
  morning: "mornings",
  afternoon: "afternoons",
  evening: "evenings",
  night: "late at night",
};

function band(hour: number): string {
  if (hour < 5) return "night";
  if (hour < 12) return "morning";
  if (hour < 17) return "afternoon";
  if (hour < 21) return "evening";
  return "night";
}

function dayNumber(date: string): number {
  return Math.round(Date.parse(`${date}T00:00:00Z`) / 86_400_000);
}

function weekStart(date: string): string {
  const d = new Date(`${date}T00:00:00Z`);
  const iso = ((d.getUTCDay() + 6) % 7) as number;
  d.setUTCDate(d.getUTCDate() - iso);
  return d.toISOString().slice(0, 10);
}

export function behaviourInsights(logs: BehaviourLog[], from: string, to: string, startedOn: string, today: string): BehaviourInsights {
  const inRange = logs.filter((l) => l.localDate >= from && l.localDate <= to);
  const urges = inRange.filter((l) => l.kind === "urge").length;
  const resisted = inRange.filter((l) => l.kind === "resisted").length;
  const lapses = inRange.filter((l) => l.kind === "lapse").length;
  const outcomes = resisted + lapses;
  const resistanceRate = outcomes >= 3 ? resisted / outcomes : null;

  const lapseDates = [...new Set(logs.filter((l) => l.kind === "lapse").map((l) => l.localDate))].sort();
  const lastLapse = lapseDates.at(-1) ?? null;
  const daysSinceLastLapse = lastLapse ? dayNumber(today) - dayNumber(lastLapse) : null;

  // Longest run of whole days with no lapse, from the start date to today.
  let longest = 0;
  let previous = dayNumber(startedOn) - 1;
  for (const date of lapseDates) {
    const n = dayNumber(date);
    if (n < dayNumber(startedOn)) continue;
    longest = Math.max(longest, n - previous - 1);
    previous = n;
  }
  longest = Math.max(longest, dayNumber(today) - previous);

  const triggerCounts = new Map<string, number>();
  for (const log of inRange) {
    if (log.kind === "resisted") continue; // triggers describe urges and lapses
    for (const kind of log.triggerKinds) triggerCounts.set(kind, (triggerCounts.get(kind) ?? 0) + 1);
  }
  const topTriggers = [...triggerCounts.entries()]
    .map(([kind, count]) => ({ kind, count }))
    .sort((a, b) => b.count - a.count || a.kind.localeCompare(b.kind))
    .slice(0, 3);

  const risky = inRange.filter((l) => l.kind !== "resisted");
  let riskiestTimeOfDay: BehaviourInsights["riskiestTimeOfDay"] = null;
  if (risky.length >= 5) {
    const bands = new Map<string, number>();
    for (const log of risky) bands.set(band(log.localHour), (bands.get(band(log.localHour)) ?? 0) + 1);
    const [top, count] = [...bands.entries()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))[0]!;
    riskiestTimeOfDay = { band: top, share: count / risky.length };
  }

  const toolStats = new Map<Tool, { resisted: number; uses: number }>();
  for (const log of inRange) {
    if (!log.toolUsed || log.kind === "urge") continue;
    const entry = toolStats.get(log.toolUsed) ?? { resisted: 0, uses: 0 };
    entry.uses++;
    if (log.kind === "resisted") entry.resisted++;
    toolStats.set(log.toolUsed, entry);
  }
  const mostHelpfulTool =
    [...toolStats.entries()]
      .filter(([, s]) => s.uses >= 3)
      .map(([tool, s]) => ({ tool, ...s }))
      .sort((a, b) => b.resisted / b.uses - a.resisted / a.uses || b.uses - a.uses || a.tool.localeCompare(b.tool))[0] ?? null;

  const weeks = new Map<string, { urges: number; resisted: number; lapses: number }>();
  for (const log of inRange) {
    const key = weekStart(log.localDate);
    const entry = weeks.get(key) ?? { urges: 0, resisted: 0, lapses: 0 };
    if (log.kind === "urge") entry.urges++;
    else if (log.kind === "resisted") entry.resisted++;
    else entry.lapses++;
    weeks.set(key, entry);
  }
  const perWeek = [...weeks.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([weekStart, v]) => ({ weekStart, ...v }));

  const messages: string[] = [];
  if (inRange.length === 0) {
    messages.push("Nothing logged in this period yet. Logging urges as they happen is what makes patterns visible.");
  } else {
    if (resisted > 0) messages.push(`You resisted ${resisted} ${resisted === 1 ? "urge" : "urges"} in this period.`);
    if (lapses > 0) {
      messages.push(
        `${lapses} ${lapses === 1 ? "lapse was" : "lapses were"} logged. A lapse is useful information about what to plan for, not a reset of your effort.`,
      );
    }
    if (topTriggers[0] && topTriggers[0].count >= 2) {
      messages.push(`The trigger you logged most often was "${topTriggers[0].kind.replace("_", " ")}" (${topTriggers[0].count} times).`);
    }
    if (riskiestTimeOfDay && riskiestTimeOfDay.share >= 0.5) {
      messages.push(
        `About ${Math.round(riskiestTimeOfDay.share * 100)}% of urges and lapses happened ${BAND_LABEL[riskiestTimeOfDay.band]}. Planning something for that time may help.`,
      );
    }
    if (mostHelpfulTool && mostHelpfulTool.resisted > 0) {
      messages.push(
        `When you used ${mostHelpfulTool.tool.replaceAll("_", " ")}, you resisted ${mostHelpfulTool.resisted} of ${mostHelpfulTool.uses} times.`,
      );
    }
    if (outcomes > 0 && outcomes < 3) messages.push("A few more logs are needed before a resistance rate means much.");
  }

  return {
    from,
    to,
    urges,
    resisted,
    lapses,
    resistanceRate,
    daysSinceLastLapse,
    longestLapseFreeDays: Math.max(0, longest),
    topTriggers,
    riskiestTimeOfDay,
    mostHelpfulTool,
    perWeek,
    messages,
  };
}
