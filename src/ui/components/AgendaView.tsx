import React from 'react';
import { formatHumanDate } from '../../core/domain/calendarDate';
import type {
  CalendarEvent,
  CalendarSystem,
  DayKey,
  EventOccurrence,
  PlannerTask,
} from '../../core/domain/types';

interface AgendaViewProps {
  system: CalendarSystem;
  occurrences: EventOccurrence[];
  tasks: PlannerTask[];
  onSelectDay: (dayKey: DayKey) => void;
  onEditEvent: (event: CalendarEvent) => void;
  onToggleTask: (taskId: string) => void;
}

export const AgendaView: React.FC<AgendaViewProps> = ({
  system,
  occurrences,
  tasks,
  onSelectDay,
  onEditEvent,
  onToggleTask,
}) => {
  const dayKeys = new Set<DayKey>();
  occurrences.forEach((o) => dayKeys.add(o.dayKey));
  tasks.forEach((t) => {
    if (t.dayKey) dayKeys.add(t.dayKey);
  });

  const sortedDays = Array.from(dayKeys).sort();

  if (sortedDays.length === 0) {
    return (
      <div className="agenda-empty">
        {system === 'jalali'
          ? 'هیچ رویداد یا تسکی در این بازه زمانی یافت نشد.'
          : 'No events or scheduled tasks in this range.'}
      </div>
    );
  }

  return (
    <div className="agenda-list">
      {sortedDays.map((dk) => {
        const dayOccs = occurrences.filter((o) => o.dayKey === dk);
        const dayTasks = tasks.filter((t) => t.dayKey === dk);

        return (
          <div key={dk} className="agenda-day-block">
            <button
              type="button"
              className="agenda-day-heading"
              onClick={() => onSelectDay(dk)}
            >
              <span>{formatHumanDate(dk, system)}</span>
              <span className="muted-mono">{dk}</span>
            </button>

            <div className="agenda-items">
              {dayOccs.map((occ) => (
                <div
                  key={occ.occurrenceKey}
                  className="agenda-event"
                  style={{ borderInlineStartColor: occ.event.color }}
                  onClick={() => onEditEvent(occ.event)}
                >
                  <div className="agenda-event-top">
                    <strong>{occ.event.title}</strong>
                    <span className="muted-mono">
                      {occ.event.allDay
                        ? system === 'jalali'
                          ? 'تمام روز'
                          : 'All day'
                        : `${occ.event.startTime}–${occ.event.endTime}`}
                    </span>
                  </div>
                  {occ.event.description && (
                    <p className="agenda-desc">{occ.event.description}</p>
                  )}
                </div>
              ))}

              {dayTasks.map((task) => (
                <label
                  key={task.id}
                  className={`agenda-task ${task.completed ? 'done' : ''}`}
                >
                  <input
                    type="checkbox"
                    checked={task.completed}
                    onChange={() => onToggleTask(task.id)}
                  />
                  <span>{task.title}</span>
                  <span className={`prio prio-${task.priority}`}>
                    P{task.priority}
                  </span>
                </label>
              ))}
            </div>
          </div>
        );
      })}
    </div>
  );
};
