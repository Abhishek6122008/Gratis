# Gratis public demo

In Render → New → Web Service connect Gratis, branch `master`, runtime Docker, root left blank, Dockerfile path `./Dockerfile`, context `.`. Set only `PAGES_ORIGIN` to the exact production Worker HTTPS origin without trailing slash. Render supplies `PORT` (default 10000).

No database, credentials, volumes or persistent disk. The image binds RESP to 127.0.0.1:6379, uses one shard and a 1 MiB dataset budget, and supports a fixed preview plus a six-command session console. Health probes use PING. Never publish 6379 or accept arbitrary commands. The eviction budget alone cannot bound client buffers, connections or expensive operations. The allowlist, serial execution, HTTP limits and 128 MiB heap make this suitable for a small disposable demo. Sleep or replacement can lose every key. Never depend on it for payment claims, durability, or shared state. The regular Main entry point remains available for trusted local use.

## Existing Worker and Render rollout

1. Keep the current Render Free service on `master`, one 512 MiB instance, Docker settings above, health path `/healthz`, auto-deploy off. Keep `PAGES_ORIGIN=https://gratis-demo.abhishek-6122008.workers.dev`. Retain all other current settings. Select Manual Deploy → Deploy latest commit after validation. Check `https://gratis-demo.onrender.com/healthz`.
2. In the existing Cloudflare Worker `gratis-demo`, retain the domain, asset settings and production branch. Build with `API_ORIGIN=https://gratis-demo.onrender.com node pages.mjs` from the repository root. Output is `public`. Redeploy that commit in the existing connected build. For a manual static asset upload from an authenticated checkout use `npx wrangler deploy --name gratis-demo --assets ./public` after the build. No new Pages project or preview origins. Only the public Render origin belongs in config.js.
3. Open [https://gratis-demo.abhishek-6122008.workers.dev](https://gratis-demo.abhishek-6122008.workers.dev) and run SET visits 41, INCR visits, EXPIRE visits 15 and check TTL. Check the separate fixed preview. Restore the prior Worker version first if rolling back both services.

## Public surface

GET /healthz and the fixed GET /demo remain available. POST /play accepts at most 160 ASCII bytes. The first field is a dash for a new session or a server-issued random bearer token. The browser keeps it in memory only. Do not share it or enter private data. A reload starts fresh. Origin checks restrict browsers but can be spoofed. The service admits at most two demo actions per second globally. At most 64 sessions live for ten minutes from creation. Expired sessions are purged on the next valid request. Restarts lose state. No background network refresh or automatic retry of writes.

The allowlist is SET, GET, INCR, DEL, EXPIRE and TTL. Each session has up to 12 keys (24 characters) with 64-character input values. Keys use a private prefix and expire by session end. EXPIRE is capped at 120 seconds and translated to PEXPIRE. SET applies PX and INCR initializes missing keys with SET NX PX. Inspection reads GET and PTTL after each command, so browser timings include multiple operations. Countdown and four-way distribution are estimates based on the last snapshot.

## Cost and verification

Keep both services in one free workspace with no payment method or paid upgrades. Render sleeps after 15 idle minutes and shares 750 running hours per calendar month across the workspace. Two always-awake services would need 1,488 hours in a 31-day month. Even one visit can cost 15 minutes per service. Monitor usage, bandwidth, build minutes and Neon allowances. Suspend inactive demos manually if needed. Public traffic can exhaust allowances and interrupt service. There is no guaranteed always-on zero-cost deployment.

Use the CI Java version and run `./mvnw -B verify`, then `bash smoke.sh` with Docker, Node 20+, Python 3, curl and OpenSSL. Smoke tests build the Worker assets in a temporary directory, exercise the UI states and start the app in a temporary container capped at 512 MiB. The test also verifies the RESP listener is bound to loopback. To build assets locally run `API_ORIGIN=https://NAME.onrender.com node pages.mjs` with the actual service name.

See [Render Free](https://render.com/docs/free), [Workers static assets](https://developers.cloudflare.com/workers/static-assets/) and [Neon plans](https://neon.com/pricing).

## Tour verification

With playwright-core installed and CHROME pointing to Chromium, run `node tour-errors.mjs` from the project root. It intercepts requests locally to verify failure states. For live checks, open a fresh browser context at mobile and desktop widths. Exercise Restart, Skip and Back, then finish every action. Verify Next stays disabled until the service confirms success and Back never repeats writes.
