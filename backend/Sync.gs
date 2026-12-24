/**
 * KaziPulse backend — offline-first sync.
 *
 * The app sends local changes, then receives the canonical workspace snapshot,
 * changed face templates and new/updated events in one round trip.
 */

/* ------------------------------------------------------------------ */
/* Sheet readers                                                        */
/* ------------------------------------------------------------------ */

function readSites_(master) {
  return readDataRows_(getSheet_(master, KP.MASTER_SHEETS.SITES))
    .map(siteFromRow_)
    .filter(function (s) { return s.id.length > 0; });
}

function readWorkers_(master) {
  return readDataRows_(getSheet_(master, KP.MASTER_SHEETS.WORKERS))
    .map(workerFromRow_)
    .filter(function (w) { return w.id.length > 0; });
}

function templateFromRow_(r) {
  var vectors = String(r[3] || '').split('\n').map(function (s) { return s.trim(); }).filter(function (s) { return s.length > 0; });
  return {
    workerId: String(r[0] || ''),
    updatedAt: r[1] instanceof Date ? r[1].toISOString() : String(r[1] || ''),
    sampleCount: Number(r[2]) || vectors.length,
    vectors: vectors
  };
}

function templateToRow_(t) {
  return [t.workerId, t.updatedAt, t.sampleCount, (t.vectors || []).join('\n')];
}

function readTemplates_(master) {
  return readDataRows_(getSheet_(master, KP.MASTER_SHEETS.TEMPLATES))
    .map(templateFromRow_)
    .filter(function (t) { return t.workerId.length > 0; });
}

function readEvents_(master) {
  return readDataRows_(getSheet_(master, KP.MASTER_SHEETS.EVENTS))
    .map(function (r, i) { return eventFromRow_(r, i + 2); })
    .filter(function (e) { return e.id.length > 0; });
}

/** Row for the public Attendance tab. No pay, phone or face data ever appears here. */
function publicEventRow_(ev) {
  if (!ev || !ev.id) return null;
  var localIso = new Date(Number(ev.at) + KP.TZ_OFFSET_MINUTES * 60000).toISOString();
  return [
    localIso.slice(0, 10),
    localIso.slice(11, 16),
    ev.workerName,
    ev.trade,
    ev.siteName,
    ev.type === 'IN' ? 'In' : 'Out',
    ev.method === 'MANUAL' ? 'Manual' : 'Face',
    ev.operatorName,
    ev.voided ? 'Voided' : 'Recorded',
    ev.id
  ];
}

function eventToMasterRow_(ev) {
  return [
    ev.seq, ev.id, ev.workerId, ev.workerName, ev.trade, ev.siteId, ev.siteName,
    ev.type, ev.at, ev.method, ev.operatorId, ev.operatorName, ev.deviceId, ev.note,
    ev.voided === true, ev.voidedBy || '', ev.voidedAt || '', ev.voidReason || '', ev.createdAt || '',
    ev.timeSource === 'SERVER' ? 'SERVER' : 'DEVICE'
  ];
}

/* ------------------------------------------------------------------ */
/* Validation                                                           */
/* ------------------------------------------------------------------ */

function noteRejection_(rejected, entity, id, err) {
  var isApi = err && err.isApiError;
  rejected.push({
    entity: entity,
    id: id === null || id === undefined ? '' : String(id),
    code: isApi ? err.kpCode : 'INVALID_INPUT',
    message: isApi ? err.message : 'This change was not valid.'
  });
}

function normalizeSiteInput_(raw) {
  if (!raw || typeof raw !== 'object') throw apiError_('INVALID_INPUT', 'Invalid site.');
  var id = cleanId_(raw.id, 'site id');
  var name = sanitizeText_(raw.name, 80);
  if (name.length < 2) throw apiError_('INVALID_INPUT', 'Site name is required.');
  return { id: id, name: name, address: sanitizeText_(raw.address, 160), active: raw.active !== false };
}

function parseRate_(value, label) {
  if (value === null || value === undefined || value === '') return null;
  var n = Number(value);
  if (!isFinite(n) || n < 0 || n > 100000000) {
    throw apiError_('INVALID_INPUT', label + ' must be zero or a positive number.');
  }
  return Math.round(n * 100) / 100;
}

function normalizeWorkerInput_(raw, existing, sitesById, isOwner, workers) {
  if (!raw || typeof raw !== 'object') throw apiError_('INVALID_INPUT', 'Invalid worker.');
  var id = cleanId_(raw.id, 'worker id');
  var name = sanitizeText_(raw.name, 80);
  if (name.length < 2) throw apiError_('INVALID_INPUT', 'Worker name is required.');

  var employeeIdRaw = raw.employeeId !== undefined ? raw.employeeId : (existing ? (existing.employeeId || '') : '');
  var employeeId = sanitizeText_(employeeIdRaw, 200);
  if (employeeId.length === 0) throw apiError_('INVALID_INPUT', 'Employee ID is required.');
  if (employeeId.length > 40) throw apiError_('INVALID_INPUT', 'Employee ID must be 40 characters or fewer.');
  var employeeList = workers || [];
  for (var wi = 0; wi < employeeList.length; wi++) {
    var other = employeeList[wi];
    if (!other || other.id === id) continue;
    if (String(other.employeeId || '').trim().toLowerCase() === employeeId.toLowerCase()) {
      throw apiError_('EMPLOYEE_ID_TAKEN', 'That employee ID is already assigned to another person.');
    }
  }

  var phoneRaw = raw.phone !== undefined ? raw.phone : (existing ? (existing.phone || '') : '');
  var phone = sanitizeText_(phoneRaw, 200);
  if (phone.length > 40) throw apiError_('INVALID_INPUT', 'Mobile number must be 40 characters or fewer.');
  var phoneDigits = phone.replace(/[^0-9]/g, '');
  if (phoneDigits.length < 7 || phoneDigits.length > 15) {
    throw apiError_('INVALID_INPUT', 'A valid mobile number is required (7 to 15 digits).');
  }

  var siteIds;
  if (raw.siteIds === undefined) {
    siteIds = existing ? (existing.siteIds || []).slice() : [];
  } else {
    if (!Array.isArray(raw.siteIds)) throw apiError_('INVALID_INPUT', 'siteIds must be a list.');
    siteIds = [];
    raw.siteIds.forEach(function (sid) {
      var clean = cleanId_(sid, 'site id');
      if (!sitesById[clean]) throw apiError_('INVALID_SITE', 'That site does not exist.');
      if (siteIds.indexOf(clean) === -1) siteIds.push(clean);
    });
  }

  var dailyRate;
  var overtimeRate;
  if (isOwner) {
    dailyRate = raw.dailyRate === undefined
      ? (existing ? existing.dailyRate : null)
      : parseRate_(raw.dailyRate, 'Daily rate');
    overtimeRate = raw.overtimeRate === undefined
      ? (existing ? existing.overtimeRate : null)
      : parseRate_(raw.overtimeRate, 'Overtime rate');
  } else {
    // Non-owners can never set pay. Existing pay stays untouched.
    dailyRate = existing ? existing.dailyRate : null;
    overtimeRate = existing ? existing.overtimeRate : null;
  }

  return {
    id: id,
    name: name,
    phone: phone,
    trade: sanitizeText_(raw.trade !== undefined ? raw.trade : (existing ? existing.trade : ''), 60),
    dailyRate: dailyRate,
    overtimeRate: overtimeRate,
    active: raw.active !== undefined ? raw.active !== false : (existing ? existing.active : true),
    siteIds: siteIds,
    consentAt: sanitizeText_(raw.consentAt !== undefined ? raw.consentAt : (existing ? existing.consentAt : ''), 40),
    notes: sanitizeText_(raw.notes !== undefined ? raw.notes : (existing ? existing.notes : ''), 500),
    employeeId: employeeId
  };
}

function normalizeVectorB64_(value) {
  var s = String(value || '').trim();
  if (s.length < 4 || s.length > 2000 || s.length % 4 !== 0) {
    throw apiError_('INVALID_TEMPLATE', 'Each face sample must be a valid embedding.');
  }
  var bytes;
  try {
    bytes = Utilities.base64Decode(s);
  } catch (e) {
    throw apiError_('INVALID_TEMPLATE', 'Each face sample must be valid base64 data.');
  }
  if (!bytes || bytes.length !== 768) {
    throw apiError_('INVALID_TEMPLATE', 'Each face sample must hold 192 numbers.');
  }
  var view = new DataView(new ArrayBuffer(768));
  for (var i = 0; i < 768; i++) view.setUint8(i, bytes[i] & 0xff);
  var norm = 0;
  for (var j = 0; j < 192; j++) {
    var f = view.getFloat32(j * 4, true);
    if (!isFinite(f)) throw apiError_('INVALID_TEMPLATE', 'Face sample contains an invalid number.');
    norm += f * f;
  }
  if (!(norm > 0.2 && norm < 5.0)) {
    throw apiError_('INVALID_TEMPLATE', 'Face sample is not a normalized embedding.');
  }
  return s;
}

function normalizeEventInput_(raw, workerById, siteById, auth, nowIso, nowMs) {
  if (!raw || typeof raw !== 'object') throw apiError_('INVALID_INPUT', 'Invalid event.');
  var id = cleanId_(raw.id, 'event id');
  var workerId = cleanId_(raw.workerId, 'worker id');
  var siteId = cleanId_(raw.siteId, 'site id');
  var worker = workerById[workerId];
  if (!worker) throw apiError_('UNKNOWN_WORKER', 'That worker no longer exists on the server.');
  if (worker.active === false) throw apiError_('INACTIVE_WORKER', 'That worker is archived on the server.');
  var site = siteById[siteId];
  if (!site) throw apiError_('UNKNOWN_SITE', 'That site no longer exists on the server.');
  if (site.active === false) throw apiError_('INACTIVE_SITE', 'That site is closed on the server.');
  var type = raw.type === 'OUT' ? 'OUT' : (raw.type === 'IN' ? 'IN' : '');
  if (!type) throw apiError_('INVALID_EVENT', 'Event type must be IN or OUT.');
  var method = raw.method === 'MANUAL' ? 'MANUAL' : 'FACE';
  if (method === 'MANUAL' && auth.user.role === 'operator') {
    throw apiError_('FORBIDDEN', 'Only an owner or admin can add manual attendance.');
  }
  // Online scans are stamped with the server clock (internet time). Only offline
  // scans keep the timestamp recorded on the device. Manual entries keep their chosen time.
  var timeSource = raw.timeSource === 'SERVER' && method !== 'MANUAL' ? 'SERVER' : 'DEVICE';
  var at;
  if (timeSource === 'SERVER') {
    at = nowMs;
  } else {
    at = Number(raw.at);
    if (!isFinite(at) || at < 1577836800000 || at > nowMs + 24 * 60 * 60 * 1000) {
      throw apiError_('INVALID_EVENT', 'Event time is not valid.');
    }
  }
  return {
    id: id,
    workerId: workerId,
    workerName: worker.name,
    trade: worker.trade || '',
    siteId: siteId,
    siteName: site.name,
    type: type,
    at: at,
    method: method,
    operatorId: auth.user.id,
    operatorName: auth.user.name,
    deviceId: String(auth.sessionRow[5] || ''),
    note: sanitizeText_(raw.note, 140),
    voided: false,
    voidedBy: '',
    voidedAt: '',
    voidReason: '',
    createdAt: nowIso,
    timeSource: timeSource
  };
}

/* ------------------------------------------------------------------ */
/* Sync handler                                                         */
/* ------------------------------------------------------------------ */

function emptyAccepted_() {
  return { sites: 0, workers: 0, templates: 0, events: 0, voids: 0, workspaceSettings: 0, payrollSettings: 0 };
}

function handleSync_(body, auth) {
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) throw apiError_('BUSY', 'The server is busy. Try again in a moment.');
  try {
    var master = auth.master;
    var now = new Date();
    var nowIso = now.toISOString();
    var nowMs = now.getTime();
    ensureWorkersHeader_(master);
    var settings = readSettings_(master);
    var isOwner = auth.user.role === 'owner';
    var isAdminOrOwner = auth.user.role === 'owner' || auth.user.role === 'admin';
    var accepted = emptyAccepted_();
    var rejected = [];
    var changes = body.changes && typeof body.changes === 'object' ? body.changes : {};

    /* ---------------- sites ---------------- */
    var sites = readSites_(master);
    var sitesById = {};
    sites.forEach(function (s) { sitesById[s.id] = s; });
    var sitesDirty = false;
    if (Array.isArray(changes.sites)) {
      changes.sites.forEach(function (raw) {
        try {
          if (!isAdminOrOwner) throw apiError_('FORBIDDEN', 'Only an owner or admin can manage sites.');
          var site = normalizeSiteInput_(raw);
          site.updatedAt = nowIso;
          if (sitesById[site.id]) {
            for (var i = 0; i < sites.length; i++) if (sites[i].id === site.id) sites[i] = site;
          } else {
            sites.push(site);
          }
          sitesById[site.id] = site;
          sitesDirty = true;
          accepted.sites++;
        } catch (err) {
          noteRejection_(rejected, 'sites', raw && raw.id, err);
        }
      });
      if (sitesDirty) {
        writeDataRows_(getSheet_(master, KP.MASTER_SHEETS.SITES), sites.map(siteToRow_));
      }
    }

    /* ---------------- workers ---------------- */
    var workers = readWorkers_(master);
    var workersById = {};
    workers.forEach(function (w) { workersById[w.id] = w; });
    var workersDirty = false;
    if (Array.isArray(changes.workers)) {
      changes.workers.forEach(function (raw) {
        try {
          var existing = raw && raw.id ? workersById[String(raw.id)] : null;
          if (!isAdminOrOwner && raw && typeof raw === 'object' && raw.active !== undefined) {
            var wantedActive = raw.active !== false;
            var currentActive = existing ? existing.active !== false : true;
            if (wantedActive !== currentActive) {
              throw apiError_('FORBIDDEN', 'Only an owner or admin can archive or restore people.');
            }
          }
          var worker = normalizeWorkerInput_(raw, existing || null, sitesById, isOwner, workers);
          worker.updatedAt = nowIso;
          if (existing) {
            for (var i = 0; i < workers.length; i++) if (workers[i].id === worker.id) workers[i] = worker;
          } else {
            workers.push(worker);
          }
          workersById[worker.id] = worker;
          workersDirty = true;
          accepted.workers++;
        } catch (err) {
          noteRejection_(rejected, 'workers', raw && raw.id, err);
        }
      });
      if (workersDirty) {
        writeDataRows_(getSheet_(master, KP.MASTER_SHEETS.WORKERS), workers.map(workerToRow_));
      }
    }

    /* ---------------- face templates ---------------- */
    var templates = readTemplates_(master);
    var templatesDirty = false;
    if (Array.isArray(changes.templates)) {
      changes.templates.forEach(function (raw) {
        try {
          if (!raw || typeof raw !== 'object') throw apiError_('INVALID_TEMPLATE', 'Invalid face template.');
          var workerId = cleanId_(raw.workerId, 'worker id');
          var tplWorker = workersById[workerId];
          if (!tplWorker) throw apiError_('UNKNOWN_WORKER', 'That worker does not exist on the server.');
          if (!String(tplWorker.consentAt || '').trim()) {
            throw apiError_('CONSENT_REQUIRED', 'Record the person\'s consent before saving face data.');
          }
          var vectors = raw.vectors;
          if (!Array.isArray(vectors) || vectors.length < 1 || vectors.length > 5) {
            throw apiError_('INVALID_TEMPLATE', 'A face template needs 1 to 5 samples.');
          }
          var cleanVectors = vectors.map(normalizeVectorB64_);
          var tpl = {
            workerId: workerId,
            updatedAt: nowIso,
            sampleCount: cleanVectors.length,
            vectors: cleanVectors
          };
          var replaced = false;
          for (var i = 0; i < templates.length; i++) {
            if (templates[i].workerId === workerId) {
              templates[i] = tpl;
              replaced = true;
              break;
            }
          }
          if (!replaced) templates.push(tpl);
          templatesDirty = true;
          accepted.templates++;
        } catch (err) {
          noteRejection_(rejected, 'templates', raw && raw.workerId, err);
        }
      });
      if (templatesDirty) {
        writeDataRows_(getSheet_(master, KP.MASTER_SHEETS.TEMPLATES), templates.map(templateToRow_));
      }
    }

    /* ---------------- events ---------------- */
    var existingEvents = readEvents_(master);
    var existingEventIds = {};
    var maxSeq = 0;
    existingEvents.forEach(function (e) {
      existingEventIds[e.id] = true;
      if (e.seq > maxSeq) maxSeq = e.seq;
    });
    var nextSeq = maxSeq + 1;
    var newEvents = [];
    if (Array.isArray(changes.events)) {
      changes.events.forEach(function (raw) {
        try {
          if (!raw || typeof raw !== 'object') throw apiError_('INVALID_INPUT', 'Invalid event.');
          var eventId = cleanId_(raw.id, 'event id');
          if (existingEventIds[eventId]) {
            // Idempotent retry: the event already exists server-side.
            accepted.events++;
            return;
          }
          var event = normalizeEventInput_(raw, workersById, sitesById, auth, nowIso, nowMs);
          event.seq = nextSeq++;
          existingEventIds[event.id] = true;
          newEvents.push(event);
        } catch (err) {
          noteRejection_(rejected, 'events', raw && raw.id, err);
        }
      });
      if (newEvents.length) {
        appendRows_(getSheet_(master, KP.MASTER_SHEETS.EVENTS), newEvents.map(eventToMasterRow_));
        var publicRows = newEvents.map(publicEventRow_).filter(function (r) { return r !== null; });
        if (publicRows.length) appendRows_(getSheet_(openPublic_(), 'Attendance'), publicRows);
        accepted.events += newEvents.length;
      }
    }

    /* ---------------- voids ---------------- */
    if (Array.isArray(changes.voids) && changes.voids.length) {
      var eventSheet = getSheet_(master, KP.MASTER_SHEETS.EVENTS);
      var eventRows = readDataRows_(eventSheet);
      var eventRowByIndex = {};
      // Rows are in the same order as readEvents_; index i maps to sheet row i + 2.
      for (var ei = 0; ei < eventRows.length; ei++) {
        var eid = String(eventRows[ei][1] || '');
        if (eid) eventRowByIndex[eid] = ei;
      }
      var voidedIds = [];
      changes.voids.forEach(function (raw) {
        try {
          if (!isAdminOrOwner) throw apiError_('FORBIDDEN', 'Only an owner or admin can void attendance.');
          if (!raw || typeof raw !== 'object') throw apiError_('INVALID_INPUT', 'Invalid void request.');
          var vid = cleanId_(raw.id, 'event id');
          var rowIdx = eventRowByIndex[vid];
          if (rowIdx === undefined) throw apiError_('NOT_FOUND', 'That event is no longer on the server.');
          if (toBool_(eventRows[rowIdx][14])) {
            accepted.voids++;
            return;
          }
          eventRows[rowIdx][14] = true;
          eventRows[rowIdx][15] = auth.user.name;
          eventRows[rowIdx][16] = nowIso;
          eventRows[rowIdx][17] = sanitizeText_(raw.reason, 140) || 'Voided';
          // Columns 15–18 (1-based) are voided, voidedBy, voidedAt, voidReason.
          eventSheet.getRange(rowIdx + 2, 15, 1, 4).setValues([[
            true, auth.user.name, nowIso, eventRows[rowIdx][17]
          ]]);
          voidedIds.push(vid);
          accepted.voids++;
        } catch (err) {
          noteRejection_(rejected, 'voids', raw && raw.id, err);
        }
      });
      if (voidedIds.length) {
        var publicSheet = getSheet_(openPublic_(), 'Attendance');
        var publicData = readDataRows_(publicSheet);
        for (var pi = 0; pi < publicData.length; pi++) {
          var pubId = String(publicData[pi][9] || '');
          if (voidedIds.indexOf(pubId) !== -1) {
            publicSheet.getRange(pi + 2, 9).setValue('Voided');
          }
        }
      }
    }

    /* ---------------- settings ---------------- */
    if (changes.workspaceSettings !== undefined && changes.workspaceSettings !== null) {
      if (!isAdminOrOwner) {
        noteRejection_(rejected, 'workspaceSettings', 'workspaceSettings', apiError_('FORBIDDEN', 'Only an owner or admin can change workspace settings.'));
      } else {
        try {
          settings.workspace = sanitizeWorkspaceSettings_(changes.workspaceSettings, settings.workspace);
          writeSetting_(master, 'workspace', settings.workspace);
          accepted.workspaceSettings = 1;
        } catch (err) {
          noteRejection_(rejected, 'workspaceSettings', 'workspaceSettings', err);
        }
      }
    }
    if (changes.payrollSettings !== undefined && changes.payrollSettings !== null) {
      if (!isOwner) {
        noteRejection_(rejected, 'payrollSettings', 'payrollSettings', apiError_('FORBIDDEN', 'Only the owner can change payroll settings.'));
      } else {
        try {
          settings.payroll = sanitizePayrollSettings_(changes.payrollSettings, settings.payroll);
          writeSetting_(master, 'payroll', settings.payroll);
          accepted.payrollSettings = 1;
        } catch (err) {
          noteRejection_(rejected, 'payrollSettings', 'payrollSettings', err);
        }
      }
    }

    /* ---------------- response snapshot ---------------- */
    var allEvents = readEvents_(master);
    var cursor = 0;
    allEvents.forEach(function (e) { if (e.seq > cursor) cursor = e.seq; });

    var requestedCursor = Number(body.eventsAfter);
    if (!isFinite(requestedCursor) || requestedCursor < 0) requestedCursor = 0;
    var reset = requestedCursor <= 0 || requestedCursor > cursor;
    var outEvents;
    if (reset) {
      var cutoff = nowMs - KP.RECENT_EVENTS_DAYS * 24 * 60 * 60 * 1000;
      outEvents = allEvents.filter(function (e) {
        var createdMs = Date.parse(e.createdAt || '');
        return e.at >= cutoff || (isFinite(createdMs) && createdMs >= cutoff);
      });
    } else {
      var lastSyncMs = Date.parse(String(body.lastSyncAt || ''));
      if (!isFinite(lastSyncMs)) lastSyncMs = 0;
      outEvents = allEvents.filter(function (e) {
        if (e.seq > requestedCursor) return true;
        if (e.voided && lastSyncMs > 0) {
          var voidedMs = Date.parse(e.voidedAt || '');
          return isFinite(voidedMs) && voidedMs >= lastSyncMs;
        }
        return false;
      });
    }
    outEvents.sort(function (a, b) { return a.seq - b.seq; });

    var templatesMeta = {};
    templates.forEach(function (t) { templatesMeta[t.workerId] = t.updatedAt; });
    var known = body.templatesKnown && typeof body.templatesKnown === 'object' ? body.templatesKnown : {};
    var outTemplates = [];
    templates.forEach(function (t) {
      if (reset || !known[t.workerId] || known[t.workerId] !== t.updatedAt) {
        outTemplates.push({
          workerId: t.workerId,
          updatedAt: t.updatedAt,
          sampleCount: t.vectors.length,
          vectors: t.vectors.slice()
        });
      }
    });

    var workersForClient = workers.map(function (w) {
      var copy = {
        id: w.id,
        employeeId: w.employeeId || '',
        name: w.name,
        phone: w.phone,
        trade: w.trade,
        active: w.active,
        siteIds: w.siteIds.slice(),
        consentAt: w.consentAt,
        notes: w.notes,
        updatedAt: w.updatedAt
      };
      if (isOwner) {
        copy.dailyRate = w.dailyRate;
        copy.overtimeRate = w.overtimeRate;
      }
      return copy;
    });

    var org = {
      name: settings.workspace.companyName,
      currency: settings.workspace.currency,
      timezone: KP.TZ,
      publicSheetUrl: 'https://docs.google.com/spreadsheets/d/' + props_().getProperty('PUBLIC_ID') + '/edit?usp=sharing'
    };
    if (isOwner) {
      org.payrollSheetUrl = 'https://docs.google.com/spreadsheets/d/' + props_().getProperty('PAYROLL_ID') + '/edit';
    }

    var workspace = {
      org: org,
      workspaceSettings: settings.workspace,
      sites: sites,
      workers: workersForClient,
      templatesMeta: templatesMeta,
      events: outEvents,
      cursor: cursor
    };
    if (isOwner) {
      workspace.payrollSettings = settings.payroll;
      workspace.users = teamList_(readUsers_(master));
    }

    return ok_({
      action: 'sync',
      serverTime: nowIso,
      user: publicUser_(auth.user),
      eventReset: reset,
      accepted: accepted,
      rejected: rejected,
      workspace: workspace,
      templates: outTemplates
    });
  } finally {
    lock.releaseLock();
  }
}
