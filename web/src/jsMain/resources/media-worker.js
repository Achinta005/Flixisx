// Bridge HTML media and image requests to the authenticated Ficxus API.
self.addEventListener("install", event => event.waitUntil(self.skipWaiting()));
self.addEventListener("activate", event => event.waitUntil(self.clients.claim()));

const scope = new URL(self.registration.scope);
const mediaPrefix = new URL("media/", scope).pathname;
const mediaPath = /^(?:stream\/[\w-]+|tracks\/[\w-]+\/cover)$/;

self.addEventListener("fetch", event => {
  const { request } = event;
  const url = new URL(request.url);
  if (url.origin !== scope.origin || !url.pathname.startsWith(mediaPrefix) || !event.clientId) return;
  if (request.method !== "GET" || !["audio", "video", "image", ""].includes(request.destination)) return;
  const path = url.pathname.slice(mediaPrefix.length);
  if (!mediaPath.test(path)) return;
  event.respondWith(proxy(event.clientId, path + url.search, request.headers.get("Range")));
});

async function getGrant(client, rejectedToken) {
  return new Promise(resolve => {
    const { port1, port2 } = new MessageChannel();
    const finish = value => {
      clearTimeout(timeout);
      port1.close();
      resolve(value);
    };
    const timeout = setTimeout(() => finish(null), 15000);
    port1.onmessage = event => finish(event.data);
    client.postMessage({ type: "flixisx-media-session", rejectedToken }, [port2]);
  });
}

async function proxy(clientId, path, range) {
  const client = await self.clients.get(clientId);
  if (!client) return new Response(null, { status: 401 });
  const send = async grant => {
    const base = new URL(grant.base);
    if (!["https:", "http:"].includes(base.protocol) || base.username || base.password ||
        base.pathname !== "/api/flixisx/" || base.search || base.hash) {
      throw new Error("Invalid media API URL");
    }
    const headers = new Headers({ Authorization: "Bearer " + grant.token });
    if (range) headers.set("Range", range);
    return fetch(new URL(path, base), { headers, credentials: "omit", cache: "no-store", redirect: "error" });
  };

  try {
    const grant = await getGrant(client, null);
    if (!grant?.token) return new Response(null, { status: 401 });
    let upstream = await send(grant);
    if (upstream.status === 401) {
      await upstream.body?.cancel();
      const refreshed = await getGrant(client, grant.token);
      if (!refreshed?.token) return new Response(null, { status: 401 });
      upstream = await send(refreshed);
    }
    const headers = new Headers({ "Cache-Control": "private, no-store", "X-Content-Type-Options": "nosniff" });
    for (const name of ["Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"]) {
      const value = upstream.headers.get(name);
      if (value !== null) headers.set(name, value);
    }
    return new Response(upstream.body, { status: upstream.status, headers });
  } catch {
    return new Response(null, { status: 502 });
  }
}
