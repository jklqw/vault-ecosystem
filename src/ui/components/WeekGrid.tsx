import React from 'react';
import type { MemoirDaySummary } from '../../adapters/contracts';
import {
  GREGORIAN_WEEKDAYS_FULL,
  JALALI_WEEKDAYS_FULL,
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

interface WeekGridProps {
  cells: CalendarCell[];
  system: CalendarSystem;
  selectedDay: DayKey;
  occurrencesByDay: Map<DayKey, EventOccurrence[]>;
  tasksByDay: Map<DayKey, PlannerTask[]>;
  memoirsByDay: Map<DayKey, MemoirDaySummary[]>;
  onSelectDay: (dayKey: DayKey) => void;
  onEditEvent: (event: CalendarEvent) => void;
  onToggleTask: (taskId: string) => void;
}

export const WeekGrid: React.FC<WeekGridProps> = ({
  cells,
  system,
  selectedDay,
  occurrencesByDay,
  tasksByDay,
  memoirsByDay,
  onSelectDay,
  onEditEvent,
  onToggleTask,
}) => {
  return (
    <div className="week-grid">
      {cells.map((cell) => {
        const occurrences = occurrencesByDay.get(cell.dayKey) ?? [];
        const tasks = tasksByDay.get(cell.dayKey) ?? [];
        const memoirs = memoirsByDay.get(cell.dayKey) ?? [];

        const dayLabel =
          system === 'jalali'
            ? `${JALALI_WEEKDAYS_FULL[cell.weekday]} ${toPersianDigits(cell.jalali.day)}`
            : `${GREGORIAN_WEEKDAYS_FULL[cell.weekday].slice(0, 3)} ${cell.gregorian.day}`;

        return (
          <div
            key={cell.dayKey}
            className={`week-col ${cell.isToday ? 'today' : ''} ${
              cell.dayKey === selectedDay ? 'selected' : ''
            }`}
            onClick={() => onSelectDay(cell.dayKey)}
          >
            <div className="week-col-header">
              <strong>{dayLabel}</strong>
              {memoirs.length > 0 && <span className="badge-memoir">✦ MEMOIR</span>}
            </div>

            <div className="week-col-body">
              {occurrences.map((occ) => (
                <button
                  key={occ.occurrenceKey}
                  type="button"
                  className="week-event-card"
                  style={{ borderInlineStartColor: occ.event.color }}
                  onClick={(e) => {
                    e.stopPropagation();
                    onEditEvent(occ.event);
                  }}
                >
                  <div className="week-event-time">
                    {occ.event.allDay
                      ? system === 'jalali'
                        ? 'تمام روز'
                        : 'All day'
                      : `${occ.event.startTime} - ${occ.event.endTime}`}
                  </div>
                  <div className="week-event-title">{occ.event.title}</div>
                </button>
              ))}

              {tasks.length > 0 && (
                <div className="week-tasks">
                  {tasks.map((task) => (
                    <label
                      key={task.id}
                      className={`mini-task ${task.completed ? 'done' : ''}`}
                      onClick={(e) => e.stopPropagation()}
                    >
                      <input
                        type="checkbox"
                        checked={task.completed}
                        onChange={() => onToggleTask(task.id)}
                      />
                      <span>{task.title}</span>
                    </label>
                  ))}
                </div>
              )}

              {occurrences.length === 0 && tasks.length === 0 && (
                <div className="empty-hint">
                  {system === 'jalali' ? 'برنامه‌ای ثبت نشده' : 'No items'}
                </div>
              )}
            </div>
          </div>
        );
      })}
    </div>
  );
};
