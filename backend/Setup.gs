/**
 * KaziPulse backend — one-time workspace setup and recovery helpers.
 *
 * Run setup() once from the Apps Script editor. It creates:
 *   1. KaziPulse Master (private)   — sites, workers, face templates, users, sessions, events, settings
 *   2. KaziPulse Public Attendance  — view-only public log for anyone with the link
 *   3. KaziPulse Payroll (private)  — pay rates and weekly pay statements for the owner
 */

function setup() {
  var scriptProps = props_();
  if (scriptProps.getProperty('MASTER_ID')) {
    throw new Error('KaziPulse is already set up. Use rebuildPublicSheet() to repair the public sheet. ' +
      'To start over, delete the old spreadsheets and clear the MASTER_ID, PUBLIC_ID, PAYROLL_ID and BOOTSTRAP_USED script properties.');
  }

  var folder = getOrCreateFolder_('KaziPulse');
  var stamp = Utilities.formatDate(new Date(), KP.TZ, 'yyyy-MM-dd HH:mm');

  var master = SpreadsheetApp.create('KaziPulse — Master (Private) ' + stamp);
  moveFileToFolder_(master.getId(), folder);
  master.setSpreadsheetTimeZone(KP.TZ);

  var publicSheet = SpreadsheetApp.create('KaziPulse — Public Attendance ' + stamp);
  moveFileToFolder_(publicSheet.getId(), folder);
  publicSheet.setSpreadsheetTimeZone(KP.TZ);

  var payrollSheet = SpreadsheetApp.create('KaziPulse — Payroll (Private) ' + stamp);
  moveFileToFolder_(payrollSheet.getId(), folder);
  payrollSheet.setSpreadsheetTimeZone(KP.TZ);

  setupMasterSheets_(master);
  setupPublicSheet_(publicSheet);
  setupPayrollSheets_(payrollSheet);

  // Public viewing only: anyone with the link can read, nobody but this script can edit.
  DriveApp.getFileById(publicSheet.getId()).setSharing(DriveApp.Access.ANYONE_WITH_LINK, DriveApp.Permission.VIEW);

  var setupCode = randomSetupCode_();
  scriptProps.setProperties({
    MASTER_ID: master.getId(),
    PUBLIC_ID: publicSheet.getId(),
    PAYROLL_ID: payrollSheet.getId(),
    SETUP_CODE_HASH: sha256Hex_(normalizeSetupCode_(setupCode)),
    BOOTSTRAP_USED: 'false'
  }, false);

  installDailyTrigger_();

  var publicUrl = publicSheet.getUrl();
  var payrollUrl = payrollSheet.getUrl();
  var masterUrl = master.getUrl();
  var result = {
    ok: true,
    setupCode: setupCode,
    masterUrl: masterUrl,
    publicUrl: publicUrl,
    payrollUrl: payrollUrl
  };
  console.log([
    '============================================================',
    'KaziPulse is set up.',
    'One-time owner setup code: ' + setupCode,
    'Master (keep private):     ' + masterUrl,
    'Public attendance (share): ' + publicUrl,
    'Payroll (keep private):    ' + payrollUrl,
    'Next: Deploy > New deployment > Web app, execute as Me,',
    'access: Anyone. Copy the /exec URL into the Android app.',
    '============================================================'
  ].join('\n'));
  return result;
}

/**
 * Idempotent schema upgrade for existing workspaces. Adds the missing
 * Workers.employeeId header and reports workers that still need an ID.
 */
function migrateWorkspace() {
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) throw new Error('KaziPulse is busy. Try again in a moment.');
  try {
    var master = openMaster_();
    var headerAdded = ensureWorkersHeader_(master);
    var missing = readWorkers_(master)
      .filter(function (w) { return !String(w.employeeId || '').trim(); })
      .map(function (w) { return { id: w.id, name: w.name }; });
    console.log('Workers schema upgraded: headerAdded=' + headerAdded +
      ', workers needing employee ID=' + missing.length);
    return { ok: true, headerAdded: headerAdded, workersNeedingEmployeeId: missing };
  } finally {
    lock.releaseLock();
  }
}

/** Ensures the Master Workers tab has its employeeId header (column L). */
function ensureWorkersHeader_(master) {
  var sheet = getSheet_(master, KP.MASTER_SHEETS.WORKERS);
  var lastCol = Math.max(sheet.getLastColumn(), 1);
  var headers = sheet.getRange(1, 1, 1, lastCol).getValues()[0].map(function (v) {
    return String(v || '');
  });
  if (headers.indexOf('employeeId') !== -1) return false;
  var col = KP.HEADERS.WORKERS.indexOf('employeeId') + 1;
  sheet.getRange(1, col).setValue('employeeId');
  styleHeader_(sheet, col);
  return true;
}

function rebuildPublicSheet() {
  var lock = LockService.getScriptLock();
  lock.waitLock(30000);
  try {
    var master = openMaster_();
    var ss = openPublic_();
    var sheet = ss.getSheetByName('Attendance');
    if (!sheet) {
      sheet = ss.insertSheet('Attendance');
    }
    var events = readEvents_(master);
    sheet.clear();
    sheet.getRange(1, 1, 1, KP.HEADERS.PUBLIC_ATTENDANCE.length).setValues([KP.HEADERS.PUBLIC_ATTENDANCE]);
    styleHeader_(sheet, KP.HEADERS.PUBLIC_ATTENDANCE.length);
    var rows = events.map(publicEventRow_).filter(function (r) { return r !== null; });
    if (rows.length) {
      sheet.getRange(2, 1, rows.length, rows[0].length).setValues(rows);
    }
    sheet.setFrozenRows(1);
    console.log('Public attendance sheet rebuilt with ' + rows.length + ' events.');
    return { ok: true, events: rows.length, url: ss.getUrl() };
  } finally {
    lock.releaseLock();
  }
}

/* ------------------------------------------------------------------ */
/* Sheet builders                                                       */
/* ------------------------------------------------------------------ */

function getOrCreateFolder_(name) {
  var it = DriveApp.getFoldersByName(name);
  if (it.hasNext()) return it.next();
  return DriveApp.createFolder(name);
}

function moveFileToFolder_(fileId, folder) {
  DriveApp.getFileById(fileId).moveTo(folder);
}

function styleHeader_(sheet, cols) {
  var range = sheet.getRange(1, 1, 1, cols);
  range.setFontWeight('bold');
  range.setBackground('#15201C');
  range.setFontColor('#D6F25A');
  range.setVerticalAlignment('middle');
  sheet.setFrozenRows(1);
  // Give cols A.. a breathable width.
  for (var c = 1; c <= cols; c++) sheet.setColumnWidth(c, c === 1 ? 150 : 130);
}

function setupMasterSheets_(ss) {
  var defaults = ss.getSheets();
  Object.keys(KP.MASTER_SHEETS).forEach(function (key) {
    var name = KP.MASTER_SHEETS[key];
    var sheet = ss.insertSheet(name);
    var headers = KP.HEADERS[key];
    sheet.getRange(1, 1, 1, headers.length).setValues([headers]);
    styleHeader_(sheet, headers.length);
    sheet.setFrozenRows(1);
    var width = name === 'Events' ? 170 : 150;
    for (var c = 1; c <= headers.length; c++) sheet.setColumnWidth(c, width);
    if (name === 'Sessions') sheet.hideSheet();
  });
  defaults.forEach(function (s) { ss.deleteSheet(s); });

  writeSetting_(ss, 'workspace', KP.DEFAULT_WORKSPACE_SETTINGS);
  writeSetting_(ss, 'payroll', KP.DEFAULT_PAYROLL_SETTINGS);
}

function setupPublicSheet_(ss) {
  var defaults = ss.getSheets();
  var sheet = ss.insertSheet('Attendance');
  sheet.getRange(1, 1, 1, KP.HEADERS.PUBLIC_ATTENDANCE.length).setValues([KP.HEADERS.PUBLIC_ATTENDANCE]);
  styleHeader_(sheet, KP.HEADERS.PUBLIC_ATTENDANCE.length);
  sheet.getRange(1, 1, 1, KP.HEADERS.PUBLIC_ATTENDANCE.length)
    .setBackground('#15201C').setFontColor('#D6F25A').setFontWeight('bold');
  sheet.setFrozenRows(1);
  var widths = [95, 85, 160, 130, 150, 80, 90, 130, 95, 230];
  widths.forEach(function (w, i) { sheet.setColumnWidth(i + 1, w); });
  defaults.forEach(function (s) { ss.deleteSheet(s); });
}

function setupPayrollSheets_(ss) {
  var defaults = ss.getSheets();
  [
    ['Rates', KP.HEADERS.PAYROLL_RATES],
    ['Weekly Pay', KP.HEADERS.PAYROLL_WEEKLY]
  ].forEach(function (def) {
    var sheet = ss.insertSheet(def[0]);
    sheet.getRange(1, 1, 1, def[1].length).setValues([def[1]]);
    styleHeader_(sheet, def[1].length);
    sheet.setFrozenRows(1);
    for (var c = 1; c <= def[1].length; c++) sheet.setColumnWidth(c, 140);
  });
  defaults.forEach(function (s) { ss.deleteSheet(s); });
}

function installDailyTrigger_() {
  var triggers = ScriptApp.getProjectTriggers();
  for (var i = 0; i < triggers.length; i++) {
    if (triggers[i].getHandlerFunction() === 'dailyRollup_') ScriptApp.deleteTrigger(triggers[i]);
  }
  ScriptApp.newTrigger('dailyRollup_')
    .timeBased()
    .atHour(19)
    .everyDays(1)
    .inTimezone(KP.TZ)
    .create();
}

/**
 * Replaces the one-time setup code. Only works before the first owner is created.
 */
function regenerateSetupCode() {
  var master = openMaster_();
  var users = readUsers_(master);
  if (users.length > 0) throw new Error('Workspace already has an owner. Use setOwnerPin() for recovery.');
  var code = randomSetupCode_();
  props_().setProperties({
    SETUP_CODE_HASH: sha256Hex_(normalizeSetupCode_(code)),
    BOOTSTRAP_USED: 'false'
  }, false);
  console.log('New one-time setup code: ' + code);
  return { ok: true, setupCode: code };
}
