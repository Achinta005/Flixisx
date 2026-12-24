// Bridge HTML media and image requests to the authenticated Ficxus API.
// For user Google Drive videos, prefers POST stream/:id/session so video bytes
// stream directly from Google Drive (0 backend/Render bandwidth) with full Range support.
self.addEventListener("install", event => event.waitUntil(self.skipWaiting()));
self.addEventListener("activate", event => event.waitUntil(self.clients.claim()));

const scope = new URL(self.registration.scope);
const mediaPrefix = new URL("media/", scope).pathname;
const mediaPath = /^(?:stream\/[\w-]+|tracks\/[\w-]+\/cover)$/;
const directSessions = new Map(); // trackId -> { url, accessToken, expiresAt }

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

async function resolveDirectSession(base, token, trackId) {
  const cached = directSessions.get(trackId);
  if (cached && cached.expiresAt > Date.now() + 60_000) return cached;
  try {
    const res = await fetch(new URL(`stream/${trackId}/session`, base), {
      method: "POST",
      headers: { Authorization: "Bearer " + token, Accept: "application/json" },
      credentials: "omit",
      cache: "no-store",
    });
    if (!res.ok) return null;
    const data = await res.json();
    if (data?.mode === "direct-drive" && data?.url && data?.accessToken) {
      const entry = {
        url: data.url,
        accessToken: data.accessToken,
        expiresAt: Number(data.expiresAt) || Date.now() + 45 * 60_000,
      };
      directSessions.set(trackId, entry);
      return entry;
    }
  } catch {
    // Fall back to server proxy silently
  }
  return null;
}

async function proxy(clientId, path, range) {
  const isCover = /^tracks\/[\w-]+\/cover/.test(path);
  const coverCacheKey = isCover ? new Request(new URL("media/" + path, scope).href) : null;
  if (coverCacheKey) {
    try {
      const cache = await caches.open("flixisx-covers-v1");
      const hit = await cache.match(coverCacheKey);
      if (hit) return hit;
    } catch {
      // ignore cache errors
    }
  }

  const client = await self.clients.get(clientId);
  if (!client) return new Response(null, { status: 401 });

  const streamMatch = /^stream\/([\w-]+)(?:\?.*)?$/.exec(path);
  const trackId = streamMatch ? streamMatch[1] : null;

  const sendProxy = async grant => {
    const base = new URL(grant.base);
    if (!["https:", "http:"].includes(base.protocol) || base.username || base.password ||
        base.pathname !== "/api/flixisx/" || base.search || base.hash) {
      throw new Error("Invalid media API URL");
    }
    const headers = new Headers({ Authorization: "Bearer " + grant.token });
    if (range) headers.set("Range", range);
    return fetch(new URL(path, base), { headers, credentials: "omit", cache: "no-store", redirect: "follow" });
  };

  try {
    const grant = await getGrant(client, null);
    if (!grant?.token) return new Response(null, { status: 401 });

    // Try direct Google Drive streaming first for stream/<id> (0 backend bandwidth)
    if (trackId) {
      const base = new URL(grant.base);
      const session = await resolveDirectSession(base, grant.token, trackId);
      if (session) {
        const driveHeaders = new Headers({ Authorization: "Bearer " + session.accessToken });
        if (range) driveHeaders.set("Range", range);
        let driveRes = await fetch(session.url, {
          headers: driveHeaders,
          credentials: "omit",
          cache: "no-store",
        });
        // If Drive token expired early, clear cache and mint a fresh session once
        if (driveRes.status === 401) {
          directSessions.delete(trackId);
          const refreshed = await resolveDirectSession(base, grant.token, trackId);
          if (refreshed) {
            const retryHeaders = new Headers({ Authorization: "Bearer " + refreshed.accessToken });
            if (range) retryHeaders.set("Range", range);
            driveRes = await fetch(refreshed.url, {
              headers: retryHeaders,
              credentials: "omit",
              cache: "no-store",
            });
          }
        }
        if (driveRes.ok || driveRes.status === 206 || driveRes.status === 416) {
          const outHeaders = new Headers({ "Cache-Control": "private, no-store", "X-Flixisx-Stream": "direct-drive" });
          for (const name of ["Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"]) {
            const value = driveRes.headers.get(name);
            if (value !== null) outHeaders.set(name, value);
          }
          return new Response(driveRes.body, { status: driveRes.status, headers: outHeaders });
        }
      }
    }

    let upstream = await sendProxy(grant);
    if (upstream.status === 401) {
      await upstream.body?.cancel();
      const refreshed = await getGrant(client, grant.token);
      if (!refreshed?.token) return new Response(null, { status: 401 });
      upstream = await sendProxy(refreshed);
    }
    const headers = new Headers({
      "Cache-Control": isCover ? "private, max-age=86400" : "private, no-store",
      "X-Content-Type-Options": "nosniff",
    });
    for (const name of ["Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"]) {
      const value = upstream.headers.get(name);
      if (value !== null) headers.set(name, value);
    }
    const res = new Response(upstream.body, { status: upstream.status, headers });
    if (coverCacheKey && upstream.ok) {
      try {
        const cache = await caches.open("flixisx-covers-v1");
        await cache.put(coverCacheKey, res.clone());
      } catch {
        // ignore cache errors
      }
    }
    return res;
  } catch {
    return new Response(null, { status: 502 });
  }
}
