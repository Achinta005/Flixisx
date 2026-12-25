// Run the repository's metadata-only Next route in a short-lived Node 24 worker.
// Node's native ESM resolver requires the .js suffix on Next's server entry.
import { registerHooks } from 'node:module';
registerHooks({
  resolve(specifier, context, next) {
    return next(specifier === 'next/server' ? 'next/server.js' : specifier, context);
  },
});
const { GET } = await import('./src/app/api/youtube/route.ts');
const request = new Request(process.argv[1]);
let response = await GET(request);
// Album metadata occasionally arrives without the track shelf. Retry once.
if (response.status === 500 && new URL(request.url).searchParams.get('kind') === 'album') {
  response = await GET(request);
}
const body = await response.text();
process.stdout.write(body);
if (!response.ok) process.exitCode = 1;
