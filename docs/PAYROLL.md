# Payroll rules

All payroll logic lives in `backend/PayrollCore.gs` and is exercised directly
by `backend/tests/payroll.test.js` and `backend/tests/integration.test.js`.
The Android app never calculates pay; it only renders the report returned by
the `payroll` action.

## Calendar and time

- Timezone: **Africa/Nairobi (UTC+3, no DST)**.
- Week: **Monday–Sunday**. `weekStart` is an ISO date (`YYYY-MM-DD`) for a
  Monday; `weekEnd` is the following Sunday.
- Each attendance event belongs to the local day of its timestamp.
- A closed shift belongs to the local date of its **IN** event (night shifts
  past midnight stay on the day they started).

## Building shifts

1. Use all non-voided events for the week's workers, sorted by `at`, then
   `seq`, then row order.
2. Walk each worker's events in time order:
   - A lone `OUT` with no open `IN` adds flag `unmatched_out` and is ignored.
   - `IN` while a shift is already open adds flag `duplicate_in`; the existing
     open shift is kept.
   - `OUT` closes the open shift.
   - A still-open shift at calculation time:
     - if it started today (Nairobi): minutes = `max(0, round((now - inAt) / 60000))`
       and flag `running`;
     - if it started on an earlier day: minutes = 0 and flag `missing_out`.
       The day still counts as a paid day.
3. Completed shifts longer than **16 hours** add flag `long_shift`.
4. Per-day minutes are summed across shifts. Overtime for a day is
   `max(0, dayMinutes - standardDailyMinutes)`.

## Pay calculation

- `daysWorked` = number of distinct local dates with at least one shift (a
  `missing_out` day still counts; a `running` shift counts).
- Only workers with an active-record rate `dailyRate > 0` are included in
  `rows`. Active workers without a positive daily rate are counted in
  `excludedUnsalaried`. Workers with no paid days in the week are omitted.
- `basePay = round2(daysWorked × dailyRate)`.
- Overtime rate per hour:
  - explicit `overtimeRate` on the worker if set and non-negative
    (`overtimeRateDerived = false`), otherwise
  - derived: `dailyRate ÷ (standardDailyMinutes ÷ 60) × overtimeMultiplier`
    (`overtimeRateDerived = true`).
- `overtimePay = Math.round((overtimeMinutes ÷ 60) × overtimeRate)`.
- `totalPay = round2(basePay + overtimePay)`.
- `round2(x) = Math.round(x × 100) ÷ 100`.
- Rows are sorted by worker name (case-insensitive), then worker id.
- Flags per row are sorted alphabetically.

## Settings

Defaults (`Config.gs`):

| Setting | Default | Allowed/clamped |
| --- | --- | --- |
| `payrollEnabled` | `true` | boolean |
| `standardDailyMinutes` | `480` (8 h) | 60–720 |
| `overtimeMultiplier` | `1.5` | 1.0–3.0 |
| `weekStart` | `monday` | fixed `monday` |

Owner-only edits go through the app's Payroll settings screen → sync
`payrollSettings` → Sheets `Settings` tab.

## Report shape

```json
{
  "weekStart": "2026-12-21",
  "weekEnd": "2026-12-27",
  "currency": "KES",
  "settings": { "payrollEnabled": true, "standardDailyMinutes": 480, "overtimeMultiplier": 1.5, "weekStart": "monday" },
  "generatedAt": "2026-12-24T00:00:00.000Z",
  "rows": [
    {
      "workerId": "wrk_…", "name": "Alice Wanjiku", "trade": "Plumber",
      "daysWorked": 2, "minutes": 540, "overtimeMinutes": 60,
      "basePay": 2000, "overtimePay": 375, "totalPay": 2375,
      "dailyRate": 1000, "overtimeRate": 300, "overtimeRateDerived": true,
      "flags": ["running"]
    }
  ],
  "totals": { "workers": 1, "daysWorked": 2, "minutes": 540, "overtimeMinutes": 60, "basePay": 2000, "overtimePay": 375, "totalPay": 2375 },
  "excludedUnsalaried": 0
}
```

## Private Payroll spreadsheet

Owner-only `payroll` action writes two tabs in the private Payroll file:

- **Rates** — all workers with `dailyRate > 0`: Worker ID, Worker, Trade,
  Daily Rate, Overtime Rate (per hour), Overtime Source (Derived/Custom),
  Standard Daily Hours, Currency, Active.
- **Weekly Pay** — upserts the block for `weekStart` (keeping other weeks),
  sorted by week descending then worker name: Week Start, Week End, Worker ID,
  Worker, Trade, Days Worked, Hours, Overtime Hours, Daily Rate, Overtime Rate,
  Base Pay, Overtime Pay, Total Pay, Flags.

This spreadsheet is never shared. The public Attendance sheet never contains
rates, pay or phone numbers.
