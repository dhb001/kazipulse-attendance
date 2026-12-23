---
name: kazipulse-design
description: KaziPulse visual and interaction system. Use when building or restyling Compose UI, adding screens/components, choosing colors/type, writing user-facing copy, or checking accessibility and edge-to-edge behavior.
---

# KaziPulse design system

The brand is industrial, high-visibility site operations: concrete background,
dark ink surfaces, HiVis lime for actions/focus, flare orange for warnings and
blueprint blue for informational accents. Copy is plain sentence case, short
and direct — no hype or exclamation marks.

## Tokens

Use `com.kazipulse.attendance.ui.theme.Kp` (`ui/theme/Theme.kt`):

- `Ink #15201C`, `InkSoft`, `InkLine` — dark cards/headers/overlays
- `Concrete #F1EFE9`, `ConcreteDeep`, `Card`, `Border` — light surfaces
- `HiVis #D6F25A`, `HiVisDeep` — primary action, active tabs, live indicators
- `Flare #FF5B2E`, `FlareDeep`, `FlareSoft` — errors, warnings, destructive
- `Blueprint #2D6CDF`, `BlueprintSoft` — informational accents
- `Muted`, `MutedLight`, `White`

Typography is Barlow / Barlow Condensed via `Barlow` and `BarlowCondensed`
composables/typography; headings are condensed uppercase or bold, body text is
Barlow regular/medium. Never add downloadable fonts — the app must work
offline.

## Components and shell

- Reuse `ui/Components.kt` primitives (`KpPrimaryButton`, `KpTopBar`,
  `KpDialog`, `KpBottomBar`, `MessageBar`, chips, cards, selection dialogs)
  before creating new ones.
- Five tabs: Gate (scanner), People, Payroll, Activity, Settings. Header shows
  org name, tab title, sync pill (tap = sync now) and avatar (tap = Settings).
- Gate is the hero screen: dark camera surface with rounded corners, HiVis
  framing brackets, one live hint line, large result overlay with worker name
  and IN/OUT, Undo button on success, sticky site selector when multiple sites
  are active.
- Edge-to-edge: use `statusBarsPadding`/`navigationBarsPadding`/
  `imePadding` on containers and spacedBy-insets, never hard-code status bar
  heights.
- Respect `KpSwitch`/toggle disabled states for read-only roles; hide or
  disable owner-only entries by role rather than showing dead controls.

## Motion and feedback

- Light, low-cost motion only (no heavy graphics loops) for low-end phones.
- Haptics respect the workspace `haptics` setting.
- Messages appear as floating MessageBar, auto-dismiss after ~4.5 s; sync pill
  reflects `SyncState` (OFFLINE/SYNCING/SYNCED/ERROR).
- Loading is shown with small inline indicators on cards/buttons, not blocking
  spinners over the scanner.

## Copy and accessibility

- Sentence case, plain English: "Add manual entry", "Void entry…", "Only the
  owner can see payroll."
- Never mention unverified claims in UI copy (no "99% accurate", no
  "anti-spoofing", no latency promises). Scanner settings may cite the
  measured LFW-subset result with the lab caveat already used in
  `ScannerSettingsScreen`.
- Keep touch targets ≥ 48dp, labels paired with controls, content descriptions
  for icons, and text contrast legible on Concrete and Ink.
