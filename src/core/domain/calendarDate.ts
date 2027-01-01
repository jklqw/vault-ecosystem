import type { CalendarEvent, CalendarSystem, DayKey, EventOccurrence } from './types';

export interface DateParts {
  year: number;
  month: number; // 1..12
  day: number;   // 1..31
}

export interface CalendarCell {
  dayKey: DayKey;
  gregorian: DateParts;
  jalali: DateParts;
  weekday: number; // 0 (Sun) .. 6 (Sat)
  isCurrentMonth: boolean;
  isToday: boolean;
}

export const JALALI_MONTH_NAMES = [
  'فروردین',
  'اردیبهشت',
  'خرداد',
  'تیر',
  'مرداد',
  'شهریور',
  'مهر',
  'آبان',
  'آذر',
  'دی',
  'بهمن',
  'اسفند',
] as const;

export const GREGORIAN_MONTH_NAMES = [
  'January',
  'February',
  'March',
  'April',
  'May',
  'June',
  'July',
  'August',
  'September',
  'October',
  'November',
  'December',
] as const;

// Saturday -> Friday for Jalali
export const JALALI_WEEKDAYS_SHORT = ['ش', 'ی', 'د', 'س', 'چ', 'پ', 'ج'] as const;
export const JALALI_WEEKDAYS_FULL = [
  'یکشنبه',
  'دوشنبه',
  'سه‌شنبه',
  'چهارشنبه',
  'پنج‌شنبه',
  'جمعه',
  'شنبه',
] as const;

// Monday -> Sunday for Gregorian
export const GREGORIAN_WEEKDAYS_SHORT = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'] as const;
export const GREGORIAN_WEEKDAYS_FULL = [
  'Sunday',
  'Monday',
  'Tuesday',
  'Wednesday',
  'Thursday',
  'Friday',
  'Saturday',
] as const;

// Standard Kazimierz Borkowski / jalaali-js breaks table
const BREAKS = [
  -61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181, 1210, 1635, 2060, 2097,
  2192, 2262, 2324, 2394, 2456, 3178,
];

function div(a: number, b: number): number {
  return Math.trunc(a / b);
}

function mod(a: number, b: number): number {
  return a - div(a, b) * b;
}

function jalCal(jy: number): { leap: number; gy: number; march: number } {
  const bl = BREAKS.length;
  const gy = jy + 621;
  let leapJ = -14;
  let jp = BREAKS[0];
  let jump = 0;

  if (jy < jp || jy >= BREAKS[bl - 1]) {
    throw new Error(`Invalid Jalaali year ${jy}`);
  }

  for (let i = 1; i < bl; i += 1) {
    const jm = BREAKS[i];
    jump = jm - jp;
    if (jy < jm) break;
    leapJ = leapJ + div(jump, 33) * 8 + div(mod(jump, 33), 4);
    jp = jm;
  }

  let n = jy - jp;
  leapJ = leapJ + div(n, 33) * 8 + div(mod(n, 33) + 3, 4);
  if (mod(jump, 33) === 4 && jump - n === 4) {
    leapJ += 1;
  }

  const leapG = div(gy, 4) - div((div(gy, 100) + 1) * 3, 4) - 150;
  const march = 20 + leapJ - leapG;

  if (jump - n < 6) {
    n = n - jump + div(jump + 4, 33) * 33;
  }
  let leap = mod(mod(n + 1, 33) - 1, 4);
  if (leap === -1) leap = 4;

  return { leap, gy, march };
}

export function isJalaliLeapYear(jy: number): boolean {
  return jalCal(jy).leap === 0;
}

export function jalaliMonthLength(jy: number, jm: number): number {
  if (jm <= 6) return 31;
  if (jm <= 11) return 30;
  return isJalaliLeapYear(jy) ? 30 : 29;
}

export function gregorianMonthLength(gy: number, gm: number): number {
  return new Date(Date.UTC(gy, gm, 0)).getUTCDate();
}

function g2d(gy: number, gm: number, gd: number): number {
  let d =
    div((gy + div(gm - 8, 6) + 100100) * 1461, 4) +
    div(153 * mod(gm + 9, 12) + 2, 5) +
    gd -
    34840408;
  d = d - div(div(gy + 100100 + div(gm - 8, 6), 100) * 3, 4) + 752;
  return d;
}

function d2g(jdn: number): DateParts {
  let j = 4 * jdn + 139361631;
  j = j + div(div(4 * jdn + 183187720, 146097) * 3, 4) * 4 - 3908;
  const i = div(mod(j, 1461), 4) * 5 + 308;
  const day = div(mod(i, 153), 5) + 1;
  const month = mod(div(i, 153), 12) + 1;
  const year = div(j, 1461) - 100100 + div(8 - month, 6);
  return { year, month, day };
}

function j2d(jy: number, jm: number, jd: number): number {
  const r = jalCal(jy);
  return g2d(r.gy, 3, r.march) + (jm - 1) * 31 - div(jm, 7) * (jm - 7) + jd - 1;
}

function d2j(jdn: number): DateParts {
  const g = d2g(jdn);
  let jy = g.year - 621;
  const r = jalCal(jy);
  const jdn1f = g2d(g.year, 3, r.march);
  let k = jdn - jdn1f;

  if (k >= 0) {
    if (k <= 185) {
      return { year: jy, month: 1 + div(k, 31), day: mod(k, 31) + 1 };
    }
    k -= 186;
  } else {
    jy -= 1;
    k += 179;
    if (r.leap === 1) k += 1;
  }

  return { year: jy, month: 7 + div(k, 30), day: mod(k, 30) + 1 };
}

export function toJalali(gy: number, gm: number, gd: number): DateParts {
  return d2j(g2d(gy, gm, gd));
}

export function toGregorian(jy: number, jm: number, jd: number): DateParts {
  return d2g(j2d(jy, jm, jd));
}

export function formatDayKey(g: DateParts): DayKey {
  const y = String(g.year).padStart(4, '0');
  const m = String(g.month).padStart(2, '0');
  const d = String(g.day).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

export function parseDayKey(dayKey: DayKey): DateParts {
  const [y, m, d] = dayKey.split('-').map(Number);
  return { year: y, month: m, day: d };
}

export function getTodayDayKey(): DayKey {
  const now = new Date();
  return formatDayKey({
    year: now.getFullYear(),
    month: now.getMonth() + 1,
    day: now.getDate(),
  });
}

export function addDays(dayKey: DayKey, delta: number): DayKey {
  const { year, month, day } = parseDayKey(dayKey);
  const dt = new Date(Date.UTC(year, month - 1, day + delta));
  return formatDayKey({
    year: dt.getUTCFullYear(),
    month: dt.getUTCMonth() + 1,
    day: dt.getUTCDate(),
  });
}

export function getWeekday(dayKey: DayKey): number {
  const { year, month, day } = parseDayKey(dayKey);
  return new Date(Date.UTC(year, month - 1, day)).getUTCDay();
}

export function toPersianDigits(input: string | number): string {
  const map = ['۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'];
  return String(input).replace(/\d/g, (d) => map[Number(d)]);
}

export function formatHumanDate(dayKey: DayKey, system: CalendarSystem): string {
  const g = parseDayKey(dayKey);
  const wd = getWeekday(dayKey);
  if (system === 'jalali') {
    const j = toJalali(g.year, g.month, g.day);
    return `${JALALI_WEEKDAYS_FULL[wd]}، ${toPersianDigits(j.day)} ${JALALI_MONTH_NAMES[j.month - 1]} ${toPersianDigits(j.year)}`;
  }
  return `${GREGORIAN_WEEKDAYS_FULL[wd]}, ${GREGORIAN_MONTH_NAMES[g.month - 1]} ${g.day}, ${g.year}`;
}

export function formatMonthTitle(year: number, month: number, system: CalendarSystem): string {
  if (system === 'jalali') {
    return `${JALALI_MONTH_NAMES[month - 1]} ${toPersianDigits(year)}`;
  }
  return `${GREGORIAN_MONTH_NAMES[month - 1]} ${year}`;
}

export function getYearMonthForDay(dayKey: DayKey, system: CalendarSystem): { year: number; month: number } {
  const g = parseDayKey(dayKey);
  if (system === 'jalali') {
    const j = toJalali(g.year, g.month, g.day);
    return { year: j.year, month: j.month };
  }
  return { year: g.year, month: g.month };
}

export function shiftMonth(
  year: number,
  month: number,
  delta: number
): { year: number; month: number } {
  const zeroBased = year * 12 + (month - 1) + delta;
  const nextYear = Math.floor(zeroBased / 12);
  const nextMonth = ((zeroBased % 12) + 12) % 12 + 1;
  return { year: nextYear, month: nextMonth };
}

function makeCell(dayKey: DayKey, isCurrentMonth: boolean, todayKey: DayKey): CalendarCell {
  const gregorian = parseDayKey(dayKey);
  const jalali = toJalali(gregorian.year, gregorian.month, gregorian.day);
  return {
    dayKey,
    gregorian,
    jalali,
    weekday: getWeekday(dayKey),
    isCurrentMonth,
    isToday: dayKey === todayKey,
  };
}

export function buildMonthGrid(
  year: number,
  month: number,
  system: CalendarSystem
): CalendarCell[] {
  const todayKey = getTodayDayKey();

  const firstDayG =
    system === 'jalali' ? toGregorian(year, month, 1) : { year, month, day: 1 };
  const firstDayKey = formatDayKey(firstDayG);
  const firstWeekday = getWeekday(firstDayKey);

  // Jalali week starts on Saturday (6 -> offset 0, 0 -> 1, ..., 5 -> 6)
  // Gregorian week starts on Monday (1 -> offset 0, ..., 0 -> 6)
  const leadingBlank =
    system === 'jalali' ? (firstWeekday + 1) % 7 : (firstWeekday + 6) % 7;

  const daysInMonth =
    system === 'jalali'
      ? jalaliMonthLength(year, month)
      : gregorianMonthLength(year, month);

  const totalCells = leadingBlank + daysInMonth > 35 ? 42 : 35;
  const startKey = addDays(firstDayKey, -leadingBlank);

  const cells: CalendarCell[] = [];
  for (let i = 0; i < totalCells; i += 1) {
    const dk = addDays(startKey, i);
    const inMonth = i >= leadingBlank && i < leadingBlank + daysInMonth;
    cells.push(makeCell(dk, inMonth, todayKey));
  }
  return cells;
}

export function buildWeekGrid(anchorDayKey: DayKey, system: CalendarSystem): CalendarCell[] {
  const todayKey = getTodayDayKey();
  const wd = getWeekday(anchorDayKey);
  const offset = system === 'jalali' ? (wd + 1) % 7 : (wd + 6) % 7;
  const startKey = addDays(anchorDayKey, -offset);

  const cells: CalendarCell[] = [];
  for (let i = 0; i < 7; i += 1) {
    cells.push(makeCell(addDays(startKey, i), true, todayKey));
  }
  return cells;
}

/**
 * Expands non-deleted events (including recurring rules) across [rangeStart, rangeEnd] inclusive.
 */
export function expandEventsForRange(
  events: CalendarEvent[],
  rangeStart: DayKey,
  rangeEnd: DayKey
): EventOccurrence[] {
  const out: EventOccurrence[] = [];

  for (const ev of events) {
    if (ev.deletedAt) continue;

    if (!ev.recurrence) {
      if (ev.dayKey >= rangeStart && ev.dayKey <= rangeEnd) {
        out.push({
          occurrenceKey: `${ev.id}@${ev.dayKey}`,
          event: ev,
          dayKey: ev.dayKey,
          isRecurringInstance: false,
        });
      }
      continue;
    }

    const rule = ev.recurrence;
    const interval = Math.max(1, rule.interval || 1);
    const maxCount = rule.count ?? 500;
    const until = rule.until && rule.until < rangeEnd ? rule.until : rangeEnd;

    let current = ev.dayKey;
    let produced = 0;
    let guard = 0;

    while (current <= until && produced < maxCount && guard < 1500) {
      guard += 1;
      if (current >= rangeStart && current <= rangeEnd) {
        out.push({
          occurrenceKey: `${ev.id}@${current}`,
          event: ev,
          dayKey: current,
          isRecurringInstance: current !== ev.dayKey,
        });
      }
      produced += 1;

      if (rule.freq === 'DAILY') {
        current = addDays(current, interval);
      } else if (rule.freq === 'WEEKLY') {
        current = addDays(current, 7 * interval);
      } else if (rule.freq === 'MONTHLY') {
        const p = parseDayKey(current);
        const shifted = shiftMonth(p.year, p.month, interval);
        const maxD = gregorianMonthLength(shifted.year, shifted.month);
        current = formatDayKey({
          year: shifted.year,
          month: shifted.month,
          day: Math.min(p.day, maxD),
        });
      } else {
        const p = parseDayKey(current);
        const nextY = p.year + interval;
        const maxD = gregorianMonthLength(nextY, p.month);
        current = formatDayKey({
          year: nextY,
          month: p.month,
          day: Math.min(p.day, maxD),
        });
      }
    }
  }

  out.sort((a, b) => {
    if (a.dayKey !== b.dayKey) return a.dayKey.localeCompare(b.dayKey);
    if (a.event.allDay !== b.event.allDay) return a.event.allDay ? -1 : 1;
    return (a.event.startTime || '').localeCompare(b.event.startTime || '');
  });

  return out;
}
