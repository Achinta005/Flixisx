#!/usr/bin/env python3
"""Muxics Manager - minimal GTK3 desktop app for managing music folders.

Left pane: folders.  Right pane: tracks in the selected folder.
Folders: create / rename / delete.  Tracks: upload / delete / copy / move.
Talks to the Ficxus backend (/api/muxics/*).

Uploads (files or YouTube links) are checked against the library first: names that are ≥ 90 % similar
(ignoring case, punctuation, word order, "official video"-style tags, file format and size) open a
"Duplicate found" popup - keep both, replace the old one, or skip the new one.
"""
import base64
import difflib
import glob
import json
import os
import shutil
import sys
import tempfile
import threading
import re
import time
import unicodedata
import uuid
from urllib.parse import parse_qs, urlsplit

import gi
import requests

gi.require_version("Gtk", "3.0")
from gi.repository import GLib, Gtk  # noqa: E402

BASE_URL = os.environ.get("MUXICS_URL", "https://server.achinta.me").rstrip("/")
API = BASE_URL + "/api/muxics"
AUDIO_EXT = ("*.mp3", "*.m4a", "*.flac", "*.wav", "*.ogg", "*.opus", "*.aac")
AUDIO_MIME = {".mp3": "audio/mpeg", ".m4a": "audio/mp4", ".flac": "audio/flac", ".wav": "audio/wav",
              ".ogg": "audio/ogg", ".opus": "audio/ogg", ".aac": "audio/aac"}


def audio_mime(name):
    """Explicit content type - without it the server stores text/plain and duration/seeking break."""
    return AUDIO_MIME.get(os.path.splitext(name)[1].lower(), "application/octet-stream")


class AuthError(RuntimeError):
    """No valid session - the user must sign in again."""


class Session:
    """Per-user Muxics account session: JWT access/refresh tokens persisted in ~/.config/muxics-manager.

    The password is never stored; only the tokens (file mode 0600).
    """

    PATH = os.path.join(os.environ.get("XDG_CONFIG_HOME", os.path.expanduser("~/.config")),
                        "muxics-manager", "session.json")

    def __init__(self):
        self.lock = threading.Lock()
        self.access = self.refresh_tok = self.email = None
        try:
            with open(self.PATH) as fh:
                d = json.load(fh)
            if d.get("base") == BASE_URL:
                self.access, self.refresh_tok, self.email = d.get("access"), d.get("refresh"), d.get("email")
        except (OSError, ValueError):
            pass

    @property
    def active(self):
        return bool(self.refresh_tok or self.access)

    def _save(self):
        os.makedirs(os.path.dirname(self.PATH), mode=0o700, exist_ok=True)
        fd = os.open(self.PATH, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as fh:
            json.dump({"base": BASE_URL, "email": self.email, "access": self.access,
                       "refresh": self.refresh_tok}, fh)

    def clear(self):
        self.access = self.refresh_tok = None
        try:
            os.remove(self.PATH)
        except OSError:
            pass

    def _store(self, body, email=None):
        d = body.get("data", body)
        s = d.get("session", d)
        if not s.get("access_token"):
            raise AuthError("Unexpected login response from server")
        self.access = s["access_token"]
        self.refresh_tok = s.get("refresh_token") or self.refresh_tok
        if email:
            self.email = email
        self._save()

    @staticmethod
    def _post(path, payload):
        r = requests.post(f"{API}/auth/{path}", json=payload, timeout=30)
        if not r.ok:
            try:
                msg = r.json().get("message", r.text)
            except Exception:
                msg = r.text
            if isinstance(msg, list):
                msg = "; ".join(msg)
            raise AuthError(msg or f"HTTP {r.status_code}")
        return r.json()

    def login(self, email, password):
        with self.lock:
            self._store(self._post("login", {"email": email.strip().lower(), "password": password}),
                        email.strip().lower())

    def logout(self):
        try:
            if self.access:
                requests.post(f"{API}/auth/logout", headers={"Authorization": f"Bearer {self.access}"}, timeout=10)
        except requests.RequestException:
            pass
        self.clear()

    def _expiring(self, leeway=60):
        try:
            seg = self.access.split(".")[1]
            exp = json.loads(base64.urlsafe_b64decode(seg + "=" * (-len(seg) % 4)))["exp"]
            return exp - time.time() < leeway
        except Exception:
            return True

    def refresh(self):
        with self.lock:
            if not self.refresh_tok:
                raise AuthError("Session expired - please sign in again")
            try:
                self._store(self._post("refresh", {"refresh_token": self.refresh_tok}))
            except AuthError:
                self.clear()
                raise AuthError("Session expired - please sign in again")

    def headers(self):
        """Bearer header, refreshing the access token first if it is (nearly) expired."""
        if not self.active:
            raise AuthError("Not signed in")
        if not self.access or self._expiring():
            self.refresh()
        return {"Authorization": f"Bearer {self.access}"}


SESSION = Session()


class ApiError(RuntimeError):
    def __init__(self, message, status):
        super().__init__(message)
        self.status = status


def api(method, path, **kw):
    timeout = kw.pop("timeout", 30)
    extra = kw.pop("headers", None) or {}
    streaming = not isinstance(kw.get("data"), (dict, type(None)))  # one-shot body (ProgressBody) can't be replayed
    for attempt in (0, 1):
        r = requests.request(method, API + path, timeout=timeout,
                             headers={**extra, **SESSION.headers()}, **kw)
        if r.status_code == 401 and attempt == 0 and not streaming and not kw.get("files"):
            SESSION.refresh()  # token rejected despite looking valid - rotate once and retry
            continue
        break
    if r.status_code == 401:
        SESSION.clear()
        raise AuthError("Session expired - please sign in again")
    if not r.ok:
        try:
            msg = r.json().get("message", r.text)
        except Exception:
            msg = r.text
        if isinstance(msg, list):
            msg = "; ".join(msg)
        raise ApiError(msg or f"HTTP {r.status_code}", r.status_code)
    return r.json() if r.content else None


class ProgressBody:
    """Streams a multipart/form-data upload in chunks and reports bytes sent: cb(sent, total)."""

    CHUNK = 64 * 1024

    def __init__(self, fields, path, mime, cb):
        self.boundary = uuid.uuid4().hex
        self.path, self.cb = path, cb
        b = self.boundary
        head = "".join(f'--{b}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'
                       for k, v in fields.items())
        fname = os.path.basename(path).replace("\\", "_").replace('"', "%22").replace("\r", "").replace("\n", "")
        head += (f'--{b}\r\nContent-Disposition: form-data; name="file"; filename="{fname}"\r\n'
                 f"Content-Type: {mime}\r\n\r\n")
        self.head = head.encode()
        self.tail = f"\r\n--{b}--\r\n".encode()
        self.total = len(self.head) + os.path.getsize(path) + len(self.tail)

    @property
    def content_type(self):
        return f"multipart/form-data; boundary={self.boundary}"

    def __len__(self):
        return self.total

    def __iter__(self):
        sent = len(self.head)
        yield self.head
        with open(self.path, "rb") as fh:
            while chunk := fh.read(self.CHUNK):
                sent += len(chunk)
                yield chunk
                self.cb(sent, self.total)
        yield self.tail
        self.cb(self.total, self.total)


def drive_upload(folder_id, path, cb=lambda _sent, _total: None):
    size = os.path.getsize(path)
    mime = audio_mime(path)
    if not size:
        raise ValueError("The audio file is empty")
    try:
        session = api("POST", "/upload/session", json={
            "folderId": folder_id, "name": os.path.basename(path),
            "mimeType": mime, "size": size, "allowDuplicate": True,
        })
    except ApiError as err:
        if err.status != 404 or not str(err).startswith("Cannot POST "):
            raise
        body = ProgressBody({"folderId": folder_id, "allowDuplicate": "1"}, path, mime, cb)
        return api("POST", "/upload", data=body, headers={"Content-Type": body.content_type}, timeout=600)

    url = session["url"]
    parsed = urlsplit(url)
    if (parsed.scheme != "https" or parsed.hostname not in ("www.googleapis.com", "content.googleapis.com")
            or parsed.port not in (None, 443) or parsed.username is not None or parsed.password is not None
            or parsed.path != "/upload/drive/v3/files" or not parse_qs(parsed.query).get("upload_id")):
        raise RuntimeError("Invalid Google Drive upload URL")

    def send(content_range, data):
        try:
            with requests.put(url, data=data, headers={"Content-Type": mime, "Content-Range": content_range},
                              allow_redirects=False, timeout=(15, 120)) as response:
                code = response.status_code
                if code in (200, 201):
                    return size
                if code == 308:
                    value = response.headers.get("Range")
                    if not value:
                        return 0
                    match = re.fullmatch(r"bytes=0-(\d+)", value)
                    if not match or int(match[1]) >= size - 1:
                        raise RuntimeError("Google Drive reported an invalid upload range")
                    return int(match[1]) + 1
                if code in (408, 429) or 500 <= code <= 599:
                    return None
                if code in (404, 410):
                    raise RuntimeError("Google Drive upload expired. Start this upload again.")
                raise RuntimeError(f"Google Drive rejected the upload (HTTP {code})")
        except requests.RequestException:
            # A network error may occur after Drive already wrote some of this chunk.
            return None

    def confirmed_offset():
        for attempt in range(3):
            accepted = send(f"bytes */{size}", b"")
            if accepted is not None:
                return accepted
            time.sleep(2 ** attempt)
        raise RuntimeError("Could not resume the Google Drive upload")

    with open(path, "rb") as source:
        offset = 0
        while offset < size:
            wanted = min(4 * 1024 * 1024, size - offset)
            data = source.read(wanted)
            if len(data) != wanted:
                raise RuntimeError("Audio file changed during upload")
            end = offset + wanted
            if end == size and source.read(1):
                raise RuntimeError("Audio file changed during upload")
            start = offset
            stalls = 0
            while start < end:
                accepted = send(f"bytes {start}-{end - 1}/{size}", data[start - offset:])
                if accepted is None:
                    accepted = confirmed_offset()
                if not start <= accepted <= end:
                    raise RuntimeError("Google Drive reported an unexpected upload range")
                stalls = stalls + 1 if accepted == start else 0
                if stalls >= 3:
                    raise RuntimeError("Google Drive upload made no progress")
                start = accepted
                cb(start, size)
            offset = end

    # The completion request is idempotent by track ID, so retry if the response was lost.
    completion = {"trackId": session["trackId"], "fileId": session["fileId"]}
    for attempt in range(3):
        try:
            return api("POST", "/upload/complete", json=completion, timeout=120)
        except (ApiError, requests.RequestException) as err:
            if (isinstance(err, ApiError) and err.status < 500 and err.status != 429) or attempt == 2:
                raise
            time.sleep(2 ** attempt)


def fmt_dur(s):
    s = int(s or 0)
    return f"{s // 60}:{s % 60:02d}"


def fmt_size(b):
    b = float(b or 0)
    for u in ("B", "KB", "MB", "GB"):
        if b < 1024:
            return f"{b:.0f} {u}" if u == "B" else f"{b:.1f} {u}"
        b /= 1024
    return f"{b:.1f} TB"


# ---------- duplicate detection ----------
# Words that differ between two uploads of the same song (YouTube rips, lyric videos, quality tags…).
_NOISE = {"official", "video", "videos", "audio", "lyric", "lyrics", "lyrical", "hd", "hq", "4k", "1080p", "720p",
          "full", "song", "songs", "mv", "visualizer", "visualiser", "music", "new", "latest"}
_MEDIA_EXT = {".mp3", ".m4a", ".flac", ".wav", ".ogg", ".opus", ".aac", ".wma", ".mp4", ".webm", ".mkv"}
DUP_THRESHOLD = 0.90


def normalize(name, strip_ext=True):
    """Lower-case, accent-free, punctuation-free, noise-word-free form used for comparing names."""
    if strip_ext:
        stem, ext = os.path.splitext(name)
        if ext.lower() in _MEDIA_EXT:  # only real media extensions - "Mr. Brightside" has none
            name = stem
    s = unicodedata.normalize("NFKD", name)
    s = "".join(c for c in s if not unicodedata.combining(c)).casefold()
    s = re.sub(r"[^\w\s]|_", " ", s)
    toks = [t for t in s.split() if t not in _NOISE]
    return " ".join(toks)


def similarity(a, b):
    """0..1 similarity of two names, ignoring case/punctuation/word order/noise words."""
    na, nb = normalize(a), normalize(b)
    if not na or not nb:
        return 0.0
    seq = difflib.SequenceMatcher(None, na, nb).ratio()
    tok = difflib.SequenceMatcher(None, " ".join(sorted(na.split())), " ".join(sorted(nb.split()))).ratio()
    return max(seq, tok)


def find_duplicates(name, library, limit=4, threshold=DUP_THRESHOLD):
    """Library tracks (dicts with title/artist) whose title - or "artist title" - matches `name` ≥ threshold."""
    out = []
    for t in library:
        title, artist = t.get("title") or "", t.get("artist") or ""
        cands = [title, f"{artist} {title}", f"{title} {artist}"] if artist and artist != "Unknown Artist" else [title]
        score = max((similarity(name, c) for c in cands), default=0.0)
        if score >= threshold:
            out.append((score, t))
    out.sort(key=lambda x: -x[0])
    return out[:limit]


# Responses of the duplicate popup
DUP_SKIP, DUP_KEEP_BOTH, DUP_REPLACE = 1, 2, 3


class DupDialog(Gtk.Dialog):
    """"Duplicate found": the new song vs the look-alikes already in the library."""

    def __init__(self, parent, name, size, matches, folder_names, batch):
        super().__init__(title="Duplicate found", transient_for=parent, modal=True)
        self.set_default_size(620, -1)
        box = self.get_content_area()
        box.set_spacing(10)
        box.set_border_width(14)

        head = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        head.pack_start(Gtk.Image.new_from_icon_name("dialog-warning", Gtk.IconSize.DIALOG), False, False, 0)
        txt = Gtk.Label(xalign=0, wrap=True, use_markup=True)
        ext = os.path.splitext(name)[1].lstrip(".").upper() if os.path.splitext(name)[1].lower() in _MEDIA_EXT else ""
        details = " · ".join(x for x in (ext, fmt_size(size) if size else "") if x)
        txt.set_markup(f"<big><b>This song looks like one you already have</b></big>\n"
                       f"New: <b>{GLib.markup_escape_text(name)}</b>" + (f"  <small>({details})</small>" if details else ""))
        head.pack_start(txt, True, True, 0)
        box.pack_start(head, False, False, 0)

        box.pack_start(Gtk.Label(label="Already in your library (pick which one to replace):", xalign=0), False, False, 0)
        self.store = Gtk.ListStore(str, str, str, str, str, str)  # id, match, title, artist, folder, size
        for score, t in matches:
            self.store.append([t["_id"], f"{score * 100:.0f}%", t.get("title", ""), t.get("artist", ""),
                               folder_names.get(t.get("folderId"), "?"), fmt_size(t.get("size"))])
        self.tree = Gtk.TreeView(model=self.store)
        for i, (title, w) in enumerate((("Match", 60), ("Title", 230), ("Artist", 130), ("Folder", 110), ("Size", 70))):
            col = Gtk.TreeViewColumn(title, Gtk.CellRendererText(ellipsize=3), text=i + 1)
            col.set_min_width(w)
            col.set_resizable(True)
            self.tree.append_column(col)
        self.tree.get_selection().select_path(Gtk.TreePath.new_first())
        sw = Gtk.ScrolledWindow(shadow_type=Gtk.ShadowType.IN, min_content_height=min(150, 34 + 28 * len(matches)))
        sw.add(self.tree)
        box.pack_start(sw, True, True, 0)

        self.all_cb = Gtk.CheckButton(label="Do the same for all remaining duplicates in this batch")
        if batch:
            box.pack_start(self.all_cb, False, False, 0)
        box.pack_start(Gtk.Label(label="Replace uploads the new file first, then deletes the selected old track.",
                                 xalign=0, wrap=True, sensitive=False), False, False, 0)

        self.add_button("Skip new (keep old)", DUP_SKIP)
        self.add_button("Keep both", DUP_KEEP_BOTH)
        rb = self.add_button("Replace old with new", DUP_REPLACE)
        rb.get_style_context().add_class("destructive-action")
        self.set_default_response(DUP_KEEP_BOTH)
        self.show_all()

    def result(self):
        resp = self.run()
        if resp not in (DUP_SKIP, DUP_KEEP_BOTH, DUP_REPLACE):
            resp = DUP_SKIP  # closed with Esc/X: never touch anything
        model, it = self.tree.get_selection().get_selected()
        old_id = model[it][0] if it else self.store[0][0]
        everything = self.all_cb.get_active()
        self.destroy()
        return resp, old_id, everything


class App(Gtk.Window):
    def __init__(self):
        super().__init__(title="Muxics Manager")
        self.set_default_size(900, 560)
        self.folders = []
        self.cur = None  # selected folder dict

        root = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        self.add(root)

        # Header bar (native look)
        hb = Gtk.HeaderBar(show_close_button=True, title="Muxics Manager")
        self.set_titlebar(hb)
        b = Gtk.Button.new_from_icon_name("view-refresh-symbolic", Gtk.IconSize.BUTTON)
        b.set_tooltip_text("Refresh")
        b.connect("clicked", lambda *_: self.load_folders())
        hb.pack_end(b)
        self.acct = Gtk.MenuButton(label="Sign in")
        self.acct.set_tooltip_text("Account")
        hb.pack_start(self.acct)
        acct_menu = Gtk.Menu()
        for lbl, cb in (("Switch account…", lambda *_: self.sign_in()), ("Sign out", lambda *_: self.sign_out())):
            mi = Gtk.MenuItem(label=lbl)
            mi.connect("activate", cb)
            acct_menu.append(mi)
        acct_menu.show_all()
        self.acct.set_popup(acct_menu)

        paned = Gtk.Paned(orientation=Gtk.Orientation.HORIZONTAL, position=260)
        root.pack_start(paned, True, True, 0)

        # ---- Folders pane ----
        left = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        self.fstore = Gtk.ListStore(str, str, int)  # id, name, count
        self.ftree = Gtk.TreeView(model=self.fstore, headers_visible=True)
        self.ftree.append_column(Gtk.TreeViewColumn("Folders", Gtk.CellRendererText(), text=1))
        c = Gtk.TreeViewColumn("Tracks", Gtk.CellRendererText(xalign=1), text=2)
        self.ftree.append_column(c)
        self.ftree.get_column(0).set_expand(True)
        self.ftree.get_selection().connect("changed", self.on_folder_sel)
        sw = Gtk.ScrolledWindow(shadow_type=Gtk.ShadowType.IN)
        sw.add(self.ftree)
        left.pack_start(sw, True, True, 0)
        self.ftree.connect("button-press-event", self.on_folder_click)
        paned.pack1(left, False, False)

        # ---- Tracks pane ----
        right = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)

        # YouTube audio downloader: paste link -> download best audio -> upload to selected folder
        yt = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6, margin=8)
        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        self.yt_entry = Gtk.Entry(placeholder_text="Paste YouTube link to download audio into the selected folder…",
                                  hexpand=True, activates_default=False)
        self.yt_entry.connect("activate", self.yt_download)
        self.yt_btn = Gtk.Button(label="Download")
        self.yt_btn.get_style_context().add_class("suggested-action")
        self.yt_btn.connect("clicked", self.yt_download)
        row.pack_start(self.yt_entry, True, True, 0)
        row.pack_start(self.yt_btn, False, False, 0)
        self.yt_bar = Gtk.ProgressBar(show_text=True, no_show_all=True)
        yt.pack_start(row, False, False, 0)
        yt.pack_start(self.yt_bar, False, False, 0)
        right.pack_start(yt, False, False, 0)
        self._pulse_id = None

        self.tstore = Gtk.ListStore(str, str, str, str, str, str)  # id,title,artist,album,dur,size
        self.ttree = Gtk.TreeView(model=self.tstore)
        self.ttree.get_selection().set_mode(Gtk.SelectionMode.MULTIPLE)
        for i, (t, w) in enumerate((("Title", 260), ("Artist", 160), ("Album", 140), ("Time", 60), ("Size", 70))):
            col = Gtk.TreeViewColumn(t, Gtk.CellRendererText(ellipsize=3), text=i + 1)
            col.set_resizable(True)
            col.set_min_width(w)
            self.ttree.append_column(col)
        self.ttree.connect("button-press-event", self.on_track_click)
        sw2 = Gtk.ScrolledWindow(shadow_type=Gtk.ShadowType.IN)
        sw2.add(self.ttree)
        right.pack_start(sw2, True, True, 0)
        paned.pack2(right, True, False)

        # ---- Status bar ----
        self.status = Gtk.Statusbar()
        root.pack_start(self.status, False, False, 0)

        self.connect("destroy", Gtk.main_quit)
        self.show_all()
        GLib.idle_add(self.start_session)

    # ---------- account ----------
    def start_session(self):
        """Connect on launch: saved session -> MUXICS_EMAIL/MUXICS_PASSWORD env -> login dialog."""
        if SESSION.active:
            self.after_login()
            return False
        email, pw = os.environ.get("MUXICS_EMAIL"), os.environ.get("MUXICS_PASSWORD")
        if email and pw:
            try:
                SESSION.login(email, pw)
                self.after_login()
                return False
            except Exception as e:  # noqa: BLE001
                self.error(f"Auto sign-in failed: {e}")
        self.sign_in()
        return False

    def after_login(self):
        self.acct.set_label(SESSION.email or "Account")
        self.load_folders()

    def sign_in(self, *_):
        d = Gtk.Dialog(title="Sign in to Muxics", transient_for=self, modal=True)
        d.add_buttons("Quit" if not SESSION.active else "Cancel", Gtk.ResponseType.CANCEL,
                      "Sign in", Gtk.ResponseType.OK)
        d.set_default_response(Gtk.ResponseType.OK)
        grid = Gtk.Grid(row_spacing=8, column_spacing=8, margin=12)
        em = Gtk.Entry(text=os.environ.get("MUXICS_EMAIL") or SESSION.email or "", width_chars=34,
                       activates_default=True)
        pw = Gtk.Entry(visibility=False, width_chars=34, activates_default=True)
        msg = Gtk.Label(xalign=0)
        for i, (lbl, w) in enumerate((("Email", em), ("Password", pw))):
            grid.attach(Gtk.Label(label=lbl, xalign=1), 0, i, 1, 1)
            grid.attach(w, 1, i, 1, 1)
        grid.attach(msg, 1, 2, 1, 1)
        d.get_content_area().add(grid)
        d.show_all()
        while True:
            resp = d.run()
            if resp != Gtk.ResponseType.OK:
                d.destroy()
                if not SESSION.active:
                    Gtk.main_quit()
                return
            try:
                SESSION.login(em.get_text(), pw.get_text())
                break
            except Exception as e:  # noqa: BLE001
                msg.set_text(str(e))
        d.destroy()
        self.folders, self.cur = [], None
        self.fstore.clear()
        self.tstore.clear()
        self.after_login()

    def sign_out(self, *_):
        SESSION.logout()
        self.acct.set_label("Sign in")
        self.folders, self.cur = [], None
        self.fstore.clear()
        self.tstore.clear()
        self.sign_in()

    # ---------- helpers ----------
    def popup(self, event, items):
        """items: list of (label, callback, enabled); None = separator."""
        menu = Gtk.Menu()
        for it in items:
            if it is None:
                mi = Gtk.SeparatorMenuItem()
            else:
                label, cb, enabled = it
                mi = Gtk.MenuItem(label=label)
                mi.set_sensitive(enabled)
                mi.connect("activate", lambda _w, cb=cb: cb())
            menu.append(mi)
        menu.show_all()
        menu.popup_at_pointer(event)

    def on_folder_click(self, tree, event):
        if event.button != 3:
            return False
        hit = tree.get_path_at_pos(int(event.x), int(event.y))
        if hit:
            tree.get_selection().select_path(hit[0])
        has = hit is not None
        self.popup(event, [
            ("New folder…", self.new_folder, True),
            None,
            ("Rename…", self.rename_folder, has),
            ("Import music from Drive", self.import_drive_music, has),
            ("Delete…", self.delete_folder, has),
            None,
            ("Refresh", self.load_folders, True),
        ])
        return True

    def on_track_click(self, tree, event):
        if event.button != 3:
            return False
        sel = tree.get_selection()
        hit = tree.get_path_at_pos(int(event.x), int(event.y))
        if hit and not sel.path_is_selected(hit[0]):
            sel.unselect_all()
            sel.select_path(hit[0])
        elif not hit:
            sel.unselect_all()
        n = len(self.sel_tracks())
        has_f = self.cur is not None
        self.popup(event, [
            ("Upload music…", self.upload, has_f),
            None,
            ("Edit / Rename…", self.edit_track, n == 1),
            ("Copy to…", lambda: self.transfer("copy"), n > 0),
            ("Move to…", lambda: self.transfer("move"), n > 0),
            None,
            ("Delete", self.delete_tracks, n > 0),
        ])
        return True

    def on_ui(self, fn):
        """Run fn() on the GTK thread from a worker thread and wait for its result (for popups)."""
        ev, box = threading.Event(), {}

        def run():
            try:
                box["r"] = fn()
            except Exception as e:  # noqa: BLE001
                box["e"] = e
            ev.set()
            return False

        GLib.idle_add(run)
        ev.wait()
        if "e" in box:
            raise box["e"]
        return box["r"]

    @staticmethod
    def fetch_library():
        """All music tracks of the account (movies are a separate library)."""
        return [t for t in (api("GET", "/tracks", timeout=60) or []) if t.get("kind") != "video"]

    def resolve_duplicate(self, name, size, lib, batch, memo):
        """Worker-thread helper. Returns (action, old_track_id): action = "upload" | "skip" | "replace".

        memo["choice"] = (response, ...) remembers "do the same for all remaining duplicates".
        """
        matches = find_duplicates(name, lib)
        if not matches:
            return "upload", None, None
        names = {f["_id"]: f["name"] for f in self.folders}
        if memo.get("choice"):
            resp = memo["choice"]
            old_id = matches[0][1]["_id"]
        else:
            resp, old_id, everything = self.on_ui(lambda: DupDialog(self, name, size, matches, names, batch).result())
            if everything:
                memo["choice"] = resp
        if resp == DUP_SKIP:
            return "skip", None, matches
        if resp == DUP_REPLACE:
            return "replace", old_id, matches
        return "keep", None, matches

    def say(self, msg):
        self.status.pop(0)
        self.status.push(0, msg)

    def bg(self, work, done=None, busy=None):
        """Run work() in a thread; call done(result) on the UI thread."""
        if busy:
            self.say(busy)
        self.set_sensitive(False)

        def run():
            try:
                res, err = work(), None
            except Exception as e:  # noqa: BLE001
                res, err = None, e
            GLib.idle_add(finish, res, err)

        def finish(res, err):
            self.set_sensitive(True)
            if isinstance(err, AuthError):
                self.say("Signed out")
                self.sign_in()
            elif err:
                self.say("Error")
                self.error(str(err))
            elif done:
                done(res)
            return False

        threading.Thread(target=run, daemon=True).start()

    def error(self, text):
        d = Gtk.MessageDialog(transient_for=self, modal=True, message_type=Gtk.MessageType.ERROR,
                              buttons=Gtk.ButtonsType.CLOSE, text="Something went wrong", secondary_text=text)
        d.run()
        d.destroy()

    def confirm(self, text, sub=""):
        d = Gtk.MessageDialog(transient_for=self, modal=True, message_type=Gtk.MessageType.QUESTION,
                              buttons=Gtk.ButtonsType.CANCEL, text=text, secondary_text=sub)
        d.add_button("Delete", Gtk.ResponseType.OK)
        d.get_widget_for_response(Gtk.ResponseType.OK).get_style_context().add_class("destructive-action")
        ok = d.run() == Gtk.ResponseType.OK
        d.destroy()
        return ok

    def ask_name(self, title, initial=""):
        d = Gtk.Dialog(title=title, transient_for=self, modal=True)
        d.add_buttons("Cancel", Gtk.ResponseType.CANCEL, "OK", Gtk.ResponseType.OK)
        d.set_default_response(Gtk.ResponseType.OK)
        e = Gtk.Entry(text=initial, activates_default=True, margin=12, width_chars=32)
        d.get_content_area().add(e)
        d.show_all()
        name = e.get_text().strip() if d.run() == Gtk.ResponseType.OK else None
        d.destroy()
        return name or None

    def pick_folder(self, title, exclude_id):
        opts = [f for f in self.folders if f["_id"] != exclude_id]
        if not opts:
            self.error("There is no other folder. Create one first.")
            return None
        d = Gtk.Dialog(title=title, transient_for=self, modal=True)
        d.add_buttons("Cancel", Gtk.ResponseType.CANCEL, "OK", Gtk.ResponseType.OK)
        combo = Gtk.ComboBoxText(margin=12)
        for f in opts:
            combo.append(f["_id"], f["name"])
        combo.set_active(0)
        d.get_content_area().add(combo)
        d.show_all()
        res = combo.get_active_id() if d.run() == Gtk.ResponseType.OK else None
        d.destroy()
        return res

    def sel_tracks(self):
        model, paths = self.ttree.get_selection().get_selected_rows()
        return [(model[p][0], model[p][1]) for p in paths]

    # ---------- folders ----------
    def load_folders(self, select_id=None):
        keep = select_id or (self.cur["_id"] if self.cur else None)

        def done(rows):
            # This app is for music only: movie categories (Flixisx, kind="video") live in the same account but are hidden here.
            rows = [f for f in rows if f.get("kind") != "video"]
            self.folders = sorted(rows, key=lambda f: f["name"].lower())
            self.fstore.clear()
            target = None
            for f in self.folders:
                it = self.fstore.append([f["_id"], f["name"], f.get("trackCount", 0)])
                if f["_id"] == keep:
                    target = it
            if target:
                self.ftree.get_selection().select_iter(target)
            else:
                self.cur = None
                self.tstore.clear()
            self.say(f"{len(self.folders)} folders")

        self.bg(lambda: api("GET", "/folders"), done, "Loading…")

    def on_folder_sel(self, sel):
        model, it = sel.get_selected()
        self.cur = next((f for f in self.folders if it and f["_id"] == model[it][0]), None)
        if self.cur:
            self.load_tracks()

    def new_folder(self, *_):
        name = self.ask_name("New folder")
        if name:
            self.bg(lambda: api("POST", "/folders", json={"name": name}),
                    lambda r: self.load_folders(r["_id"]), "Creating folder…")

    def rename_folder(self, *_):
        fid = self.cur["_id"]
        name = self.ask_name("Rename folder", self.cur["name"])
        if name and name != self.cur["name"]:
            self.bg(lambda: api("PATCH", f"/folders/{fid}", json={"name": name}),
                    lambda r: self.load_folders(fid), "Renaming…")

    def delete_folder(self, *_):
        f = self.cur
        if self.confirm(f"Delete folder “{f['name']}”?",
                        f"This also permanently deletes its {f.get('trackCount', 0)} track(s)."):
            self.cur = None
            self.bg(lambda: api("DELETE", f"/folders/{f['_id']}"),
                    lambda r: self.load_folders(), "Deleting folder…")

    # ---------- tracks ----------
    def load_tracks(self):
        fid = self.cur["_id"]

        def done(rows):
            if not self.cur or self.cur["_id"] != fid:
                return
            self.tstore.clear()
            for t in rows:
                self.tstore.append([t["_id"], t.get("title", ""), t.get("artist", ""), t.get("album", ""),
                                    fmt_dur(t.get("duration")), fmt_size(t.get("size"))])
            self.say(f"{len(rows)} tracks in “{self.cur['name']}”")
    
        self.bg(lambda: api("GET", f"/folders/{fid}/tracks"), done, "Loading tracks…")

    def import_drive_music(self):
        if not self.cur:
            return
        folder_id = self.cur["_id"]

        def done(result):
            self.load_folders(folder_id)
            self.say(f"Imported {result['added']} tracks from Drive")

        self.bg(lambda: api("POST", "/music/import-drive", json={"folderId": folder_id}, timeout=120),
                done, "Importing from Drive…")

    def upload(self, *_):
        d = Gtk.FileChooserDialog(title="Upload music", transient_for=self, action=Gtk.FileChooserAction.OPEN)
        d.add_buttons("Cancel", Gtk.ResponseType.CANCEL, "Upload", Gtk.ResponseType.OK)
        d.set_select_multiple(True)
        flt = Gtk.FileFilter()
        flt.set_name("Audio files")
        for e in AUDIO_EXT:
            flt.add_pattern(e)
            flt.add_pattern(e.upper())
        d.add_filter(flt)
        paths = d.get_filenames() if d.run() == Gtk.ResponseType.OK else []
        d.destroy()
        if not paths:
            return
        fid = self.cur["_id"]

        def work():
            fails, skipped, replaced = [], 0, 0
            try:
                lib = self.fetch_library()
            except AuthError:
                raise
            except Exception:  # noqa: BLE001 - checking is best effort; never block uploading
                lib = []
            memo = {}
            for i, p in enumerate(paths, 1):
                base = os.path.basename(p)
                GLib.idle_add(self.say, f"Checking {i}/{len(paths)}: {base}")
                try:
                    action, old_id, _m = self.resolve_duplicate(base, os.path.getsize(p), lib, len(paths) > 1, memo)
                except AuthError:
                    raise
                except Exception as e:  # noqa: BLE001
                    fails.append(f"{base}: {e}")
                    continue
                if action == "skip":
                    skipped += 1
                    continue
                GLib.idle_add(self.say, f"Uploading {i}/{len(paths)}: {base}")
                try:
                    drive_upload(fid, p)
                    lib.append({"_id": None, "title": os.path.splitext(base)[0], "artist": "", "folderId": fid,
                                "size": os.path.getsize(p)})
                    if action == "replace" and old_id:
                        api("DELETE", f"/tracks/{old_id}")
                        lib[:] = [t for t in lib if t.get("_id") != old_id]
                        replaced += 1
                except Exception as e:  # noqa: BLE001
                    fails.append(f"{base}: {e}")
            return fails, skipped, replaced

        def done(res):
            fails, skipped, replaced = res
            self.load_folders(fid)
            bits = []
            if skipped:
                bits.append(f"{skipped} duplicate(s) skipped")
            if replaced:
                bits.append(f"{replaced} replaced")
            if bits:
                self.say("Upload finished: " + ", ".join(bits))
            if fails:
                self.error("Some files failed:\n" + "\n".join(fails))

        self.bg(work, done, "Uploading…")

    # ---------- YouTube download ----------
    def yt_set(self, frac, text):
        """UI-thread progress update. frac=None -> indeterminate pulse."""
        self.yt_bar.show()
        self.yt_bar.set_text(text)
        if frac is None:
            if self._pulse_id is None:
                self._pulse_id = GLib.timeout_add(100, self._yt_pulse)
        else:
            self._yt_stop_pulse()
            self.yt_bar.set_fraction(max(0.0, min(1.0, frac)))
        return False

    def _yt_pulse(self):
        self.yt_bar.pulse()
        return True

    def _yt_stop_pulse(self):
        if self._pulse_id is not None:
            GLib.source_remove(self._pulse_id)
            self._pulse_id = None

    def yt_download(self, *_):
        url = self.yt_entry.get_text().strip()
        if not self.cur:
            self.error("Select a folder first - the song will be uploaded there.")
            return
        if not url.startswith(("http://", "https://")):
            self.error("Paste a valid YouTube link.")
            return
        # Prefer a newer yt-dlp bundled next to this script (YouTube breaks old versions quickly).
        local = os.path.join(os.path.dirname(os.path.abspath(__file__)), "yt-dlp")
        if os.path.isfile(local) and local not in sys.path:
            sys.path.insert(0, local)
        try:
            import yt_dlp  # noqa: PLC0415
        except ImportError:
            self.error("yt-dlp is not installed.\nInstall it with:  pip install -U yt-dlp")
            return

        fid, fname = self.cur["_id"], self.cur["name"]
        have_ffmpeg = shutil.which("ffmpeg") is not None
        self.yt_entry.set_sensitive(False)
        self.yt_btn.set_sensitive(False)
        self.yt_bar.set_fraction(0)
        self.yt_set(0, "Starting…")

        def hook(d):
            if d["status"] == "downloading":
                total = d.get("total_bytes") or d.get("total_bytes_estimate")
                done = d.get("downloaded_bytes") or 0
                if total:
                    spd = d.get("speed")
                    eta = d.get("eta")
                    txt = f"Downloading {done / total * 100:.0f}%"
                    if spd:
                        txt += f" · {fmt_size(spd)}/s"
                    if eta is not None:
                        txt += f" · {fmt_dur(eta)} left"
                    GLib.idle_add(self.yt_set, done / total, txt)
                else:
                    GLib.idle_add(self.yt_set, None, f"Downloading {fmt_size(done)}")
            elif d["status"] == "finished":
                GLib.idle_add(self.yt_set, 1.0, "Download complete")

        def pp_hook(d):
            if d["status"] == "started":
                GLib.idle_add(self.yt_set, None, "Processing audio…")

        def work():
            with tempfile.TemporaryDirectory(prefix="muxics_yt_") as tmp:
                opts = {
                    # Prefer the m4a (AAC) stream: no re-encode, duration stored in the header so
                    # seeking works, and cover art embeds cleanly. Falls back to the best other stream.
                    "format": "bestaudio[ext=m4a]/bestaudio/best",
                    "outtmpl": os.path.join(tmp, "%(title).150B.%(ext)s"),
                    "noplaylist": True,
                    "quiet": True,
                    "no_warnings": True,
                    "progress_hooks": [hook],
                    "postprocessor_hooks": [pp_hook],
                }
                # YouTube needs a JS runtime; yt-dlp only auto-enables deno, so point it at node.
                node = shutil.which("node") or next(iter(sorted(glob.glob(
                    os.path.expanduser("~/.nvm/versions/node/*/bin/node")))), None)
                if node:
                    opts["js_runtimes"] = {"node": {"path": node}}
                if have_ffmpeg:
                    opts["writethumbnail"] = True
                    opts["postprocessors"] = [
                        {"key": "FFmpegExtractAudio", "preferredcodec": "best"},
                        {"key": "FFmpegMetadata", "add_metadata": True},
                        {"key": "FFmpegThumbnailsConvertor", "format": "jpg", "when": "before_dl"},
                        {"key": "EmbedThumbnail"},
                    ]
                replace_id = None
                with yt_dlp.YoutubeDL(opts) as ydl:
                    GLib.idle_add(self.yt_set, None, "Checking for duplicates…")
                    info = ydl.extract_info(url, download=False)
                    title = (info.get("title") or "").strip()
                    try:
                        lib = self.fetch_library()
                    except AuthError:
                        raise
                    except Exception:  # noqa: BLE001 - best effort
                        lib = []
                    if title and lib:
                        action, replace_id, _m = self.resolve_duplicate(title, 0, lib, False, {})
                        if action == "skip":
                            return None  # nothing downloaded or uploaded
                    ydl.process_ie_result(info, download=True)
                files = [f for f in os.listdir(tmp) if f.lower().endswith(tuple(e[1:] for e in AUDIO_EXT))]
                if not files:
                    raise RuntimeError("Downloaded audio is not in a supported format "
                                       "(install ffmpeg to enable more formats).")
                path = os.path.join(tmp, files[0])
                GLib.idle_add(self.yt_set, None, f"Uploading to “{fname}”…")
                t0, last = time.monotonic(), [0.0]

                def up_cb(sent, total):
                    now = time.monotonic()
                    if sent < total and now - last[0] < 0.1:
                        return  # throttle UI updates
                    last[0] = now
                    if sent >= total:
                        GLib.idle_add(self.yt_set, None, "Sent - processing on server…")
                    else:
                        spd = sent / max(now - t0, 1e-6)
                        GLib.idle_add(self.yt_set, sent / total,
                                      f"Uploading to “{fname}” {sent / total * 100:.0f}% · {fmt_size(spd)}/s")

                drive_upload(fid, path, up_cb)
                if replace_id:
                    api("DELETE", f"/tracks/{replace_id}")
                return files[0]

        def finish(res, err):
            self._yt_stop_pulse()
            self.yt_entry.set_sensitive(True)
            self.yt_btn.set_sensitive(True)
            if err:
                self.yt_bar.hide()
                if isinstance(err, AuthError):
                    self.sign_in()
                else:
                    self.error(str(err))
            elif res is None:
                self.yt_bar.hide()
                self.yt_entry.set_text("")
                self.say("Skipped - already in your library")
            else:
                self.yt_bar.set_fraction(1.0)
                self.yt_bar.set_text("Uploaded ✓")
                self.yt_entry.set_text("")
                self.say(f"Uploaded “{res}” to “{fname}”")
                self.load_folders(self.cur["_id"] if self.cur else fid)
            return False

        def run():
            try:
                res, err = work(), None
            except Exception as e:  # noqa: BLE001
                res, err = None, e
            GLib.idle_add(finish, res, err)

        threading.Thread(target=run, daemon=True).start()

    def edit_track(self, *_):
        sel = self.sel_tracks()
        if len(sel) != 1:
            return
        tid = sel[0][0]
        row = next(r for r in self.tstore if r[0] == tid)
        d = Gtk.Dialog(title="Edit track", transient_for=self, modal=True)
        d.add_buttons("Cancel", Gtk.ResponseType.CANCEL, "Save", Gtk.ResponseType.OK)
        d.set_default_response(Gtk.ResponseType.OK)
        grid = Gtk.Grid(row_spacing=8, column_spacing=8, margin=12)
        entries = {}
        for i, (key, label, val) in enumerate((("title", "Title", row[1]), ("artist", "Artist", row[2]),
                                               ("album", "Album", row[3]))):
            grid.attach(Gtk.Label(label=label, xalign=1), 0, i, 1, 1)
            e = Gtk.Entry(text=val or "", width_chars=36, activates_default=True)
            grid.attach(e, 1, i, 1, 1)
            entries[key] = e
        d.get_content_area().add(grid)
        d.show_all()
        body = None
        if d.run() == Gtk.ResponseType.OK:
            body = {k: e.get_text().strip() for k, e in entries.items() if e.get_text().strip()}
        d.destroy()
        if body:
            fid = self.cur["_id"]
            self.bg(lambda: api("PATCH", f"/tracks/{tid}", json=body),
                    lambda _: self.load_tracks(), "Saving…")

    def delete_tracks(self, *_):
        sel = self.sel_tracks()
        if self.confirm(f"Delete {len(sel)} track(s)?", "This cannot be undone."):
            def work():
                for tid, _ in sel:
                    api("DELETE", f"/tracks/{tid}")
            self.bg(work, lambda _: self.load_folders(), "Deleting…")

    def transfer(self, mode):
        sel = self.sel_tracks()
        target = self.pick_folder(f"{mode.title()} {len(sel)} track(s) to…", self.cur["_id"])
        if not target:
            return

        def work():
            for tid, _ in sel:
                if mode == "copy":
                    api("POST", f"/tracks/{tid}/copy", json={"targetFolderId": target}, timeout=300)
                else:
                    api("PATCH", f"/tracks/{tid}/move", json={"targetFolderId": target})

        self.bg(work, lambda _: self.load_folders(), "Copying…" if mode == "copy" else "Moving…")


if __name__ == "__main__":
    App()
    Gtk.main()
