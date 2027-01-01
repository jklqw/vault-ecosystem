import React from 'react';
import type { CalendarSystem, CalendarViewMode } from '../../core/domain/types';

interface HeaderBarProps {
  title: string;
  viewMode: CalendarViewMode;
  calendarSystem: CalendarSystem;
  theme: 'dark' | 'light';
  searchQuery: string;
  syncing: boolean;
  lastSyncedLabel: string;
  onPrev: () => void;
  onNext: () => void;
  onToday: () => void;
  onViewModeChange: (mode: CalendarViewMode) => void;
  onToggleSystem: () => void;
  onToggleTheme: () => void;
  onSearchChange: (q: string) => void;
  onSyncNow: () => void;
  onOpenInspector: () => void;
  onNewEvent: () => void;
  onLock: () => void;
}

export const HeaderBar: React.FC<HeaderBarProps> = ({
  title,
  viewMode,
  calendarSystem,
  theme,
  searchQuery,
  syncing,
  lastSyncedLabel,
  onPrev,
  onNext,
  onToday,
  onViewModeChange,
  onToggleSystem,
  onToggleTheme,
  onSearchChange,
  onSyncNow,
  onOpenInspector,
  onNewEvent,
  onLock,
}) => {
  const isFa = calendarSystem === 'jalali';

  return (
    <header className="topbar">
      <div className="topbar-group">
        <div className="brand">
          <span className="brand-dot" />
          <strong>Calendar Vault</strong>
        </div>

        <div className="nav-controls">
          <button type="button" className="btn btn-ghost" onClick={onPrev} title="قبلی">
            {isFa ? '→' : '←'}
          </button>
          <button type="button" className="btn btn-ghost" onClick={onToday}>
            {isFa ? 'امروز' : 'Today'}
          </button>
          <button type="button" className="btn btn-ghost" onClick={onNext} title="بعدی">
            {isFa ? '←' : '→'}
          </button>
        </div>

        <h2 className="month-title">{title}</h2>
      </div>

      <div className="topbar-group">
        <input
          type="search"
          className="search-input"
          value={searchQuery}
          onChange={(e) => onSearchChange(e.target.value)}
          placeholder={isFa ? 'جستجوی رمزگشایی‌شده...' : 'Search decrypted vault...'}
        />

        <div className="segmented">
          {(['month', 'week', 'agenda'] as CalendarViewMode[]).map((m) => (
            <button
              key={m}
              type="button"
              className={viewMode === m ? 'seg-btn active' : 'seg-btn'}
              onClick={() => onViewModeChange(m)}
            >
              {isFa
                ? m === 'month'
                  ? 'ماه'
                  : m === 'week'
                    ? 'هفته'
                    : 'فهرست'
                : m[0].toUpperCase() + m.slice(1)}
            </button>
          ))}
        </div>

        <button type="button" className="btn btn-ghost" onClick={onToggleSystem}>
          {isFa ? 'میلادی' : 'شمسی'}
        </button>

        <button
          type="button"
          className="btn btn-ghost"
          onClick={onToggleTheme}
          title="تغییر تم"
        >
          {theme === 'dark' ? '☀' : '☾'}
        </button>

        <button
          type="button"
          className="btn btn-ghost sync-btn"
          onClick={onSyncNow}
          disabled={syncing}
          title={lastSyncedLabel}
        >
          <span className={syncing ? 'sync-dot spinning' : 'sync-dot'} />
          {syncing
            ? isFa
              ? 'در حال سینک...'
              : 'Syncing...'
            : isFa
              ? 'سینک Drive'
              : 'Sync Drive'}
        </button>

        <button
          type="button"
          className="btn btn-ghost"
          onClick={onOpenInspector}
          title="بازرسی رمزنگاری و پشتیبان"
        >
          {isFa ? 'خزانه' : 'Vault'}
        </button>

        <button type="button" className="btn btn-primary" onClick={onNewEvent}>
          + {isFa ? 'رویداد جدید' : 'New Event'}
        </button>

        <button
          type="button"
          className="btn btn-danger-ghost"
          onClick={onLock}
          title="قفل کردن خزانه"
        >
          {isFa ? 'قفل' : 'Lock'}
        </button>
      </div>
    </header>
  );
};
