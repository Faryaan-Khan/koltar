// A fake MMS CAP feed for job tests: an RSS index listing the given CAP
// documents, served by a fake fetch. Pages of the HTML fallback fail.
import { readFileSync } from 'node:fs';

export const FEED = 'https://cap-sources.s3.amazonaws.com/mu-mms-en/rss.xml';
export const URLS = { capFeed: FEED, pages: ['http://metservice.example/bulletin.php'] };
const fixture = (name) => readFileSync(new URL(`../fixtures/${name}`, import.meta.url), 'utf8');

/** items: [{ name: fixture file, pubDate: ms }] */
export function rss(items) {
  const entries = items
    .map(
      (it, i) => `    <item>
      <title>Item ${i}</title>
      <link>https://cap-sources.s3.amazonaws.com/mu-mms-en/${it.name}</link>
      <guid>urn:test:${i}</guid>
      <pubDate>${new Date(it.pubDate).toUTCString()}</pubDate>
    </item>`,
    )
    .join('\n');
  return `<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0"><channel><title>Test</title><link>${FEED}</link>
${entries}
</channel></rss>`;
}

/** A fetch that serves the RSS index and the fixture documents it lists; `down` fails everything. */
export function mmsFetch(state) {
  return async (url) => {
    if (state.down) throw new Error('network down');
    if (String(url) === FEED) return new Response(rss(state.items), { headers: { 'content-type': 'application/rss+xml' } });
    const name = String(url).split('/').pop();
    const item = state.items.find((it) => it.name === name);
    if (item) return new Response(fixture(item.name), { headers: { 'content-type': 'application/xml' } });
    return new Response('not found', { status: 404 });
  };
}
