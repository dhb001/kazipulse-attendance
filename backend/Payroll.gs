/**
 * KaziPulse backend — payroll handler + private payroll sheet writer.
 * The calculation itself lives in PayrollCore.gs (pure JS, unit tested in Node).
 */

function handlePayroll_(body, auth) {
  if (auth.user.role !== 'owner') {
    throw apiError_('FORBIDDEN', 'Only the owner can view or calculate pay.');
  }
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) throw apiError_('BUSY', 'The server is busy. Try again in a moment.');
  try {
    var master = auth.master;
    var settings = readSettings_(master);
    if (!settings.payroll.payrollEnabled) {
      throw apiError_('PAYROLL_DISABLED', 'Payroll is turned off in payroll settings.');
    }
    var nowMs = Date.now();
    var weekStart = body.weekStart ? String(body.weekStart) : payrollCurrentWeekStart_(nowMs, KP.TZ_OFFSET_MINUTES);
    var computed = computePayroll_({
      weekStart: weekStart,
      nowMs: nowMs,
      offsetMinutes: KP.TZ_OFFSET_MINUTES,
      currency: settings.workspace.currency,
      settings: settings.payroll,
      workers: readWorkers_(master),
      events: readEvents_(master)
    });
    writePayrollSheets_(master, computed);
    var result = ok_(computed);
    result.payrollSheetUrl = 'https://docs.google.com/spreadsheets/d/' + props_().getProperty('PAYROLL_ID') + '/edit';
    result.standardDailyMinutes = settings.payroll.standardDailyMinutes;
    result.overtimeMultiplier = settings.payroll.overtimeMultiplier;
    return result;
  } finally {
    lock.releaseLock();
  }
}

function payrollEffectiveOvertimeRate_(worker, settings) {
  var dailyRate = Number(worker.dailyRate);
  if (!isFinite(dailyRate) || dailyRate <= 0) return null;
  if (worker.overtimeRate !== null && worker.overtimeRate !== undefined && worker.overtimeRate !== '' && isFinite(Number(worker.overtimeRate))) {
    return { rate: Number(worker.overtimeRate), derived: false };
  }
  var standardHours = Number(settings.standardDailyMinutes) / 60;
  return { rate: (dailyRate / standardHours) * Number(settings.overtimeMultiplier), derived: true };
}

function writePayrollSheets_(master, computed) {
  var payroll = openPayroll_();
  var settings = computed.settings;
  var currency = computed.currency;

  // Rates tab: every worker with a daily rate, plus the effective overtime rate in use.
  var workers = readWorkers_(master).filter(function (w) {
    return w.dailyRate !== null && w.dailyRate !== undefined && Number(w.dailyRate) > 0;
  });
  workers.sort(function (a, b) {
    return a.name.toLowerCase() < b.name.toLowerCase() ? -1 : (a.name.toLowerCase() > b.name.toLowerCase() ? 1 : 0);
  });
  var rateRows = workers.map(function (w) {
    var ot = payrollEffectiveOvertimeRate_(w, settings);
    return [
      w.id, w.name, w.trade, w.dailyRate, payrollRound2_(ot.rate),
      ot.derived ? 'Derived' : 'Custom', payrollRound2_(settings.standardDailyMinutes / 60),
      currency, w.active === true
    ];
  });
  var ratesSheet = getSheet_(payroll, 'Rates');
  writeDataRows_(ratesSheet, rateRows);
  if (rateRows.length) {
    ratesSheet.getRange(2, 1, rateRows.length, rateRows[0].length).setNumberFormat('@');
    ratesSheet.getRange(2, 4, rateRows.length, 2).setNumberFormat('#,##0.00');
  }

  // Weekly Pay tab: upsert this week's block, keep every other week as it was.
  var weeklySheet = getSheet_(payroll, 'Weekly Pay');
  var existing = readDataRows_(weeklySheet).filter(function (r) {
    return String(r[0] || '') !== '' && String(r[0] || '') !== computed.weekStart;
  });
  var newRows = computed.rows.map(function (r) {
    return [
      computed.weekStart, computed.weekEnd, r.workerId, r.name, r.trade, r.daysWorked,
      payrollRound2_(r.minutes / 60), payrollRound2_(r.overtimeMinutes / 60),
      r.dailyRate, r.overtimeRate, r.basePay, r.overtimePay, r.totalPay, r.flags.join(', ')
    ];
  });
  var allRows = existing.concat(newRows);
  // Sort by week start descending, then worker name ascending.
  allRows.sort(function (a, b) {
    var aw = a[0] instanceof Date ? a[0].toISOString().slice(0, 10) : String(a[0]);
    var bw = b[0] instanceof Date ? b[0].toISOString().slice(0, 10) : String(b[0]);
    if (aw !== bw) return aw < bw ? 1 : -1;
    var an = String(a[3] || '').toLowerCase();
    var bn = String(b[3] || '').toLowerCase();
    return an < bn ? -1 : (an > bn ? 1 : 0);
  });
  if (allRows.length) {
    // Normalise any Date cells that Sheets converted back to date strings for consistent sorting.
    allRows = allRows.map(function (r) {
      var copy = r.slice();
      if (copy[0] instanceof Date) copy[0] = copy[0].toISOString().slice(0, 10);
      if (copy[1] instanceof Date) copy[1] = copy[1].toISOString().slice(0, 10);
      return copy;
    });
  }
  writeDataRows_(weeklySheet, allRows);
  if (allRows.length) {
    var widths = [100, 100, 150, 160, 130, 90, 80, 110, 90, 100, 100, 110, 110, 180];
    for (var c = 0; c < widths.length; c++) {
      var col = weeklySheet.getRange(2, c + 1, allRows.length, 1);
      col.setNumberFormat(c === 0 || c === 1 || c === 2 || c === 3 || c === 4 || c === 13 ? '@' : '#,##0.00');
      if (c === 5) col.setNumberFormat('0');
    }
  }
}

/**
 * Installable daily trigger (19:00 Africa/Nairobi). Refreshes the current week
 * on the private payroll sheet as a safety net; the app still refreshes on demand.
 */
function dailyRollup_() {
  if (!props_().getProperty('MASTER_ID')) return;
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) return;
  try {
    var master = openMaster_();
    var settings = readSettings_(master);
    if (!settings.payroll.payrollEnabled) {
      console.log('KaziPulse daily rollup: payroll is turned off, skipping.');
      return;
    }
    var nowMs = Date.now();
    var weekStart = payrollCurrentWeekStart_(nowMs, KP.TZ_OFFSET_MINUTES);
    var computed = computePayroll_({
      weekStart: weekStart,
      nowMs: nowMs,
      offsetMinutes: KP.TZ_OFFSET_MINUTES,
      currency: settings.workspace.currency,
      settings: settings.payroll,
      workers: readWorkers_(master),
      events: readEvents_(master)
    });
    writePayrollSheets_(master, computed);
    console.log('KaziPulse daily rollup: ' + weekStart + ', ' + computed.rows.length + ' worker(s), total ' + computed.totals.totalPay + ' ' + computed.currency);
  } catch (err) {
    console.error('KaziPulse daily rollup failed: ' + (err && err.message ? err.message : err));
  } finally {
    lock.releaseLock();
  }
}
