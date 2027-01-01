import React, { useCallback, useEffect, useMemo, useState } from 'react';
import type { MemoirDaySummary } from './adapters/contracts';
import { vault } from './bootstrap';
import {
  addDays,
  buildMonthGrid,
  buildWeekGrid,
  expandEventsForRange,
  formatMonthTitle,
  getTodayDayKey,
  getYearMonthForDay,
  shiftMonth,
} from './core/domain/calendarDate';
import type {
  CalendarEvent,
  CalendarSystem,
  CalendarViewMode,
  DayKey,
  EventOccurrence,
  PlannerTask,
  SyncReport,
} from './core/domain/types';
import type { CreateEventInput, VaultStatus } from './core/vault/vaultController';
import { AgendaView } from './ui/components/AgendaView';
import { DaySidebar } from './ui/components/DaySidebar';
import { EventModal } from './ui/components/EventModal';
import { HeaderBar } from './ui/components/HeaderBar';
import { MonthGrid } from './ui/components/MonthGrid';
import { UnlockScreen } from './ui/components/UnlockScreen';
import { VaultInspectorModal } from './ui/components/VaultInspectorModal';
import { WeekGrid } from './ui/components/WeekGrid';

export const App: React.FC = () => {
  const [status, setStatus] = useState<VaultStatus>('locked');
  const [booting, setBooting] = useState(true);

  const [calendarSystem, setCalendarSystem] = useState<CalendarSystem>('jalali');
  const [viewMode, setViewMode] = useState<CalendarViewMode>('month');
  const [theme, setTheme] = useState<'dark' | 'light'>('dark');

  const todayKey = useMemo(() => getTodayDayKey(), []);
  const [selectedDay, setSelectedDay] = useState<DayKey>(todayKey);
  const [cursor, setCursor] = useState(() => getYearMonthForDay(todayKey, 'jalali'));

  const [events, setEvents] = useState<CalendarEvent[]>([]);
  const [tasks, setTasks] = useState<PlannerTask[]>([]);
  const [memoirs, setMemoirs] = useState<MemoirDaySummary[]>([]);
  const [searchQuery, setSearchQuery] = useState('');

  const [syncing, setSyncing] = useState(false);
  const [lastSync, setLastSync] = useState<SyncReport | null>(null);
  const [toast, setToast] = useState<string | null>(null);

  const [eventModalOpen, setEventModalOpen] = useState(false);
  const [editingEvent, setEditingEvent] = useState<CalendarEvent | null>(null);
  const [inspectorOpen, setInspectorOpen] = useState(false);

  // Sync HTML dir & theme attributes
  useEffect(() => {
    document.documentElement.dir = calendarSystem === 'jalali' ? 'rtl' : 'ltr';
    document.documentElement.lang = calendarSystem === 'jalali' ? 'fa' : 'en';
  }, [calendarSystem]);

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
  }, [theme]);

  const showToast = useCallback((msg: string) => {
    setToast(msg);
    window.setTimeout(() => {
      setToast((prev) => (prev === msg ? null : prev));
    }, 3200);
  }, []);

  useEffect(() => {
    vault.getStatus().then((s) => {
      setStatus(s);
      setBooting(false);
    });
  }, []);

  const cells = useMemo(() => {
    if (viewMode === 'week') {
      return buildWeekGrid(selectedDay, calendarSystem);
    }
    return buildMonthGrid(cursor.year, cursor.month, calendarSystem);
  }, [viewMode, selectedDay, cursor, calendarSystem]);

  const rangeStart = cells[0]?.dayKey ?? addDays(selectedDay, -30);
  const rangeEnd = cells[cells.length - 1]?.dayKey ?? addDays(selectedDay, 30);

  const refreshData = useCallback(async () => {
    if (status !== 'unlocked') return;
    setEvents(vault.getEvents());
    setTasks(vault.getTasks());
    const [meta, mems] = await Promise.all([
      vault.getVaultMetadata(),
      vault.getMemoirSummaries(rangeStart, rangeEnd),
    ]);
    setLastSync(meta.lastSync);
    setMemoirs(mems);
  }, [status, rangeStart, rangeEnd]);

  useEffect(() => {
    void refreshData();
  }, [refreshData]);

  // Client-side zero-knowledge search across decrypted records
  const normalizedQuery = searchQuery.trim().toLowerCase();

  const filteredEvents = useMemo(() => {
    if (!normalizedQuery) return events;
    return events.filter(
      (ev) =>
        ev.title.toLowerCase().includes(normalizedQuery) ||
        ev.description.toLowerCase().includes(normalizedQuery) ||
        ev.tags.some((t) => t.toLowerCase().includes(normalizedQuery))
    );
  }, [events, normalizedQuery]);

  const filteredTasks = useMemo(() => {
    if (!normalizedQuery) return tasks;
    return tasks.filter(
      (t) =>
        t.title.toLowerCase().includes(normalizedQuery) ||
        t.notes.toLowerCase().includes(normalizedQuery)
    );
  }, [tasks, normalizedQuery]);

  const expandedOccurrences = useMemo(
    () => expandEventsForRange(filteredEvents, rangeStart, rangeEnd),
    [filteredEvents, rangeStart, rangeEnd]
  );

  const occurrencesByDay = useMemo(() => {
    const map = new Map<DayKey, EventOccurrence[]>();
    for (const occ of expandedOccurrences) {
      const list = map.get(occ.dayKey) ?? [];
      list.push(occ);
      map.set(occ.dayKey, list);
    }
    return map;
  }, [expandedOccurrences]);

  const tasksByDay = useMemo(() => {
    const map = new Map<DayKey, PlannerTask[]>();
    for (const t of filteredTasks) {
      if (!t.dayKey) continue;
      const list = map.get(t.dayKey) ?? [];
      list.push(t);
      map.set(t.dayKey, list);
    }
    return map;
  }, [filteredTasks]);

  const memoirsByDay = useMemo(() => {
    const map = new Map<DayKey, MemoirDaySummary[]>();
    for (const m of memoirs) {
      const list = map.get(m.dayKey) ?? [];
      list.push(m);
      map.set(m.dayKey, list);
    }
    return map;
  }, [memoirs]);

  const backlogTasks = useMemo(
    () => filteredTasks.filter((t) => t.dayKey === null),
    [filteredTasks]
  );

  function handleToggleCalendarSystem() {
    const next: CalendarSystem = calendarSystem === 'jalali' ? 'gregorian' : 'jalali';
    setCalendarSystem(next);
    setCursor(getYearMonthForDay(selectedDay, next));
  }

  function handlePrev() {
    if (viewMode === 'week') {
      const nextDay = addDays(selectedDay, -7);
      setSelectedDay(nextDay);
      setCursor(getYearMonthForDay(nextDay, calendarSystem));
    } else {
      setCursor((c) => shiftMonth(c.year, c.month, -1));
    }
  }

  function handleNext() {
    if (viewMode === 'week') {
      const nextDay = addDays(selectedDay, 7);
      setSelectedDay(nextDay);
      setCursor(getYearMonthForDay(nextDay, calendarSystem));
    } else {
      setCursor((c) => shiftMonth(c.year, c.month, 1));
    }
  }

  function handleToday() {
    const tk = getTodayDayKey();
    setSelectedDay(tk);
    setCursor(getYearMonthForDay(tk, calendarSystem));
  }

  async function handleSyncNow() {
    setSyncing(true);
    try {
      const report = await vault.syncWithDrive();
      setLastSync(report);
      await refreshData();
      showToast(
        calendarSystem === 'jalali'
          ? `سینک انجام شد (ارسال: ${report.pushed}، دریافت: ${report.pulled})`
          : `Synced (pushed: ${report.pushed}, pulled: ${report.pulled})`
      );
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Sync failed');
    } finally {
      setSyncing(false);
    }
  }

  async function handleSaveEvent(input: CreateEventInput, existingId?: string) {
    if (existingId) {
      await vault.updateEvent(existingId, input);
    } else {
      await vault.createEvent(input);
    }
    await refreshData();
  }

  async function handleDeleteRecord(id: string) {
    await vault.deleteRecord(id);
    await refreshData();
  }

  async function handleAddTask(
    title: string,
    priority: 1 | 2 | 3,
    attachToDay: boolean
  ) {
    await vault.createTask({
      title,
      priority,
      dayKey: attachToDay ? selectedDay : null,
    });
    await refreshData();
  }

  async function handleToggleTask(taskId: string) {
    await vault.toggleTask(taskId);
    await refreshData();
  }

  async function handleCreateMemoir(title: string, excerpt: string, mood: string) {
    await vault.createMemoirEntryForDay({
      dayKey: selectedDay,
      title,
      excerpt,
      mood,
    });
    await refreshData();
    showToast(
      calendarSystem === 'jalali'
        ? 'خاطره با کلید پل MEMOIR رمزنگاری و ذخیره شد.'
        : 'Encrypted Memoir reflection saved.'
    );
  }

  if (booting) {
    return <div className="unlock-page">Loading Vault...</div>;
  }

  if (status !== 'unlocked') {
    return (
      <UnlockScreen
        status={status}
        onInitialize={async (pass) => {
          await vault.initializeVault(pass);
          setStatus('unlocked');
        }}
        onUnlock={async (pass) => {
          await vault.unlock(pass);
          setStatus('unlocked');
        }}
        onImportBackup={async (json, pass) => {
          const count = await vault.importEncryptedBackup(json, pass);
          setStatus('unlocked');
          showToast(`پشتیبان با ${count} بسته رمزنگاری‌شده بازیابی شد.`);
        }}
        onWipeLocal={async () => {
          await vault.wipeLocalVault();
          setStatus('uninitialized');
        }}
      />
    );
  }

  const headerTitle = formatMonthTitle(cursor.year, cursor.month, calendarSystem);
  const lastSyncedLabel = lastSync
    ? `Last sync: ${new Date(lastSync.syncedAt).toLocaleTimeString()}`
    : 'Not synced yet';

  return (
    <div className="app-shell">
      <HeaderBar
        title={headerTitle}
        viewMode={viewMode}
        calendarSystem={calendarSystem}
        theme={theme}
        searchQuery={searchQuery}
        syncing={syncing}
        lastSyncedLabel={lastSyncedLabel}
        onPrev={handlePrev}
        onNext={handleNext}
        onToday={handleToday}
        onViewModeChange={setViewMode}
        onToggleSystem={handleToggleCalendarSystem}
        onToggleTheme={() => setTheme((t) => (t === 'dark' ? 'light' : 'dark'))}
        onSearchChange={setSearchQuery}
        onSyncNow={handleSyncNow}
        onOpenInspector={() => setInspectorOpen(true)}
        onNewEvent={() => {
          setEditingEvent(null);
          setEventModalOpen(true);
        }}
        onLock={() => {
          vault.lock();
          setStatus('locked');
        }}
      />

      <main className="workspace">
        <div className="calendar-stage">
          {viewMode === 'month' && (
            <MonthGrid
              cells={cells}
              system={calendarSystem}
              selectedDay={selectedDay}
              occurrencesByDay={occurrencesByDay}
              tasksByDay={tasksByDay}
              memoirsByDay={memoirsByDay}
              onSelectDay={setSelectedDay}
              onEditEvent={(ev) => {
                setEditingEvent(ev);
                setEventModalOpen(true);
              }}
            />
          )}

          {viewMode === 'week' && (
            <WeekGrid
              cells={cells}
              system={calendarSystem}
              selectedDay={selectedDay}
              occurrencesByDay={occurrencesByDay}
              tasksByDay={tasksByDay}
              memoirsByDay={memoirsByDay}
              onSelectDay={setSelectedDay}
              onEditEvent={(ev) => {
                setEditingEvent(ev);
                setEventModalOpen(true);
              }}
              onToggleTask={handleToggleTask}
            />
          )}

          {viewMode === 'agenda' && (
            <AgendaView
              system={calendarSystem}
              occurrences={expandedOccurrences}
              tasks={filteredTasks}
              onSelectDay={(dk) => {
                setSelectedDay(dk);
              }}
              onEditEvent={(ev) => {
                setEditingEvent(ev);
                setEventModalOpen(true);
              }}
              onToggleTask={handleToggleTask}
            />
          )}
        </div>

        <DaySidebar
          selectedDay={selectedDay}
          system={calendarSystem}
          occurrences={occurrencesByDay.get(selectedDay) ?? []}
          dayTasks={tasksByDay.get(selectedDay) ?? []}
          backlogTasks={backlogTasks}
          memoirs={memoirsByDay.get(selectedDay) ?? []}
          onAddEvent={() => {
            setEditingEvent(null);
            setEventModalOpen(true);
          }}
          onEditEvent={(ev) => {
            setEditingEvent(ev);
            setEventModalOpen(true);
          }}
          onAddTask={handleAddTask}
          onToggleTask={handleToggleTask}
          onDeleteTask={handleDeleteRecord}
          onCreateMemoir={handleCreateMemoir}
        />
      </main>

      {eventModalOpen && (
        <EventModal
          system={calendarSystem}
          initialDayKey={selectedDay}
          editingEvent={editingEvent}
          onSave={handleSaveEvent}
          onDelete={handleDeleteRecord}
          onClose={() => setEventModalOpen(false)}
        />
      )}

      {inspectorOpen && (
        <VaultInspectorModal
          vault={vault}
          onSyncNow={handleSyncNow}
          onClose={() => setInspectorOpen(false)}
        />
      )}

      {toast && <div className="toast">{toast}</div>}
    </div>
  );
};
