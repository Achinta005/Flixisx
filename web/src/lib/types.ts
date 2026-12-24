export type MediaKind = 'audio' | 'video';

export interface UserAccount {
  id: string;
  email: string;
}

export interface Track {
  _id: string;
  title: string;
  artist: string;
  album: string;
  duration: number;
  folderId: string;
  mimeType: string;
  size: number;
  kind: MediaKind;
  thumbV?: number;
  width?: number;
  height?: number;
  source?: 'drive' | 'cloud';
  hasCover?: boolean;
  createdAt?: string;
  youtubeVideoId?: string;
  externalArtworkUrl?: string | null;
}

export interface Folder {
  _id: string;
  name: string;
  description?: string;
  parentId?: string | null;
  color?: string;
  icon?: string;
  titleFont?: string;
  imageUrl?: string;
  trackCount?: number;
}

export interface Playlist {
  _id: string;
  name: string;
  description: string;
  trackCount: number;
  totalDuration: number;
  coverTrackIds: string[];
  coverUrls?: string[];
  createdAt?: string;
  updatedAt?: string;
}

export interface PlaylistDetail extends Playlist {
  tracks: Track[];
}

export interface YouTubeCollection {
  kind: 'channel' | 'playlist' | 'album' | 'artist';
  id: string;
  url?: string;
  title: string;
  subtitle?: string;
  art?: string;
}

export interface YoutubeTaste {
  account: { email?: string; name?: string; picture?: string };
  liked: Track[];
  channels: YouTubeCollection[];
}

export interface FavouritesData {
  songs: Track[];
  playlistIds: string[];
  channels: YouTubeCollection[];
}

export interface DriveConn {
  id: string;
  email: string;
  name?: string;
  roots: { id: string; name: string }[];
  needsReconnect: boolean;
  canUpload: boolean;
  videos: number;
  syncing: boolean;
  quota: { limit: number | null; usage: number; usageInDrive: number; usageInTrash: number } | null;
}

export type TasteSourceTag = 'library' | 'youtube' | 'favourite' | 'pinned' | 'search';

export interface TastePlayEntry {
  id: string;
  source: 'library' | 'youtube';
  youtubeVideoId?: string;
  title: string;
  artist: string;
  album?: string;
  artwork?: string;
  duration?: number;
  bucket?: 'morning' | 'afternoon' | 'evening' | 'night';
  playedAt: string;
}

export interface UnifiedTasteArtist {
  key: string;
  name: string;
  score: number;
  plays: number;
  skips?: number;
  sources: TasteSourceTag[];
  sampleArt: string;
  pinned: boolean;
}

export interface UnifiedTaste {
  ownerId: string;
  updatedAt: string;
  totalPlays?: number;
  timeBucket?: 'morning' | 'afternoon' | 'evening' | 'night';
  recentPlays: TastePlayEntry[];
  topArtists: UnifiedTasteArtist[];
  topAlbums?: { name: string; score: number }[];
  topKeywords?: { keyword: string; score: number }[];
  searchQueries?: string[];
  seedQueries: string[];
  youtubeConnected: boolean;
  youtubeLiked: Track[];
  youtubeChannels: YouTubeCollection[];
  libraryHighlights: Track[];
  controls: {
    pinnedArtists: string[];
    mutedArtists: string[];
  };
}
