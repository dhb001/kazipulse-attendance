/**
 * KaziPulse backend — generic helpers: API responses, errors, hashing, sheet IO.
 */

function apiError_(code, message) {
  var err = new Error(message || code);
  err.kpCode = code;
  err.isApiError = true;
  return err;
}

function ok_(payload) {
  var out = payload || {};
  out.ok = true;
  return out;
}

function errorResponse_(err) {
  if (err && err.isApiError) {
    return { ok: false, error: { code: err.kpCode, message: err.message } };
  }
  console.error('KaziPulse internal error', err && err.stack ? err.stack : err);
  return {
    ok: false,
    error: { code: 'INTERNAL', message: 'Something went wrong on the server. Please try again.' }
  };
}

function jsonOutput_(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}

function props_() {
  return PropertiesService.getScriptProperties();
}

function pad2_(n) {
  return n < 10 ? '0' + n : String(n);
}

function bytesToHex_(bytes) {
  var out = '';
  for (var i = 0; i < bytes.length; i++) {
    var b = bytes[i] & 0xff;
    out += (b < 16 ? '0' : '') + b.toString(16);
  }
  return out;
}

function hexToBytes_(hex) {
  var out = [];
  for (var i = 0; i < hex.length; i += 2) {
    out.push(parseInt(hex.substr(i, 2), 16));
  }
  return out;
}

function sha256Hex_(text) {
  return bytesToHex_(Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, String(text), Utilities.Charset.UTF_8));
}

function randomHex_(byteLength) {
  // Utilities.getUuid() provides 122 random bits; combine two for 244 bits.
  var raw = Utilities.getUuid().replace(/-/g, '') + Utilities.getUuid().replace(/-/g, '');
  return raw.substring(0, byteLength * 2).toLowerCase();
}

function randomSetupCode_() {
  var chars = [];
  for (var i = 0; i < 8; i++) {
    var idx = Math.floor(Math.random() * KP.SETUP_CODE_ALPHABET.length);
    chars.push(KP.SETUP_CODE_ALPHABET.charAt(idx));
  }
  return chars.slice(0, 4).join('') + '-' + chars.slice(4, 8).join('');
}

function normalizeSetupCode_(code) {
  return String(code || '').toUpperCase().replace(/[^A-Z0-9]/g, '');
}

/**
 * Iterated SHA-256 PIN hash. The Android client implements the exact same loop
 * for offline unlock verification; keep both implementations in sync.
 */
function hashPin_(pin, salt, iterations) {
  var rounds = iterations || KP.PIN_ITERATIONS;
  var bytes = Utilities.newBlob(String(salt) + ':' + String(pin)).getBytes();
  for (var i = 0; i < rounds; i++) {
    bytes = Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, bytes);
  }
  return bytesToHex_(bytes);
}

function safeEquals_(a, b) {
  var sa = String(a || '');
  var sb = String(b || '');
  if (sa.length !== sb.length) return false;
  var diff = 0;
  for (var i = 0; i < sa.length; i++) diff |= sa.charCodeAt(i) ^ sb.charCodeAt(i);
  return diff === 0;
}

function hasText_(v) {
  return typeof v === 'string' && v.trim().length > 0;
}

function clampNumber_(value, min, max, fallback) {
  var n = Number(value);
  if (!isFinite(n)) return fallback;
  return Math.min(max, Math.max(min, n));
}

function sanitizeText_(value, maxLen) {
  if (value === null || value === undefined) return '';
  return String(value).replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, '').trim().substring(0, maxLen || 200);
}

function toBool_(v) {
  if (v === true || v === 'TRUE' || v === 'true' || v === 1 || v === '1') return true;
  return false;
}

function nowIso_() {
  return new Date().toISOString();
}

function cleanId_(v, label) {
  var id = sanitizeText_(v, 64);
  if (!/^[A-Za-z0-9_-]{6,64}$/.test(id)) throw apiError_('INVALID_INPUT', 'Invalid ' + (label || 'id') + '.');
  return id;
}

/* ------------------------------------------------------------------ */
/* Spreadsheet helpers                                                  */
/* ------------------------------------------------------------------ */

function openMaster_() {
  var id = props_().getProperty('MASTER_ID');
  if (!id) throw apiError_('NOT_SETUP', 'KaziPulse has not been set up yet. Run setup() in Apps Script first.');
  return SpreadsheetApp.openById(id);
}

function openPublic_() {
  var id = props_().getProperty('PUBLIC_ID');
  if (!id) throw apiError_('NOT_SETUP', 'KaziPulse has not been set up yet.');
  return SpreadsheetApp.openById(id);
}

function openPayroll_() {
  var id = props_().getProperty('PAYROLL_ID');
  if (!id) throw apiError_('NOT_SETUP', 'KaziPulse has not been set up yet.');
  return SpreadsheetApp.openById(id);
}

function getSheet_(ss, name) {
  var sheet = ss.getSheetByName(name);
  if (!sheet) throw apiError_('INTERNAL', 'Missing sheet tab: ' + name);
  return sheet;
}

/** Reads data rows (excluding header) as arrays without blanks at the end. */
function readDataRows_(sheet) {
  var lastRow = sheet.getLastRow();
  var lastCol = sheet.getLastColumn();
  if (lastRow < 2 || lastCol < 1) return [];
  return sheet.getRange(2, 1, lastRow - 1, lastCol).getValues();
}

/** Appends rows to a sheet, creating a gap-free block starting at the first empty row. */
function appendRows_(sheet, rows) {
  if (!rows || !rows.length) return;
  var lastRow = Math.max(sheet.getLastRow(), 1);
  sheet.getRange(lastRow + 1, 1, rows.length, rows[0].length).setValues(rows);
}

function writeDataRows_(sheet, rows) {
  var lastRow = sheet.getLastRow();
  var lastCol = sheet.getLastColumn();
  if (lastRow > 1) {
    sheet.getRange(2, 1, lastRow - 1, Math.max(lastCol, rows.length ? rows[0].length : lastCol)).clearContent();
  }
  if (rows && rows.length) {
    sheet.getRange(2, 1, rows.length, rows[0].length).setValues(rows);
  }
}

/* ------------------------------------------------------------------ */
/* Row mappers                                                          */
/* ------------------------------------------------------------------ */

function siteFromRow_(r) {
  return {
    id: String(r[0] || ''),
    name: String(r[1] || ''),
    address: String(r[2] || ''),
    active: toBool_(r[3]),
    updatedAt: r[4] instanceof Date ? r[4].toISOString() : String(r[4] || '')
  };
}

function siteToRow_(s) {
  return [s.id, s.name, s.address, s.active === true, s.updatedAt];
}

function workerFromRow_(r) {
  var siteIds = String(r[7] || '').split(',').map(function (s) { return s.trim(); }).filter(function (s) { return s.length > 0; });
  var daily = r[4] === '' || r[4] === null || r[4] === undefined ? null : Number(r[4]);
  var ot = r[5] === '' || r[5] === null || r[5] === undefined ? null : Number(r[5]);
  return {
    id: String(r[0] || ''),
    name: String(r[1] || ''),
    phone: String(r[2] || ''),
    trade: String(r[3] || ''),
    dailyRate: daily === null || isNaN(daily) ? null : daily,
    overtimeRate: ot === null || isNaN(ot) ? null : ot,
    active: toBool_(r[6]),
    siteIds: siteIds,
    consentAt: r[8] instanceof Date ? r[8].toISOString() : String(r[8] || ''),
    notes: String(r[9] || ''),
    updatedAt: r[10] instanceof Date ? r[10].toISOString() : String(r[10] || ''),
    employeeId: String(r[11] || '')
  };
}

function workerToRow_(w) {
  return [
    w.id, w.name, w.phone, w.trade,
    w.dailyRate === null || w.dailyRate === undefined ? '' : w.dailyRate,
    w.overtimeRate === null || w.overtimeRate === undefined ? '' : w.overtimeRate,
    w.active === true, (w.siteIds || []).join(','), w.consentAt || '', w.notes || '', w.updatedAt,
    w.employeeId || ''
  ];
}

function userFromRow_(r) {
  return {
    id: String(r[0] || ''),
    name: String(r[1] || ''),
    username: String(r[2] || ''),
    role: String(r[3] || ''),
    pinSalt: String(r[4] || ''),
    pinHash: String(r[5] || ''),
    pinIterations: Number(r[6] || KP.PIN_ITERATIONS),
    active: toBool_(r[7]),
    createdAt: r[8] instanceof Date ? r[8].toISOString() : String(r[8] || ''),
    updatedAt: r[9] instanceof Date ? r[9].toISOString() : String(r[9] || '')
  };
}

function userToRow_(u) {
  return [u.id, u.name, u.username, u.role, u.pinSalt, u.pinHash, u.pinIterations, u.active === true, u.createdAt, u.updatedAt];
}

function publicUser_(u) {
  return { id: u.id, name: u.name, username: u.username, role: u.role, active: u.active === true, updatedAt: u.updatedAt };
}

function eventFromRow_(r, rowIndex) {
  // rowIndex is 1-based sheet row; header is row 1, first event is row 2 -> seq 0 visually, we expose seq >= 1.
  var seq = Number(r[0]) || (rowIndex - 1);
  return {
    seq: seq,
    id: String(r[1] || ''),
    workerId: String(r[2] || ''),
    workerName: String(r[3] || ''),
    trade: String(r[4] || ''),
    siteId: String(r[5] || ''),
    siteName: String(r[6] || ''),
    type: String(r[7] || ''),
    at: Number(r[8] || 0),
    method: String(r[9] || 'FACE'),
    operatorId: String(r[10] || ''),
    operatorName: String(r[11] || ''),
    deviceId: String(r[12] || ''),
    note: String(r[13] || ''),
    voided: toBool_(r[14]),
    voidedBy: String(r[15] || ''),
    voidedAt: r[16] instanceof Date ? r[16].toISOString() : String(r[16] || ''),
    voidReason: String(r[17] || ''),
    createdAt: r[18] instanceof Date ? r[18].toISOString() : String(r[18] || ''),
    timeSource: String(r[19] || 'DEVICE') === 'SERVER' ? 'SERVER' : 'DEVICE'
  };
}

/* ------------------------------------------------------------------ */
/* Settings                                                             */
/* ------------------------------------------------------------------ */

function readSettings_(master) {
  var rows = readDataRows_(getSheet_(master, KP.MASTER_SHEETS.SETTINGS));
  var stored = {};
  rows.forEach(function (r) {
    if (!r[0]) return;
    try { stored[String(r[0])] = JSON.parse(String(r[1] || '{}')); } catch (e) { /* ignore corrupt row */ }
  });
  return {
    workspace: mergeDefaults_(stored.workspace, KP.DEFAULT_WORKSPACE_SETTINGS),
    payroll: mergeDefaults_(stored.payroll, KP.DEFAULT_PAYROLL_SETTINGS)
  };
}

function mergeDefaults_(value, defaults) {
  var out = {};
  Object.keys(defaults).forEach(function (k) {
    out[k] = value && Object.prototype.hasOwnProperty.call(value, k) && value[k] !== undefined && value[k] !== null ? value[k] : defaults[k];
  });
  return out;
}

function writeSetting_(master, key, value) {
  var sheet = getSheet_(master, KP.MASTER_SHEETS.SETTINGS);
  var rows = readDataRows_(sheet);
  var iso = nowIso_();
  var found = false;
  for (var i = 0; i < rows.length; i++) {
    if (String(rows[i][0]) === key) {
      rows[i][1] = JSON.stringify(value);
      rows[i][2] = iso;
      found = true;
      break;
    }
  }
  if (!found) rows.push([key, JSON.stringify(value), iso]);
  writeDataRows_(sheet, rows);
}

function sanitizeWorkspaceSettings_(input, current) {
  var base = mergeDefaults_(current, KP.DEFAULT_WORKSPACE_SETTINGS);
  var raw = input || {};
  var companyName = sanitizeText_(raw.companyName !== undefined ? raw.companyName : base.companyName, 80);
  if (!companyName) companyName = 'My Company';
  var currency = sanitizeText_(raw.currency !== undefined ? raw.currency : base.currency, 3).toUpperCase();
  if (!/^[A-Z]{3}$/.test(currency)) currency = 'KES';
  return {
    companyName: companyName,
    currency: currency,
    recognitionThreshold: Math.round(clampNumber_(raw.recognitionThreshold !== undefined ? raw.recognitionThreshold : base.recognitionThreshold, 0.40, 0.85, 0.50) * 100) / 100,
    defaultCamera: raw.defaultCamera === 'front' ? 'front' : 'back',
    haptics: raw.haptics !== undefined ? raw.haptics === true : base.haptics !== false,
    autoSync: raw.autoSync !== undefined ? raw.autoSync === true : base.autoSync !== false
  };
}

function sanitizePayrollSettings_(input, current) {
  var base = mergeDefaults_(current, KP.DEFAULT_PAYROLL_SETTINGS);
  var raw = input || {};
  var minutes = Math.round(clampNumber_(raw.standardDailyMinutes !== undefined ? raw.standardDailyMinutes : base.standardDailyMinutes, 60, 720, 480));
  var multiplier = Math.round(clampNumber_(raw.overtimeMultiplier !== undefined ? raw.overtimeMultiplier : base.overtimeMultiplier, 1.0, 3.0, 1.5) * 100) / 100;
  return {
    payrollEnabled: raw.payrollEnabled !== undefined ? raw.payrollEnabled === true : base.payrollEnabled !== false,
    standardDailyMinutes: minutes,
    overtimeMultiplier: multiplier,
    weekStart: 'monday'
  };
}
