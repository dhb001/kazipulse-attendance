'use strict';
/**
 * In-memory Apps Script environment for exercising the real backend .gs files in Node.
 * Only implements the services the KaziPulse backend uses.
 */
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const crypto = require('node:crypto');

function signedBytes(buffer) {
  return Array.from(buffer, (b) => (b > 127 ? b - 256 : b));
}

function cloneValue(v) {
  return v instanceof Date ? new Date(v.getTime()) : v;
}

class FakeRange {
  constructor(sheet, row, col, numRows = 1, numCols = 1) {
    this.sheet = sheet;
    this.row = row;
    this.col = col;
    this.numRows = numRows;
    this.numCols = numCols;
  }
  getValues() {
    const out = [];
    for (let r = 0; r < this.numRows; r++) {
      const row = [];
      for (let c = 0; c < this.numCols; c++) {
        const v = this.sheet._get(this.row + r, this.col + c);
        row.push(v === undefined || v === null ? '' : cloneValue(v));
      }
      out.push(row);
    }
    return out;
  }
  setValues(values) {
    if (!Array.isArray(values) || values.length !== this.numRows) {
      throw new Error(`setValues row mismatch: expected ${this.numRows}, got ${values && values.length}`);
    }
    for (let r = 0; r < this.numRows; r++) {
      if (!Array.isArray(values[r]) || values[r].length !== this.numCols) {
        throw new Error(`setValues column mismatch at row ${r}: expected ${this.numCols}`);
      }
      for (let c = 0; c < this.numCols; c++) {
        this.sheet._set(this.row + r, this.col + c, values[r][c]);
      }
    }
    return this;
  }
  getValue() { return this.getValues()[0][0]; }
  setValue(v) { return this.setValues([[v]]); }
  clearContent() {
    for (let r = 0; r < this.numRows; r++) {
      for (let c = 0; c < this.numCols; c++) this.sheet._set(this.row + r, this.col + c, '');
    }
    return this;
  }
  setFontWeight() { return this; }
  setBackground() { return this; }
  setFontColor() { return this; }
  setVerticalAlignment() { return this; }
  setNumberFormat() { return this; }
}

class FakeSheet {
  constructor(name) {
    this.name = name;
    this.rows = [];
  }
  getName() { return this.name; }
  _get(row, col) {
    const r = this.rows[row - 1];
    return r ? r[col - 1] : undefined;
  }
  _set(row, col, value) {
    while (this.rows.length < row) this.rows.push([]);
    const r = this.rows[row - 1];
    while (r.length < col) r.push('');
    r[col - 1] = value === undefined || value === null ? '' : cloneValue(value);
  }
  getRange(row, col, numRows = 1, numCols = 1) {
    if (row < 1 || col < 1 || numRows < 1 || numCols < 1) throw new Error('Invalid range');
    return new FakeRange(this, row, col, numRows, numCols);
  }
  getLastRow() {
    let last = 0;
    this.rows.forEach((r, i) => {
      if (r.some((v) => v !== '' && v !== null && v !== undefined)) last = i + 1;
    });
    return last;
  }
  getLastColumn() {
    let last = 0;
    this.rows.forEach((r) => {
      for (let c = r.length - 1; c >= 0; c--) {
        if (r[c] !== '' && r[c] !== null && r[c] !== undefined) { last = Math.max(last, c + 1); break; }
      }
    });
    return last;
  }
  setFrozenRows() { return this; }
  setColumnWidth() { return this; }
  hideSheet() { return this; }
  clear() { this.rows = []; return this; }
}

class FakeSpreadsheet {
  constructor(id, name) {
    this.id = id;
    this.name = name;
    this.sheets = [];
    this.timeZone = '';
  }
  getId() { return this.id; }
  getName() { return this.name; }
  getUrl() { return `https://docs.google.com/spreadsheets/d/${this.id}/edit`; }
  getSheetByName(name) { return this.sheets.find((s) => s.name === name) || null; }
  insertSheet(name) {
    if (this.getSheetByName(name)) throw new Error('Sheet already exists: ' + name);
    const s = new FakeSheet(name);
    this.sheets.push(s);
    return s;
  }
  getSheets() { return this.sheets.slice(); }
  deleteSheet(sheet) { this.sheets = this.sheets.filter((s) => s !== sheet); }
  setSpreadsheetTimeZone(tz) { this.timeZone = tz; return this; }
}

function loadBackend(options = {}) {
  if (Array.isArray(options)) options = { logs: options };
  let clockMs = typeof options.nowMs === 'number' ? options.nowMs : Date.now();
  // Controllable Date for code running inside the VM so time-dependent logic is deterministic.
  class MockDate extends Date {
    constructor(...args) {
      if (args.length === 0) super(clockMs);
      else super(...args);
    }
    static now() { return clockMs; }
  }
  const scripts = {};
  const scriptsByToken = new Map();
  const props = new Map();
  const cache = new Map(); // key -> { value, expires }
  const triggers = [];
  const folders = [];
  const sharing = {};
  const movedTo = {};
  let setupCount = 0;
  let lockHeld = false;
  const logLines = options.logs || [];

  const now = () => Date.now();
  const cacheGet = (key) => {
    const entry = cache.get(key);
    if (!entry) return null;
    if (entry.expires <= now()) { cache.delete(key); return null; }
    return entry.value;
  };

  class FakeFile {
    constructor(id) { this.id = id; }
    moveTo(folder) { movedTo[this.id] = folder.name; return this; }
    setSharing(access, permission) { sharing[this.id] = { access, permission }; return this; }
    getUrl() { return SpreadsheetApp.openById(this.id).getUrl(); }
    getName() { return SpreadsheetApp.openById(this.id).getName(); }
  }

  const SpreadsheetApp = {
    create(name) {
      const id = 'sheet_' + crypto.randomBytes(8).toString('hex');
      const ss = new FakeSpreadsheet(id, name);
      scripts[id] = ss;
      return ss;
    },
    openById(id) {
      if (!scripts[id]) throw new Error('Spreadsheet not found: ' + id);
      return scripts[id];
    },
  };

  const DriveApp = {
    Access: { ANYONE_WITH_LINK: 'ANYONE_WITH_LINK', PRIVATE: 'PRIVATE' },
    Permission: { VIEW: 'VIEW', EDIT: 'EDIT' },
    createFolder(name) {
      const folder = { name, getName: () => name, getId: () => 'folder_' + name };
      folders.push(folder);
      return folder;
    },
    getFoldersByName(name) {
      const matches = folders.filter((f) => f.name === name);
      let i = 0;
      return { hasNext: () => i < matches.length, next: () => matches[i++] };
    },
    getFileById(id) {
      if (!scripts[id]) throw new Error('File not found: ' + id);
      return new FakeFile(id);
    },
  };

  const Utilities = {
    DigestAlgorithm: { SHA_256: 'SHA_256' },
    Charset: { UTF_8: 'UTF_8' },
    computeDigest(_algo, value) {
      let buf;
      if (typeof value === 'string') buf = Buffer.from(value, 'utf8');
      else buf = Buffer.from(Array.from(value, (b) => b & 0xff));
      return signedBytes(crypto.createHash('sha256').update(buf).digest());
    },
    newBlob(value) {
      const buf = Buffer.from(String(value), 'utf8');
      return { getBytes: () => signedBytes(buf) };
    },
    getUuid() { return crypto.randomUUID(); },
    base64Decode(s) {
      if (!/^[A-Za-z0-9+/]*={0,2}$/.test(s) || s.length % 4 !== 0) throw new Error('Invalid base64');
      return signedBytes(Buffer.from(s, 'base64'));
    },
    base64Encode(bytes) { return Buffer.from(Array.from(bytes, (b) => b & 0xff)).toString('base64'); },
    formatDate(date, _tz, _format) {
      const d = new Date(date.getTime() + 3 * 3600000).toISOString();
      return d.slice(0, 10) + ' ' + d.slice(11, 16);
    },
  };

  const PropertiesService = {
    getScriptProperties() {
      return {
        getProperty: (k) => (props.has(k) ? props.get(k) : null),
        setProperty: (k, v) => { props.set(k, String(v)); },
        deleteProperty: (k) => { props.delete(k); },
        setProperties(obj, deleteAll) {
          if (deleteAll) props.clear();
          Object.keys(obj).forEach((k) => props.set(k, String(obj[k])));
        },
      };
    },
  };

  const CacheService = {
    getScriptCache() {
      return {
        get: (k) => cacheGet(k),
        put: (k, v, ttl) => { cache.set(k, { value: String(v), expires: now() + ttl * 1000 }); },
        remove: (k) => { cache.delete(k); },
      };
    },
  };

  const LockService = {
    getScriptLock() {
      return {
        tryLock() { if (lockHeld) return false; lockHeld = true; return true; },
        waitLock() { lockHeld = true; },
        releaseLock() { lockHeld = false; },
      };
    },
  };

  const ScriptApp = {
    getProjectTriggers: () => triggers.slice(),
    deleteTrigger(trigger) {
      const i = triggers.indexOf(trigger);
      if (i !== -1) triggers.splice(i, 1);
    },
    newTrigger(handler) {
      const spec = { handler };
      const builder = {
        timeBased: () => builder, atHour: (h) => { spec.hour = h; return builder; },
        everyDays: (d) => { spec.everyDays = d; return builder; },
        inTimezone: (tz) => { spec.tz = tz; return builder; },
        create: () => { triggers.push(spec); return spec; },
      };
      return builder;
    },
  };

  const ContentService = {
    MimeType: { JSON: 'application/json' },
    createTextOutput(text) {
      const out = { text, mime: 'text/plain', setMimeType(m) { out.mime = m; return out; }, getContent() { return out.text; } };
      return out;
    },
  };

  const sandbox = {
    Date: MockDate,
    console: {
      log: (...a) => logLines.push(a.join(' ')),
      error: (...a) => logLines.push('ERROR ' + a.join(' ')),
    },
    SpreadsheetApp, DriveApp, Utilities, PropertiesService, CacheService, LockService, ScriptApp, ContentService,
  };
  const ctx = vm.createContext(sandbox);
  const dir = path.join(__dirname, '..');
  for (const name of ['Config.gs', 'Utils.gs', 'Auth.gs', 'Setup.gs', 'Sync.gs', 'PayrollCore.gs', 'Payroll.gs', 'Code.gs']) {
    vm.runInContext(fs.readFileSync(path.join(dir, name), 'utf8'), ctx, { filename: name });
  }

  const api = (action, payload = {}) => {
    const out = ctx.doPost({ postData: { contents: JSON.stringify({ action, ...payload }) } });
    return JSON.parse(out.text);
  };
  const getStatus = () => JSON.parse(ctx.doGet({ parameter: {} }).text);

  /** Sheet helper for assertions: returns raw rows for a named spreadsheet tab. */
  const rows = (id, sheetName) => scripts[id].getSheetByName(sheetName).getRange(1, 1, Math.max(1, scripts[id].getSheetByName(sheetName).getLastRow()), Math.max(1, scripts[id].getSheetByName(sheetName).getLastColumn())).getValues();
  const scriptsNamed = (fragment) => Object.values(scripts).find((s) => s.name.includes(fragment));

  const clock = {
    now: () => clockMs,
    set: (ms) => { clockMs = Number(ms); },
    advance: (ms) => { clockMs += Number(ms); },
  };
  return { ctx, api, getStatus, props, cache, triggers, folders, sharing, movedTo, scripts, scriptsNamed, rows, logs: logLines, scriptsByToken, clock };
}

module.exports = { loadBackend };
