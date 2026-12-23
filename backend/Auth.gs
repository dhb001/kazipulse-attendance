/**
 * KaziPulse backend — accounts, PIN checks, sessions, login, bootstrap and team management.
 * All public handlers return plain objects; Code.gs turns them into JSON responses.
 */

function normalizeUsername_(value) {
  var username = sanitizeText_(value, 40).toLowerCase();
  if (!/^[a-z0-9][a-z0-9._-]{2,23}$/.test(username)) {
    throw apiError_('INVALID_USERNAME', 'Username must be 3–24 characters: letters, numbers, dots, dashes or underscores, starting with a letter or number.');
  }
  return username;
}

function validatePin_(value) {
  var pin = String(value === null || value === undefined ? '' : value).trim();
  if (!/^\d{6}$/.test(pin)) throw apiError_('INVALID_PIN', 'PIN must be exactly 6 digits.');
  return pin;
}

function validatePersonName_(value, label) {
  var name = sanitizeText_(value, 80);
  if (name.length < 2) throw apiError_('INVALID_INPUT', (label || 'Name') + ' must be at least 2 characters.');
  return name;
}

function readUsers_(master) {
  return readDataRows_(getSheet_(master, KP.MASTER_SHEETS.USERS))
    .map(userFromRow_)
    .filter(function (u) { return u.id.length > 0; });
}

function writeUsers_(master, users) {
  writeDataRows_(getSheet_(master, KP.MASTER_SHEETS.USERS), users.map(userToRow_));
}

function findUserById_(users, id) {
  for (var i = 0; i < users.length; i++) if (users[i].id === id) return users[i];
  return null;
}

function findUserByUsername_(users, username) {
  var wanted = String(username || '').toLowerCase();
  for (var i = 0; i < users.length; i++) if (users[i].username === wanted) return users[i];
  return null;
}

function teamList_(users) {
  return users
    .map(publicUser_)
    .sort(function (a, b) { return a.name.toLowerCase() < b.name.toLowerCase() ? -1 : 1; });
}

/* ------------------------------------------------------------------ */
/* Sessions                                                             */
/* ------------------------------------------------------------------ */

function createSession_(master, user, deviceId, deviceName) {
  var token = randomHex_(32);
  var created = new Date();
  var expires = new Date(created.getTime() + KP.SESSION_DAYS * 24 * 60 * 60 * 1000);
  appendRows_(getSheet_(master, KP.MASTER_SHEETS.SESSIONS), [[
    sha256Hex_(token),
    user.id,
    created.toISOString(),
    expires.toISOString(),
    false,
    sanitizeText_(deviceId, 64),
    sanitizeText_(deviceName, 80)
  ]]);
  return { token: token, expiresAt: expires.toISOString() };
}

function requireSession_(token) {
  var raw = String(token || '').trim();
  if (!/^[0-9a-f]{64}$/.test(raw)) {
    throw apiError_('AUTH_REQUIRED', 'Sign in to continue.');
  }
  var master = openMaster_();
  var tokenHash = sha256Hex_(raw);
  var rows = readDataRows_(getSheet_(master, KP.MASTER_SHEETS.SESSIONS));
  var rowIndex = -1;
  var row = null;
  for (var i = 0; i < rows.length; i++) {
    if (safeEquals_(String(rows[i][0] || ''), tokenHash)) {
      row = rows[i];
      rowIndex = i;
      break;
    }
  }
  if (!row) throw apiError_('AUTH_REQUIRED', 'Your session has ended. Sign in again.');
  if (toBool_(row[4])) throw apiError_('SESSION_REVOKED', 'Your session was signed out. Sign in again.');
  var expiresMs = new Date(row[3]).getTime();
  if (!isFinite(expiresMs) || expiresMs <= Date.now()) {
    throw apiError_('SESSION_EXPIRED', 'Your session has expired. Sign in again.');
  }
  var users = readUsers_(master);
  var user = findUserById_(users, String(row[1] || ''));
  if (!user || !user.active) {
    throw apiError_('ACCOUNT_DISABLED', 'This account has been deactivated. Ask the owner for access.');
  }
  return {
    master: master,
    user: user,
    tokenHash: tokenHash,
    sessionRowIndex: rowIndex,
    sessionRow: row
  };
}

function revokeSessionHash_(master, tokenHash, exceptTokenHash) {
  var sheet = getSheet_(master, KP.MASTER_SHEETS.SESSIONS);
  var rows = readDataRows_(sheet);
  var changed = false;
  for (var i = 0; i < rows.length; i++) {
    if (String(rows[i][0] || '') === tokenHash) {
      if (exceptTokenHash && tokenHash === exceptTokenHash) continue;
      if (!toBool_(rows[i][4])) {
        rows[i][4] = true;
        sheet.getRange(i + 2, 5).setValue(true);
        changed = true;
      }
    }
  }
  return changed;
}

function revokeUserSessions_(master, userId, exceptTokenHash) {
  var sheet = getSheet_(master, KP.MASTER_SHEETS.SESSIONS);
  var rows = readDataRows_(sheet);
  for (var i = 0; i < rows.length; i++) {
    if (String(rows[i][1] || '') !== userId) continue;
    var hash = String(rows[i][0] || '');
    if (exceptTokenHash && hash === exceptTokenHash) continue;
    if (!toBool_(rows[i][4])) sheet.getRange(i + 2, 5).setValue(true);
  }
}

/* ------------------------------------------------------------------ */
/* Login throttling                                                     */
/* ------------------------------------------------------------------ */

function loginCache_() {
  try { return CacheService.getScriptCache(); } catch (e) { return null; }
}

function loginLockKey_(username) { return 'kp_lock_' + username; }
function loginFailKey_(username) { return 'kp_fail_' + username; }

function isLoginLocked_(username) {
  var cache = loginCache_();
  return !!(cache && cache.get(loginLockKey_(username)));
}

function recordLoginFailure_(username) {
  var cache = loginCache_();
  if (!cache) return;
  var count = Number(cache.get(loginFailKey_(username)) || 0) + 1;
  if (count >= KP.MAX_LOGIN_FAILURES) {
    cache.put(loginLockKey_(username), '1', KP.LOGIN_LOCK_SECONDS);
    cache.remove(loginFailKey_(username));
  } else {
    cache.put(loginFailKey_(username), String(count), KP.LOGIN_LOCK_SECONDS);
  }
}

function clearLoginFailures_(username) {
  var cache = loginCache_();
  if (!cache) return;
  cache.remove(loginFailKey_(username));
  cache.remove(loginLockKey_(username));
}

/* ------------------------------------------------------------------ */
/* Handlers                                                             */
/* ------------------------------------------------------------------ */

/**
 * First-run: claim the workspace with the one-time setup code printed by setup().
 * body: { setupCode, name, username, pin, companyName?, deviceId?, deviceName? }
 */
function handleBootstrap_(body) {
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) throw apiError_('BUSY', 'The server is busy. Try again in a moment.');
  try {
    var master = openMaster_();
    var scriptProps = props_();
    var expectedHash = scriptProps.getProperty('SETUP_CODE_HASH');
    if (!expectedHash) {
      if (scriptProps.getProperty('BOOTSTRAP_USED') === 'true') {
        throw apiError_('SETUP_CODE_USED', 'This setup code has already been used. Sign in with the owner account instead.');
      }
      throw apiError_('NOT_SETUP', 'KaziPulse has not been set up yet.');
    }
    if (scriptProps.getProperty('BOOTSTRAP_USED') === 'true') {
      throw apiError_('SETUP_CODE_USED', 'This setup code has already been used. Sign in with the owner account instead.');
    }
    var code = normalizeSetupCode_(body.setupCode);
    if (!code || !safeEquals_(sha256Hex_(code), expectedHash)) {
      throw apiError_('INVALID_SETUP_CODE', 'That setup code is not valid. Check the code printed when you ran setup().');
    }
    var users = readUsers_(master);
    if (users.length > 0) {
      scriptProps.setProperty('BOOTSTRAP_USED', 'true');
      throw apiError_('SETUP_CODE_USED', 'This workspace already has an owner. Sign in instead.');
    }

    var name = validatePersonName_(body.name, 'Your name');
    var username = normalizeUsername_(body.username);
    var pin = validatePin_(body.pin);
    var salt = randomHex_(16);
    var now = nowIso_();
    var owner = {
      id: 'usr_' + randomHex_(8),
      name: name,
      username: username,
      role: 'owner',
      pinSalt: salt,
      pinHash: hashPin_(pin, salt, KP.PIN_ITERATIONS),
      pinIterations: KP.PIN_ITERATIONS,
      active: true,
      createdAt: now,
      updatedAt: now
    };
    users.push(owner);
    writeUsers_(master, users);

    var settings = readSettings_(master);
    var company = sanitizeText_(body.companyName, 80);
    if (company) {
      settings.workspace.companyName = company;
      writeSetting_(master, 'workspace', settings.workspace);
    }

    scriptProps.setProperty('BOOTSTRAP_USED', 'true');
    scriptProps.deleteProperty('SETUP_CODE_HASH');

    var session = createSession_(master, owner, body.deviceId, body.deviceName);
    return ok_({
      token: session.token,
      expiresAt: session.expiresAt,
      user: publicUser_(owner),
      org: { name: settings.workspace.companyName, currency: settings.workspace.currency, timezone: KP.TZ }
    });
  } finally {
    lock.releaseLock();
  }
}

/**
 * body: { username, pin, deviceId?, deviceName? }
 */
function handleLogin_(body) {
  var username = sanitizeText_(body.username, 40).toLowerCase();
  var pin = String(body.pin === null || body.pin === undefined ? '' : body.pin).trim();
  if (isLoginLocked_(username)) {
    throw apiError_('TOO_MANY_ATTEMPTS', 'Too many wrong PINs. Wait 15 minutes, then try again.');
  }
  var master = openMaster_();
  var users = readUsers_(master);
  var user = findUserByUsername_(users, username);
  var suppliedHash;
  if (!user || !user.active || !user.pinSalt || !user.pinHash) {
    // Keep timing similar whether or not the username exists.
    hashPin_(pin, 'kazi-pulse-placeholder', KP.PIN_ITERATIONS);
    suppliedHash = '';
  } else {
    suppliedHash = hashPin_(pin, user.pinSalt, user.pinIterations || KP.PIN_ITERATIONS);
  }
  if (!user || !user.active || !safeEquals_(suppliedHash, user.pinHash)) {
    recordLoginFailure_(username);
    throw apiError_('INVALID_CREDENTIALS', 'Wrong username or PIN.');
  }
  clearLoginFailures_(username);
  var session = createSession_(master, user, body.deviceId, body.deviceName);
  return ok_({
    token: session.token,
    expiresAt: session.expiresAt,
    user: publicUser_(user),
    org: { name: readSettings_(master).workspace.companyName, timezone: KP.TZ }
  });
}

/**
 * body: { token } — signing out is idempotent.
 */
function handleLogout_(body) {
  var raw = String(body.token || '').trim();
  if (/^[0-9a-f]{64}$/.test(raw)) {
    var master = openMaster_();
    revokeSessionHash_(master, sha256Hex_(raw), null);
  }
  return ok_({});
}

/**
 * Owner-only team management. Creates or updates a user.
 * body: { token, user: { id?, name, username, role, active, pin? } }
 */
function handleUpsertUser_(body, auth) {
  if (auth.user.role !== 'owner') throw apiError_('FORBIDDEN', 'Only the owner can manage team accounts.');
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) throw apiError_('BUSY', 'The server is busy. Try again in a moment.');
  try {
    var master = auth.master;
    var users = readUsers_(master);
    var input = body.user || {};
    var name = validatePersonName_(input.name, 'Name');
    var username = normalizeUsername_(input.username);
    var role = String(input.role || '');
    if (KP.ROLES.indexOf(role) === -1) throw apiError_('INVALID_ROLE', 'Choose owner, admin or operator.');
    var active = input.active !== false;
    var id = input.id ? cleanId_(input.id, 'user id') : '';
    var existing = id ? findUserById_(users, id) : null;
    if (id && !existing) throw apiError_('NOT_FOUND', 'That team account no longer exists.');

    var conflict = findUserByUsername_(users, username);
    if (conflict && conflict.id !== id) throw apiError_('USERNAME_TAKEN', 'That username is already in use.');

    var pin = input.pin === undefined || input.pin === null || String(input.pin).trim() === '' ? '' : validatePin_(input.pin);
    if (!existing && !pin) throw apiError_('INVALID_PIN', 'Set a 6-digit PIN for the new account.');

    var now = nowIso_();
    var pinChanged = false;
    if (existing) {
      existing.name = name;
      existing.username = username;
      existing.role = role;
      existing.active = active;
      existing.updatedAt = now;
      if (pin) {
        existing.pinSalt = randomHex_(16);
        existing.pinHash = hashPin_(pin, existing.pinSalt, KP.PIN_ITERATIONS);
        existing.pinIterations = KP.PIN_ITERATIONS;
        pinChanged = true;
      }
    } else {
      existing = {
        id: 'usr_' + randomHex_(8),
        name: name,
        username: username,
        role: role,
        pinSalt: randomHex_(16),
        pinHash: '',
        pinIterations: KP.PIN_ITERATIONS,
        active: active,
        createdAt: now,
        updatedAt: now
      };
      existing.pinHash = hashPin_(pin, existing.pinSalt, KP.PIN_ITERATIONS);
      users.push(existing);
    }

    var activeOwners = users.filter(function (u) { return u.active && u.role === 'owner'; });
    if (activeOwners.length === 0) {
      throw apiError_('LAST_OWNER', 'Keep at least one active owner account.');
    }

    writeUsers_(master, users);

    if (pinChanged) {
      revokeUserSessions_(master, existing.id, existing.id === auth.user.id ? auth.tokenHash : null);
    }
    if (!existing.active) {
      revokeUserSessions_(master, existing.id, null);
    }

    // If the signed-in owner was renamed or their role changed, auth.user is stale; session lookup refreshes next call.
    return ok_({ users: teamList_(users), user: publicUser_(existing) });
  } finally {
    lock.releaseLock();
  }
}

/* ------------------------------------------------------------------ */
/* Owner recovery helpers (run manually from the Apps Script editor)    */
/* ------------------------------------------------------------------ */

/**
 * Resets a team member's PIN and signs out their other sessions.
 * Run from the Apps Script editor: setOwnerPin('ownerusername', '123456')
 */
function setOwnerPin(username, newPin) {
  var lock = LockService.getScriptLock();
  lock.waitLock(30000);
  try {
    var master = openMaster_();
    var normalized = String(username || '').trim().toLowerCase();
    var pin = validatePin_(newPin);
    var users = readUsers_(master);
    var user = findUserByUsername_(users, normalized);
    if (!user) throw new Error('No user named "' + normalized + '".');
    user.pinSalt = randomHex_(16);
    user.pinHash = hashPin_(pin, user.pinSalt, KP.PIN_ITERATIONS);
    user.pinIterations = KP.PIN_ITERATIONS;
    user.updatedAt = nowIso_();
    writeUsers_(master, users);
    revokeUserSessions_(master, user.id, null);
    clearLoginFailures_(normalized);
    console.log('PIN updated for ' + user.username + ' (' + user.role + '). All of their sessions were signed out.');
    return { ok: true, username: user.username, role: user.role };
  } finally {
    lock.releaseLock();
  }
}
