"""Zajil's use of yt-dlp on Android (ADR-0012, section 6).

yt-dlp only finds a video's formats here; Zajil's own engine downloads them,
and Android's MediaMuxer joins the picture and the sound, as on the desktop.
Nothing is downloaded or written by this module, apart from what yt-dlp
keeps in memory, and it never runs a JavaScript runtime other than the
QuickJS-NG that the app ships, and that only in the app's isolated process
([jsbox], ADR-0009's rule on Android): never in the app's own process.
"""

import json
import socket
import sys
import time

# Fields of a format that the app needs, and no other.
FORMAT_FIELDS = (
    "format_id", "ext", "vcodec", "acodec", "height", "width", "fps", "tbr",
    "abr", "vbr", "filesize", "filesize_approx", "language", "language_preference",
    "format_note", "url", "http_headers", "protocol", "has_drm", "dynamic_range",
)

# The most entries of a playlist that are listed, as the desktop's
# (zajil-core video/output.rs, MAX_PLAYLIST_ENTRIES).
MAX_PLAYLIST_ENTRIES = 1000

INFO_FIELDS = (
    "id", "title", "duration", "webpage_url", "extractor_key", "is_live", "live_status",
    "thumbnail", "channel", "uploader",
)


# QuickJS-NG's version in the app (tools/quickjs/pins.txt): yt-dlp is told it,
# instead of running the program to ask.
QJS_VERSION = (0, 17, 0)


class _NoLog:
    """yt-dlp's logger: nothing goes to stderr, and so nothing to logcat (its
    messages may hold a link and its token). The app says what went wrong
    from the error it gets back."""

    def debug(self, msg):
        pass

    def info(self, msg):
        pass

    def warning(self, msg):
        pass

    def error(self, msg):
        pass


_host_check = None
_getaddrinfo = socket.getaddrinfo


def _guarded_getaddrinfo(host, *args, **kwargs):
    """Every connection yt-dlp makes (a page, each redirect, a fragment, a
    playlist's entry) resolves its host here first: a host on the app's
    list of harmful sites is refused before anything is asked of it, as
    the engine refuses it (Protection.hostCheck)."""
    check = _host_check
    if check is not None and isinstance(host, (str, bytes)):
        name = (host.decode("ascii", "replace") if isinstance(host, bytes) else host).lower().rstrip(".")
        if not name or check.refused(name):
            raise socket.gaierror(socket.EAI_NONAME, "refused by Zajil's protection")
    return _getaddrinfo(host, *args, **kwargs)


def _guard_hosts(host_check):
    """Installs [host_check] (the app's) for every connection from now on."""
    global _host_check
    _host_check = host_check
    socket.getaddrinfo = _guarded_getaddrinfo


def _origin_referer(referer):
    """Only the page's origin, never its path, query or fragment (which may
    hold a token): the Referer yt-dlp sends to every host it asks."""
    from urllib.parse import urlsplit
    try:
        parts = urlsplit(referer or "")
        host = parts.netloc.rpartition("@")[2].lower()
    except ValueError:
        return None
    if parts.scheme not in ("http", "https") or not host:
        return None
    return f"{parts.scheme}://{host}/"


def _quickjs_in_box(jsbox):
    """yt-dlp's QuickJS-NG runs in the app's isolated process ([jsbox]), never
    as a program of the app's own: the challenge's script goes there, and
    its output comes back. True if this yt-dlp could be set so; if not, no
    JavaScript runtime is given to it at all."""
    if jsbox is None:
        return False
    try:
        from yt_dlp.extractor.youtube.jsc._builtin import quickjs
        from yt_dlp.extractor.youtube.jsc.provider import JsChallengeProviderError
        from yt_dlp.utils import _jsruntime
    except ImportError:
        return False
    if not hasattr(quickjs.QuickJSJCP, "_run_js_runtime") or not hasattr(_jsruntime, "JsRuntimeInfo"):
        return False

    def run(self, stdin, /):
        result = jsbox.run(stdin)
        if result.code or result.stderr:
            raise JsChallengeProviderError(f"QuickJS in the isolated process failed ({result.code}): {result.stderr[:300]}")
        return result.stdout

    def info(self):
        return _jsruntime.JsRuntimeInfo(
            name="quickjs-ng", path=self._path or "qjs",
            version=".".join(map(str, QJS_VERSION)), version_tuple=QJS_VERSION)

    quickjs.QuickJSJCP._run_js_runtime = run
    _jsruntime.QuickJsRuntime._info = info
    # YouTube's player as yt-dlp-ejs leaves it after its first, slow pass: kept in the
    # app's cache for the next challenges of the same player (upstream keeps it off only
    # for its size and because it never removes old ones: [_prune_players] does).
    try:
        from yt_dlp.extractor.youtube.jsc._builtin import ejs
        ejs.EJSBaseJCP._ENABLE_PREPROCESSED_PLAYER_CACHE = True
    except (ImportError, AttributeError):
        pass
    return True


# The preprocessed players kept: YouTube changes its player every few days.
KEPT_PLAYERS = 2


def _prune_players(cache_dir):
    """Only the newest [KEPT_PLAYERS] preprocessed players stay in the cache."""
    import os
    if not cache_dir:
        return
    folder = os.path.join(cache_dir, "challenge-solver")
    try:
        players = [e for e in os.scandir(folder) if e.name.startswith("player,") and e.is_file(follow_symlinks=False)]
    except OSError:
        return
    players.sort(key=lambda e: e.stat(follow_symlinks=False).st_mtime, reverse=True)
    for old in players[KEPT_PLAYERS:]:
        try:
            os.remove(old.path)
        except OSError:
            pass


def _use(updated_yt_dlp):
    """A newer yt-dlp (its zip, checked by the app) instead of the app's own."""
    if updated_yt_dlp and updated_yt_dlp not in sys.path and "yt_dlp" not in sys.modules:
        sys.path.insert(0, updated_yt_dlp)


def _options(qjs, cache_dir, boxed, referer=None):
    """[formats]' yt-dlp options, shared with [warm] so what is warmed is
    what a read uses."""
    options = {
        "quiet": True,
        "no_warnings": True,
        "logger": _NoLog(),
        "skip_download": True,
        "noplaylist": True,
        # A playlist or a channel is listed, not opened: each video is read
        # when its turn comes, as on the desktop (--flat-playlist).
        "extract_flat": "in_playlist",
        "playlistend": MAX_PLAYLIST_ENTRIES,
        # No plugins, nothing fetched from elsewhere: only the scripts in the
        # app (yt-dlp-ejs), run by the app's QuickJS-NG.
        "cachedir": cache_dir or False,
        "plugin_dirs": [],
        "remote_components": [],
        "js_runtimes": {"quickjs": {"path": qjs}} if boxed else {},
        # A read that stalls: 15 s of silence is a dead connection, not a
        # slow phone, and one retry, not two — each retry is the whole
        # extraction again (every player client, any JS challenge), so
        # two retries made a slow read three times as slow (measured:
        # a page that only times out took 41 s with no retry, 122 s with
        # two). The sheet offers retry by hand, with the page cached if
        # the first try did get through.
        "socket_timeout": 15,
        "extractor_retries": 1,
        # A post with no video formats (an Instagram photo shared as a
        # reel, 1.8.5) comes back with its picture instead of raising
        # «There is no video in this post», so the app can offer the
        # photo. A page with truly nothing still fails in the app.
        "ignore_no_formats_error": True,
    }
    origin = _origin_referer(referer)
    if origin:
        options["http_headers"] = {"Referer": origin}
    return options


def warm(qjs, updated_yt_dlp=None, cache_dir=None, jsbox=None, host_check=None):
    """Imports yt-dlp, its YouTube extractor and the challenge modules, and
    builds one YoutubeDL with a read's options, so the first link does not
    pay for them (the app calls this when it opens). No network: nothing is
    asked of any site. Returns the yt-dlp version."""
    _use(updated_yt_dlp)
    import yt_dlp
    _guard_hosts(host_check)
    boxed = _quickjs_in_box(jsbox)
    try:
        from yt_dlp.extractor.youtube import YoutubeIE  # noqa: F401
        from yt_dlp.extractor.youtube.jsc._builtin import ejs, quickjs  # noqa: F401
    except ImportError:
        pass
    with yt_dlp.YoutubeDL(_options(qjs, cache_dir, boxed)):
        pass
    return yt_dlp.version.__version__


def formats(url, qjs, updated_yt_dlp=None, cache_dir=None, cookies=None, referer=None, jsbox=None, host_check=None):
    """The video at [url] and its formats, as JSON: {"error": ...} on failure.

    [updated_yt_dlp] is a newer yt-dlp (its zip, checked by the app against
    the signed tools list) to use instead of the one in the app.
    [cache_dir] is the app's own cache folder for yt-dlp: YouTube's player
    code and the answers to its challenges, which QuickJS-NG takes minutes
    to work out on a phone. Nothing of the user's is kept there.
    [cookies] is the in-app browser's `Cookie` header for [url] (the user
    signed in there): given to yt-dlp for [url]'s site only, in memory,
    never written. A format that needs cookies (some sites set their own
    while the page is read) says so in its `cookie_header`, for the app's
    engine to send to that format's address only, also in memory.
    [referer] is the page a playlist was found on: its origin only goes to
    the server. [jsbox] runs QuickJS-NG in the app's isolated process, and
    [host_check] refuses the hosts on the app's list of harmful sites.
    """
    # Stage timings (1.7), for the app's log and the copyable error
    # detail: the imports, the setup, and the extraction (the network and
    # any JavaScript challenge). Never the link.
    started = time.monotonic()
    _use(updated_yt_dlp)
    import yt_dlp
    imported = time.monotonic()

    _guard_hosts(host_check)
    boxed = _quickjs_in_box(jsbox)
    options = _options(qjs, cache_dir, boxed, referer)
    timings = {"import": int((imported - started) * 1000)}
    try:
        with yt_dlp.YoutubeDL(options) as ydl:
            _add_cookies(ydl, url, cookies)
            url = _snapchat_spotlight(ydl, url)
            setup_done = time.monotonic()
            timings["setup"] = int((setup_done - imported) * 1000)
            info = ydl.sanitize_info(ydl.extract_info(url, download=False))
            timings["extract"] = int((time.monotonic() - setup_done) * 1000)
            if info.get("_type") == "playlist":
                listed = _playlist(info, yt_dlp.version.__version__)
                listed["timings_ms"] = timings
                return json.dumps(listed)
            found = []
            # A page of one file (Snapchat's Spotlight) has its address on
            # the video itself, no list of formats.
            listed = info.get("formats") or ([dict(info, format_id=info.get("format_id") or "0")] if info.get("url") else [])
            for f in listed:
                if not f.get("url"):
                    continue
                if f.get("protocol") in ("https", "http"):
                    entry = {k: f.get(k) for k in FORMAT_FIELDS}
                    entry["cookie_header"] = ydl.cookiejar.get_cookie_header(f["url"]) or None
                elif f.get("protocol") in ("m3u8_native", "m3u8"):
                    # HLS: yt-dlp downloads it itself ([download_hls]).
                    entry = {k: f.get(k) for k in FORMAT_FIELDS}
                    entry["hls"] = True
                elif f.get("protocol") in ("http_dash_segments", "http_dash_segments_generator"):
                    # DASH: its pieces too ([download_hls]), one stream each, joined by the app.
                    entry = {k: f.get(k) for k in FORMAT_FIELDS}
                    entry["dash"] = True
                else:
                    continue
                found.append(entry)
            if not found:
                # No video formats, but the post has a picture (1.8.5):
                # offer the largest one as the file itself, codecs unsaid
                # so the app treats it as one whole file.
                picture = _largest_picture(info)
                if picture:
                    picture["cookie_header"] = ydl.cookiejar.get_cookie_header(picture["url"]) or None
                    found.append(picture)
    except Exception as e:  # yt-dlp's own errors say what went wrong
        timings.setdefault("extract", int((time.monotonic() - started) * 1000))
        # The stages ride in the error's one line, so «copy error details»
        # shows where the time went; no address is added.
        detail = str(e)[:400] + " [read stages ms: " + ", ".join(
            f"{stage} {ms}" for stage, ms in timings.items()) + "]"
        return json.dumps({"error": detail, "version": yt_dlp.version.__version__,
                           "timings_ms": timings})
    _prune_players(cache_dir)
    result = {k: info.get(k) for k in INFO_FIELDS}
    result["subtitles"] = _subtitles(info)
    result["formats"] = found
    result["version"] = yt_dlp.version.__version__
    result["timings_ms"] = timings
    return json.dumps(result)


def _subtitles(info):
    """Subtitle tracks yt-dlp found, one direct SRT/VTT address each (0.5.0):
    every manual language, and automatic captions only for Arabic and
    English (a page may list a hundred automatic ones). The app downloads
    the chosen one itself and saves it beside the video."""
    found = []
    for auto, tracks in ((False, info.get("subtitles") or {}), (True, info.get("automatic_captions") or {})):
        for lang, entries in tracks.items():
            if auto and not (lang.startswith("ar") or lang.startswith("en")):
                continue
            best = None
            for entry in entries or []:
                if not isinstance(entry, dict) or not str(entry.get("url", "")).startswith(("https://", "http://")):
                    continue
                rank = {"srt": 0, "vtt": 1}.get(entry.get("ext"))
                if rank is not None and (best is None or rank < best[0]):
                    best = (rank, entry)
            if best:
                entry = best[1]
                found.append({"lang": lang, "auto": auto, "ext": entry["ext"],
                              "url": entry["url"], "name": entry.get("name")})
    found.sort(key=lambda s: (s["auto"], not s["lang"].startswith("ar"), not s["lang"].startswith("en"), s["lang"]))
    return found


def _largest_picture(info):
    """The post's largest picture as one downloadable format (1.8.5), or
    None. Instagram's image candidates ride in `thumbnails`, largest
    first there; other sites' thumbnails count too, a photo post being
    a photo post. Only https, and the extension from the address."""
    thumbs = [t for t in (info.get("thumbnails") or [])
              if isinstance(t, dict) and str(t.get("url", "")).startswith("https://")]
    if not thumbs:
        single = info.get("thumbnail")
        if isinstance(single, str) and single.startswith("https://"):
            thumbs = [{"url": single}]
        else:
            return None
    best = max(thumbs, key=lambda t: (t.get("width") or 0) * (t.get("height") or 0))
    from urllib.parse import urlsplit
    ext = urlsplit(best["url"]).path.rsplit(".", 1)[-1].lower()
    if ext not in ("jpg", "jpeg", "png", "webp"):
        ext = "jpg"
    return {
        "format_id": "picture", "ext": ext, "vcodec": None, "acodec": None,
        "height": best.get("height"), "width": best.get("width"),
        "format_note": "picture", "url": best["url"], "protocol": "https",
        "has_drm": False, "cookie_header": None,
    }


def _playlist(info, version):
    """A playlist yt-dlp listed: its title, and for each entry its page,
    title, length and smallest https thumbnail of at least 120 pixels.
    An entry that is itself a playlist (a channel's tab) says so."""
    entries = []
    for e in (info.get("entries") or [])[:MAX_PLAYLIST_ENTRIES]:
        if not isinstance(e, dict):
            continue
        url = e.get("url") or e.get("webpage_url")
        if e.get("ie_key") == "Youtube" and e.get("id") and not str(url or "").startswith("http"):
            url = "https://www.youtube.com/watch?v=" + e["id"]
        thumbs = [t for t in (e.get("thumbnails") or []) if str(t.get("url", "")).startswith("https://")]
        thumbs.sort(key=lambda t: t.get("width") or 0)
        thumb = next((t["url"] for t in thumbs if (t.get("width") or 0) >= 120), thumbs[-1]["url"] if thumbs else None)
        # A carousel entry (1.8.5) has no page of its own: its media is
        # already here, a video format or the picture itself. It rides
        # as a direct file so the app downloads it as it is, instead of
        # reading a page that does not exist.
        direct = None
        if not str(url or "").startswith(("https://", "http://")):
            formats = [f for f in (e.get("formats") or [])
                       if isinstance(f, dict) and str(f.get("url", "")).startswith("https://")
                       and f.get("protocol") in ("https", "http", None)]
            if formats:
                best = max(formats, key=lambda f: f.get("height") or 0)
                direct = {"url": best["url"], "ext": best.get("ext") or "mp4"}
            else:
                picture = _largest_picture(e)
                if picture:
                    direct = {"url": picture["url"], "ext": picture["ext"]}
        entries.append({
            "url": url if str(url or "").startswith(("https://", "http://")) else None,
            "direct": direct,
            "title": e.get("title"),
            "duration": e.get("duration"),
            "thumbnail": thumb,
            "playlist": e.get("_type") == "playlist" or e.get("ie_key") == "YoutubeTab",
            "available": e.get("availability") not in ("private", "needs_auth", "subscriber_only", "premium_only")
            and (e.get("title") or "") not in ("[Private video]", "[Deleted video]"),
        })
    return {
        "playlist": True,
        "title": info.get("title") or info.get("id") or "",
        "channel": info.get("channel") or info.get("uploader"),
        "entries": entries,
        "version": version,
    }


def version(updated_yt_dlp=None):
    """The version of the yt-dlp that [formats] would use."""
    if updated_yt_dlp and updated_yt_dlp not in sys.path and "yt_dlp" not in sys.modules:
        sys.path.insert(0, updated_yt_dlp)
    import yt_dlp
    return yt_dlp.version.__version__


def _snapchat_spotlight(ydl, url):
    """A Snapchat Spotlight link as yt-dlp knows it, snapchat.com/spotlight/ID:
    a shared short link (t.snapchat.com/X, snapchat.com/t/X) is followed
    first, by yt-dlp's own connection, and «/@user/spotlight/ID» is the same
    video. Any other link is returned as it is."""
    import re
    from urllib.parse import urlsplit
    parts = urlsplit(url)
    host = (parts.hostname or "").lower()
    if host not in ("snapchat.com", "www.snapchat.com", "t.snapchat.com"):
        return url
    if host == "t.snapchat.com" or parts.path.startswith("/t/"):
        try:
            from yt_dlp.networking import Request
            with ydl.urlopen(Request(url, method="HEAD")) as response:
                url = response.url
        except Exception:
            return url
    spotlight = re.search(r"^https://(?:www\.)?snapchat\.com/(?:@[\w.-]+/)?spotlight/([\w-]+)", url)
    return f"https://www.snapchat.com/spotlight/{spotlight.group(1)}" if spotlight else url


def _site(url):
    """[url]'s registrable domain: the cookies' domain. A short link's
    host (vm.tiktok.com) must not scope the cookies, or they never reach
    the www page the redirect lands on (TikTok, 1.1)."""
    from urllib.parse import urlsplit
    host = (urlsplit(url).hostname or "").lower().rstrip(".")
    labels = [part for part in host.split(".") if part]
    if len(labels) <= 2:
        return host
    # bbc.co.uk and its kin keep three labels.
    if len(labels[-1]) == 2 and labels[-2] in ("co", "com", "org", "net", "gov", "ac"):
        return ".".join(labels[-3:])
    return ".".join(labels[-2:])


def _add_cookies(ydl, url, cookies):
    """The browser's [cookies] (a `Cookie` header) for [url]'s site only."""
    if not cookies:
        return
    import http.cookiejar
    site = _site(url)
    if not site:
        return
    for part in cookies.split(";"):
        name, sep, value = part.strip().partition("=")
        if not sep or not name:
            continue
        # Not a session cookie to discard, and with a far expiry (1.5): a
        # discard/expires-less cookie may never be sent by the jar, which
        # is how a signed-in story still asked for sign-in.
        ydl.cookiejar.set_cookie(http.cookiejar.Cookie(
            0, name, value, None, False, "." + site, True, True, "/", True,
            True, 4102444800, False, None, None, {},
        ))


class _Stopped(Exception):
    pass


def download_hls(url, format_id, out_dir, listener, updated_yt_dlp=None, cookies=None, referer=None, name="stream", host_check=None):
    """Downloads the HLS or DASH format [format_id] of [url] into [out_dir]
    as [name].<ext>, with yt-dlp's own fragment downloader (no FFmpeg: HLS
    fragments are joined as MPEG-TS, which the app turns into MP4 with
    Android's MediaMuxer; DASH's are fragmented MP4, joined by it too).
    Again it continues from the fragments already there. [listener] is the
    app's: `progress(done, total)` and `stopping()`. Returns JSON:
    {"file": path}, {"stopped": true} or {"error": ...}.
    """
    if updated_yt_dlp and updated_yt_dlp not in sys.path and "yt_dlp" not in sys.modules:
        sys.path.insert(0, updated_yt_dlp)
    import os
    import yt_dlp

    _guard_hosts(host_check)

    def hook(d):
        if listener.stopping():
            raise _Stopped()
        done = d.get("downloaded_bytes") or 0
        total = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
        listener.progress(int(done), int(total))

    options = {
        "quiet": True,
        "no_warnings": True,
        "logger": _NoLog(),
        "noprogress": True,
        "noplaylist": True,
        "cachedir": False,
        "plugin_dirs": [],
        "remote_components": [],
        "format": format_id,
        "outtmpl": {"default": os.path.join(out_dir, name + ".%(ext)s")},
        "hls_use_mpegts": True,
        "continuedl": True,
        "fixup": "never",
        "postprocessors": [],
        "progress_hooks": [hook],
        "socket_timeout": 20,
        "retries": 5,
        "fragment_retries": 5,
        # No JavaScript runtime here, as before: never one outside the isolated process.
        "js_runtimes": {},
    }
    origin = _origin_referer(referer)
    if origin:
        options["http_headers"] = {"Referer": origin}
    try:
        with yt_dlp.YoutubeDL(options) as ydl:
            _add_cookies(ydl, url, cookies)
            info = ydl.extract_info(url, download=True)
            files = [d.get("filepath") for d in info.get("requested_downloads") or [] if d.get("filepath")]
    except Exception as e:
        if listener.stopping() or isinstance(e, _Stopped) or "_Stopped" in repr(e):
            return json.dumps({"stopped": True})
        return json.dumps({"error": str(e)[:500]})
    if not files:
        return json.dumps({"error": "yt-dlp wrote no file"})
    return json.dumps({"file": files[0]})
