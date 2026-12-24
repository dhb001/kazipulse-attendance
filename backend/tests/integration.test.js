'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { loadBackend } = require('./gas_mock');

const MIN = 60000;
function b64Vector(seed = 0) {
  const floats = Array.from({ length: 192 }, (_, i) => Math.sin((i + 1) * (seed + 1) * 0.37));
  const norm = Math.sqrt(floats.reduce((s, x) => s + x * x, 0));
  const buf = Buffer.alloc(768);
  floats.forEach((x, i) => buf.writeFloatLE(x / norm, i * 4));
  return buf.toString('base64');
}
function localDate(ms) { return new Date(ms + 180 * MIN).toISOString().slice(0, 10); }
function mondayOf(ms) {
  const d = localDate(ms);
  const day = new Date(d + 'T00:00:00Z').getUTCDay();
  return new Date(Date.parse(d + 'T00:00:00Z') - ((day + 6) % 7) * 86400000).toISOString().slice(0, 10);
}
function plain(x) { return JSON.parse(JSON.stringify(x)); }

test('KaziPulse backend end-to-end: setup, auth, sync, roles, voids, payroll, public sheet', async (t) => {
  // Fixed Wednesday 10:00 Nairobi time keeps payroll assertions deterministic at any hour.
  const FIXED_NOW = Date.UTC(2026, 11, 23, 7, 0, 0);
  const env = loadBackend({ nowMs: FIXED_NOW });
  const { api } = env;
  const state = {};

  await t.test('setup() creates three spreadsheets, shares only the public log as view-only, installs the daily trigger', () => {
    const res = env.ctx.setup();
    assert.equal(res.ok, true);
    assert.match(res.setupCode, /^[A-Z0-9]{4}-[A-Z0-9]{4}$/);
    assert.equal(Object.keys(env.scripts).length, 3);
    const pub = env.scriptsNamed('Public Attendance');
    const master = env.scriptsNamed('Master');
    const payroll = env.scriptsNamed('Payroll');
    assert.ok(pub && master && payroll);
    assert.deepEqual(plain(env.sharing[pub.id]), { access: 'ANYONE_WITH_LINK', permission: 'VIEW' });
    assert.equal(env.sharing[master.id], undefined);
    assert.equal(env.sharing[payroll.id], undefined);
    assert.deepEqual(env.ctx.SpreadsheetApp ? [] : [], []);
    assert.deepEqual(master.getSheets().map((s) => s.getName()).sort(), ['Events', 'FaceTemplates', 'Sessions', 'Settings', 'Sites', 'Users', 'Workers']);
    assert.deepEqual(pub.getSheets().map((s) => s.getName()), ['Attendance']);
    assert.deepEqual(payroll.getSheets().map((s) => s.getName()).sort(), ['Rates', 'Weekly Pay']);
    assert.equal(env.triggers.length, 1);
    assert.equal(env.triggers[0].handler, 'dailyRollup_');
    assert.equal(env.triggers[0].hour, 19);
    assert.equal(env.triggers[0].tz, 'Africa/Nairobi');
    assert.ok(env.logs.some((l) => l.includes(res.setupCode)));
    assert.ok(env.logs.some((l) => l.includes(pub.getUrl())));
    state.setupCode = res.setupCode;
    assert.throws(() => env.ctx.setup(), /already set up/);
    assert.equal(env.folders.filter((f) => f.name === 'KaziPulse').length, 1);
  });

  await t.test('status works and unknown actions are rejected cleanly', () => {
    const status = env.getStatus();
    assert.equal(status.ok, true);
    assert.equal(status.service, 'KaziPulse');
    assert.equal(status.setupComplete, true);
    const bad = api('nope');
    assert.equal(bad.ok, false);
    assert.equal(bad.error.code, 'UNKNOWN_ACTION');
    const out = env.ctx.doPost({ postData: { contents: '{not json' } });
    assert.equal(JSON.parse(out.text).error.code, 'BAD_REQUEST');
    const get = JSON.parse(env.ctx.doGet({ parameter: { action: 'login' } }).text);
    assert.equal(get.error.code, 'METHOD_NOT_ALLOWED');
  });

  await t.test('bootstrap requires the one-time code, then creates the owner', () => {
    const code = state.setupCode;
    const wrong = api('bootstrap', { setupCode: 'AAAA-BBBB', name: 'Wanjiku Njoroge', username: 'wanjiku', pin: '123456' });
    assert.equal(wrong.ok, false);
    assert.equal(wrong.error.code, 'INVALID_SETUP_CODE');
    const weak = api('bootstrap', { setupCode: code, name: 'Wanjiku Njoroge', username: 'wanjiku', pin: '12ab56' });
    assert.equal(weak.error.code, 'INVALID_PIN');
    const badName = api('bootstrap', { setupCode: code, username: 'wanjiku', pin: '123456' });
    assert.equal(badName.ok, false);
    const ok = plain(api('bootstrap', {
      setupCode: code.toLowerCase().replace('-', ' '), name: 'Wanjiku Njoroge', username: 'Wanjiku', pin: '123456',
      companyName: 'Mafundi Works', deviceId: 'dev_owner1', deviceName: 'Owner phone'
    }));
    assert.equal(ok.ok, true);
    assert.match(ok.token, /^[0-9a-f]{64}$/);
    assert.equal(ok.user.role, 'owner');
    assert.equal(ok.user.username, 'wanjiku');
    assert.equal(ok.user.pinHash, undefined);
    assert.equal(ok.org.name, 'Mafundi Works');
    state.ownerToken = ok.token;
    state.ownerUser = ok.user;

    const reuse = api('bootstrap', { setupCode: code, name: 'Intruder', username: 'intruder', pin: '111111' });
    assert.equal(reuse.error.code, 'SETUP_CODE_USED');
    // Token is stored hashed only.
    const sessions = env.ctx.readDataRows_(env.ctx.getSheet_(env.ctx.openMaster_(), 'Sessions'));
    assert.equal(sessions.length, 1);
    assert.equal(sessions[0][0], env.ctx.sha256Hex_(ok.token));
    assert.notEqual(sessions[0][0], ok.token);
  });

  await t.test('login throttles after 8 failures, clears on success, logout revokes token', () => {
    for (let i = 0; i < 8; i++) {
      const r = api('login', { username: 'wanjiku', pin: '000000' });
      assert.equal(r.error.code, 'INVALID_CREDENTIALS');
    }
    const locked = api('login', { username: 'wanjiku', pin: '123456' });
    assert.equal(locked.error.code, 'TOO_MANY_ATTEMPTS');
    env.cache.clear();
    const ok = plain(api('login', { username: 'wanjiku', pin: '123456', deviceId: 'dev_owner2', deviceName: 'Tablet' }));
    assert.equal(ok.ok, true);
    assert.equal(ok.user.id, state.ownerUser.id);
    state.secondToken = ok.token;
    const out = api('logout', { token: ok.token });
    assert.equal(out.ok, true);
    assert.equal(api('sync', { token: ok.token, eventsAfter: 0, changes: {} }).error.code, 'SESSION_REVOKED');
    assert.equal(api('sync', { eventsAfter: 0 }).error.code, 'AUTH_REQUIRED');
    assert.equal(api('sync', { token: 'f'.repeat(64), eventsAfter: 0 }).error.code, 'AUTH_REQUIRED');
    assert.equal(api('payroll', { token: state.ownerToken }).ok, true); // owner still signed in elsewhere
  });

  await t.test('owner first sync pushes sites, workers, template and events; server resolves names, stamps times', () => {
    const now = env.clock.now();
    state.t0 = now;
    const vecA = [b64Vector(1), b64Vector(2), b64Vector(3)];
    state.vecA = vecA;
    const payload = {
      token: state.ownerToken, deviceId: 'dev_owner1', deviceName: 'Owner phone',
      eventsAfter: 0, lastSyncAt: '', templatesKnown: {},
      changes: {
        sites: [
          { id: 'site_riverside1', name: 'Riverside Apartments', address: 'Westlands, Nairobi', active: true },
          { id: 'site_thikaroad1', name: 'Thika Road Mall', address: 'Ruiru', active: true },
          { id: 'site_karen001', name: 'Karen Ridge', address: 'Karen', active: true }
        ],
        workers: [
          { id: 'wrk_alice001', employeeId: 'EMP-ALICE', name: 'Alice Wanjiku', phone: '+254700000001', trade: 'Plumber', dailyRate: 1000, overtimeRate: null, active: true, siteIds: ['site_riverside1', 'site_thikaroad1'], consentAt: '2026-01-01T08:00:00.000Z', notes: '' },
          { id: 'wrk_brian001', employeeId: 'EMP-BRIAN', name: 'Brian Otieno', phone: '+254700000002', trade: 'Electrician', dailyRate: 1500, overtimeRate: 300, active: true, siteIds: ['site_thikaroad1'], consentAt: '2026-01-01T08:00:00.000Z', notes: '' },
          { id: 'wrk_casual01', employeeId: 'EMP-CAROL', name: 'Carol Mwangi', phone: '+254700000003', trade: 'General labour', dailyRate: null, overtimeRate: null, active: true, siteIds: ['site_riverside1'], consentAt: '', notes: '' }
        ],
        templates: [{ workerId: 'wrk_alice001', vectors: vecA }],
        events: [
          { id: 'evt_alice_in_1', workerId: 'wrk_alice001', siteId: 'site_riverside1', type: 'IN', at: now - 180 * MIN, method: 'FACE', note: '' },
          { id: 'evt_alice_out_1', workerId: 'wrk_alice001', siteId: 'site_riverside1', type: 'OUT', at: now - 60 * MIN, method: 'FACE', note: '' },
          { id: 'evt_alice_open_1', workerId: 'wrk_alice001', siteId: 'site_thikaroad1', type: 'IN', at: now - 45 * MIN, method: 'FACE', note: '' },
          { id: 'evt_bob_in_1', workerId: 'wrk_brian001', siteId: 'site_thikaroad1', type: 'IN', at: now - 120 * MIN, method: 'FACE', note: '' }
        ]
      }
    };
    const res = plain(api('sync', payload));
    assert.equal(res.ok, true, JSON.stringify(res.error));
    assert.deepEqual(res.accepted, { sites: 3, workers: 3, templates: 1, events: 4, voids: 0, workspaceSettings: 0, payrollSettings: 0 });
    assert.equal(res.user.id, state.ownerUser.id);
    assert.equal(res.user.role, 'owner');
    assert.deepEqual(res.rejected, []);
    assert.equal(res.eventReset, true);
    const w = res.workspace;
    assert.equal(w.org.name, 'Mafundi Works');
    assert.equal(w.org.currency, 'KES');
    assert.equal(w.org.timezone, 'Africa/Nairobi');
    assert.ok(w.org.publicSheetUrl.includes(env.scriptsNamed('Public Attendance').id));
    assert.ok(w.org.payrollSheetUrl.includes(env.scriptsNamed('Payroll').id));
    assert.equal(w.cursor, 4);
    assert.equal(w.events.length, 4);
    assert.equal(w.events[0].seq, 1);
    assert.equal(w.events[0].workerName, 'Alice Wanjiku');
    assert.equal(w.events[0].trade, 'Plumber');
    assert.equal(w.events[0].siteName, 'Riverside Apartments');
    assert.equal(w.events[0].operatorId, state.ownerUser.id);
    assert.equal(w.events[0].operatorName, 'Wanjiku Njoroge');
    assert.equal(w.events[0].method, 'FACE');
    assert.equal(w.events[0].voided, false);
    assert.equal(w.workers.find((x) => x.id === 'wrk_alice001').dailyRate, 1000);
    assert.equal(w.workers.find((x) => x.id === 'wrk_brian001').overtimeRate, 300);
    assert.equal(w.workers.find((x) => x.id === 'wrk_casual01').dailyRate, null);
    assert.equal(w.workers.find((x) => x.id === 'wrk_alice001').employeeId, 'EMP-ALICE');
    assert.equal(w.workers.find((x) => x.id === 'wrk_casual01').employeeId, 'EMP-CAROL');
    assert.deepEqual(w.payrollSettings, { payrollEnabled: true, standardDailyMinutes: 480, overtimeMultiplier: 1.5, weekStart: 'monday' });
    assert.equal(w.users.length, 1);
    assert.equal(w.templatesMeta.wrk_alice001, res.templates[0].updatedAt);
    assert.equal(res.templates.length, 1);
    assert.equal(res.templates[0].sampleCount, 3);
    assert.deepEqual(res.templates[0].vectors, vecA);
    state.ownerCursor = w.cursor;
    state.ownerServerTime = res.serverTime;

    // Master + public sheet contents.
    const masterEvents = env.rows(env.scriptsNamed('Master').id, 'Events');
    assert.equal(masterEvents.length, 5); // header + 4
    assert.equal(masterEvents[1][1], 'evt_alice_in_1');
    assert.equal(masterEvents[1][0], 1);
    assert.equal(masterEvents[4][0], 4);
    const pub = env.rows(env.scriptsNamed('Public Attendance').id, 'Attendance');
    assert.equal(pub.length, 5);
    assert.equal(pub[0].length, 10);
    assert.equal(pub[1][2], 'Alice Wanjiku');
    assert.equal(pub[1][5], 'In');
    assert.equal(pub[1][6], 'Face');
    assert.equal(pub[1][7], 'Wanjiku Njoroge');
    assert.equal(pub[1][8], 'Recorded');
    assert.equal(pub[1][9], 'evt_alice_in_1');
    const publicText = JSON.stringify(pub);
    assert.ok(!publicText.includes('dailyRate') && !publicText.includes('+254') && !publicText.includes('pin') && !publicText.includes('vectors'));
    // Master template row stores 3 vectors as newline-separated base64.
    const tplRows = env.rows(env.scriptsNamed('Master').id, 'FaceTemplates');
    assert.equal(tplRows[1][2], 3);
    assert.equal(tplRows[1][3].split('\n').length, 3);
    // Master Workers sheet stores the employee ID column.
    const workerRows = env.rows(env.scriptsNamed('Master').id, 'Workers');
    assert.equal(workerRows[0][11], 'employeeId');
    assert.equal(workerRows.find((r) => r[0] === 'wrk_alice001')[11], 'EMP-ALICE');
  });

  await t.test('incremental sync returns no events when nothing changed; duplicate events are idempotent', () => {
    const empty = plain(api('sync', { token: state.ownerToken, eventsAfter: state.ownerCursor, lastSyncAt: state.ownerServerTime, templatesKnown: { wrk_alice001: 'stale' }, changes: {} }));
    // templatesKnown is stale, so the server resends the template; no events match.
    assert.equal(empty.ok, true);
    assert.equal(empty.eventReset, false);
    assert.equal(empty.workspace.events.length, 0);
    assert.equal(empty.templates.length, 1);

    const fresh = plain(api('sync', { token: state.ownerToken, eventsAfter: 0, lastSyncAt: state.ownerServerTime, templatesKnown: {}, changes: {} }));
    const known = fresh.templates[0].updatedAt;
    state.templateUpdatedAt = known;
    const quiet = plain(api('sync', { token: state.ownerToken, eventsAfter: state.ownerCursor, lastSyncAt: state.ownerServerTime, templatesKnown: { wrk_alice001: known }, changes: {} }));
    assert.equal(quiet.templates.length, 0);
    assert.equal(quiet.workspace.events.length, 0);
    assert.equal(quiet.workspace.cursor, 4);

    const dup = plain(api('sync', {
      token: state.ownerToken, eventsAfter: state.ownerCursor, lastSyncAt: state.ownerServerTime, templatesKnown: { wrk_alice001: known },
      changes: { events: [{ id: 'evt_alice_in_1', workerId: 'wrk_alice001', siteId: 'site_riverside1', type: 'IN', at: env.clock.now(), method: 'FACE' }] }
    }));
    assert.equal(dup.accepted.events, 1);
    assert.equal(dup.workspace.cursor, 4);
    assert.equal(dup.workspace.events.length, 0); // seq is old and <= cursor, no duplicate row created
    assert.equal(env.rows(env.scriptsNamed('Master').id, 'Events').length, 5);

    // Invalid changes are reported per item and do not block valid ones.
    const mixed = plain(api('sync', {
      token: state.ownerToken, eventsAfter: 4, lastSyncAt: quiet.serverTime, templatesKnown: { wrk_alice001: known },
      changes: {
        sites: [{ id: 'site_newvalid1', name: 'New Site', active: true }, { id: 'bad', name: 'X' }],
        workers: [{ id: 'wrk_bad00001', name: 'X' }, { id: 'wrk_newvalid1', employeeId: 'EMP-NEWVALID', phone: '+254700000014', name: 'Valid Worker', siteIds: ['site_missing01'], dailyRate: -5 }],
        templates: [{ workerId: 'wrk_alice001', vectors: ['not-base64'] }, { workerId: 'wrk_missing01', vectors: [b64Vector(9)] }],
        events: [{ id: 'evt_bad_worker1', workerId: 'wrk_missing01', siteId: 'site_newvalid1', type: 'IN', at: env.clock.now() }]
      }
    }));
    assert.equal(mixed.accepted.sites, 1);
    assert.equal(mixed.accepted.workers, 0);
    assert.equal(mixed.accepted.templates, 0);
    assert.equal(mixed.accepted.events, 0);
    assert.equal(mixed.rejected.length, 6);
    const codes = mixed.rejected.map((r) => r.code);
    assert.ok(codes.includes('INVALID_INPUT') && codes.includes('INVALID_SITE') && codes.includes('INVALID_TEMPLATE') && codes.includes('UNKNOWN_WORKER'));
    // Server rejects a non-normalized / NaN-like vector.
    const zeroVec = Buffer.alloc(768).toString('base64');
    const badVec = plain(api('sync', {
      token: state.ownerToken, eventsAfter: 4, lastSyncAt: quiet.serverTime, templatesKnown: {},
      changes: { templates: [{ workerId: 'wrk_alice001', vectors: [zeroVec] }] }
    }));
    assert.equal(badVec.rejected[0].code, 'INVALID_TEMPLATE');
  });

  await t.test('new workers require unique employee ID and valid mobile number; employee ID is stored and returned', () => {
    const res = plain(api('sync', {
      token: state.ownerToken, eventsAfter: state.ownerCursor, lastSyncAt: state.ownerServerTime, templatesKnown: {},
      changes: {
        workers: [
          { id: 'wrk_noid0001', name: 'No Employee Id', phone: '+254700000011' },
          { id: 'wrk_nophone1', name: 'No Mobile', employeeId: 'EMP-NOPHONE' },
          { id: 'wrk_badphone1', name: 'Bad Mobile', employeeId: 'EMP-BADPHONE', phone: '12345' },
          { id: 'wrk_dup00001', name: 'Duplicate Id', employeeId: 'emp-alice', phone: '+254700000012' },
          { id: 'wrk_reqfield1', name: 'Required Fields', employeeId: 'EMP-100', phone: '+254 700 000 100', active: false }
        ]
      }
    }));
    assert.equal(res.ok, true, JSON.stringify(res.error));
    assert.equal(res.accepted.workers, 1);
    assert.equal(res.rejected.length, 4);
    assert.deepEqual(res.rejected.map((r) => r.code), ['INVALID_INPUT', 'INVALID_INPUT', 'INVALID_INPUT', 'EMPLOYEE_ID_TAKEN']);
    const created = res.workspace.workers.find((x) => x.id === 'wrk_reqfield1');
    assert.equal(created.employeeId, 'EMP-100');
    assert.equal(created.phone, '+254 700 000 100');
    assert.equal(created.active, false);

    const masterWorkers = env.rows(env.scriptsNamed('Master').id, 'Workers');
    assert.equal(masterWorkers[0][11], 'employeeId');
    assert.equal(masterWorkers.find((r) => r[0] === 'wrk_reqfield1')[11], 'EMP-100');

    const dup = plain(api('sync', {
      token: state.ownerToken, eventsAfter: state.ownerCursor, lastSyncAt: res.serverTime, templatesKnown: {},
      changes: { workers: [{ id: 'wrk_dup00002', name: 'Another Dup', employeeId: 'emp-100', phone: '+254700000013' }] }
    }));
    assert.equal(dup.accepted.workers, 0);
    assert.equal(dup.rejected[0].code, 'EMPLOYEE_ID_TAKEN');
  });

  await t.test('same-batch employee IDs are unique and mobile validation accepts ASCII digits only', () => {
    const res = plain(api('sync', {
      token: state.ownerToken, eventsAfter: 0, lastSyncAt: '', templatesKnown: {},
      changes: {
        workers: [
          { id: 'wrk_batch001', employeeId: 'EMP-BATCH', name: 'Batch One', phone: '+254700000021', active: false },
          { id: 'wrk_batch002', employeeId: 'emp-batch', name: 'Batch Two', phone: '+254700000022' },
          { id: 'wrk_unicode1', employeeId: 'EMP-UNICODE', name: 'Unicode Phone', phone: '٠١٢٣٤٥٦٧' }
        ]
      }
    }));
    assert.equal(res.ok, true, JSON.stringify(res.error));
    assert.equal(res.accepted.workers, 1);
    assert.deepEqual(res.rejected.map((r) => r.code), ['EMPLOYEE_ID_TAKEN', 'INVALID_INPUT']);
    assert.equal(res.workspace.workers.find((w) => w.id === 'wrk_batch001').employeeId, 'EMP-BATCH');
  });

  await t.test('face templates require recorded consent and public attendance omits employee IDs', () => {
    const noConsent = plain(api('sync', {
      token: state.ownerToken, eventsAfter: 0, lastSyncAt: '', templatesKnown: {},
      changes: { templates: [{ workerId: 'wrk_casual01', vectors: [b64Vector(21)] }] }
    }));
    assert.equal(noConsent.ok, true, JSON.stringify(noConsent.error));
    assert.equal(noConsent.accepted.templates, 0);
    assert.equal(noConsent.rejected[0].code, 'CONSENT_REQUIRED');
    const masterId = env.scriptsNamed('Master').id;
    assert.ok(!env.rows(masterId, 'FaceTemplates').some((r) => r[0] === 'wrk_casual01'));

    const consented = plain(api('sync', {
      token: state.ownerToken, eventsAfter: 0, lastSyncAt: '', templatesKnown: {},
      changes: {
        workers: [{ id: 'wrk_casual01', employeeId: 'EMP-CAROL', name: 'Carol Mwangi', consentAt: '2026-12-24T00:00:00.000Z' }],
        templates: [{ workerId: 'wrk_casual01', vectors: [b64Vector(21)] }]
      }
    }));
    assert.equal(consented.ok, true, JSON.stringify(consented.error));
    assert.equal(consented.accepted.workers, 1);
    assert.equal(consented.accepted.templates, 1);
    assert.equal(consented.workspace.workers.find((w) => w.id === 'wrk_casual01').consentAt, '2026-12-24T00:00:00.000Z');
    assert.ok(env.rows(masterId, 'FaceTemplates').some((r) => r[0] === 'wrk_casual01'));
    const carolTemplate = consented.templates.find((t) => t.workerId === 'wrk_casual01');
    assert.ok(carolTemplate);
    state.carolTemplateUpdatedAt = carolTemplate.updatedAt;

    const publicRows = env.rows(env.scriptsNamed('Public Attendance').id, 'Attendance');
    const flat = JSON.stringify(publicRows);
    assert.ok(!flat.includes('EMP-'));
    assert.ok(!flat.includes('+2547000000'));
  });

  await t.test('existing Workers sheets get the employeeId column and report workers needing IDs', () => {
    const master = env.scriptsNamed('Master');
    const sheet = master.getSheetByName('Workers');
    const originalRows = sheet.getRange(1, 1, sheet.getLastRow(), sheet.getLastColumn()).getValues();
    sheet.rows.forEach((r) => { r.length = 11; });

    const migrated = env.ctx.migrateWorkspace();
    assert.equal(migrated.ok, true);
    assert.equal(migrated.headerAdded, true);
    assert.ok(migrated.workersNeedingEmployeeId.some((w) => w.id === 'wrk_alice001'));
    assert.equal(env.rows(master.id, 'Workers')[0][11], 'employeeId');

    const second = env.ctx.migrateWorkspace();
    assert.equal(second.headerAdded, false);
    assert.ok(second.workersNeedingEmployeeId.some((w) => w.id === 'wrk_alice001'));

    // A normal sync lazily repairs the header too.
    sheet.getRange(1, 12).setValue('');
    sheet.rows.forEach((r) => { if (r.length === 12 && r[11] === '') r.length = 11; });
    const synced = plain(api('sync', { token: state.ownerToken, eventsAfter: 0, lastSyncAt: '', templatesKnown: {}, changes: {} }));
    assert.equal(synced.ok, true, JSON.stringify(synced.error));
    assert.equal(env.rows(master.id, 'Workers')[0][11], 'employeeId');

    // Restore the original rows for later tests.
    sheet.clear();
    sheet.getRange(1, 1, originalRows.length, originalRows[0].length).setValues(originalRows);
  });

  await t.test('owner manages team: validation, duplicate username, last-owner protection, PIN reset revokes sessions', () => {
    const noAuth = api('upsertUser', { token: state.ownerToken, user: { name: 'No Pin', username: 'nopin', role: 'admin', active: true } });
    assert.equal(noAuth.error.code, 'INVALID_PIN');
    const badUser = api('upsertUser', { token: state.ownerToken, user: { name: 'Bad', username: 'A!', role: 'admin', active: true, pin: '123456' } });
    assert.equal(badUser.error.code, 'INVALID_USERNAME');
    const op = plain(api('upsertUser', { token: state.ownerToken, user: { name: 'Peter Kamau', username: 'peter', role: 'operator', active: true, pin: '222222' } }));
    assert.equal(op.ok, true);
    assert.equal(op.users.length, 2);
    const admin = plain(api('upsertUser', { token: state.ownerToken, user: { name: 'Grace Achieng', username: 'grace', role: 'admin', active: true, pin: '333333' } }));
    assert.equal(admin.ok, true);
    assert.equal(admin.users.length, 3);
    state.operator = op.user;
    state.admin = admin.user;
    const dupName = api('upsertUser', { token: state.ownerToken, user: { name: 'Other', username: 'peter', role: 'operator', active: true, pin: '444444' } });
    assert.equal(dupName.error.code, 'USERNAME_TAKEN');

    const demoteSelf = api('upsertUser', { token: state.ownerToken, user: { id: state.ownerUser.id, name: 'Wanjiku Njoroge', username: 'wanjiku', role: 'admin', active: true } });
    assert.equal(demoteSelf.error.code, 'LAST_OWNER');
    const deactivateSelf = api('upsertUser', { token: state.ownerToken, user: { id: state.ownerUser.id, name: 'Wanjiku Njoroge', username: 'wanjiku', role: 'owner', active: false } });
    assert.equal(deactivateSelf.error.code, 'LAST_OWNER');

    const opLogin = plain(api('login', { username: 'peter', pin: '222222' }));
    const adminLogin = plain(api('login', { username: 'grace', pin: '333333' }));
    state.operatorToken = opLogin.token;
    state.adminToken = adminLogin.token;

    // Reset operator PIN: old sessions are revoked and old PIN stops working.
    const reset = plain(api('upsertUser', { token: state.ownerToken, user: { id: state.operator.id, name: 'Peter Kamau', username: 'peter', role: 'operator', active: true, pin: '555555' } }));
    assert.equal(reset.ok, true);
    assert.equal(api('sync', { token: state.operatorToken, eventsAfter: 0, changes: {} }).error.code, 'SESSION_REVOKED');
    assert.equal(api('login', { username: 'peter', pin: '222222' }).error.code, 'INVALID_CREDENTIALS');
    env.cache.clear();
    state.operatorToken = plain(api('login', { username: 'peter', pin: '555555' })).token;
  });

  await t.test('operator: can add/edit workers and events but not sites, archiving, pay, settings, payroll, voids, manual events or team', () => {
    const now = env.clock.now();
    const res = plain(api('sync', {
      token: state.operatorToken, eventsAfter: state.ownerCursor, lastSyncAt: state.ownerServerTime, templatesKnown: {},
      changes: {
        sites: [{ id: 'site_karen001', name: 'Karen Ridge Hijacked', address: 'Karen', active: false }],
        workers: [
          { id: 'wrk_casual01', name: 'Carol Mwangi', phone: '+254711111111', trade: 'Mason', dailyRate: 99999, overtimeRate: 5, active: true, siteIds: ['site_karen001', 'site_riverside1'] },
          { id: 'wrk_brian001', name: 'Brian Otieno', phone: '+254700000002', trade: 'Electrician', dailyRate: 1, overtimeRate: 1, active: true, siteIds: ['site_thikaroad1'] },
          { id: 'wrk_casual01', name: 'Carol Mwangi', active: false }
        ],
        events: [
          { id: 'evt_carol_in_1', workerId: 'wrk_casual01', siteId: 'site_karen001', type: 'IN', at: now - 30 * MIN, method: 'FACE', note: 'first day' },
          { id: 'evt_manual_bad', workerId: 'wrk_casual01', siteId: 'site_karen001', type: 'OUT', at: now - 20 * MIN, method: 'MANUAL', note: 'sneaky' }
        ],
        voids: [{ id: 'evt_bob_in_1', reason: 'not allowed' }],
        workspaceSettings: { companyName: 'Hijacked', recognitionThreshold: 0.85 },
        payrollSettings: { overtimeMultiplier: 3.0 }
      }
    }));
    assert.equal(res.ok, true, JSON.stringify(res.error));
    assert.equal(res.accepted.sites, 0);
    assert.equal(res.accepted.workers, 2);
    assert.equal(res.accepted.events, 1);
    assert.equal(res.accepted.workspaceSettings, 0);
    assert.equal(res.accepted.payrollSettings, 0);
    assert.equal(res.accepted.voids, 0);
    assert.deepEqual(res.rejected.map((r) => [r.entity, r.code]).sort(), [
      ['events', 'FORBIDDEN'], ['payrollSettings', 'FORBIDDEN'], ['sites', 'FORBIDDEN'],
      ['voids', 'FORBIDDEN'], ['workers', 'FORBIDDEN'], ['workspaceSettings', 'FORBIDDEN']
    ]);
    const w = res.workspace;
    assert.equal(res.user.id, state.operator.id);
    assert.equal(res.user.role, 'operator');
    const karen = w.sites.find((x) => x.id === 'site_karen001');
    assert.equal(karen.name, 'Karen Ridge'); // site write was rejected
    assert.equal(karen.active, true);
    assert.equal(w.workers.find((x) => x.id === 'wrk_casual01').active, true); // archive attempt was rejected
    // Pay fields absent (not merely null) for non-owners, and users/payrollSettings/private URL hidden.
    for (const worker of w.workers) {
      assert.ok(!('dailyRate' in worker), 'dailyRate leaked to operator');
      assert.ok(!('overtimeRate' in worker), 'overtimeRate leaked to operator');
      assert.ok(!('pinHash' in worker));
    }
    assert.equal(w.users, undefined);
    assert.equal(w.payrollSettings, undefined);
    assert.equal(w.org.payrollSheetUrl, undefined);
    assert.equal(w.org.name, 'Mafundi Works');
    assert.equal(w.workspaceSettings.companyName, 'Mafundi Works');
    assert.equal(w.events.find((e) => e.id === 'evt_carol_in_1').operatorName, 'Peter Kamau');
    const carolView = w.workers.find((x) => x.id === 'wrk_casual01');
    assert.equal(carolView.trade, 'Mason');
    assert.equal(carolView.phone, '+254711111111');
    assert.equal(w.cursor, 5); // 4 initial events + Carol's IN
    state.operatorCursorAfter = w.cursor;
    state.serverTimeAfterOperator = res.serverTime;

    assert.equal(api('payroll', { token: state.operatorToken }).error.code, 'FORBIDDEN');
    assert.equal(api('upsertUser', { token: state.operatorToken, user: { name: 'X Y', username: 'xyuser', role: 'admin', active: true, pin: '123456' } }).error.code, 'FORBIDDEN');

    // Owner sees real rates and that operator edits never changed pay.
    const ownerView = plain(api('sync', { token: state.ownerToken, eventsAfter: 999999, lastSyncAt: res.serverTime, templatesKnown: {}, changes: {} }));
    const carol = ownerView.workspace.workers.find((x) => x.id === 'wrk_casual01');
    const brian = ownerView.workspace.workers.find((x) => x.id === 'wrk_brian001');
    assert.equal(carol.dailyRate, null);
    assert.equal(carol.overtimeRate, null);
    assert.equal(ownerView.workspace.events.find((e) => e.id === 'evt_bob_in_1').voided, false);
    assert.equal(brian.dailyRate, 1500);
    assert.equal(brian.overtimeRate, 300);
    assert.equal(brian.phone, '+254700000002'); // operator edit of non-pay fields did apply
    assert.equal(ownerView.eventReset, true); // cursor 999999 > server cursor -> reset to recent 21 days
    assert.equal(ownerView.workspace.events.length, 5);
    state.cursorAfterOperator = ownerView.workspace.cursor;
    state.ownerServerTimeAfterOperator = ownerView.serverTime;
  });

  await t.test('admin: can void synced events and change workspace settings, cannot touch pay or team; void propagates incrementally', () => {
    const beforeVoidTime = state.ownerServerTimeAfterOperator;
    const res = plain(api('sync', {
      token: state.adminToken, eventsAfter: state.cursorAfterOperator, lastSyncAt: beforeVoidTime, templatesKnown: {},
      changes: {
        voids: [
          { id: 'evt_alice_open_1', reason: 'Duplicate scan at the wrong site' },
          { id: 'evt_missing0001', reason: 'Nope' }
        ],
        events: [{ id: 'evt_carol_manual1', workerId: 'wrk_casual01', siteId: 'site_karen001', type: 'OUT', at: env.clock.now() - 10 * MIN, method: 'MANUAL', note: 'paper sign-out' }],
        workspaceSettings: { recognitionThreshold: 0.62, defaultCamera: 'front' },
        payrollSettings: { standardDailyMinutes: 420 },
        workers: [{ id: 'wrk_alice001', name: 'Alice Wanjiku', trade: 'Plumber', dailyRate: 1, active: true }],
        templates: [{ workerId: 'wrk_alice001', vectors: [b64Vector(7), b64Vector(8), b64Vector(9)] }]
      }
    }));
    assert.equal(res.ok, true, JSON.stringify(res.error));
    assert.equal(res.accepted.voids, 1);
    assert.equal(res.accepted.events, 1);
    assert.equal(res.accepted.workspaceSettings, 1);
    assert.equal(res.accepted.payrollSettings, 0);
    assert.equal(res.accepted.workers, 1);
    assert.equal(res.accepted.templates, 1);
    assert.deepEqual(res.rejected.map((r) => [r.entity, r.code]).sort(), [['payrollSettings', 'FORBIDDEN'], ['voids', 'NOT_FOUND']]);
    const w = res.workspace;
    assert.equal(w.workspaceSettings.recognitionThreshold, 0.62);
    assert.equal(w.workspaceSettings.defaultCamera, 'front');
    assert.equal(w.workspaceSettings.haics, undefined);
    assert.equal(w.payrollSettings, undefined);
    assert.equal(w.users, undefined);
    assert.ok(!('dailyRate' in w.workers.find((x) => x.id === 'wrk_alice001')));
    const manual = w.events.find((e) => e.id === 'evt_carol_manual1');
    assert.equal(manual.method, 'MANUAL');
    assert.equal(manual.operatorName, 'Grace Achieng');
    assert.equal(manual.type, 'OUT');
    assert.equal(res.templates[0].workerId, 'wrk_alice001');
    assert.equal(res.templates[0].sampleCount, 3);
    assert.equal(w.cursor, 6);
    state.adminCursor = w.cursor;
    state.adminTime = res.serverTime;
    state.templateUpdatedAt = res.templates[0].updatedAt;

    // Public + master reflect the void immediately.
    const pubSheet = env.scriptsNamed('Public Attendance').id;
    const pub = env.rows(pubSheet, 'Attendance');
    const pubRow = pub.find((r) => r[9] === 'evt_alice_open_1');
    assert.equal(pubRow[8], 'Voided');
    assert.equal(pub.find((r) => r[9] === 'evt_carol_manual1')[6], 'Manual');
    const master = env.ctx.openMaster_();
    const ev = env.ctx.readEvents_(master).find((e) => e.id === 'evt_alice_open_1');
    assert.equal(ev.voided, true);
    assert.equal(ev.voidedBy, 'Grace Achieng');
    assert.equal(ev.voidReason, 'Duplicate scan at the wrong site');
    assert.ok(ev.voidedAt);

    // Incremental sync by owner receives the voided event even though its seq is old, plus new events.
    const inc = plain(api('sync', { token: state.ownerToken, eventsAfter: state.cursorAfterOperator, lastSyncAt: beforeVoidTime, templatesKnown: { wrk_alice001: state.templateUpdatedAt, wrk_casual01: state.carolTemplateUpdatedAt }, changes: {} }));
    const ids = inc.workspace.events.map((e) => e.id);
    assert.deepEqual(ids.sort(), ['evt_alice_open_1', 'evt_carol_manual1']);
    assert.equal(inc.workspace.events.find((e) => e.id === 'evt_alice_open_1').voided, true);
    assert.equal(inc.templates.length, 0);
    assert.equal(inc.workspace.workers.find((x) => x.id === 'wrk_alice001').dailyRate, 1000);

    // Public sheet still exposes only the 10 safe columns.
    for (const row of pub) {
      const cells = row.slice(0, 10);
      assert.ok(!JSON.stringify(cells).includes('1500'));
    }
  });

  await t.test('owner payroll computes from master events, writes private Rates and Weekly Pay, and upserts by week', () => {
    const now = env.clock.now();
    const weekStart = mondayOf(now);
    const first = plain(api('payroll', { token: state.ownerToken, weekStart }));
    assert.equal(first.ok, true, JSON.stringify(first.error));
    assert.equal(first.weekStart, weekStart);
    assert.equal(first.currency, 'KES');
    assert.equal(first.rows.length, 2); // Alice & Brian; Carol is unsalaried
    assert.equal(first.excludedUnsalaried, 1);
    const alice = first.rows.find((r) => r.workerId === 'wrk_alice001');
    const bob = first.rows.find((r) => r.workerId === 'wrk_brian001');
    assert.equal(alice.daysWorked, 1);
    assert.equal(alice.minutes, 120);
    assert.equal(alice.overtimeMinutes, 0);
    assert.equal(alice.basePay, 1000);
    assert.equal(alice.totalPay, 1000);
    assert.equal(alice.overtimeRateDerived, true);
    assert.equal(alice.overtimeRate, 187.5);
    assert.equal(bob.daysWorked, 1);
    assert.ok(bob.minutes >= 120 && bob.minutes < 180, `bob minutes ${bob.minutes}`);
    assert.ok(bob.flags.includes('running'));
    assert.equal(bob.basePay, 1500);
    assert.equal(bob.overtimeMinutes, 0);
    assert.equal(bob.totalPay, 1500);
    assert.equal(bob.overtimeRate, 300);
    assert.equal(first.totals.totalPay, 2500);
    assert.ok(first.payrollSheetUrl.includes(env.scriptsNamed('Payroll').id));
    assert.equal(first.standardDailyMinutes, 480);
    assert.equal(first.overtimeMultiplier, 1.5);

    const payrollSs = env.scriptsNamed('Payroll');
    const rates = env.rows(payrollSs.id, 'Rates');
    assert.equal(rates.length, 3); // header + 2 paid workers
    assert.deepEqual(rates[1].slice(0, 5), ['wrk_alice001', 'Alice Wanjiku', 'Plumber', 1000, 187.5]);
    assert.equal(rates[1][5], 'Derived');
    assert.equal(rates[2][5], 'Custom');
    const weekly = env.rows(payrollSs.id, 'Weekly Pay');
    assert.equal(weekly.length, 3); // header + 2 rows
    assert.equal(weekly[0][12], 'Total Pay');
    assert.equal(weekly[1][0], weekStart);
    assert.equal(weekly[1][12], 1000);
    assert.equal(weekly[2][12], 1500);

    // Second call upserts rather than duplicating rows.
    const second = plain(api('payroll', { token: state.ownerToken, weekStart }));
    const weekly2 = env.rows(payrollSs.id, 'Weekly Pay');
    assert.equal(weekly2.length, 3);
    assert.equal(second.totals.totalPay, 2500);

    // A different week returns empty rows and an empty totals block, without disturbing the existing week.
    const otherWeek = '2025-12-29';
    const empty = plain(api('payroll', { token: state.ownerToken, weekStart: otherWeek }));
    assert.equal(empty.ok, true);
    assert.equal(empty.rows.length, 0);
    assert.equal(empty.totals.totalPay, 0);
    assert.equal(env.rows(payrollSs.id, 'Weekly Pay').length, 3);

    // Bad week input.
    assert.equal(api('payroll', { token: state.ownerToken, weekStart: '2026-01-06' }).error.code, 'INVALID_WEEK');
    assert.equal(api('payroll', { token: state.ownerToken, weekStart: 'tomorrow' }).error.code, 'INVALID_WEEK');
    // Defaults to current week.
    const defaulted = plain(api('payroll', { token: state.ownerToken }));
    assert.equal(defaulted.weekStart, weekStart);
  });

  await t.test('owner can disable payroll; miscalculated or malformed settings are clamped; daily rollup refreshes sheet', () => {
    const now = env.clock.now();
    const weekStart = mondayOf(now);
    const off = plain(api('sync', { token: state.ownerToken, eventsAfter: 999999, lastSyncAt: state.adminTime, templatesKnown: {}, changes: { payrollSettings: { payrollEnabled: false } } }));
    assert.equal(off.accepted.payrollSettings, 1);
    assert.equal(off.workspace.payrollSettings.payrollEnabled, false);
    assert.equal(api('payroll', { token: state.ownerToken, weekStart }).error.code, 'PAYROLL_DISABLED');
    env.logs.length = 0;
    env.ctx.dailyRollup_();
    assert.ok(env.logs.some((l) => l.includes('turned off')));

    const onWeird = plain(api('sync', {
      token: state.ownerToken, eventsAfter: 999999, lastSyncAt: off.serverTime, templatesKnown: {},
      changes: { payrollSettings: { payrollEnabled: true, standardDailyMinutes: 9999, overtimeMultiplier: 0.1 } }
    }));
    assert.deepEqual(onWeird.workspace.payrollSettings, { payrollEnabled: true, standardDailyMinutes: 720, overtimeMultiplier: 1, weekStart: 'monday' });
    const after = plain(api('payroll', { token: state.ownerToken, weekStart }));
    assert.equal(after.ok, true);
    // With 12h standard day and 1.0x overtime, Bob's running shift has no overtime; base pay unchanged.
    assert.equal(after.rows.find((r) => r.workerId === 'wrk_brian001').overtimeMinutes, 0);
    assert.equal(after.totals.totalPay, 2500);

    env.logs.length = 0;
    env.ctx.dailyRollup_();
    assert.ok(env.logs.some((l) => l.includes('KaziPulse daily rollup')));
    // Restore defaults via a merge-friendly update (unspecified keys keep current values).
    const restored = plain(api('sync', { token: state.ownerToken, eventsAfter: 999999, lastSyncAt: after.serverTime, templatesKnown: {}, changes: { payrollSettings: { standardDailyMinutes: 480, overtimeMultiplier: 1.5 } } }));
    assert.equal(restored.workspace.payrollSettings.standardDailyMinutes, 480);
    assert.equal(restored.workspace.payrollSettings.payrollEnabled, true);

    // Workspace setting clamping.
    const clamp = plain(api('sync', { token: state.ownerToken, eventsAfter: 999999, lastSyncAt: restored.serverTime, templatesKnown: {}, changes: { workspaceSettings: { recognitionThreshold: 9, companyName: '  ', currency: 'k', haptics: 'yes' } } }));
    assert.equal(clamp.workspace.workspaceSettings.recognitionThreshold, 0.85);
    assert.equal(clamp.workspace.workspaceSettings.companyName, 'My Company');
    assert.equal(clamp.workspace.workspaceSettings.currency, 'KES');
    assert.equal(clamp.workspace.workspaceSettings.haptics, false);
  });

  await t.test('role changes reach existing sessions: demoted admin is told on next sync and loses write power', () => {
    const demote = plain(api('upsertUser', {
      token: state.ownerToken,
      user: { id: state.admin.id, name: state.admin.name, username: state.admin.username, role: 'operator', active: true }
    }));
    assert.equal(demote.ok, true, JSON.stringify(demote.error));
    assert.equal(demote.user.role, 'operator');
    const res = plain(api('sync', {
      token: state.adminToken, eventsAfter: 999999, lastSyncAt: state.adminTime, templatesKnown: {},
      changes: { sites: [{ id: 'site_karen001', name: 'Grace Was Here', address: '', active: true }] }
    }));
    assert.equal(res.ok, true, JSON.stringify(res.error));
    assert.equal(res.user.id, state.admin.id);
    assert.equal(res.user.role, 'operator'); // client refreshes its cached role from this
    assert.equal(res.accepted.sites, 0);
    assert.deepEqual(res.rejected.map((r) => [r.entity, r.code]), [['sites', 'FORBIDDEN']]);
    assert.equal(res.workspace.payrollSettings, undefined);
    assert.equal(res.workspace.users, undefined);
    assert.ok(!('dailyRate' in res.workspace.workers.find((w) => w.id === 'wrk_brian001')));
    // Restore for any later checks (none depend on admin privileges).
    api('upsertUser', { token: state.ownerToken, user: { id: state.admin.id, name: state.admin.name, username: state.admin.username, role: 'admin', active: true } });
  });

  await t.test('online events are stamped with server time; offline and manual events keep device time', () => {
    env.clock.advance(5 * MIN);
    const stampedAt = env.clock.now();
    const offlineAt = stampedAt - 12 * MIN;
    const manualAt = stampedAt - 4 * MIN;
    const res = plain(api('sync', {
      token: state.ownerToken, eventsAfter: 0, lastSyncAt: state.ownerServerTime, templatesKnown: {},
      changes: {
        events: [
          // Online: the device's clock value is deliberately wrong and must be ignored.
          { id: 'evt_online_time1', workerId: 'wrk_brian001', siteId: 'site_thikaroad1', type: 'OUT', at: 1000, timeSource: 'SERVER', method: 'FACE', note: 'online scan' },
          { id: 'evt_offline_time1', workerId: 'wrk_brian001', siteId: 'site_thikaroad1', type: 'OUT', at: offlineAt, timeSource: 'DEVICE', method: 'FACE', note: 'offline scan' },
          // Manual entries never use a server stamp even if a client claims SERVER.
          { id: 'evt_manual_time1', workerId: 'wrk_alice001', siteId: 'site_riverside1', type: 'IN', at: manualAt, timeSource: 'SERVER', method: 'MANUAL', note: 'manual entry' }
        ]
      }
    }));
    assert.equal(res.ok, true, JSON.stringify(res.error));
    assert.equal(res.accepted.events, 3);
    const events = res.workspace.events;
    const online = events.find((e) => e.id === 'evt_online_time1');
    const offline = events.find((e) => e.id === 'evt_offline_time1');
    const manual = events.find((e) => e.id === 'evt_manual_time1');
    assert.equal(online.at, stampedAt);
    assert.equal(online.timeSource, 'SERVER');
    assert.equal(offline.at, offlineAt);
    assert.equal(offline.timeSource, 'DEVICE');
    assert.equal(manual.at, manualAt);
    assert.equal(manual.timeSource, 'DEVICE');

    // The public Attendance row uses the final (server) event time in Nairobi.
    const pub = env.rows(env.scriptsNamed('Public Attendance').id, 'Attendance');
    const localTime = (ms) => new Date(ms + 180 * MIN).toISOString().slice(11, 16);
    const pubOnline = pub.find((r) => r[9] === 'evt_online_time1');
    const pubOffline = pub.find((r) => r[9] === 'evt_offline_time1');
    assert.equal(pubOnline[0], localDate(stampedAt));
    assert.equal(pubOnline[1], localTime(stampedAt));
    assert.equal(pubOffline[0], localDate(offlineAt));
    assert.equal(pubOffline[1], localTime(offlineAt));

    // Master Events persists the source in column 20 (appended without shifting existing columns).
    const eventRows = env.rows(env.scriptsNamed('Master').id, 'Events');
    assert.equal(eventRows[0].length, 20);
    assert.equal(eventRows[0][19], 'timeSource');
    const onlineRow = eventRows.find((r) => r[1] === 'evt_online_time1');
    assert.equal(onlineRow[8], stampedAt);
    assert.equal(onlineRow[19], 'SERVER');
    const offlineRow = eventRows.find((r) => r[1] === 'evt_offline_time1');
    assert.equal(offlineRow[8], offlineAt);
    assert.equal(offlineRow[19], 'DEVICE');
  });

  await t.test('rebuildPublicSheet reconstructs the public log; setOwnerPin rotates PIN and signs sessions out', () => {
    const pub = env.scriptsNamed('Public Attendance');
    const before = env.rows(pub.id, 'Attendance');
    pub.getSheetByName('Attendance').clear();
    const rebuilt = env.ctx.rebuildPublicSheet();
    assert.equal(rebuilt.ok, true);
    assert.equal(rebuilt.events, before.length - 1);
    const after = env.rows(pub.id, 'Attendance');
    assert.deepEqual(after.map((r) => r[9]), before.map((r) => r[9]));
    assert.equal(after.find((r) => r[9] === 'evt_alice_open_1')[8], 'Voided');

    const oldToken = state.ownerToken;
    env.ctx.setOwnerPin('wanjiku', '909090');
    assert.throws(() => env.ctx.setOwnerPin('nobody', '909090'), /No user/);
    assert.equal(api('sync', { token: oldToken, eventsAfter: 0, changes: {} }).error.code, 'SESSION_REVOKED');
    env.cache.clear();
    assert.equal(api('login', { username: 'wanjiku', pin: '123456' }).error.code, 'INVALID_CREDENTIALS');
    const fresh = plain(api('login', { username: 'wanjiku', pin: '909090' }));
    assert.equal(fresh.ok, true);
    assert.equal(fresh.user.role, 'owner');
  });
});
