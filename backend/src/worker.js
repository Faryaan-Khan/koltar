// Cloudflare Worker entry: HTTP API, cron jobs and the trip buffer Durable Object.
import { createApp } from './api/app.js';
import { configFromEnv, serviceAccountFrom } from './api/config.js';
import { createPushSender, createTopicClient, verifyFirebaseAppCheck, verifyFirebaseIdToken } from './api/google.js';
import { D1Store } from './store/d1.js';
import { durableTripBuffers, TripBufferObject } from './store/trip-buffer-do.js';
import { runScheduled } from './jobs/index.js';

export { TripBufferObject };

const log = (event, detail = '') => console.log(JSON.stringify({ event, detail: String(detail).slice(0, 500) }));

// One instance per isolate, so rate limits, signing keys and Google's public
// keys stay cached between requests.
let built = null;

export function build(env) {
  if (built?.env === env) return built;
  const config = configFromEnv(env);
  const serviceAccount = serviceAccountFrom(env);
  const mode = config.pushMode === 'fcm' && serviceAccount ? 'fcm' : 'dry';
  if (config.pushMode === 'fcm' && !serviceAccount) log('push_dry_run', 'PUSH_MODE is fcm but FIREBASE_SERVICE_ACCOUNT is not set');
  const store = new D1Store(env.DB);
  const trips = durableTripBuffers(env.TRIP_BUFFER);
  const push = createPushSender({ mode, projectId: config.projectId, serviceAccount, log });
  const topics = createTopicClient({ mode, serviceAccount });
  const app = createApp({
    store,
    config,
    push,
    topics,
    trips,
    log,
    verifyIdToken: (token) => verifyFirebaseIdToken(token, config.projectId),
    verifyAppCheck: (token) => verifyFirebaseAppCheck(token, config.projectNumber, { appIds: config.appCheckAppIds }),
    internalToken: env.INTERNAL_TOKEN,
    appCheckRequired: config.appCheckRequired,
  });
  built = { env, app, jobDeps: { store, trips, push, topics, config, log } };
  return built;
}

export default {
  fetch(request, env, ctx) {
    return build(env).app.fetch(request, { waitUntil: (p) => ctx.waitUntil(p) });
  },

  scheduled(event, env, ctx) {
    const { jobDeps } = build(env);
    ctx.waitUntil(
      runScheduled(event.cron, jobDeps, event.scheduledTime ?? Date.now()).then(
        (r) => log('cron_done', JSON.stringify(r)),
        (err) => log('cron_failed', err?.stack ?? err),
      ),
    );
  },
};
