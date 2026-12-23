---
name: kazipulse-product
description: KaziPulse product rules and domain model for the face-only attendance app and Apps Script backend. Use when changing attendance logic, roles, privacy boundaries, worker enrollment, site assignment, manual entries, voids, or payroll behavior.
---

# KaziPulse product rules

Read `AGENTS.md` and `docs/SECURITY_PRIVACY.md` first. This skill is the
condensed domain contract.

## Roles (enforced on server and again in UI)

| Capability | Owner | Admin | Operator |
| --- | --- | --- | --- |
| Clock IN/OUT at gate | yes | yes | yes |
| View own workspace log | yes | yes | yes |
| Add/edit/enroll workers | yes | yes | yes |
| Archive/restore workers | yes | yes | no |
| Add/edit/close sites | yes | yes | no |
| Manual attendance entries | yes | yes | no |
| Void synced events | yes | yes | no |
| Undo own unsynced scan | yes | yes | yes |
| Workspace settings (threshold, camera, haptics, auto-sync) | yes | yes | no |
| Payroll settings / payroll screen | yes | no | no |
| Team accounts (`upsertUser`) | yes | no | no |
| See pay rates / payroll sheet URL | yes | no | no |

Backend authority lives in `backend/Auth.gs`, `backend/Sync.gs` and
`backend/Payroll.gs`. UI gating (`core/Models.kt` role extensions) is
convenience only. Never move a check to the client only.

## Attendance rules

- Each scan logs a `FACE` event at the selected active site. Type is derived
  from the worker's latest non-voided event (`store.getEvents()` ordered by
  `at DESC`): no open IN → IN; open IN at same site → OUT; open IN at another
  site → blocked (worker must close the earlier site first).
- Same worker can move between sites in one day after closing the previous
  session. 20-second per-worker cooldown (`COOLDOWN_MS`).
- Manual entries (owner/admin only) may be IN or OUT at any valid time within
  24 h in the future; stored in `events` with `method='MANUAL'`. Duplicate INs
  or unmatched OUTs are not rejected at entry; payroll flags them.
- Voids: unsynced un-rejected events are deleted locally; synced events are
  marked `voided`, `voidPending` and synced as `voids` to the server; owner or
  admin only; voids propagate to Master Events and the public sheet status.
- A worker's template can hold 1–5 normalized 192-float samples; enrollment UI
  captures 3 samples with pairwise cosine ≥ 0.45 and requires the consent
  checkbox on first enrollment (`consentAt`).

## Privacy boundaries (non-negotiable)

- Raw frames exist only in memory on the phone during analysis; never written
  to disk, logs or network.
- Only embeddings sync to the Master spreadsheet `FaceTemplates` tab.
- Public `Attendance` sheet columns: Date, Time, Worker, Trade, Site, Action,
  Method, Recorded by, Status, Event ID. No faces, pay, phone numbers, PINs or
  templates. It is shared view-only with anyone with the link.
- Payroll spreadsheet (Rates, Weekly Pay) and Master spreadsheet are never
  shared; `payrollSheetUrl` is returned only to owners.
- Release manifest: `usesCleartextTraffic=false`, `allowBackup=false`,
  `fullBackupContent=false`, backup/transfer rules exclude app data.

## Payroll

- Rules live only in `backend/PayrollCore.gs`; the app displays server reports.
- Week is Monday–Sunday, Africa/Nairobi (UTC+3, no DST).
- Pay = `dailyRate × daysWorked + overtimePay`; overtime is per-day minutes
  above `standardDailyMinutes`; effective overtime hourly rate is worker's
  explicit rate, otherwise `dailyRate / (standardDailyMinutes / 60) ×
  overtimeMultiplier`.
- Flags: `running`, `missing_out`, `long_shift` (>16h), `duplicate_in`,
  `unmatched_out`. See `docs/PAYROLL.md`.

## Offline behavior

- Scans and edits are stored in SQLite with `dirty`/`synced` flags and pushed
  by the next sync (debounced after edits, manual sync, 15-minute periodic
  WorkManager job).
- Auth unlock works offline with the cached salted PIN hash; without a cached
  server token the app requires one online sign-in. Auto-lock after 2 minutes
  in background clears sensitive workspace data from memory.
