import {writeFileSync} from 'node:fs';
const api = process.env.API_ORIGIN;
if (!/^https:\/\/[a-z0-9-]+\.onrender\.com$/.test(api)) throw Error('Set API_ORIGIN to the HTTPS Render origin without a trailing slash');
writeFileSync('public/config.js', 'const api = ' + JSON.stringify(api) + ';\n');
writeFileSync('public/_headers', `/*
  Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; connect-src ${api}; frame-ancestors 'none'; base-uri 'none'
  X-Content-Type-Options: nosniff
  Referrer-Policy: no-referrer
`);
