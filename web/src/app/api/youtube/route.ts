import { NextRequest, NextResponse } from 'next/server';
import { Innertube, Log } from 'youtubei.js';

Log.setLevel(Log.Level.ERROR);

const SEARCHES = new Set(['song', 'video', 'album', 'artist', 'playlist', 'channel', 'suggest']);
const COLLECTIONS = new Set(['album', 'artist', 'playlist', 'channel']);
const VIDEO_ID = /^[\w-]{11}$/;
const BROWSE_ID = /^[\w-]{5,150}$/;

function artwork(images?: Array<{ url?: string }>) {
  return images?.find((img) =>
    typeof img.url === 'string' &&
    /^https:\/\/(?:[\w-]+\.)*(?:ytimg\.com|ggpht\.com|googleusercontent\.com)\//i.test(img.url),
  )?.url;
}

function catalog(items: any[] = [], fallback: { artist?: string; album?: string; art?: string } = {}) {
  const tracks = new Map<string, any>();
  const collections = new Map<string, any>();

  for (const item of items) {
    const isChannel = item.type === 'Channel';
    const kind = isChannel ? 'channel' : item.item_type;
    const id = item.id ?? item.content_id;
    const title = (isChannel ? item.author?.name : item.title ?? item.name ?? item.metadata?.title)?.toString();
    if (!id || !title) continue;

    const art = artwork(isChannel ? item.author?.thumbnails : item.thumbnails ?? item.thumbnail ?? item.content_image?.image);
    if (COLLECTIONS.has(kind) && BROWSE_ID.test(id)) {
      const subtitle =
        item.subtitle?.toString() ||
        item.flex_columns?.[1]?.title?.toString() ||
        item.author?.name ||
        item.subscribers?.toString() ||
        '';
      collections.set(id, { kind, id, title, subtitle, art });
    } else if (VIDEO_ID.test(id)) {
      const artist =
        (item.artists ?? item.authors)?.map((a: any) => a.name).join(', ') ||
        item.author?.name ||
        fallback.artist ||
        item.flex_columns?.[1]?.title?.toString().split(' • ')[0] ||
        'YouTube Music';
      tracks.set(id, {
        _id: `youtube:${id}`,
        youtubeVideoId: id,
        title,
        artist,
        album: item.album?.name || fallback.album || 'YouTube Music',
        duration: item.duration?.seconds || 0,
        kind: 'audio',
        hasCover: true,
        externalArtworkUrl: art || fallback.art || `https://i.ytimg.com/vi/${id}/hqdefault.jpg`,
      });
    }
  }

  return { tracks: [...tracks.values()], collections: [...collections.values()] };
}

async function browse(api: Innertube, kind: string, id: string) {
  if (kind === 'channel') {
    const channel = await api.getChannel(id);
    const videos = await channel.getVideos();
    const title = channel.metadata?.title ?? 'Channel';
    return { title, ...catalog(videos.videos, { artist: title }) };
  }
  if (kind === 'playlist') {
    const playlist = await api.getPlaylist(id);
    const title = playlist.info?.title ?? 'Playlist';
    return { title, ...catalog(playlist.videos) };
  }
  if (kind === 'album') {
    const album = await api.music.getAlbum(id);
    const title = album.header?.title?.toString() ?? 'Album';
    const art = artwork((album.header as any)?.thumbnails);
    return { title, ...catalog(album.contents, { album: title, art }) };
  }
  if (kind === 'artist') {
    const artist = await api.music.getArtist(id);
    const title = artist.header?.title?.toString() ?? 'Artist';
    const items = artist.sections?.flatMap((s: any) => s.contents ?? []) ?? [];
    return { title, ...catalog(items, { artist: title }) };
  }
  throw new Error('Unsupported collection kind');
}

export async function GET(req: NextRequest) {
  const { searchParams } = new URL(req.url);
  const kind = searchParams.get('kind') ?? 'song';
  const q = (searchParams.get('q') ?? '').trim();
  const id = (searchParams.get('id') ?? '').trim();

  try {
    const api = await Innertube.create({ retrieve_player: false });

    if (id && COLLECTIONS.has(kind) && BROWSE_ID.test(id)) {
      return NextResponse.json(await browse(api, kind, id));
    }

    if (!SEARCHES.has(kind)) {
      return NextResponse.json({ error: 'Invalid search kind' }, { status: 400 });
    }
    if (!q) {
      return NextResponse.json({ tracks: [], collections: [], suggestions: [] });
    }

    if (kind === 'suggest') {
      const suggestions = await api.music.getSearchSuggestions(q);
      const list = (suggestions ?? [])
        .flatMap((s: any) => (s.contents ? s.contents.map((c: any) => c.suggestion?.text ?? c.query) : [s.text ?? s]))
        .filter((v: unknown): v is string => typeof v === 'string' && v.trim().length > 0)
        .slice(0, 8);
      return NextResponse.json({ suggestions: list });
    }

    const res: any = await api.music.search(q, { type: kind as any });
    const items = res.results ?? res.contents?.flatMap((s: any) => s.contents ?? []) ?? [];
    const parsed = catalog(items);
    if (kind === 'album') {
      // Filter out YouTube Music "Single" releases so Albums shows real multi-track albums
      const albumsOnly = parsed.collections.filter((c) => !/\bsingle\b/i.test(c.subtitle || ''));
      if (albumsOnly.length > 0) parsed.collections = albumsOnly;
    }
    return NextResponse.json(parsed);
  } catch (err: any) {
    return NextResponse.json({ error: err?.message || 'YouTube lookup failed' }, { status: 500 });
  }
}
