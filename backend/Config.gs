/**
 * KaziPulse backend — shared constants.
 * Runtime: Apps Script V8. Timezone: Africa/Nairobi (UTC+3, no DST).
 */
var KP = {
  API_VERSION: 1,
  TZ: 'Africa/Nairobi',
  TZ_OFFSET_MINUTES: 180,
  SESSION_DAYS: 45,
  PIN_ITERATIONS: 4000,
  MAX_LOGIN_FAILURES: 8,
  LOGIN_LOCK_SECONDS: 900,
  RECENT_EVENTS_DAYS: 21,
  SETUP_CODE_ALPHABET: 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789',
  ROLES: ['owner', 'admin', 'operator'],
  MASTER_SHEETS: {
    SITES: 'Sites',
    WORKERS: 'Workers',
    TEMPLATES: 'FaceTemplates',
    USERS: 'Users',
    SESSIONS: 'Sessions',
    EVENTS: 'Events',
    SETTINGS: 'Settings'
  },
  HEADERS: {
    SITES: ['id', 'name', 'address', 'active', 'updatedAt'],
    WORKERS: ['id', 'name', 'phone', 'trade', 'dailyRate', 'overtimeRate', 'active', 'siteIds', 'consentAt', 'notes', 'updatedAt', 'employeeId'],
    TEMPLATES: ['workerId', 'updatedAt', 'sampleCount', 'vectorsB64'],
    USERS: ['id', 'name', 'username', 'role', 'pinSalt', 'pinHash', 'pinIterations', 'active', 'createdAt', 'updatedAt'],
    SESSIONS: ['tokenHash', 'userId', 'createdAt', 'expiresAt', 'revoked', 'deviceId', 'deviceName'],
    EVENTS: ['seq', 'id', 'workerId', 'workerName', 'trade', 'siteId', 'siteName', 'type', 'at', 'method', 'operatorId', 'operatorName', 'deviceId', 'note', 'voided', 'voidedBy', 'voidedAt', 'voidReason', 'createdAt', 'timeSource'],
    SETTINGS: ['key', 'value', 'updatedAt'],
    PUBLIC_ATTENDANCE: ['Date', 'Time', 'Worker', 'Trade', 'Site', 'Action', 'Method', 'Recorded by', 'Status', 'Event ID'],
    PAYROLL_RATES: ['Worker ID', 'Worker', 'Trade', 'Daily Rate', 'Overtime Rate (per hour)', 'Overtime Source', 'Standard Daily Hours', 'Currency', 'Active'],
    PAYROLL_WEEKLY: ['Week Start', 'Week End', 'Worker ID', 'Worker', 'Trade', 'Days Worked', 'Hours', 'Overtime Hours', 'Daily Rate', 'Overtime Rate', 'Base Pay', 'Overtime Pay', 'Total Pay', 'Flags']
  },
  DEFAULT_WORKSPACE_SETTINGS: {
    companyName: 'My Company',
    currency: 'KES',
    recognitionThreshold: 0.50,
    defaultCamera: 'back',
    haptics: true,
    autoSync: true
  },
  DEFAULT_PAYROLL_SETTINGS: {
    payrollEnabled: true,
    standardDailyMinutes: 480,
    overtimeMultiplier: 1.5,
    weekStart: 'monday'
  }
};
