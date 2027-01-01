import React from 'react';
import type { MemoirDaySummary } from '../../adapters/contracts';
import {
  GREGORIAN_WEEKDAYS_SHORT,
  JALALI_WEEKDAYS_SHORT,
  toPersianDigits,
  type CalendarCell,
} from '../../core/domain/calendarDate';
import type {
  CalendarEvent,
  CalendarSystem,
  DayKey,
  EventOccurrence,
  PlannerTask,
} from '../../core/domain/types';

interface MonthGridProps {
  cells: CalendarCell[];
  system: CalendarSystem;
  selectedDay: DayKey;
  occurrencesByDay: Map<DayKey, EventOccurrence[]>;
  tasksByDay: Map<DayKey, PlannerTask[]>;
  memoirsByDay: Map<DayKey, MemoirDaySummary[]>;
  onSelectDay: (dayKey: DayKey) => void;
  onEditEvent: (event: CalendarEvent) => void;
}

export const MonthGrid: React.FC<MonthGridProps> = ({
  cells,
  system,
  selectedDay,
  occurrencesByDay,
  tasksByDay,
  memoirsByDay,
  onSelectDay,
  onEditEvent,
}) => {
  const headers =
    system === 'jalali' ? JALALI_WEEKDAYS_SHORT : GREGORIAN_WEEKDAYS_SHORT;

  return (
    <div className="month-grid-wrapper">
      <div className="weekday-row">
        {headers.map((h) => (
          <div key={h} className="weekday-cell">
            {h}
          </div>
        ))}
      </div>

      <div className="month-grid">
        {cells.map((cell) => {
          const dayOccurrences = occurrencesByDay.get(cell.dayKey) ?? [];
          const dayTasks = tasksByDay.get(cell.dayKey) ?? [];
          const dayMemoirs = memoirsByDay.get(cell.dayKey) ?? [];
          const openTasks = dayTasks.filter((t) => !t.completed).length;

          const primaryDay =
            system === 'jalali'
              ? toPersianDigits(cell.jalali.day)
              : String(cell.gregorian.day);
          const secondaryDay =
            system === 'jalali'
              ? `${cell.gregorian.day}/${cell.gregorian.month}`
              : toPersianDigits(`${cell.jalali.day}/${cell.jalali.month}`);

          const classes = [
            'day-cell',
            !cell.isCurrentMonth ? 'muted' : '',
            cell.isToday ? 'today' : '',
            cell.dayKey === selectedDay ? 'selected' : '',
          ]
            .filter(Boolean)
            .join(' ');

          return (
            <div
              key={cell.dayKey}
              className={classes}
              onClick={() => onSelectDay(cell.dayKey)}
            >
              <div className="day-cell-header">
                <span className="day-number">{primaryDay}</span>
                <div className="day-badges">
                  {dayMemoirs.length > 0 && (
                    <span className="badge-memoir" title="دارای خاطره در MEMOIR">
                      ✦
                    </span>
                  )}
                  {openTasks > 0 && (
                    <span className="badge-task" title="تسک‌های باز">
                      {system === 'jalali' ? toPersianDigits(openTasks) : openTasks}
                    </span>
                  )}
                  <span className="day-secondary">{secondaryDay}</span>
                </div>
              </div>

              <div className="day-events">
                {dayOccurrences.slice(0, 3).map((occ) => (
                  <button
                    key={occ.occurrenceKey}
                    type="button"
                    className="event-pill"
                    style={{ borderInlineStartColor: occ.event.color }}
                    onClick={(e) => {
                      e.stopPropagation();
                      onEditEvent(occ.event);
                    }}
                  >
                    {!occ.event.allDay && occ.event.startTime && (
                      <span className="event-pill-time">{occ.event.startTime}</span>
                    )}
                    <span className="event-pill-title">{occ.event.title}</span>
                  </button>
                ))}
                {dayOccurrences.length > 3 && (
                  <div className="more-indicator">
                    +{dayOccurrences.length - 3}{' '}
                    {system === 'jalali' ? 'مورد دیگر' : 'more'}
                  </div>
                )}
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
};
