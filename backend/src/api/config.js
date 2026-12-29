// Settings from Worker variables and secrets (wrangler.toml, `wrangler secret put`).
import { VERSION } from './app.js';

const list = (s) => String(s ?? '').split(',').map((x) => x.trim()).filter(Boolean);

// CAP <senderName>: the app's name, the same in both languages.
export const DEFAULT_SENDER_NAME = Object.freeze({ en: 'Koltar', fr: 'Koltar' });
// The CAP sender id (a domain we control) and the public feed address wait on
// the production host. Until CAP_SENDER and PUBLIC_BASE_URL are set, the
// sender is this reserved example domain and feed links use the address the
// request came in on (docs/deployment.md).
export const PLACEHOLDER_CAP_SENDER = 'alerts.example.org';

/** Parses a service-account JSON secret, or null. */
export function serviceAccountFrom(env) {
  if (!env.FIREBASE_SERVICE_ACCOUNT) return null;
  const sa = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT);
  if (!sa.client_email || !sa.private_key) throw new Error('FIREBASE_SERVICE_ACCOUNT is not a service-account key');
  return sa;
}

export function configFromEnv(env = {}) {
  const capStatus = env.CAP_STATUS === 'Actual' ? 'Actual' : 'Test';
  return {
    version: env.VERSION || VERSION,
    projectId: env.FIREBASE_PROJECT_ID || '',
    projectNumber: env.FIREBASE_PROJECT_NUMBER || '',
    appCheckAppIds: list(env.APP_CHECK_APP_IDS),
    appCheckRequired: env.APP_CHECK !== 'off',
    allowedOrigins: list(env.ALLOWED_ORIGINS).length ? list(env.ALLOWED_ORIGINS) : ['*'],
    capSender: env.CAP_SENDER || PLACEHOLDER_CAP_SENDER,
    capSenderName: DEFAULT_SENDER_NAME,
    capStatus,
    webUrl: env.WEB_URL || '',
    publicBaseUrl: env.PUBLIC_BASE_URL || '',
    signingKey: env.CAP_SIGNING_KEY || '',
    signingKid: env.FEED_KEY_ID || 'k1',
    pushMode: env.PUSH_MODE === 'fcm' ? 'fcm' : 'dry',
    rateLimits: env.RATE_LIMITS !== 'off',
  };
}
