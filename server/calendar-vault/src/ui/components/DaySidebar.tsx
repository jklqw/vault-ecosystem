import React, { useState } from 'react';
import type { MemoirDaySummary } from '../../adapters/contracts';
import { formatHumanDate } from '../../core/domain/calendarDate';
import type {
  CalendarEvent,
  CalendarSystem,
  DayKey,
  EventOccurrence,
  PlannerTask,
} from '../../core/domain/types';

interface DaySidebarProps {
  selectedDay: DayKey;
  system: CalendarSystem;
  occurrences: EventOccurrence[];
  dayTasks: PlannerTask[];
  backlogTasks: PlannerTask[];
  memoirs: MemoirDaySummary[];
  onAddEvent: () => void;
  onEditEvent: (event: CalendarEvent) => void;
  onAddTask: (title: string, priority: 1 | 2 | 3, attachToDay: boolean) => Promise<void>;
  onToggleTask: (taskId: string) => Promise<void>;
  onDeleteTask: (taskId: string) => Promise<void>;
  onCreateMemoir: (title: string, excerpt: string, mood: string) => Promise<void>;
}

const MOODS = ['آرام', 'پرانرژی', 'متمرکز', 'خسته', 'الهام‌گرفته'];

export const DaySidebar: React.FC<DaySidebarProps> = ({
  selectedDay,
  system,
  occurrences,
  dayTasks,
  backlogTasks,
  memoirs,
  onAddEvent,
  onEditEvent,
  onAddTask,
  onToggleTask,
  onDeleteTask,
  onCreateMemoir,
}) => {
  const [taskTitle, setTaskTitle] = useState('');
  const [taskPriority, setTaskPriority] = useState<1 | 2 | 3>(2);
  const [attachToDay, setAttachToDay] = useState(true);

  const [showMemoirForm, setShowMemoirForm] = useState(false);
  const [memoirTitle, setMemoirTitle] = useState('');
  const [memoirExcerpt, setMemoirExcerpt] = useState('');
  const [memoirMood, setMemoirMood] = useState(MOODS[0]);

  const isFa = system === 'jalali';

  async function handleTaskSubmit(e: React.FormEvent) {
    e.preventDefault();
    if (!taskTitle.trim()) return;
    await onAddTask(taskTitle, taskPriority, attachToDay);
    setTaskTitle('');
  }

  async function handleMemoirSubmit(e: React.FormEvent) {
    e.preventDefault();
    if (!memoirTitle.trim()) return;
    await onCreateMemoir(memoirTitle, memoirExcerpt, memoirMood);
    setMemoirTitle('');
    setMemoirExcerpt('');
    setShowMemoirForm(false);
  }

  return (
    <aside className="sidebar">
      <div className="sidebar-date-card">
        <div className="sidebar-date-primary">
          {formatHumanDate(selectedDay, system)}
        </div>
        <div className="sidebar-date-secondary">
          {formatHumanDate(
            selectedDay,
            system === 'jalali' ? 'gregorian' : 'jalali'
          )}
        </div>
      </div>

      {/* Events Section */}
      <section className="sidebar-section">
        <div className="section-head">
          <h3>{isFa ? 'رویدادهای این روز' : 'Events'}</h3>
          <button type="button" className="btn-xs" onClick={onAddEvent}>
            + {isFa ? 'افزودن' : 'Add'}
          </button>
        </div>

        {occurrences.length === 0 ? (
          <p className="empty-hint">
            {isFa ? 'رویدادی برای این روز ثبت نشده است.' : 'No events scheduled.'}
          </p>
        ) : (
          <div className="sidebar-list">
            {occurrences.map((occ) => (
              <div
                key={occ.occurrenceKey}
                className="sidebar-event"
                style={{ borderInlineStartColor: occ.event.color }}
                onClick={() => onEditEvent(occ.event)}
              >
                <div className="sidebar-event-title">
                  {occ.event.title}
                  {occ.event.recurrence && (
                    <span className="chip-subtle">↻</span>
                  )}
                </div>
                <div className="sidebar-event-meta">
                  {occ.event.allDay
                    ? isFa
                      ? 'تمام روز'
                      : 'All day'
                    : `${occ.event.startTime} – ${occ.event.endTime}`}
                  {occ.event.tags.length > 0 && ` • ${occ.event.tags.join(', ')}`}
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* Tasks Section */}
      <section className="sidebar-section">
        <div className="section-head">
          <h3>{isFa ? 'برنامه‌ریزی و تسک‌ها' : 'Planner Tasks'}</h3>
        </div>

        <form onSubmit={handleTaskSubmit} className="quick-task-form">
          <input
            type="text"
            className="input input-sm"
            value={taskTitle}
            onChange={(e) => setTaskTitle(e.target.value)}
            placeholder={isFa ? 'افزودن تسک جدید...' : 'Add a task...'}
          />
          <div className="quick-task-controls">
            <select
              className="select-sm"
              value={taskPriority}
              onChange={(e) => setTaskPriority(Number(e.target.value) as 1 | 2 | 3)}
            >
              <option value={3}>{isFa ? 'اولویت بالا' : 'High'}</option>
              <option value={2}>{isFa ? 'اولویت متوسط' : 'Medium'}</option>
              <option value={1}>{isFa ? 'اولویت پایین' : 'Low'}</option>
            </select>
            <label className="inline-check">
              <input
                type="checkbox"
                checked={attachToDay}
                onChange={(e) => setAttachToDay(e.target.checked)}
              />
              <span>{isFa ? 'برای همین روز' : 'For this day'}</span>
            </label>
            <button type="submit" className="btn-xs btn-primary">
              +
            </button>
          </div>
        </form>

        <div className="sidebar-list">
          {dayTasks.map((task) => (
            <div
              key={task.id}
              className={`task-row ${task.completed ? 'done' : ''}`}
            >
              <label className="task-label">
                <input
                  type="checkbox"
                  checked={task.completed}
                  onChange={() => onToggleTask(task.id)}
                />
                <span>{task.title}</span>
              </label>
              <div className="task-actions">
                <span className={`prio prio-${task.priority}`}>
                  P{task.priority}
                </span>
                <button
                  type="button"
                  className="icon-del"
                  onClick={() => onDeleteTask(task.id)}
                  title="حذف"
                >
                  ×
                </button>
              </div>
            </div>
          ))}
        </div>

        {backlogTasks.length > 0 && (
          <div className="backlog-box">
            <div className="backlog-title">
              {isFa ? 'صندوق تسک‌های بدون تاریخ' : 'Unscheduled Backlog'}
            </div>
            {backlogTasks.map((task) => (
              <div
                key={task.id}
                className={`task-row ${task.completed ? 'done' : ''}`}
              >
                <label className="task-label">
                  <input
                    type="checkbox"
                    checked={task.completed}
                    onChange={() => onToggleTask(task.id)}
                  />
                  <span>{task.title}</span>
                </label>
                <button
                  type="button"
                  className="icon-del"
                  onClick={() => onDeleteTask(task.id)}
                >
                  ×
                </button>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* MEMOIR Bridge Section */}
      <section className="sidebar-section memoir-section">
        <div className="section-head">
          <h3>✦ MEMOIR Bridge</h3>
          <button
            type="button"
            className="btn-xs"
            onClick={() => setShowMemoirForm((v) => !v)}
          >
            {showMemoirForm ? '×' : isFa ? '+ ثبت خاطره' : '+ Journal'}
          </button>
        </div>

        {showMemoirForm && (
          <form onSubmit={handleMemoirSubmit} className="memoir-form">
            <input
              type="text"
              className="input input-sm"
              value={memoirTitle}
              onChange={(e) => setMemoirTitle(e.target.value)}
              placeholder={isFa ? 'عنوان خاطره امروز...' : 'Memory title...'}
              required
            />
            <textarea
              className="input input-sm"
              rows={2}
              value={memoirExcerpt}
              onChange={(e) => setMemoirExcerpt(e.target.value)}
              placeholder={
                isFa
                  ? 'یادداشت کوتاه (با کلید bridge رمزنگاری می‌شود)...'
                  : 'Short reflection (encrypted with bridge key)...'
              }
            />
            <div className="quick-task-controls">
              <select
                className="select-sm"
                value={memoirMood}
                onChange={(e) => setMemoirMood(e.target.value)}
              >
                {MOODS.map((m) => (
                  <option key={m} value={m}>
                    {m}
                  </option>
                ))}
              </select>
              <button type="submit" className="btn-xs btn-primary">
                {isFa ? 'ذخیره امن' : 'Save Encrypted'}
              </button>
            </div>
          </form>
        )}

        {memoirs.length === 0 ? (
          <p className="empty-hint">
            {isFa
              ? 'خاطره‌ای برای این روز در پل MEMOIR ثبت نشده است.'
              : 'No Memoir reflection linked to this day yet.'}
          </p>
        ) : (
          <div className="sidebar-list">
            {memoirs.map((m) => (
              <div key={m.entryId} className="memoir-card">
                <div className="memoir-card-head">
                  <strong>{m.titlePreview}</strong>
                  {m.mood && <span className="chip-memoir">{m.mood}</span>}
                </div>
                {m.excerpt && <p className="memoir-excerpt">{m.excerpt}</p>}
              </div>
            ))}
          </div>
        )}
      </section>
    </aside>
  );
};
