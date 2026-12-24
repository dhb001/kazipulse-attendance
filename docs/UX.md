# UI and UX

KaziPulse is built for a shared site phone used quickly by workers and
operators, often in bright outdoor light and on low-end hardware.

## Visual language

- **Palette (`ui/theme/Theme.kt`, `Kp`)** — industrial site colours:
  - Ink `#15201C` (headers, dark cards), InkSoft/InkLine, Concrete `#F1EFE9`
    (screen background), ConcreteDeep, Card, Border.
  - HiVis `#D6F25A` (high-vis vest lime) for primary actions, active tabs,
    framing brackets and accents; HiVisDeep.
  - Flare `#FF5B2E` (safety orange) for errors/destructive accents, FlareSoft
    for destructive surfaces; FlareDeep.
  - Blueprint `#2D6CDF` + BlueprintSoft for informational accents.
  - Muted/MutedLight for secondary text; White.
- **Type:** Barlow (body/UI) and Barlow Condensed (numbers, headings) bundled
  in `res/font/` — no network fonts.
- Light and dark system bar icon appearance is set from `AppRoot`.
- UI copy is plain, sentence case, no hype, with explicit role names.

## Shell

`MainShell.kt` presents five tabs with a shared top header and bottom nav:

1. **Gate** — face scanner (default tab).
2. **People** — workers, sites assignment, enrollment.
3. **Payroll** — owner-only weekly pay report.
4. **Activity** — attendance log, filters, manual entry, voids.
5. **Settings** — account, sync, workspace/sites/scanner/payroll/team/privacy.

Header shows organisation name, current tab title, sync status pill (tap to
sync now) and avatar (tap to open Settings). A floating `MessageBar`
auto-dismisses after 4.5 s. Android back from any tab returns to Gate.

## Gate (scanning)

- Site selector appears when more than one site is active; the selected site
  is remembered across rotation.
- Camera card with framing brackets: brackets are **HiVis** when scanning and
  hide while an overlay is showing. Status chip shows site name and engine
  state (HiVis = ready, Flare = camera/engine error, muted = starting).
- Live hint line guides the user: align face, hold still, confirming,
  not recognised, two people look similar, no faces enrolled.
- A valid scan shows a full overlay with worker name, IN/OUT, time and site;
  success has an Undo action. Online scans (auto-sync on + validated internet)
  are stamped with server receipt time at sync; offline scans keep the phone's
  scan time. Blocked (open at another site), cooldown
  (20 s) and failure states have their own explanatory overlays. Success waits
  3 s, blocked 3.8 s, cooldown 2.6 s, then resumes.
- Camera flip button; lens fallback if the chosen lens is missing. Haptics
  follow workspace setting.
- Scanner stays responsive: analysis runs one frame at a time on the engine
  thread with `KEEP_ONLY_LATEST`, and frames failing the quality gate are
  skipped before inference.
- Permission screen explains camera use and offers a retry.

## Enrollment

- Opened from a person's profile. Requires consent confirmation before saving.
- Captures 3 samples. New samples are checked pairwise against existing samples
  (cosine ≥ 0.45) and show clear hints ("That look didn't match…") plus
  Restart samples. Progress row shows captured samples.
- On completion saves 1–3 vectors to local store and queues sync.

## People

- Search and list of workers showing employee ID, name, mobile number, trade,
  site assignments, active/archived state and enrollment status. Search matches
  employee ID, name, phone and trade.
- Worker editor: **Employee ID, full name and mobile number are required**
  (employee ID unique case-insensitively; mobile 7–15 digits). Trade, notes,
  site assignment, pay rates (owner only) and face enrollment are optional;
  the form labels optional fields explicitly. Active toggle is owner/admin
  only; operator can add/edit non-archive fields.
- Enroll / re-enroll face from the person card.

## Activity

- Today strip (IN/OUT counts, "to check" count).
- Filter chips: ALL, IN, OUT, MANUAL, ISSUES, VOIDED.
- Events grouped by day (newest first) with time, method, action chip, worker,
  site · operator, and status tags: NOT SAVED, VOIDING…, VOIDED, WAITING TO
  SYNC. Voided rows are struck through. Online scans show server receipt time
  after sync; offline scans and manual entries show the device-selected time.
- Event detail dialog: details; for unsynced/rejected events remove/retry; for
  synced events owner/admin can Void with optional reason; operator sees a
  read-only explanation.
- Manual entry (owner/admin): person, site, date, time (Africa/Nairobi),
  IN/OUT, note; warning card; saves locally and syncs.

## Payroll

- Owner only; other roles see an "Owner only" empty state.
- Week navigator: previous/next limited to current week, range label.
- Payroll disabled notice links to payroll settings.
- Totals card: total pay, base + overtime, people/days/hours/overtime, refresh.
- Row cards: avatar, trade · days · duration, total, overtime, base calc,
  overtime calc (marked `(auto)` when derived), and flags with readable labels
  (`running`, `missing_out`, `long_shift`, `duplicate_in`, `unmatched_out`).
- Private payroll sheet link card; notes on rules and generation time.
- Refreshing pulls the latest report from the server.

## Settings

- **Main:** account card (dark) with Lock / Switch / Sign out; sync status and
  Sync now; workspace public sheet Copy link / Open sheet; rows for Sites,
  Scanner, Payroll settings (owner), Team accounts (owner), Privacy & face
  data; this-phone details; Forget workspace with confirmation.
- **Sites:** active first; Add site owner/admin only; read-only banner for
  operator; edit name/address/active with closed tag.
- **Scanner:** sensitivity presets Easy 0.45 / Balanced 0.50 / Strict 0.58
  (labelled with benchmark caveat and no-liveness note), default camera,
  haptics, auto-sync; read-only for operator.
- **Payroll settings (owner):** enable switch, standard day stepper 60–720
  minutes with presets, overtime multiplier 1.0–3.0 with presets, live example
  calculation, private payroll sheet link, Save.
- **Team (owner):** user list, add/edit dialog with role cards (owner/admin/
  operator descriptions), username normalisation, PIN rules, active toggle,
  confirmation step for role changes, PIN changes and deactivation.

## Auth screens

- Splash; workspace setup (URL, setup code, company, owner name, username,
  PIN) and sign-in (URL, username, PIN) flows; lock screen with profile picker
  and PIN keypad/entry; session-expired state; friendly error mapping for
  network, 404, 401/403 and API errors.

## Efficiency notes

- Bundled model + flip-averaged batch-of-2 inference = one model run per
  accepted frame; no cloud inference.
- Release builds are minified/shrunk and limited to `arm64-v8a` +
  `armeabi-v7a` (36,266,481 bytes vs 76.5 MB unminified with x86 libs).
- WorkManager periodic sync only runs when network is available and respects
  auto-sync; debounced sync after local edits uses a 1.4 s delay.
