import React, { useState } from 'react';
import type {
  CalendarEvent,
  CalendarSystem,
  DayKey,
  RecurrenceFrequency,
  RecurrenceRule,
} from '../../core/domain/types';
import type { CreateEventInput } from '../../core/vault/vaultController';

interface EventModalProps {
  system: CalendarSystem;
  initialDayKey: DayKey;
  editingEvent: CalendarEvent | null;
  onSave: (input: CreateEventInput, existingId?: string) => Promise<void>;
  onDelete?: (id: string) => Promise<void>;
  onClose: () => void;
}

const COLORS = ['#6366f1', '#10b981', '#f59e0b', '#ef4444', '#ec4899', '#06b6d4'];

export const EventModal: React.FC<EventModalProps> = ({
  system,
  initialDayKey,
  editingEvent,
  onSave,
  onDelete,
  onClose,
}) => {
  const isFa = system === 'jalali';

  const [title, setTitle] = useState(editingEvent?.title ?? '');
  const [description, setDescription] = useState(editingEvent?.description ?? '');
  const [dayKey, setDayKey] = useState<DayKey>(editingEvent?.dayKey ?? initialDayKey);
  const [allDay, setAllDay] = useState(editingEvent?.allDay ?? false);
  const [startTime, setStartTime] = useState(editingEvent?.startTime || '09:00');
  const [endTime, setEndTime] = useState(editingEvent?.endTime || '10:00');
  const [color, setColor] = useState(editingEvent?.color ?? COLORS[0]);
  const [tagsText, setTagsText] = useState(editingEvent?.tags.join(', ') ?? '');
  const [freq, setFreq] = useState<RecurrenceFrequency | 'NONE'>(
    editingEvent?.recurrence?.freq ?? 'NONE'
  );
  const [interval, setInterval] = useState(editingEvent?.recurrence?.interval ?? 1);
  const [until, setUntil] = useState(editingEvent?.recurrence?.until ?? '');

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    if (!title.trim()) return;

    const tags = tagsText
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);

    const recurrence: RecurrenceRule | undefined =
      freq === 'NONE'
        ? undefined
        : {
            freq,
            interval: Math.max(1, interval),
            until: until || undefined,
          };

    await onSave(
      {
        title,
        description,
        dayKey,
        allDay,
        startTime,
        endTime,
        color,
        tags,
        recurrence,
      },
      editingEvent?.id
    );
    onClose();
  }

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal" onClick={(e) => e.stopPropagation()}>
        <div className="modal-header">
          <h3>
            {editingEvent
              ? isFa
                ? 'ویرایش رویداد'
                : 'Edit Event'
              : isFa
                ? 'رویداد جدید'
                : 'New Event'}
          </h3>
          <button type="button" className="icon-del" onClick={onClose}>
            ×
          </button>
        </div>

        <form onSubmit={handleSubmit} className="modal-body">
          <label className="field">
            <span>{isFa ? 'عنوان رویداد' : 'Title'}</span>
            <input
              type="text"
              className="input"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              required
              autoFocus
            />
          </label>

          <div className="field-row">
            <label className="field">
              <span>{isFa ? 'تاریخ (ISO DayKey)' : 'Date'}</span>
              <input
                type="date"
                className="input"
                value={dayKey}
                onChange={(e) => setDayKey(e.target.value)}
                required
              />
            </label>

            <label className="inline-check align-bottom">
              <input
                type="checkbox"
                checked={allDay}
                onChange={(e) => setAllDay(e.target.checked)}
              />
              <span>{isFa ? 'تمام روز' : 'All day'}</span>
            </label>
          </div>

          {!allDay && (
            <div className="field-row">
              <label className="field">
                <span>{isFa ? 'شروع' : 'Start'}</span>
                <input
                  type="time"
                  className="input"
                  value={startTime}
                  onChange={(e) => setStartTime(e.target.value)}
                />
              </label>
              <label className="field">
                <span>{isFa ? 'پایان' : 'End'}</span>
                <input
                  type="time"
                  className="input"
                  value={endTime}
                  onChange={(e) => setEndTime(e.target.value)}
                />
              </label>
            </div>
          )}

          <div className="field">
            <span>{isFa ? 'رنگ' : 'Color'}</span>
            <div className="color-picker">
              {COLORS.map((c) => (
                <button
                  key={c}
                  type="button"
                  className={`color-swatch ${color === c ? 'active' : ''}`}
                  style={{ backgroundColor: c }}
                  onClick={() => setColor(c)}
                />
              ))}
            </div>
          </div>

          <div className="field-row">
            <label className="field">
              <span>{isFa ? 'تکرار' : 'Recurrence'}</span>
              <select
                className="input"
                value={freq}
                onChange={(e) =>
                  setFreq(e.target.value as RecurrenceFrequency | 'NONE')
                }
              >
                <option value="NONE">{isFa ? 'بدون تکرار' : 'None'}</option>
                <option value="DAILY">{isFa ? 'روزانه' : 'Daily'}</option>
                <option value="WEEKLY">{isFa ? 'هفتگی' : 'Weekly'}</option>
                <option value="MONTHLY">{isFa ? 'ماهانه' : 'Monthly'}</option>
                <option value="YEARLY">{isFa ? 'سالانه' : 'Yearly'}</option>
              </select>
            </label>

            {freq !== 'NONE' && (
              <>
                <label className="field">
                  <span>{isFa ? 'فاصله' : 'Every'}</span>
                  <input
                    type="number"
                    min={1}
                    max={30}
                    className="input"
                    value={interval}
                    onChange={(e) => setInterval(Number(e.target.value))}
                  />
                </label>
                <label className="field">
                  <span>{isFa ? 'تا تاریخ' : 'Until'}</span>
                  <input
                    type="date"
                    className="input"
                    value={until}
                    onChange={(e) => setUntil(e.target.value)}
                  />
                </label>
              </>
            )}
          </div>

          <label className="field">
            <span>{isFa ? 'برچسب‌ها (جدا با ویرگول)' : 'Tags (comma-separated)'}</span>
            <input
              type="text"
              className="input"
              value={tagsText}
              onChange={(e) => setTagsText(e.target.value)}
              placeholder="دانشگاه, پروژه, شخصی"
            />
          </label>

          <label className="field">
            <span>{isFa ? 'توضیحات (کاملاً رمزنگاری‌شده)' : 'Description (E2EE)'}</span>
            <textarea
              className="input"
              rows={3}
              value={description}
              onChange={(e) => setDescription(e.target.value)}
            />
          </label>

          <div className="modal-footer">
            {editingEvent && onDelete ? (
              <button
                type="button"
                className="btn btn-danger-ghost"
                onClick={async () => {
                  await onDelete(editingEvent.id);
                  onClose();
                }}
              >
                {isFa ? 'حذف (Tombstone)' : 'Delete'}
              </button>
            ) : (
              <span />
            )}

            <div className="modal-actions">
              <button type="button" className="btn btn-ghost" onClick={onClose}>
                {isFa ? 'انصراف' : 'Cancel'}
              </button>
              <button type="submit" className="btn btn-primary">
                {isFa ? 'ذخیره رمزنگاری‌شده' : 'Save Encrypted'}
              </button>
            </div>
          </div>
        </form>
      </div>
    </div>
  );
};
