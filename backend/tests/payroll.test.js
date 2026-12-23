'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

// Load the real Apps Script source files (Config + PayrollCore) into one VM context.
const ctx = vm.createContext({ console });
vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'Config.gs'), 'utf8'), ctx);
vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'PayrollCore.gs'), 'utf8'), ctx);
const computePayroll_ = ctx.computePayroll_;
const payrollWeekRange_ = ctx.payrollWeekRange_;
const payrollCurrentWeekStart_ = ctx.payrollCurrentWeekStart_;
const payrollLocalDate_ = ctx.payrollLocalDate_;

const NBO_OFFSET = 180 * 60000;
function nbo(iso) { // '2026-01-05T08:00' Nairobi local -> epoch ms
  return Date.parse(iso + ':00+03:00');
}
const SETTINGS = { payrollEnabled: true, standardDailyMinutes: 480, overtimeMultiplier: 1.5, weekStart: 'monday' };
const WEEK = '2026-01-05'; // Monday
const NOW = nbo('2026-01-11T18:00'); // Sunday of that week

function run(workers, events, overrides = {}) {
  // Round-trip through JSON so VM-realm objects compare cleanly with Node literals.
  return JSON.parse(JSON.stringify(computePayroll_({
    weekStart: WEEK,
    nowMs: overrides.nowMs || NOW,
    offsetMinutes: 180,
    currency: 'KES',
    settings: { ...SETTINGS, ...(overrides.settings || {}) },
    workers,
    events
  })));
}

const ALICE = { id: 'wrk_alice1', name: 'Alice Wanjiku', trade: 'Plumber', dailyRate: 1000, overtimeRate: null, active: true };
const BRIAN = { id: 'wrk_brian1', name: 'Brian Otieno', trade: 'Electrician', dailyRate: 1500, overtimeRate: 300, active: true };
const UNPAID = { id: 'wrk_casual', name: 'Casual Help', trade: 'General', dailyRate: null, overtimeRate: null, active: true };

function ev(id, workerId, type, iso, extra = {}) {
  return { id, workerId, type, at: nbo(iso), voided: false, ...extra };
}

test('date helpers use Africa/Nairobi and Monday week boundaries', () => {
  assert.equal(payrollLocalDate_(nbo('2026-01-05T01:30'), 180), '2026-01-05');
  assert.equal(payrollLocalDate_(Date.parse('2026-01-04T21:30:00Z'), 180), '2026-01-05');
  assert.deepEqual({ ...payrollWeekRange_('2026-01-05') }, { weekStart: '2026-01-05', weekEnd: '2026-01-11' });
  assert.equal(payrollCurrentWeekStart_(nbo('2026-01-11T23:00'), 180), '2026-01-05');
  assert.equal(payrollCurrentWeekStart_(nbo('2026-01-12T00:01'), 180), '2026-01-12');
  assert.throws(() => payrollWeekRange_('2026-01-06'), /Monday/);
  assert.throws(() => payrollWeekRange_('not-a-date'), /date/);
});

test('basic day: base pay, exact 8h has no overtime', () => {
  const r = run([ALICE], [ev('e1', ALICE.id, 'IN', '2026-01-05T08:00'), ev('e2', ALICE.id, 'OUT', '2026-01-05T16:00')]);
  assert.equal(r.rows.length, 1);
  const row = r.rows[0];
  assert.equal(row.daysWorked, 1);
  assert.equal(row.minutes, 480);
  assert.equal(row.overtimeMinutes, 0);
  assert.equal(row.basePay, 1000);
  assert.equal(row.overtimePay, 0);
  assert.equal(row.totalPay, 1000);
  assert.equal(row.overtimeRate, 187.5); // 1000 / 8 * 1.5
  assert.equal(row.overtimeRateDerived, true);
  assert.deepEqual(row.flags, []);
  assert.equal(r.totals.totalPay, 1000);
  assert.equal(r.currency, 'KES');
});

test('overtime uses derived hourly rate and daily threshold; rounds overtime pay', () => {
  // 09:00-19:30 = 630 min => 150 min OT. 150/60 * 187.5 = 468.75 => 469
  const r = run([ALICE], [ev('e1', ALICE.id, 'IN', '2026-01-05T09:00'), ev('e2', ALICE.id, 'OUT', '2026-01-05T19:30')]);
  const row = r.rows[0];
  assert.equal(row.minutes, 630);
  assert.equal(row.overtimeMinutes, 150);
  assert.equal(row.basePay, 1000);
  assert.equal(row.overtimePay, 469);
  assert.equal(row.totalPay, 1469);
});

test('explicit overtime rate wins, including explicit zero', () => {
  const r = run([BRIAN], [ev('e1', BRIAN.id, 'IN', '2026-01-05T08:00'), ev('e2', BRIAN.id, 'OUT', '2026-01-05T18:00')]);
  const row = r.rows[0];
  assert.equal(row.overtimeMinutes, 120);
  assert.equal(row.overtimePay, 600); // 2h * 300
  assert.equal(row.overtimeRate, 300);
  assert.equal(row.overtimeRateDerived, false);

  const zero = { ...BRIAN, overtimeRate: 0 };
  const r0 = run([zero], [ev('e1', zero.id, 'IN', '2026-01-05T08:00'), ev('e2', zero.id, 'OUT', '2026-01-05T18:00')]);
  assert.equal(r0.rows[0].overtimePay, 0);
  assert.equal(r0.rows[0].overtimeRateDerived, false);
});

test('minutes beyond 8h on one day do not offset a short day', () => {
  const events = [
    ev('a1', ALICE.id, 'IN', '2026-01-05T08:00'), ev('a2', ALICE.id, 'OUT', '2026-01-05T18:00'), // 600 min => 120 OT
    ev('b1', ALICE.id, 'IN', '2026-01-06T08:00'), ev('b2', ALICE.id, 'OUT', '2026-01-06T12:00')  // 240 min => 0 OT
  ];
  const r = run([ALICE], events);
  assert.equal(r.rows[0].daysWorked, 2);
  assert.equal(r.rows[0].minutes, 840);
  assert.equal(r.rows[0].overtimeMinutes, 120);
  assert.equal(r.rows[0].basePay, 2000);
  assert.equal(r.rows[0].overtimePay, 375);
  assert.equal(r.rows[0].totalPay, 2375);
});

test('voided events are ignored and can split a pair', () => {
  // Voided duplicate IN is ignored; real IN/OUT pair yields 8h.
  const events = [
    ev('dup', ALICE.id, 'IN', '2026-01-05T07:00', { voided: true }),
    ev('in', ALICE.id, 'IN', '2026-01-05T08:00'),
    ev('out', ALICE.id, 'OUT', '2026-01-05T16:00'),
    ev('ghost-in', ALICE.id, 'IN', '2026-01-06T08:00', { voided: true }),
    ev('ghost-in-void', ALICE.id, 'IN', '2026-01-06T08:00', { voided: true })
  ];
  const r = run([ALICE], events);
  assert.equal(r.rows[0].daysWorked, 1);
  assert.equal(r.rows[0].minutes, 480);
  assert.equal(r.rows[0].totalPay, 1000);
});

test('pairs events across midnight and assigns the session to the IN date', () => {
  // IN Mon 22:00, OUT Tue 06:00 = 480 min assigned to Monday.
  const r = run([ALICE], [ev('in', ALICE.id, 'IN', '2026-01-05T22:00'), ev('out', ALICE.id, 'OUT', '2026-01-06T06:00')]);
  assert.equal(r.rows[0].daysWorked, 1);
  assert.equal(r.rows[0].minutes, 480);
  assert.equal(r.rows[0].overtimeMinutes, 0);
  assert.equal(r.rows[0].totalPay, 1000);
});

test('out-of-order input events are sorted before pairing', () => {
  const events = [
    ev('out', ALICE.id, 'OUT', '2026-01-05T16:00'),
    ev('in', ALICE.id, 'IN', '2026-01-05T08:00')
  ];
  const r = run([ALICE], events);
  assert.equal(r.rows[0].minutes, 480);
  assert.equal(r.rows[0].daysWorked, 1);
});

test('unmatched OUT and duplicate IN are flagged and ignored', () => {
  const events = [
    ev('stray-out', ALICE.id, 'OUT', '2026-01-05T07:00'),
    ev('in1', ALICE.id, 'IN', '2026-01-05T08:00'),
    ev('in2', ALICE.id, 'IN', '2026-01-05T09:00'),
    ev('out', ALICE.id, 'OUT', '2026-01-05T16:00'),
    ev('in3', ALICE.id, 'IN', '2026-01-06T08:00')
  ];
  const r = run([ALICE], events);
  const row = r.rows[0];
  assert.equal(row.daysWorked, 2); // Monday closed + Tuesday open (missing out)
  assert.equal(row.overtimeMinutes, 0);
  assert.deepEqual(row.flags, ['duplicate_in', 'missing_out', 'unmatched_out']);
  assert.equal(row.totalPay, 2000);
});

test('open session today runs to now and is flagged running', () => {
  // Wednesday 08:00 -> now Wednesday 17:30 = 570 min => 90 OT => 90/60*187.5=281.25 => 281
  const events = [
    ev('in', ALICE.id, 'IN', '2026-01-07T08:00'),
    ev('out', ALICE.id, 'OUT', '2026-01-07T08:00') // placeholder replaced below
  ];
  events.pop();
  const now = nbo('2026-01-07T17:30');
  const r = run([ALICE], events, { nowMs: now });
  const row = r.rows[0];
  assert.equal(row.minutes, 570);
  assert.equal(row.overtimeMinutes, 90);
  assert.equal(row.basePay, 1000);
  assert.equal(row.overtimePay, 281);
  assert.deepEqual(row.flags, ['running']);
});

test('open session from an earlier day counts base day only and flags missing_out', () => {
  const events = [ev('in', ALICE.id, 'IN', '2026-01-06T08:00')]; // Tuesday, now Sunday
  const r = run([ALICE], events);
  assert.equal(r.rows[0].daysWorked, 1);
  assert.equal(r.rows[0].minutes, 0);
  assert.equal(r.rows[0].overtimeMinutes, 0);
  assert.equal(r.rows[0].totalPay, 1000);
  assert.deepEqual(r.rows[0].flags, ['missing_out']);
});

test('open session from yesterday when viewing yesterday is missing_out, not running', () => {
  const events = [ev('in', ALICE.id, 'IN', '2026-01-06T08:00')];
  const r = run([ALICE], events, { nowMs: nbo('2026-01-07T10:00') });
  assert.equal(r.rows[0].minutes, 0);
  assert.deepEqual(r.rows[0].flags, ['missing_out']);
});

test('closed shift longer than 16h is flagged long_shift', () => {
  const events = [ev('in', BRIAN.id, 'IN', '2026-01-05T06:00'), ev('out', BRIAN.id, 'OUT', '2026-01-05T22:30')]; // 990 min
  const r = run([BRIAN], events);
  assert.ok(r.rows[0].flags.includes('long_shift'));
  assert.equal(r.rows[0].minutes, 990);
  assert.equal(r.rows[0].overtimeMinutes, 510);
  assert.equal(r.rows[0].overtimePay, Math.round((510 / 60) * 300)); // 2550
});

test('worker at multiple sites in one day gets daily base once and pooled daily minutes', () => {
  const events = [
    ev('in1', ALICE.id, 'IN', '2026-01-05T07:00', { siteId: 'site_a' }), ev('out1', ALICE.id, 'OUT', '2026-01-05T11:00', { siteId: 'site_a' }),
    ev('in2', ALICE.id, 'IN', '2026-01-05T12:00', { siteId: 'site_b' }), ev('out2', ALICE.id, 'OUT', '2026-01-05T18:00', { siteId: 'site_b' })
  ];
  const r = run([ALICE], events);
  assert.equal(r.rows[0].daysWorked, 1);
  assert.equal(r.rows[0].minutes, 600);
  assert.equal(r.rows[0].overtimeMinutes, 120);
  assert.equal(r.rows[0].totalPay, 1375);
});

test('sessions from previous week are excluded from this week', () => {
  const events = [
    ev('old-in', ALICE.id, 'IN', '2026-01-02T08:00'), ev('old-out', ALICE.id, 'OUT', '2026-01-02T17:00'),
    ev('new-in', ALICE.id, 'IN', '2026-01-05T08:00'), ev('new-out', ALICE.id, 'OUT', '2026-01-05T16:00')
  ];
  const r = run([ALICE], events);
  assert.equal(r.rows[0].daysWorked, 1);
  assert.equal(r.rows[0].totalPay, 1000);
});

test('archived worker with days this week is included; active unpaid workers are excluded and counted', () => {
  const archived = { ...ALICE, id: 'wrk_arch01', name: 'Archived Alice', active: false };
  const events = [ev('in', archived.id, 'IN', '2026-01-05T08:00'), ev('out', archived.id, 'OUT', '2026-01-05T16:00')];
  const r = run([archived, UNPAID, { ...UNPAID, id: 'wrk_cas2', active: false }], events);
  assert.equal(r.rows.length, 1);
  assert.equal(r.rows[0].workerId, archived.id);
  assert.equal(r.excludedUnsalaried, 1); // only the active unpaid worker
});

test('jobs with no work for a paid worker are omitted; totals sum correctly', () => {
  const events = [
    ev('a1', ALICE.id, 'IN', '2026-01-05T08:00'), ev('a2', ALICE.id, 'OUT', '2026-01-05T17:00'),
    ev('b1', BRIAN.id, 'IN', '2026-01-06T08:00'), ev('b2', BRIAN.id, 'OUT', '2026-01-06T16:00')
  ];
  const c = { ...ALICE, id: 'wrk_carol1', name: 'Carol Mwangi' };
  const r = run([ALICE, BRIAN, c], events);
  assert.equal(r.rows.length, 2);
  assert.equal(r.rows[0].name, 'Alice Wanjiku');
  assert.deepEqual(r.totals, { workers: 2, daysWorked: 2, minutes: 1020, overtimeMinutes: 60, basePay: 2500, overtimePay: 188, totalPay: 2688 });
  assert.equal(r.totals.totalPay, r.rows.reduce((s, x) => s + x.totalPay, 0));
});

test('settings drive standard minutes and overtime multiplier', () => {
  const events = [ev('in', ALICE.id, 'IN', '2026-01-05T08:00'), ev('out', ALICE.id, 'OUT', '2026-01-05T16:30')]; // 510 min
  const r = run([ALICE], events, { settings: { standardDailyMinutes: 540, overtimeMultiplier: 2.0 } });
  assert.equal(r.rows[0].overtimeMinutes, 0);
  assert.equal(r.rows[0].overtimeRate, 222.22); // 1000/9*2 rounded to cents
  assert.equal(r.rows[0].totalPay, 1000);
});

test('two workers in same second do not interfere', () => {
  const events = [
    ev('a-in', ALICE.id, 'IN', '2026-01-05T08:00'), ev('b-in', BRIAN.id, 'IN', '2026-01-05T08:00'),
    ev('b-out', BRIAN.id, 'OUT', '2026-01-05T17:00'), ev('a-out', ALICE.id, 'OUT', '2026-01-05T16:00')
  ];
  const r = run([ALICE, BRIAN], events);
  assert.equal(r.rows.length, 2);
  assert.equal(r.totals.totalPay, 1000 + 1500 + 300); // Brian: 1h OT at his 300/h explicit rate
});
