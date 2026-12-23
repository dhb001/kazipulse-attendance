/**
 * KaziPulse backend — web app entry points.
 *
 * Deploy: Extensions > Apps Script > Deploy > New deployment > Web app
 *   Execute as: Me
 *   Who has access: Anyone
 * Requests are POSTed as JSON: { "action": "login", ... }.
 * Responses are JSON: { "ok": true, ... } or { "ok": false, "error": { "code", "message" } }.
 */

function doGet(e) {
  try {
    var params = (e && e.parameter) || {};
    if (params.action && params.action !== 'status') {
      throw apiError_('METHOD_NOT_ALLOWED', 'Use POST for this action.');
    }
    var out = { ok: true, service: 'KaziPulse', apiVersion: KP.API_VERSION, time: nowIso_(), timezone: KP.TZ };
    if (props_().getProperty('MASTER_ID')) {
      var settings = readSettings_(openMaster_());
      out.companyName = settings.workspace.companyName;
      out.setupComplete = true;
    } else {
      out.setupComplete = false;
    }
    return jsonOutput_(out);
  } catch (err) {
    return jsonOutput_(errorResponse_(err));
  }
}

function doPost(e) {
  try {
    var raw = e && e.postData ? e.postData.contents : '';
    if (!raw) throw apiError_('BAD_REQUEST', 'Send a JSON request body.');
    var body;
    try {
      body = JSON.parse(raw);
    } catch (parseErr) {
      throw apiError_('BAD_REQUEST', 'Request body must be valid JSON.');
    }
    if (!body || typeof body !== 'object') throw apiError_('BAD_REQUEST', 'Request body must be a JSON object.');
    var action = String(body.action || '');
    var result;
    switch (action) {
      case 'status':
        return doGet({ parameter: {} });
      case 'bootstrap':
        result = handleBootstrap_(body);
        break;
      case 'login':
        result = handleLogin_(body);
        break;
      case 'logout':
        result = handleLogout_(body);
        break;
      case 'sync':
        result = handleSync_(body, requireSession_(body.token));
        break;
      case 'payroll':
        result = handlePayroll_(body, requireSession_(body.token));
        break;
      case 'upsertUser':
        result = handleUpsertUser_(body, requireSession_(body.token));
        break;
      default:
        throw apiError_('UNKNOWN_ACTION', 'Unknown action: ' + sanitizeText_(action, 40));
    }
    return jsonOutput_(result);
  } catch (err) {
    return jsonOutput_(errorResponse_(err));
  }
}
