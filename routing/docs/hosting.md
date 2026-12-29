# Hosting the routing server

The routing server is three containers (`deploy/compose.yml`): Valhalla, Photon and the gateway, plus
Caddy for HTTPS. The app needs it up at all times: a host that sleeps when idle makes the first route
after a quiet spell take a minute or fail, which is not acceptable while someone is driving.

## What it needs

| | RAM | CPU | Disk |
|---|---|---|---|
| Valhalla (Mauritius + Rodrigues graph) | 200 to 400 MB | 1 core for a few routes a second | Graph and traffic file: tens of MB |
| Photon (512 MB heap) | 700 to 800 MB | light | Index well under 1 GB |
| Gateway | about 25 MB | light | none |
| Caddy | small | light | certificates only |
| **Total** | **about 1.5 GB; plan for 2 GB** | **1 to 2 vCPU** | **about 3 GB** (images 1.1 GB: Valhalla 0.5, Photon 0.4, gateway 0.2) |

How these were measured: the image sizes and the gateway's memory come from the images built from this
repository. Valhalla used 75 MB on a small test network, so the figure above for the full island is an
estimate; the weekly build (`.github/workflows/routing-data.yml`) writes the real memory use of each
container to its run summary, and this table should be updated from the first run. Photon's figure
follows its heap setting (`PHOTON_JAVA_OPTS`).

Building the data is not done on the server: GitHub Actions builds it weekly and publishes the images,
so the server only pulls and restarts (`docker compose pull && docker compose up -d`).

The images are published for `linux/amd64` and `linux/arm64`, so ARM hosts work.

## Free options

Terms below were read on the providers' own pages on 29 December 2026 (the copy each page served
carried the date shown). Free tiers change; check again before signing up.

| Provider | Free resources | Sleeps when idle? | Fits? |
|---|---|---|---|
| **Oracle Cloud, Always Free** | Ampere A1 (Arm): 1,500 OCPU hours and 9,000 GB hours a month, "equivalent to 2 OCPUs and 12 GB of memory"; also up to two AMD micro VMs with 1/8 OCPU and 1 GB each. 200 GB of block storage in the home region. ([page](https://docs.oracle.com/iaas/Content/FreeTier/resourceref.htm), copy dated 29 Dec 2026 12:53 UTC) | No, it is a normal VM. But Oracle "may reclaim" an Always Free instance that is idle for 7 days: 95th-percentile CPU under 20 %, network under 20 %, and (A1 only) memory under 20 %. | Yes, with room to spare |
| Google Cloud, Free Tier | One `e2-micro` VM a month (1 GB RAM), only in `us-west1`, `us-central1` or `us-east1`; 30 GB standard disk; 1 GB outbound a month from North America. Billing account required. ([page](https://docs.cloud.google.com/free), copy dated 29 Dec 2026 19:23 UTC) | No | No: 1 GB is too little for Photon and Valhalla together, and the 1 GB monthly outbound allowance and US-only regions do not suit a service used in Mauritius |
| Render, Free web service | 512 MB RAM ([pricing](https://render.com/pricing), copy dated 29 Dec 2026 01:28 UTC); 750 free instance hours a month; no persistent disk; one container per service ([free plan](https://render.com/docs/free), copy dated 29 Dec 2026 15:43 UTC) | Yes: spins down after 15 minutes without traffic, about a minute to wake | No |
| Koyeb, Free Instance | 0.1 vCPU, 512 MB, 2 GB disk, one per organisation, Frankfurt or Washington only, no volumes ([instances](https://koyeb.com/docs/reference/instances), read 29 Dec 2026) | Yes: scales to zero after 1 hour without traffic | No |
| Hugging Face Spaces, CPU Basic | 2 vCPU, 16 GB RAM, 50 GB disk that is not persistent; Docker Spaces need a paid plan to create ([page](https://huggingface.co/docs/hub/en/spaces-overview), copy dated 23 Dec 2026) | Yes: "go to sleep" after a period without use (length not stated) | No |
| Fly.io, Free plan | $5 of usage a month, up to 3 Machines; card required. RAM is listed at $6.00 per GB per month, so 1.5 GB alone is past the free amount ([pricing](https://fly.io/pricing), copy dated 25 Nov 2026) | Machines are billed while running; no free always-on size that fits | No |

## Recommendation

**Oracle Cloud Always Free, one Ampere A1 VM.** It is the only option above that is always on and large
enough. Suggested setup:

- Shape `VM.Standard.A1.Flex` with **1 OCPU and 6 GB**, Ubuntu, a 50 GB boot volume. Half the free
  allowance leaves room for a second VM later (for example a staging copy).
- Pick the home region with care at sign-up: Always Free compute and storage only exist in the home
  region, and it cannot be changed later. A region close to Mauritius keeps routes fast.
- Install Docker, copy `deploy/compose.yml` and a filled-in `deploy/.env`, then
  `docker compose --profile tls up -d` with `ROUTING_DOMAIN` set, so Caddy fetches the HTTPS certificate.
  Open ports 80 and 443 in the VM's security list; keep 8080 closed.
- Idle reclamation: with 1 OCPU and 6 GB, the stack's normal memory use (about 1.5 GB) is around 25 %,
  above the 20 % line. Do not size the VM bigger than it needs to be, and keep an eye on Oracle's
  idle notices. Generating fake load to avoid reclamation is not an option.
- Use only the Always Free shape and sizes above so the cost stays at zero.

Fallback if Oracle is not available: the stack runs as is on any small VM or home server with 2 GB RAM
and Docker, amd64 or arm64.

## Updating

```sh
cd /opt/routing
docker compose -f compose.yml pull
docker compose -f compose.yml --profile tls up -d
```

The Valhalla container copies the new graph into the shared volume when the image brings a different
one, and keeps the existing data (and live traffic) otherwise.
