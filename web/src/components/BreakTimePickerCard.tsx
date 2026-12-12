import React from 'react';
import { Clock, RotateCcw } from 'lucide-react';
import { formatClockTime } from '../domain/formatters';

interface BreakTimePickerCardProps {
  label?: string;
  helperText?: string;
  valueEpochMillis: number;
  autoSuggestedEpochMillis?: number | null;
  onChangeEpochMillis: (nextEpochMillis: number) => void;
}

function epochToTimeInputValue(epochMillis: number): string {
  const d = new Date(epochMillis);
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
}

function applyTimeInputToEpoch(baseEpochMillis: number, timeValue: string): number | null {
  const parts = timeValue.split(':');
  if (parts.length < 2) return null;
  const hour = parseInt(parts[0], 10);
  const minute = parseInt(parts[1], 10);
  if (!Number.isFinite(hour) || !Number.isFinite(minute)) return null;
  if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return null;
  const d = new Date(baseEpochMillis);
  d.setHours(hour, minute, 0, 0);
  return d.getTime();
}

export const BreakTimePickerCard: React.FC<BreakTimePickerCardProps> = ({
  label = 'Meetup Time',
  helperText,
  valueEpochMillis,
  autoSuggestedEpochMillis = null,
  onChangeEpochMillis,
}) => {
  const timeInputValue = epochToTimeInputValue(valueEpochMillis);
  const showAutoReset =
    autoSuggestedEpochMillis !== null &&
    Math.abs(valueEpochMillis - autoSuggestedEpochMillis) >= 60_000;

  const shiftByMinutes = (deltaMinutes: number) => {
    onChangeEpochMillis(valueEpochMillis + deltaMinutes * 60_000);
  };

  return (
    <div className="rounded-2xl border border-[var(--border)] bg-[var(--background)] p-3.5">
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-1.5 text-xs font-semibold text-[var(--muted)]">
          <Clock className="h-3.5 w-3.5 text-[var(--accent)]" />
          <span>{label}</span>
        </div>
        {showAutoReset && autoSuggestedEpochMillis !== null ? (
          <button
            type="button"
            onClick={() => onChangeEpochMillis(autoSuggestedEpochMillis)}
            className="inline-flex items-center gap-1 rounded-lg px-2 py-0.5 text-[11px] font-semibold text-[var(--primary)] hover:bg-[var(--primary-container)]/50"
          >
            <RotateCcw className="h-3 w-3" />
            Auto ({formatClockTime(autoSuggestedEpochMillis)})
          </button>
        ) : null}
      </div>

      <div className="mt-2 flex items-center justify-between gap-3">
        <div className="font-mono-num text-2xl font-bold tracking-tight text-[var(--foreground)]">
          {formatClockTime(valueEpochMillis)}
        </div>
        <input
          type="time"
          value={timeInputValue}
          onChange={(e) => {
            const next = applyTimeInputToEpoch(valueEpochMillis, e.target.value);
            if (next !== null) onChangeEpochMillis(next);
          }}
          aria-label={label}
          className="font-mono-num rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 py-1.5 text-xs font-semibold text-[var(--foreground)] focus:border-[var(--primary)] focus:outline-none"
        />
      </div>

      <div className="mt-2.5 grid grid-cols-4 gap-1.5">
        {[-15, -10, 10, 15].map((delta) => (
          <button
            key={delta}
            type="button"
            onClick={() => shiftByMinutes(delta)}
            className="font-mono-num min-h-[38px] rounded-xl border border-[var(--border)] bg-[var(--surface)] text-xs font-semibold text-[var(--foreground)] transition hover:border-[var(--primary)] hover:bg-[var(--primary-container)]/40"
          >
            {delta > 0 ? `+${delta}m` : `${delta}m`}
          </button>
        ))}
      </div>

      {helperText ? (
        <p className="mt-2 text-[11px] leading-snug text-[var(--muted)]">{helperText}</p>
      ) : null}
    </div>
  );
};
