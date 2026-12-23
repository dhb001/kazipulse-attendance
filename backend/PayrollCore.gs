/**
 * KaziPulse backend — pure payroll engine (no Apps Script services required).
 * Shared by Payroll.gs and the Node test suite.
 *
 * Rules (see docs/PAYROLL.md):
 *  - Work sessions are paired from non-voided events in time order (IN opens, OUT closes).
 *  - A session belongs to the local date of its IN event (Africa/Nairobi, UTC+3).
 *  - Daily base pay is paid once for each day with at least one session, for workers with a daily rate > 0.
 *  - Daily overtime minutes = max(0, minutes worked that day - standard daily minutes).
 *  - Overtime pay = round(total overtime minutes / 60 * effective hourly overtime rate).
 *  - An explicit overtime rate on the worker wins; otherwise it is derived from the daily rate,
 *    standard daily hours and the overtime multiplier in payroll settings.
 */

function payrollErr_(code, message) {
  var err = new Error(message);
  err.kpCode = code;
  err.isApiError = true;
  return err;
}

function payrollRound2_(n) {
  return Math.round(Number(n) * 100) / 100;
}

function payrollLocalDate_(ms, offsetMinutes) {
  return new Date(Number(ms) + offsetMinutes * 60000).toISOString().slice(0, 10);
}

function payrollIsoToUtcMs_(isoDate) {
  var parts = String(isoDate).split('-');
  return Date.UTC(Number(parts[0]), Number(parts[1]) - 1, Number(parts[2]));
}

function payrollIsIsoDate_(s) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(String(s || ''))) return false;
  var ms = payrollIsoToUtcMs_(s);
  if (!isFinite(ms)) return false;
  return new Date(ms).toISOString().slice(0, 10) === s;
}

function payrollAddDays_(isoDate, days) {
  return new Date(payrollIsoToUtcMs_(isoDate) + days * 86400000).toISOString().slice(0, 10);
}

/** 0 = Sunday ... 6 = Saturday, for a calendar date string. */
function payrollWeekday_(isoDate) {
  return new Date(payrollIsoToUtcMs_(isoDate)).getUTCDay();
}

function payrollWeekRange_(weekStart) {
  if (!payrollIsIsoDate_(weekStart)) {
    throw payrollErr_('INVALID_WEEK', 'Week start must be a date like 2026-01-05.');
  }
  if (payrollWeekday_(weekStart) !== 1) {
    throw payrollErr_('INVALID_WEEK', 'Weeks start on Monday.');
  }
  return { weekStart: weekStart, weekEnd: payrollAddDays_(weekStart, 6) };
}

/** Monday (local date string) of the week containing nowMs. */
function payrollCurrentWeekStart_(nowMs, offsetMinutes) {
  var local = payrollLocalDate_(nowMs, offsetMinutes);
  var delta = (payrollWeekday_(local) + 6) % 7; // Monday -> 0, Sunday -> 6
  return payrollAddDays_(local, -delta);
}

function payrollAddFlag_(flags, name) {
  if (flags.indexOf(name) === -1) flags.push(name);
  return flags;
}

/**
 * computePayroll_(input)
 * input: {
 *   weekStart: 'YYYY-MM-DD' (Monday),
 *   nowMs: epoch milliseconds used as "now" (injectable for tests),
 *   offsetMinutes: default 180 (Africa/Nairobi),
 *   currency: 'KES',
 *   settings: { payrollEnabled, standardDailyMinutes, overtimeMultiplier, weekStart },
 *   workers: [{ id, name, trade, dailyRate, overtimeRate, active }],
 *   events: [{ id, seq, workerId, type: 'IN'|'OUT', at, voided }]
 * }
 */
function computePayroll_(input) {
  var data = input || {};
  var offset = data.offsetMinutes === undefined || data.offsetMinutes === null ? 180 : Number(data.offsetMinutes);
  var nowMs = data.nowMs === undefined || data.nowMs === null ? Date.now() : Number(data.nowMs);
  var range = payrollWeekRange_(data.weekStart);
  var weekStart = range.weekStart;
  var weekEnd = range.weekEnd;
  var today = payrollLocalDate_(nowMs, offset);

  var settings = data.settings || {};
  var standardDailyMinutes = Number(settings.standardDailyMinutes);
  if (!isFinite(standardDailyMinutes) || standardDailyMinutes < 60) standardDailyMinutes = 480;
  var overtimeMultiplier = Number(settings.overtimeMultiplier);
  if (!isFinite(overtimeMultiplier) || overtimeMultiplier < 1) overtimeMultiplier = 1.5;
  var standardHours = standardDailyMinutes / 60;

  var workers = (data.workers || []).filter(function (w) { return w && w.id; });
  var workerById = {};
  workers.forEach(function (w) { workerById[String(w.id)] = w; });

  // Sort non-voided events by time, then by server sequence, then by input order.
  var ordered = [];
  (data.events || []).forEach(function (ev, index) {
    if (!ev || ev.voided) return;
    if (ev.type !== 'IN' && ev.type !== 'OUT') return;
    var at = Number(ev.at);
    if (!isFinite(at) || !ev.workerId) return;
    ordered.push({ ev: ev, at: at, seq: Number(ev.seq) || 0, index: index });
  });
  ordered.sort(function (a, b) {
    return (a.at - b.at) || (a.seq - b.seq) || (a.index - b.index);
  });

  var pairingFlags = {};
  var openByWorker = {};
  var sessions = [];

  ordered.forEach(function (item) {
    var ev = item.ev;
    var workerId = String(ev.workerId);
    if (!workerById[workerId]) return; // event for an unknown worker: ignored
    if (ev.type === 'IN') {
      if (openByWorker[workerId]) {
        var localIn = payrollLocalDate_(item.at, offset);
        if (localIn >= weekStart && localIn <= weekEnd) {
          pairingFlags[workerId] = payrollAddFlag_(pairingFlags[workerId] || [], 'duplicate_in');
        }
      } else {
        openByWorker[workerId] = { inAt: item.at, siteId: String(ev.siteId || '') };
      }
    } else {
      var open = openByWorker[workerId];
      if (!open) {
        var localOut = payrollLocalDate_(item.at, offset);
        if (localOut >= weekStart && localOut <= weekEnd) {
          pairingFlags[workerId] = payrollAddFlag_(pairingFlags[workerId] || [], 'unmatched_out');
        }
      } else {
        delete openByWorker[workerId];
        sessions.push({
          workerId: workerId,
          inAt: open.inAt,
          outAt: item.at,
          siteId: open.siteId
        });
      }
    }
  });

  Object.keys(openByWorker).forEach(function (workerId) {
    var open = openByWorker[workerId];
    sessions.push({ workerId: workerId, inAt: open.inAt, outAt: null, siteId: open.siteId });
  });

  var sessionsByWorker = {};
  sessions.forEach(function (s) {
    (sessionsByWorker[s.workerId] = sessionsByWorker[s.workerId] || []).push(s);
  });

  var rows = [];
  var excludedUnsalaried = 0;

  workers.forEach(function (w) {
    var workerId = String(w.id);
    var dailyRate = w.dailyRate === null || w.dailyRate === undefined || w.dailyRate === '' ? null : Number(w.dailyRate);
    var hasRate = dailyRate !== null && isFinite(dailyRate) && dailyRate > 0;
    if (!hasRate) {
      if (w.active !== false) excludedUnsalaried++;
      return;
    }

    var flags = (pairingFlags[workerId] || []).slice();
    var minutesByDate = {};
    var workerSessions = sessionsByWorker[workerId] || [];

    workerSessions.forEach(function (s) {
      var inDate = payrollLocalDate_(s.inAt, offset);
      if (inDate < weekStart || inDate > weekEnd) return;
      var minutes;
      if (s.outAt === null) {
        if (inDate === today) {
          var endMs = Math.max(nowMs, s.inAt);
          minutes = Math.max(0, Math.round((endMs - s.inAt) / 60000));
          payrollAddFlag_(flags, 'running');
        } else {
          // Still open from an earlier day: the day counts for base pay, but no minutes are guessed.
          minutes = 0;
          payrollAddFlag_(flags, 'missing_out');
        }
      } else {
        minutes = Math.max(0, Math.round((s.outAt - s.inAt) / 60000));
        if (minutes > 16 * 60) payrollAddFlag_(flags, 'long_shift');
      }
      minutesByDate[inDate] = (minutesByDate[inDate] || 0) + minutes;
    });

    var dates = Object.keys(minutesByDate).sort();
    var daysWorked = dates.length;
    if (daysWorked === 0) return;

    var totalMinutes = 0;
    var overtimeMinutes = 0;
    dates.forEach(function (date) {
      var mins = minutesByDate[date];
      totalMinutes += mins;
      overtimeMinutes += Math.max(0, mins - standardDailyMinutes);
    });

    var overtimeRateDerived = w.overtimeRate === null || w.overtimeRate === undefined || w.overtimeRate === '';
    var explicitRate = overtimeRateDerived ? NaN : Number(w.overtimeRate);
    if (isNaN(explicitRate) || explicitRate < 0) {
      overtimeRateDerived = true;
      explicitRate = NaN;
    }
    var effectiveOvertimeRate = overtimeRateDerived
      ? (dailyRate / standardHours) * overtimeMultiplier
      : explicitRate;

    var basePay = payrollRound2_(daysWorked * dailyRate);
    var overtimePay = Math.round((overtimeMinutes / 60) * effectiveOvertimeRate);
    var totalPay = payrollRound2_(basePay + overtimePay);

    flags.sort();
    rows.push({
      workerId: workerId,
      name: String(w.name || ''),
      trade: String(w.trade || ''),
      daysWorked: daysWorked,
      minutes: totalMinutes,
      overtimeMinutes: overtimeMinutes,
      basePay: basePay,
      overtimePay: overtimePay,
      totalPay: totalPay,
      dailyRate: dailyRate,
      overtimeRate: payrollRound2_(effectiveOvertimeRate),
      overtimeRateDerived: overtimeRateDerived,
      flags: flags
    });
  });

  rows.sort(function (a, b) {
    var an = a.name.toLowerCase();
    var bn = b.name.toLowerCase();
    if (an < bn) return -1;
    if (an > bn) return 1;
    return a.workerId < b.workerId ? -1 : 1;
  });

  var totals = {
    workers: rows.length,
    daysWorked: 0,
    minutes: 0,
    overtimeMinutes: 0,
    basePay: 0,
    overtimePay: 0,
    totalPay: 0
  };
  rows.forEach(function (r) {
    totals.daysWorked += r.daysWorked;
    totals.minutes += r.minutes;
    totals.overtimeMinutes += r.overtimeMinutes;
    totals.basePay += r.basePay;
    totals.overtimePay += r.overtimePay;
    totals.totalPay += r.totalPay;
  });
  totals.basePay = payrollRound2_(totals.basePay);
  totals.overtimePay = payrollRound2_(totals.overtimePay);
  totals.totalPay = payrollRound2_(totals.totalPay);

  return {
    weekStart: weekStart,
    weekEnd: weekEnd,
    currency: String(data.currency || 'KES').toUpperCase(),
    settings: {
      payrollEnabled: settings.payrollEnabled !== false,
      standardDailyMinutes: standardDailyMinutes,
      overtimeMultiplier: overtimeMultiplier,
      weekStart: 'monday'
    },
    generatedAt: new Date(nowMs).toISOString(),
    rows: rows,
    totals: totals,
    excludedUnsalaried: excludedUnsalaried
  };
}
