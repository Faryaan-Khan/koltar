// Scheduled work (Cloudflare Cron Triggers, see wrangler.toml).
//
//   every minute     close idle probe trips and queue them for Routing, purge
//                    raw probes older than 15 min, end expired reports (and
//                    credit their reporters), refresh closures, finish device
//                    topic changes left over from POST /v1/devices
//   every 5 minutes  read MMS warnings, store them, push starts and level
//                    changes; ended warnings become CAP Cancel documents
//   daily            drop devices silent for 30 days, road speeds older than
//                    90 days and idempotency records older than a day; delete
//                    votes older than 30 days and strip the account id from
//                    reports older than 30 days (docs/privacy.md)
import { fetchMmsWarnings, MMS_SOURCES } from '../warnings/mms.js';
import { closuresGeoJson } from '../api/feeds.js';
import { ingestWarnings, retireVotes, settleExpired } from '../api/service.js';
import { syncTopics } from '../api/devices.js';

const MINUTE = 60_000;
const DAY = 24 * 60 * MINUTE;

export const CRONS = Object.freeze({
  minute: '* * * * *',
  warnings: '*/5 * * * *',
  daily: '30 22 * * *', // 02:30 Mauritius Time
});

export const RETENTION = Object.freeze({
  probesMs: 15 * MINUTE,
  devicesMs: 30 * DAY,
  speedsMs: 90 * DAY,
  idempotencyMs: DAY,
  votesMs: 30 * DAY,
  reportAccountsMs: 30 * DAY,
});

// Cloudflare's free plan allows 50 outgoing requests per invocation. The
// minute job spends 4 on the trip shards; topic changes get at most this many.
export const JOB_TOPIC_OPS = 30;

/** Background work started by the services is awaited before a job returns. */
function jobContext(deps) {
  const pending = [];
  return {
    ctx: { store: deps.store, push: deps.push, config: deps.config ?? {}, log: deps.log ?? (() => {}), defer: (p) => pending.push(p) },
    flush: () => Promise.allSettled(pending),
  };
}

export async function minuteJob(deps, now) {
  const { store, trips } = deps;
  const { ctx, flush } = jobContext(deps);
  const out = { batches: 0, purgedTrips: 0, purgedProbes: 0, settled: 0, credited: 0, closures: 0, topicOps: 0 };

  if (trips) {
    const { batches, purged } = await trips.closeAll(now);
    for (const b of batches) await store.putProbeBatch({ id: b.id, receivedAt: now, area: b.area, points: b.points });
    out.batches = batches.length;
    out.purgedTrips = purged;
  }
  out.purgedProbes = await store.purgeProbes(now - RETENTION.probesMs);

  const settled = await settleExpired(ctx, now);
  out.settled = settled.settled;
  out.credited = settled.credited;

  out.closures = (await closuresGeoJson({ store, now }, { force: true })).features.length;

  if (deps.topics) {
    let budget = JOB_TOPIC_OPS;
    for (const d of await store.devicesToSync({ limit: 10 })) {
      if (budget <= 0) break;
      const before = new Set(d.subscribed);
      const after = await syncTopics(deps.topics, d, { maxOps: budget, log: ctx.log });
      const changed = after.subscribed.filter((t) => !before.has(t)).length + [...before].filter((t) => !after.subscribed.includes(t)).length;
      budget -= Math.max(1, changed);
      out.topicOps += changed;
      await store.putDevice(after);
    }
  }

  await flush();
  return out;
}

export async function warningsJob(deps, now) {
  const { ctx, flush } = jobContext(deps);
  const fetched = await fetchMmsWarnings({ fetchImpl: deps.fetchImpl ?? fetch, urls: deps.mmsUrls ?? MMS_SOURCES, now });
  for (const e of fetched.errors ?? []) ctx.log('warnings_source_error', `${e.code ?? ''} ${e.url ?? ''}`.trim());
  const res = await ingestWarnings(ctx, fetched, now);
  await flush();
  return {
    source: fetched.source,
    active: (fetched.warnings ?? []).length,
    started: res.started.length,
    changed: res.changed.length,
    ended: res.ended.length,
    pushes: res.pushed.length,
  };
}

export async function dailyJob(deps, now) {
  const { store } = deps;
  const devices = await store.purgeDevices(now - RETENTION.devicesMs);
  // Best effort: a token silent for 30 days is usually dead already.
  let budget = JOB_TOPIC_OPS;
  if (deps.topics) {
    for (const d of devices) {
      for (const topic of d.subscribed ?? []) {
        if (budget-- <= 0) break;
        await deps.topics.unsubscribe(d.token, topic).catch(() => {});
      }
    }
  }
  const votes = await store.purgeVotes(now - RETENTION.votesMs);
  const retiredConfirmations = await retireVotes({ store }, votes, now);
  return {
    devices: devices.length,
    speeds: await store.purgeSegmentSpeeds(now - RETENTION.speedsMs),
    idempotency: await store.purgeIdempotency(now - RETENTION.idempotencyMs),
    votes: votes.length,
    retiredConfirmations,
    reportAccounts: await store.stripReportAccounts(now - RETENTION.reportAccountsMs),
  };
}

/** Runs the job for a cron expression. Unknown expressions do nothing. */
export async function runScheduled(cron, deps, now = Date.now()) {
  if (cron === CRONS.minute) return { job: 'minute', ...(await minuteJob(deps, now)) };
  if (cron === CRONS.warnings) return { job: 'warnings', ...(await warningsJob(deps, now)) };
  if (cron === CRONS.daily) return { job: 'daily', ...(await dailyJob(deps, now)) };
  deps.log?.('unknown_cron', cron);
  return { job: null };
}
