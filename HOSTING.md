# Gratis public demo

In Render → New → Web Service connect Gratis, branch `master`, runtime Docker, root left blank, Dockerfile path `./Dockerfile`, context `.`. Set only `PAGES_ORIGIN` to the exact production Pages HTTPS origin without trailing slash. Render supplies `PORT` (default 10000).

No database, credentials, volumes or persistent disk. The image binds RESP to 127.0.0.1:6379, uses one shard and a 1 MiB dataset budget, and runs a fixed SET/INCR/GET sequence on one key. Health probes use PING. Never publish 6379 or accept arbitrary commands. The eviction budget alone cannot bound client buffers, connections or expensive operations. The fixed script, serial execution, HTTP limits and 128 MiB heap make this suitable for a small disposable demo. Sleep or replacement can lose every key. Never depend on it for payment claims, durability, or shared state. The regular Main entry point remains available for trusted local use.

## Dashboard and rollout

1. After approval and push, choose a Cloudflare Pages project name. Use its expected https://NAME.pages.dev origin for PAGES_ORIGIN. If the assigned name differs, update Render and redeploy. No preview origins or wildcards.
2. In the Render service above select Free (512 MB), one instance, health check path `/healthz`, auto-deploy Off. Leave build and start command overrides blank. Add no disks, workers or paid services. Deploy and copy the assigned HTTPS origin ending in .onrender.com. Visit /healthz for {"ok":true}. The backend root deliberately returns 403.
3. Cloudflare Workers & Pages → Create → Pages → Connect to Git. Select this repo and the same production branch as Render. Framework None, root repository default, build command `node pages.mjs`, output directory `public`. Set production build variable `API_ORIGIN` to that Render origin without trailing slash. No other Pages variables. This value becomes public. Deploy. Rebuild Pages if the backend hostname changes.
4. Visit the production Pages URL and click once. Expect a waking message followed by the result. If unavailable, check origin spelling, Render logs and remaining quotas. Requests use GET /demo. Origin checks restrict browsers but can be spoofed. The API accepts no user-selected operation or data and admits two demo runs per second globally. No uptime bots or automatic page-load polling.

## Cost and verification

Keep both services in one free workspace with no payment method or paid upgrades. Render sleeps after 15 idle minutes and shares 750 running hours per calendar month across the workspace. Two always-awake services would need 1,488 hours in a 31-day month. Even one visit can cost 15 minutes per service. Monitor usage, bandwidth, build minutes and Neon allowances. Suspend inactive demos manually if needed. Public traffic can exhaust allowances and interrupt service. There is no guaranteed always-on zero-cost deployment.

Use the CI Java version and run `./mvnw -B verify`, then `bash smoke.sh` with Docker, Node 20+, Python 3, curl and OpenSSL. Smoke tests build the Pages assets in a temporary directory, exercise the UI states and start the app in a temporary container capped at 512 MiB. The test also verifies the RESP listener is bound to loopback. To build Pages locally run `API_ORIGIN=https://NAME.onrender.com node pages.mjs` with the actual service name.

See [Render Free](https://render.com/docs/free), [Cloudflare Pages builds](https://developers.cloudflare.com/pages/configuration/build-configuration/) and [Neon plans](https://neon.com/pricing).
