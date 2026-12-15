"""Quillsong Recorder: turns a book into recorded audio + word timings, on Su's own PC.

Opens a small navy & gold window (a local page shown in Edge app mode).
The voice runs in CrispASR (a ready-made program for Windows + NVIDIA) with Mistral's Voxtral voice.
"""
from concurrent.futures import TimeoutError as FutureTimeout
import json
import os
import queue
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
import traceback
import urllib.error
import urllib.parse
import urllib.request
import wave
import webbrowser
import zipfile
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import books
import cloud

VERSION = "0.15.5"

HOME = os.path.join(os.environ.get("LOCALAPPDATA") or os.path.expanduser("~/.local/share"), "QuillsongRecorder")
OUT = os.path.join(os.path.expanduser("~"), "Documents", "Quillsong Books")
ENGINE_DIR = os.path.join(HOME, "engine")
FFMPEG_DIR = os.path.join(HOME, "ffmpeg")
MODEL_DIR = os.path.join(HOME, "models")
LOG = os.path.join(HOME, "log.txt")
SETTINGS = os.path.join(HOME, "settings.json")

ENGINE_ZIP = "https://github.com/CrispStrobe/CrispASR/releases/latest/download/crispasr-windows-x86_64-cuda.zip"
FFMPEG_ZIP = "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip"
VOICE_GUESSES = ["neutral_female", "casual_female", "cheerful_female", "neutral_male", "casual_male", "cheerful_male"]
ENGINE_PORT = 18765

SENT_GAP, PARA_GAP, CHAP_LEAD = 0.25, 0.6, 0.4   # seconds of silence
AUDIO_KBPS = 96                                 # Su chose High quality

os.makedirs(HOME, exist_ok=True)
_log_lock = threading.Lock()


def log(*a):
    line = time.strftime("%Y-%m-%d %H:%M:%S ") + " ".join(str(x) for x in a)
    with _log_lock:
        try:
            with open(LOG, "a", encoding="utf-8") as f:
                f.write(line + "\n")
        except OSError:
            pass
    try:  # 0.15.2: a Windows console can't show every letter ('charmap' error): never let that stop a book
        print(line, flush=True)
    except Exception:
        pass


def load_settings():
    try:
        with open(SETTINGS, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {}


def save_settings(s):
    with open(SETTINGS, "w", encoding="utf-8") as f:
        json.dump(s, f, indent=1)


# ---------------------------------------------------------------- state shown in the window
STATE = {"version": VERSION, "setup": "starting", "setupMsg": "Getting ready…", "setupPct": 0,
         "voices": [], "voice": None, "engine": "breeze", "ideas": None, "jobs": [], "outDir": OUT, "error": None}
LOCK = threading.Lock()
JOBQ = queue.Queue()
POWER = {"gentle": 1, "normal": 2, "full": 4}
QUEUE_DIR = os.path.join(HOME, "queue")  # unfinished books survive closing, crashes and restarts
QUEUE_FILE = os.path.join(QUEUE_DIR, "queue.json")


def split_parts(book):
    """An omnibus (one file, several books) becomes one book per part, marked as a series."""
    parts = book.get("parts")
    if not parts:
        return [book]
    sid = slug(book["title"])
    out = []
    images = book.get("images") or {}
    for k, p in enumerate(parts):
        first = next((x[len(books.IMG):] for c in p["chapters"] for x in c["paras"] if x.startswith(books.IMG) and x[len(books.IMG):] in images), None)
        out.append({"title": p["title"] if book["title"].lower() in p["title"].lower() else "%s - %s" % (book["title"], p["title"]),
                    "author": book["author"], "cover": images[first] if first else book.get("cover"), "book_cover": book.get("cover"), "chapters": p["chapters"], "images": book.get("images"),
                    "series": {"id": sid, "title": book["title"], "number": k + 1, "of": len(parts)}})
    return out


def resume_unsplit(book):
    """A book recorded before (e.g. Harry Potter in one piece): its parts are recorded in that same voice, so the
    old recordings can be cut into the new chapters (see slice_from). Returns that voice, or None."""
    vd = os.path.join(OUT, slug(book["title"]), "v")
    for v in sorted(os.listdir(vd)) if os.path.isdir(vd) else []:
        if any(re.match(r"^ch\d{3}\.json$", x) for x in os.listdir(os.path.join(vd, v))):
            log("earlier recording of", book["title"], "in voice", v)
            return v
    return None


def ptext(p):
    """A paragraph's words, the same for a chapter being made (list of sentences) and a recorded one (list of dicts)."""
    return re.sub(r"\s+", " ", " ".join(x if isinstance(x, str) else x.get("t", "") for x in p)).strip().lower()


class Slicer:
    """0.8.8: every paragraph recorded in this voice, so a chapter that is part of an older, bigger recording
    (Harry Potter recorded as whole books) is cut out of it instead of recorded again."""

    def __init__(self, voice):
        self.voice, self.idx, self.cache = voice, None, {}

    def build(self):
        self.idx = {}
        for d in os.listdir(OUT) if os.path.isdir(OUT) else []:
            for vf in (os.path.join(OUT, d, "v", self.voice), os.path.join(OUT, d, "v", self.voice, "old")):
                for f in os.listdir(vf) if os.path.isdir(vf) else []:
                    if not re.match(r"^ch\d{3}(-\d+)?\.json$", f) or not os.path.exists(os.path.join(vf, f[:-5] + ".m4a")):
                        continue
                    try:
                        with open(os.path.join(vf, f), encoding="utf-8") as fh:
                            info = json.load(fh)
                    except Exception:
                        continue
                    if info.get("voice") != self.voice:
                        continue
                    path = os.path.join(vf, f[:-5])
                    for j, p in enumerate(info.get("paras", [])):
                        if p and "img" not in p[0]:
                            t = ptext(p)
                            if len(t) > 25:
                                self.idx.setdefault(t, []).append((path, j))

    def load(self, path):
        if path not in self.cache:
            if len(self.cache) > 3:
                self.cache.clear()
            with open(path + ".json", encoding="utf-8") as f:
                self.cache[path] = json.load(f)
        return self.cache[path]

    def cut(self, ch, ffmpeg, m4a, cj, title):
        """Find this chapter's paragraphs, in order, inside one older recording and cut that stretch out."""
        want = [ptext(p) for p in ch["paras"] if isinstance(p, list) and p]
        total = sum(len(t) for t in want) or 1
        if self.idx is None:
            self.build()
        starts = []
        for t in want[:5]:
            starts = self.idx.get(t) or []
            if starts:
                break
        for path, j0 in starts:
            src = self.load(path)["paras"]
            k0 = next(i for i, t in enumerate(want) if t == ptext(src[j0]))
            while k0 > 0 and j0 > 0 and src[j0 - 1] and "img" not in src[j0 - 1][0] and ptext(src[j0 - 1]) == want[k0 - 1]:
                k0, j0 = k0 - 1, j0 - 1  # short lines like the chapter heading belong to it too
            i, j, got, first, last = k0, j0, 0, j0, j0
            while i < len(want) and j < len(src):
                if not src[j] or "img" in src[j][0]:
                    j += 1
                    continue
                if ptext(src[j]) == want[i]:
                    got += len(want[i])
                    last = j
                    i += 1
                    j += 1
                    continue
                ahead = next(((a, b) for a in range(4) for b in range(4) if (a or b) and i + a < len(want) and j + b < len(src)
                              and src[j + b] and "img" not in src[j + b][0] and ptext(src[j + b]) == want[i + a]), None)
                if not ahead:
                    break
                i, j = i + ahead[0], j + ahead[1]
            if got < total * 0.95:
                continue
            t0 = max(0.0, src[first][0]["s"] - 0.3)
            t1 = src[last][-1]["e"] + 0.5
            paras = []
            for p in src[first:last + 1]:
                if p and "img" in p[0]:
                    continue
                paras.append([{"t": x["t"], "s": round(x["s"] - t0, 2), "e": round(x["e"] - t0, 2),
                               "w": [[round(a - t0, 2), round(b - t0, 2)] for a, b in x.get("w", [])]} for x in p])
            flags = 0x08000000 if os.name == "nt" else 0
            subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-ss", "%.2f" % t0, "-to", "%.2f" % t1, "-i", path + ".m4a",
                            "-c", "copy", "-movflags", "+faststart", m4a], check=True, creationflags=flags)
            info = {"title": title, "voice": self.voice, "engine": ENGINE.kind, "duration": round(t1 - t0, 2), "paras": paras}
            with open(cj, "w", encoding="utf-8") as f:
                json.dump(info, f, ensure_ascii=False, separators=(",", ":"))
            log("cut", title, "out of", path, "%.0f-%.0fs" % (t0, t1))
            return True
        return False


def keep_source(job, data):
    os.makedirs(QUEUE_DIR, exist_ok=True)
    job["src"] = os.path.join(QUEUE_DIR, job["id"] + "-" + re.sub(r"[^A-Za-z0-9._-]", "_", job["name"])[-60:])
    with open(job["src"], "wb") as f:
        f.write(data)


QUEUE_LOADED = [False]


def save_queue():
    if not QUEUE_LOADED[0]:
        return  # never write the list before it was read back, or books still being read would be dropped
    items = [{k: j.get(k) for k in ("id", "name", "src", "voice", "status", "req", "pct", "publish", "live", "part", "title", "chapters")}
             for j in list(STATE["jobs"]) if j["status"] not in ("done",) and j.get("src") and not j.get("ready")]
    try:
        os.makedirs(QUEUE_DIR, exist_ok=True)
        tmp = QUEUE_FILE + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(items, f)
        os.replace(tmp, QUEUE_FILE)
    except OSError:
        pass
    keep = {j.get("src") for j in STATE["jobs"] if j["status"] != "done"}
    for f in os.listdir(QUEUE_DIR) if os.path.isdir(QUEUE_DIR) else []:
        full = os.path.join(QUEUE_DIR, f)
        if f.startswith("queue.json") or full in keep:
            continue
        try:
            os.remove(full)
        except OSError:
            pass


def keep_awake(on):
    """While a book records, Windows must not go to sleep (the screen may still turn off)."""
    if os.name == "nt":
        import ctypes
        ctypes.windll.kernel32.SetThreadExecutionState(0x80000000 | (0x00000001 if on else 0))


def queue_saver():
    last, awake = None, False
    while True:
        busy = any(j["status"] in ("waiting", "recording") for j in STATE["jobs"])
        if busy != awake:
            keep_awake(busy)
            awake = busy
        snap = json.dumps([(j["id"], j["status"], j.get("voice")) for j in STATE["jobs"]])
        if snap != last:
            save_queue()
            last = snap
        time.sleep(2)


def load_queue():
    try:
        _load_queue()
    finally:
        try:
            recover_dropped()
        except Exception:
            log("recover failed:", traceback.format_exc())
        QUEUE_LOADED[0] = True
        save_queue()


def recover_dropped():
    """A kept book file that is not in the list any more (an older version dropped it): show it again, ready to Start."""
    known = {os.path.normcase(j.get("src") or "") for j in STATE["jobs"]}
    for f in sorted(os.listdir(QUEUE_DIR)) if os.path.isdir(QUEUE_DIR) else []:
        path = os.path.join(QUEUE_DIR, f)
        if f.startswith("queue.json") or not os.path.isfile(path) or os.path.normcase(path) in known:
            continue
        jid, _, name = f.partition("-")
        if not name.lower().endswith((".epub", ".pdf", ".docx")):
            continue
        title = re.sub(r"[_]+", " ", name.rsplit(".", 1)[0]).strip()
        STATE["jobs"].append({"id": jid + "r", "name": name, "title": title, "book": None, "src": path, "pct": 0,
                              "chapters": None, "voice": None, "publish": True, "part": None, "live": False, "status": "stopped"})
        log("recovered dropped book", name)


def _load_queue():
    """Books that were recording when the program closed carry on by themselves."""
    try:
        with open(QUEUE_FILE, encoding="utf-8") as f:
            items = json.load(f)
    except (OSError, ValueError):
        return
    for it in items:
        t0 = time.time()
        if it.get("title") and os.path.exists(it.get("src") or ""):  # 0.7.9: read the book only when it starts recording
            book = None
        else:
            book = False
            log("reading queued book", it.get("name"))
        try:
            if book is None:
                raise StopIteration

            with open(it["src"], "rb") as f:
                book = books.read_book(it["name"], f.read())
            if it.get("part") is not None:
                book = split_parts(book)[it["part"]]
        except StopIteration:
            pass
        except Exception:
            log("could not read queued book:", traceback.format_exc())
            continue
        was = it.get("status")
        job = {"id": it["id"], "name": it["name"], "title": book["title"] if book else it["title"], "book": book, "src": it["src"],
               "pct": it.get("pct") or 0, "chapters": len(book["chapters"]) if book else it.get("chapters"), "voice": it.get("voice"), "req": it.get("req"), "publish": it.get("publish") is not False, "part": it.get("part"), "live": bool(it.get("live")),
               "status": "waiting" if was in ("waiting", "recording", "paused") else (was or "ready")}
        if job["status"] == "cancelled":
            job["status"] = "stopped"
        STATE["jobs"].append(job)
        if job["status"] == "waiting":
            JOBQ.put(job)
            log("carrying on with", job["title"])


def set_setup(stage, msg, pct=None):
    with LOCK:
        STATE["setup"], STATE["setupMsg"] = stage, msg
        if pct is not None:
            STATE["setupPct"] = pct


# ---------------------------------------------------------------- downloads
def download(url, dest, label):
    """Download with resume and progress; skips if the file is already complete."""
    part = dest + ".part"
    have = os.path.getsize(part) if os.path.exists(part) else 0
    req = urllib.request.Request(url, headers={"User-Agent": "QuillsongRecorder/" + VERSION})
    if have:
        req.add_header("Range", "bytes=%d-" % have)
    log("download", url, "from", have)
    with urllib.request.urlopen(req, timeout=60) as r:
        if have and r.status != 206:
            have = 0
        total = have + int(r.headers.get("Content-Length") or 0)
        with open(part, "ab" if have else "wb") as f:
            done = have
            last = 0
            while True:
                chunk = r.read(1 << 20)
                if not chunk:
                    break
                f.write(chunk)
                done += len(chunk)
                if time.time() - last > 0.5 and total:
                    last = time.time()
                    if label in ("update", "Program"):  # 0.10.0: the update shows on the bar at the top of every tab
                        STATE["progress"] = {"text": "Downloading the update: %d of %d MB" % (done / 1e6, total / 1e6), "pct": int(done * 100 / total)}
                        continue
                    set_setup("download", "%s: %d of %d MB (small, one time)" % (label, done / 1e6, total / 1e6), int(done * 100 / total))
    os.replace(part, dest)


def ensure_engine():
    exe = find_file(ENGINE_DIR, "crispasr.exe")
    if exe:
        return exe
    os.makedirs(ENGINE_DIR, exist_ok=True)
    z = os.path.join(HOME, "engine.zip")
    download(ENGINE_ZIP, z, "Voice engine")
    zipfile.ZipFile(z).extractall(ENGINE_DIR)
    os.remove(z)
    exe = find_file(ENGINE_DIR, "crispasr.exe")
    if not exe:
        raise RuntimeError("crispasr.exe was not in the engine download")
    return exe


def ensure_ffmpeg():
    exe = shutil.which("ffmpeg") if os.name != "nt" else None
    exe = exe or find_file(FFMPEG_DIR, "ffmpeg.exe")
    if exe:
        return exe
    os.makedirs(FFMPEG_DIR, exist_ok=True)
    z = os.path.join(HOME, "ffmpeg.zip")
    download(FFMPEG_ZIP, z, "Sound tools")
    with zipfile.ZipFile(z) as zz:
        for n in zz.namelist():
            if n.endswith("bin/ffmpeg.exe"):
                with zz.open(n) as src, open(os.path.join(FFMPEG_DIR, "ffmpeg.exe"), "wb") as dst:
                    shutil.copyfileobj(src, dst)
    os.remove(z)
    return os.path.join(FFMPEG_DIR, "ffmpeg.exe")


def folder_size(root):
    total = 0
    for d, _, files in os.walk(root):
        for f in files:
            try:
                total += os.path.getsize(os.path.join(d, f))
            except OSError:
                pass
    return total


def find_file(root, name):
    for d, _, files in os.walk(root):
        if name in files:
            return os.path.join(d, name)
    return None


# ---------------------------------------------------------------- the voice engine
VOICE_DIR = os.path.join(HOME, "voices")
DESIGN_TEXT = ("It was a quiet evening when the letter finally arrived. She read it twice by the window, "
               "and then, smiling to herself, she folded it away.")
VOICE_IDEAS = [  # ready-made descriptions for Breeze's "make a voice"
    "A warm, rich female narrator in her forties with a soft British accent, calm and expressive, reading an audiobook.",
    "A deep, smooth male narrator with an American accent, calm, warm and confident, reading an audiobook.",
    "A gentle young woman with a clear American accent, friendly and lively, telling a story.",
    "An older man with a rich, gravelly British voice, slow and dramatic, reading a classic novel.",
]
ATTEST = {"consent_attestation": "Designed voice made with Breeze voice design, not a recording of a real person.",
          "marking_attestation": "I will disclose this is AI-generated.", "spoken_disclaimer": False}


def kill_tree(proc):
    try:
        if os.name == "nt":
            subprocess.run(["taskkill", "/F", "/T", "/PID", str(proc.pid)], capture_output=True, creationflags=0x08000000)
        proc.kill()
    except Exception:
        pass


class Engine:
    def __init__(self, port=None, logname="engine-log.txt", test_env="QR_ENGINE_URL"):
        self.proc = None
        self.kind = None
        self.port, self.logname, self.test_env = port or ENGINE_PORT, logname, test_env
        self.url = os.environ.get(test_env)  # tests point this at a pretend engine

    def start(self, exe, kind, model=None, accept=False):
        self.kind = kind
        if os.environ.get(self.test_env):
            self.url = os.environ.get(self.test_env)
            return
        self.stop()
        os.makedirs(VOICE_DIR, exist_ok=True)
        logf = open(os.path.join(HOME, self.logname), "w", encoding="utf-8", errors="replace")
        backend = {"breeze": "bt2-tts", "voxtral": "voxtral-tts"}[kind]
        cmd = [exe, "--server", "--backend", backend, "-m", model or "auto:q8_0", "--cache-dir", MODEL_DIR,
               "--host", "127.0.0.1", "--port", str(self.port), "--tts-max-input-chars", "0",
               "--voice-dir", VOICE_DIR, "--no-spoken-disclaimer", "--accept-marking-responsibility"]
        if accept:
            cmd += ["--accept-license", "other"]  # Su pressed "I accept" in the window
        log("engine start:", " ".join(cmd))
        flags = (0x08000000 | 0x00004000) if os.name == "nt" else 0  # no black console window; below-normal priority so the window stays smooth (0.10.0)
        self.proc = subprocess.Popen(cmd, cwd=os.path.dirname(exe), stdout=logf, stderr=subprocess.STDOUT, creationflags=flags)
        url = "http://127.0.0.1:%d" % self.port
        t0 = time.time()
        base = folder_size(MODEL_DIR)
        expect = {"breeze": 3.4e9, "voxtral": 4.4e9}[kind]
        last_check = 0
        while time.time() - t0 < 3600:  # the first start also downloads the voice (a few GB)
            if time.time() - last_check > 1.5:
                last_check = time.time()
                got = folder_size(MODEL_DIR) - base
                if got > 5e6:  # the engine is downloading the voice: show how far it is
                    set_setup("download", "Downloading the %s voice (one time): %.1f of about %.1f GB"
                              % (kind.title(), got / 1e9, expect / 1e9), min(99, int(got * 100 / expect)))
            if self.proc.poll() is not None:
                raise RuntimeError("The voice engine stopped while loading (code %s). See engine-log.txt" % self.proc.returncode)
            try:
                with urllib.request.urlopen(url + "/health", timeout=3) as r:
                    if b"ok" in r.read():
                        self.url = url
                        log("engine ready after %.0fs" % (time.time() - t0))
                        return
            except Exception:
                pass
            time.sleep(1)
        raise RuntimeError("The voice engine took too long to load")

    def stop(self, fast=False):
        if self.proc and self.proc.poll() is None:
            if fast:  # 0.12.3: closing the Recorder ends the voice engine at once
                kill_tree(self.proc)
            else:
                self.proc.terminate()
                try:
                    self.proc.wait(20)
                except Exception:
                    kill_tree(self.proc)
        self.proc = None
        if not os.environ.get(self.test_env):
            self.url = None

    def say(self, text, voice=None, design=None):
        """Returns (sample_rate, 16-bit mono PCM bytes). design = a voice description (Breeze only)."""
        req = {"input": text, "response_format": "wav"}
        if design:
            req["instructions"] = design
        elif voice:
            req["voice"] = voice
            if self.kind == "breeze":
                req.update(ATTEST)
                try:
                    with open(os.path.join(VOICE_DIR, voice + ".txt"), encoding="utf-8") as f:
                        req["ref_text"] = f.read().strip()
                except OSError:
                    pass
        body = json.dumps(req).encode()
        req = urllib.request.Request(self.url + "/v1/audio/speech", data=body, headers={"Content-Type": "application/json"})
        for attempt in range(3):
            try:
                with urllib.request.urlopen(req, timeout=900) as r:
                    data = r.read()
                break
            except urllib.error.HTTPError as e:
                msg = e.read().decode("utf-8", "replace")
                if e.code == 400:
                    raise ValueError(msg)
                if attempt == 2 or "synthesis_failed" in msg:
                    raise RuntimeError("engine error %s: %s" % (e.code, msg[:300]))
            except (urllib.error.URLError, OSError):
                if attempt == 2:
                    raise
                time.sleep(2)
        import io
        with wave.open(io.BytesIO(data)) as w:
            if w.getsampwidth() != 2 or w.getnchannels() != 1:
                raise RuntimeError("unexpected audio format from engine")
            return w.getframerate(), w.readframes(w.getnframes())


ENGINE = Engine()
ENGINE2 = Engine(ENGINE_PORT + 1, "engine2-log.txt", "QR_ENGINE_URL2")  # a second copy of Breeze: two books at once


def say_robust(text, voice, eng=None):
    """Voices sometimes give empty audio for a sentence. Try a few harmless rewordings, then give up (None)."""
    if not text.strip():  # only dots or signs: nothing to say (0.9.7)
        return 24000, b"\0\0" * 7200
    tries = [text, text.rstrip(".!?\"'\u201d ") + ".", "And " + text[0].lower() + text[1:] if text else text,
             '"' + text + '"', text.replace(",", "")]
    last, longest = None, None
    limit = len(text) / 15.0 * 2 + 1.5  # 0.9.8: tighter (short "Well..." babble was missed)  # far longer than the words need = the voice is babbling (0.9.7)
    for t in tries:
        try:
            r, pcm = (eng or ENGINE).say(t, voice)
            if len(pcm) > r * 2 * limit:
                log("voice babbled on:", repr(t), "%.0fs" % (len(pcm) / 2 / r))
                if longest is None or len(pcm) < len(longest[1]):
                    longest = (r, pcm)
                continue
            if len(pcm) > r * 2 * 0.15:  # at least 0.15 s of sound
                if t != text:
                    log("said with rewording:", repr(t))
                return r, pcm
        except RuntimeError as e:
            last = e
            if "synthesis_failed" not in str(e) and "empty audio" not in str(e):
                raise
    log("voice failed on:", repr(text), last)
    if longest:  # every try babbled: keep only the time the words need
        r, pcm = longest
        return r, pcm[:int(r * (len(text) / 12.0 + 1)) * 2]
    return None, None


def wav_bytes(rate, pcm):
    import io
    b = io.BytesIO()
    with wave.open(b, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(pcm)
    return b.getvalue()


def breeze_voices():
    os.makedirs(VOICE_DIR, exist_ok=True)
    return sorted(f[:-4] for f in os.listdir(VOICE_DIR) if f.endswith(".wav") and not f.startswith("_"))


def find_voices():
    if ENGINE.kind == "breeze":
        return breeze_voices()
    found = []
    for v in VOICE_GUESSES:
        try:
            ENGINE.say("Hi.", v)
            found.append(v)
        except ValueError:
            log("voice not available:", v)
    return found


def design_voice(desc):
    """Breeze makes a brand new voice from a description; it is kept as a short sample (_new.wav) to try."""
    rate, pcm = ENGINE.say(DESIGN_TEXT, design=desc)
    os.makedirs(VOICE_DIR, exist_ok=True)
    with open(os.path.join(VOICE_DIR, "_new.wav"), "wb") as f:
        f.write(wav_bytes(rate, trim(pcm, rate)))
    with open(os.path.join(VOICE_DIR, "_new.txt"), "w", encoding="utf-8") as f:
        f.write(DESIGN_TEXT)
    with open(os.path.join(VOICE_DIR, "_new.desc"), "w", encoding="utf-8") as f:
        f.write(desc)
    return wav_bytes(rate, pcm)


def keep_voice(name):
    name = re.sub(r"[^A-Za-z0-9 _-]+", "", name).strip().replace(" ", "_")[:40] or "Narrator"
    for ext in (".wav", ".txt", ".desc"):
        if os.path.exists(os.path.join(VOICE_DIR, "_new" + ext)):
            shutil.copyfile(os.path.join(VOICE_DIR, "_new" + ext), os.path.join(VOICE_DIR, name + ext))
    if CLOUD.signed_in():
        threading.Thread(target=lambda: safe(publish_voice, name), daemon=True).start()
    return name


SETUP_LOCK = threading.Lock()
LICENSE_TEXT = ("Breeze TTS 2 is free for non-commercial use only (BreezeBlue Research and Non-Commercial License v1.1). "
                "Recording your own books for yourself and for people you share them with privately, without "
                "charging, is non-commercial. Selling the audio or offering it as a paid service is not allowed.")


def start_second(s=None):
    """Start a second Breeze next to the first. If the graphics card has no room, say so and go on with one."""
    s = s or load_settings()
    STATE["engine2"] = "starting"
    try:
        exe = None if os.environ.get("QR_ENGINE_URL2") else ensure_engine()
        ENGINE2.start(exe, "breeze", accept=s.get("breeze_license"))
        ENGINE2.say("Hi.", STATE["voice"]) if STATE.get("voice") else None
        STATE["engine2"] = "ready"
        log("second engine ready")
    except Exception as e:
        log("second engine failed:", traceback.format_exc())
        ENGINE2.stop()
        STATE["engine2"] = "failed"
        STATE["engine2Err"] = ("Your graphics card had no room for a second copy of Breeze, so it records one book at a time. (%s)"
                               % str(e)[:120])


def setup_thread():
    with SETUP_LOCK:  # one start at a time, even if the engine buttons are tapped quickly
        _setup()


def _setup():
    try:
        s = load_settings()
        kind = "breeze"  # Su: Breeze only (Voxtral removed in 0.6.0)
        with LOCK:
            STATE["engine"] = kind
            STATE["voices"] = []
        if not os.environ.get("QR_ENGINE_URL"):
            set_setup("download", "Getting the voice engine…", 0)
            exe = ensure_engine()
            set_setup("download", "Getting sound tools…", 0)
            ensure_ffmpeg()
            set_setup("loading", "Starting %s on your graphics card…" % kind.title(), 0)
            if kind == "breeze" and not s.get("breeze_license"):
                with LOCK:
                    STATE["license"] = LICENSE_TEXT
                set_setup("license", "Breeze needs you to accept its license first.", 0)
                return
            ENGINE.start(exe, kind, accept=s.get("breeze_license"))
        else:
            ENGINE.kind = kind
        if int(s.get("engines", 1)) == 2:
            threading.Thread(target=start_second, args=(s,), daemon=True).start()
        set_setup("loading", "Checking the voices…", 100)
        voices = find_voices()
        if not voices and kind == "voxtral":
            raise RuntimeError("The engine started but none of the English voices answered. See log.txt")
        with LOCK:
            STATE["voices"] = voices
            saved = s.get("voice_" + kind)
            STATE["voice"] = saved if saved in voices else (voices[0] if voices else None)
        set_setup("ready", "Ready", 100)
    except Exception as e:
        log("setup failed:", traceback.format_exc())
        set_setup("failed", str(e))


# ---------------------------------------------------------------- recording
def slug(s):
    s = re.sub(r"[^A-Za-z0-9 _-]+", "", s).strip()
    return re.sub(r"\s+", " ", s)[:80] or "Book"


def trim(pcm, rate, thresh=300):
    """Cut quiet start/end so timings start where the voice starts."""
    import array
    a = array.array("h", pcm)
    win = max(1, rate // 100)
    def loud(i):
        seg = a[i:i + win]
        return seg and max(abs(x) for x in seg) > thresh
    s, e = 0, len(a)
    while s < e and not loud(s):
        s += win
    while e > s and not loud(max(s, e - win)):
        e -= win
    s = max(0, s - win * 3)
    e = min(len(a), e + win * 5)
    return a[s:e].tobytes()


def word_times(sentence, start, end):
    """Spread the sentence's time over its words by their length (good enough for highlighting)."""
    words = sentence.split()
    weights = [len(w) + 2 for w in words]
    total = float(sum(weights)) or 1
    out, t = [], start
    for w in weights:
        d = (end - start) * w / total
        out.append([round(t, 2), round(t + d, 2)])
        t += d
    return out


def encode(ffmpeg, wav_path, m4a_path):
    flags = 0x08000000 if os.name == "nt" else 0
    subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-i", wav_path, "-ac", "1", "-c:a", "aac", "-b:a", "%dk" % AUDIO_KBPS,
                    "-movflags", "+faststart", m4a_path], check=True, creationflags=flags)


def record(job):
    if job.get("book") is None:  # queued from an earlier run: read the file now
        with open(job["src"], "rb") as f:
            b = books.read_book(job["name"], f.read())
        if job.get("part") is None:
            v = resume_unsplit(b)
            if v and not job.get("voice"):
                job["voice"] = v
        job["book"] = split_parts(b)[job["part"]] if job.get("part") is not None else b
    book = job["book"]
    if book.get("parts") and job.get("part") is None:  # 0.8.9: a book in the list from before splitting: one job per book now
        voice = job.get("voice") or resume_unsplit(book) or STATE.get("voice")
        base = int(time.time() * 1000)
        with LOCK:
            at = STATE["jobs"].index(job) if job in STATE["jobs"] else len(STATE["jobs"])
            for k, part in enumerate(split_parts(book)):
                nj = {"id": str(base + k), "name": job["name"], "title": part["title"], "book": part, "part": k, "src": job["src"],
                      "status": "waiting", "pct": 0, "chapters": len(part["chapters"]), "voice": voice, "publish": job.get("publish", True),
                      "live": job.get("live")}
                STATE["jobs"].insert(at + 1 + k, nj)
                JOBQ.put(nj)
            if job in STATE["jobs"]:
                STATE["jobs"].remove(job)
        job["publish"], job["live"] = False, False
        log("split", book["title"], "into", len(book["parts"]), "books")
        save_queue()
        return
    voice = job.get("voice")
    top = os.path.join(OUT, slug(book["title"]))
    if not voice:  # a recovered book: carry on in the voice it was being recorded in
        vd = os.path.join(top, "v")
        have = sorted(os.listdir(vd)) if os.path.isdir(vd) else []
        voice = job["voice"] = have[0] if have else STATE.get("voice")
    job["title"], job["chapters"] = book["title"], len(book["chapters"])
    folder = os.path.join(top, "v", voice)  # each voice of a book in its own folder
    os.makedirs(folder, exist_ok=True)
    job["folder"] = folder
    adopt_old_chapters(top, folder, voice)
    ffmpeg = ensure_ffmpeg()
    for name, data in (("cover-book.jpg", book.get("book_cover") or book.get("cover")), ("cover.jpg", book.get("cover"))):
        p = os.path.join(top, name)
        if data and not (name == "cover.jpg" and os.path.exists(os.path.join(top, ".own_cover")) and os.path.exists(p)):
            with open(p, "wb") as f:
                f.write(data)
    chapters, imgs = [], {}
    images = book.get("images") or {}
    for ci, ch in enumerate(book["chapters"]):
        paras = []
        for p in ch["paras"]:
            if p.startswith(books.IMG):  # a picture: saved beside the chapters, no voice
                src = p[len(books.IMG):]
                if src not in images:
                    continue
                if src not in imgs:
                    ext = (src.rsplit(".", 1)[-1].lower() if "." in src else "jpg").replace("jpeg", "jpg")
                    imgs[src] = "img/i%03d.%s" % (len(imgs) + 1, ext if ext in ("jpg", "png", "gif", "webp") else "jpg")
                    os.makedirs(os.path.join(folder, "img"), exist_ok=True)
                    with open(os.path.join(folder, imgs[src]), "wb") as f:
                        f.write(images[src])
                paras.append({"img": imgs[src]})
            else:
                paras.append(books.sentences(p))
        chapters.append({"title": ch["title"], "paras": paras})
    total = sum(len(s) for c in chapters for p in c["paras"] if isinstance(p, list) for s in p) or 1
    reuse = reuse_index(voice, folder)
    used = set()
    slicer = Slicer(voice)
    done = 0
    done0 = [0]  # chapters recorded before this start don't count toward the speed
    t_start = time.time()
    meta = {"format": 1, "title": book["title"], "author": book["author"], "voice": voice, "engine": ENGINE.kind,
            "recorder": VERSION, "cover": "cover.jpg" if book.get("cover") else None, "chapters": []}
    if book.get("series"):
        meta["series"] = book["series"]
    live = None

    def want_live():
        """The tick can be turned on before Start or in the middle of a book."""
        nonlocal live
        if live is None and job.get("live") and CLOUD.signed_in() and False:  # 0.9.2 (Su): only finished books go online
            live = Live(job, top, folder, voice, meta, [c["title"] for c in chapters],
                        [sum(len(s) for p in c["paras"] if isinstance(p, list) for s in p) for c in chapters], chapters)
            live.start()
            for i, c in enumerate(meta["chapters"]):  # chapters finished before the tick was turned on
                live.chapter_done(i, c["audio"][:-4], 0)
        return live

    want_live()
    for ci, ch in enumerate(chapters):
        if job.get("cancel"):
            raise InterruptedError()
        name = "ch%03d" % (ci + 1)
        m4a = os.path.join(folder, name + ".m4a")
        cj = os.path.join(folder, name + ".json")
        chars = sum(len(s) for p in ch["paras"] if isinstance(p, list) for s in p)
        if os.path.exists(cj) and os.path.exists(m4a):  # 0.8.8: a chapter made from a different reading of the book goes aside
            try:
                with open(cj, encoding="utf-8") as f:
                    have = sum(len(x.get("t", "")) for p in json.load(f).get("paras", []) for x in p if "img" not in x)
            except Exception:
                have = -1
            if abs(have - chars) > max(40, chars * 0.03):
                os.makedirs(os.path.join(folder, "old"), exist_ok=True)
                stamp = str(int(time.time()))
                for e in (".m4a", ".json"):
                    os.replace(os.path.join(folder, name + e), os.path.join(folder, "old", name + "-" + stamp + e))
                slicer.idx = None
                log("moved aside", name, "(text changed)")
        if not os.path.exists(cj):  # the same chapter recorded before in another book folder (e.g. before a series split)
            src = pick_reuse(reuse.get(chapter_key(ch)), chars, used)
            if src:
                used.add(src)
                shutil.copy2(src + ".m4a", m4a)
                shutil.copy2(src + ".json", cj)
                log("reused", src, "for", name)
            else:
                try:
                    slicer.cut(ch, ffmpeg, m4a, cj, ch["title"])
                except Exception:
                    log("cut failed:", traceback.format_exc())
                    for x in (m4a, cj):
                        if os.path.exists(x):
                            os.remove(x)
        if os.path.exists(cj):
            add_pictures(cj, ch)  # recorded before pictures were kept: put them in now, no new recording
        if os.path.exists(m4a) and os.path.exists(cj):  # already recorded earlier: resume
            with open(cj, encoding="utf-8") as f:
                info = json.load(f)
            if info.get("voice") == voice and info.get("engine", "voxtral") == ENGINE.kind:
                meta["chapters"].append({"title": ch["title"], "audio": name + ".m4a", "text": name + ".json",
                                         "duration": info["duration"]})
                done += chars
                done0[0] += chars
                t_start = time.time()
                if want_live():
                    live.chapter_done(ci, name, 0)
                continue
        job["chapter"] = "%d of %d" % (ci + 1, len(chapters))
        rate, pcm, t = None, bytearray(), 0.0
        paras_out = []

        def silence(sec):
            nonlocal t
            n = int(sec * rate)
            pcm.extend(b"\0\0" * n)
            t += n / rate

        flat = [x for para in ch["paras"] if isinstance(para, list) for x in para]
        pool = ThreadPoolExecutor(max_workers=4)
        futs, nxt = {}, [0]

        def next_clip():
            ahead = 2  # the next sentence is asked for while this one is saved
            k = nxt[0]
            for j in range(k, min(k + ahead, len(flat))):
                if j not in futs:
                    futs[j] = pool.submit(say_robust, books.speakable(flat[j]), voice, job.get("_eng"))
            nxt[0] += 1
            return futs.pop(k)

        job["_pool"] = pool
        for pi, para in enumerate(ch["paras"]):
            if isinstance(para, dict):  # a picture takes no time
                paras_out.append([{"img": para["img"], "t": "", "s": round(t, 2), "e": round(t, 2), "w": []}])
                continue
            sents = []
            for si, s in enumerate(para):
                while job.get("paused") and not job.get("cancel"):
                    job["status"] = "paused"
                    want_live()  # "Upload now" works while paused too
                    time.sleep(0.5)
                job.pop("note", None)
                if job["status"] == "paused":
                    job["status"] = "recording"
                if job.get("cancel"):
                    raise InterruptedError()
                fut = next_clip()
                while True:  # 0.12.3: Pause/Stop answer at once; a sentence already being made finishes in the background (kept)
                    try:
                        r, clip = fut.result(timeout=0.3)
                        break
                    except FutureTimeout:
                        pass
                    if job.get("cancel"):
                        raise InterruptedError()
                    if job.get("paused"):
                        job["status"] = "paused"
                        want_live()
                if job.get("cancel"):
                    raise InterruptedError()
                while job.get("paused") and not job.get("cancel"):
                    job["status"] = "paused"
                    want_live()
                    time.sleep(0.5)
                if job.get("cancel"):
                    raise InterruptedError()
                if job["status"] == "paused":
                    job["status"] = "recording"
                if clip is None:  # the voice could not say it at all: a short pause instead of stopping the book
                    log("SKIPPED sentence (voice gave no audio):", s)
                    job.setdefault("skipped", []).append({"chapter": ch["title"], "text": s})
                    r, clip = (rate or 24000), b"\0\0" * int(0.3 * (rate or 24000))
                if rate is None:  # noqa (set from the first clip)
                    rate = r
                    silence(CHAP_LEAD)
                clip = trim(clip, rate)
                start = t
                pcm.extend(clip)
                t += len(clip) / 2 / rate
                sents.append({"t": s, "s": round(start, 2), "e": round(t, 2), "w": word_times(s, start, t)})
                silence(SENT_GAP if si < len(para) - 1 else PARA_GAP)
                done += len(s)
                el = time.time() - t_start
                job["pct"] = round(done * 100.0 / total, 1)
                new = done - done0[0]
                job["eta"] = int(el / new * (total - done)) if new > 2000 else None  # real speed, after a little work
                want_live()  # "Upload now" pressed in the middle of a chapter
            paras_out.append(sents)
        pool.shutdown(wait=False)
        if rate is None:  # 0.8.9: a chapter with nothing to say (only a picture): a short silence, not "sampling rate not specified"
            rate = 24000
            pcm.extend(b"\0\0" * int(rate * 0.5))
            t = max(t, 0.5)
        tmp = os.path.join(folder, name + ".wav")
        with wave.open(tmp, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(rate)
            w.writeframes(bytes(pcm))
        encode(ffmpeg, tmp, m4a)
        os.remove(tmp)
        info = {"title": ch["title"], "voice": voice, "engine": ENGINE.kind, "duration": round(t, 2), "paras": paras_out}
        with open(cj, "w", encoding="utf-8") as f:
            json.dump(info, f, ensure_ascii=False, separators=(",", ":"))
        meta["chapters"].append({"title": ch["title"], "audio": name + ".m4a", "text": name + ".json", "duration": round(t, 2)})
        log("chapter done", book["title"], name, "%.0fs audio" % t)
        if want_live():
            live.chapter_done(ci, name, time.time() - t_start)
    meta["duration"] = round(sum(c["duration"] for c in meta["chapters"]), 2)
    for ci, c in enumerate(book["chapters"]):
        if c.get("layout") and ci < len(meta["chapters"]):
            relayout_file(os.path.join(folder, meta["chapters"][ci]["text"]), c["layout"])
    try:
        if job.get("src") and os.path.exists(job["src"]):
            shutil.copy2(job["src"], os.path.join(top, "source." + job["name"].rsplit(".", 1)[-1].lower()))
    except OSError:
        pass
    with open(os.path.join(folder, "book.json"), "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False, indent=1)
    if want_live():
        live.finish()


IMG_TYPES = {"jpg": "image/jpeg", "png": "image/png", "gif": "image/gif", "webp": "image/webp"}


# ---------------------------------------------------------------- ready recordings (a real narrator's audiobook)
READY_DIR = os.path.join(HOME, "ready")


def asr_words(wav, offset):
    """Words heard in a 16 kHz wav with their times (s), by CrispASR's Parakeet (downloads once, runs on the graphics card)."""
    exe = find_file(ENGINE_DIR, "crispasr.exe") or find_file(ENGINE_DIR, "crispasr")
    if not exe:
        raise RuntimeError("The voice program is not ready yet.")
    out = wav[:-4]
    flags = 0x08000000 if os.name == "nt" else 0
    env = dict(os.environ, CRISPASR_CACHE_DIR=MODEL_DIR)
    r = subprocess.run([exe, "--backend", "parakeet", "-m", "auto", "-f", wav, "-ojf", "-of", out],
                       capture_output=True, text=True, creationflags=flags, env=env, cwd=os.path.dirname(exe))
    if not os.path.exists(out + ".json"):
        raise RuntimeError("Listening failed: " + (r.stderr or r.stdout or "")[-300:])
    with open(out + ".json", encoding="utf-8", errors="replace") as f:
        d = json.load(f)
    os.remove(out + ".json")
    words = []
    for seg in d.get("transcription", []):
        for w in seg.get("words") or []:
            o = w.get("offsets") or {}
            if "from" in o:
                words.append((w.get("text", "").strip(), offset + o["from"] / 1000.0, offset + o["to"] / 1000.0))
    return words


def audio_secs(ffmpeg, path):
    r = subprocess.run([ffmpeg, "-i", path], capture_output=True, text=True, creationflags=0x08000000 if os.name == "nt" else 0)
    m = re.search(r"Duration: (\d+):(\d+):([\d.]+)", r.stderr)
    return int(m.group(1)) * 3600 + int(m.group(2)) * 60 + float(m.group(3)) if m else 0


AUDIO_EXT = ("mp3", "m4a", "m4b", "aac", "wav", "ogg", "opus", "flac", "wma")


def natural(name):
    """'Book 2/part 10' after 'Book 2/part 9': numbers inside folder and file names sort as numbers."""
    return [int(x) if x.isdigit() else x.lower() for x in re.split(r"(\d+)", name.replace("\\", "/"))]


def cut_audio(ffmpeg, files, starts, lens, lst, t0, t1, out, work):
    """0.13.5: one chapter's audio. Inside one file: seek straight to it. Across files: a short list with in/out
    points. If that fails, the slow old way (whole list), so a book never fails here."""
    nw = 0x08000000 if os.name == "nt" else 0
    enc = ["-ac", "1", "-c:a", "aac", "-b:a", "%dk" % AUDIO_KBPS, "-movflags", "+faststart", out]
    hit = [fi for fi in range(len(files)) if starts[fi] < t1 and starts[fi] + lens[fi] > t0]
    if t1 - t0 < 0.2 or not hit:
        subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-f", "lavfi", "-i", "anullsrc=r=24000:cl=mono", "-t", "0.5"] + enc, check=True, creationflags=nw)
        return
    tries = []
    if len(hit) == 1:
        fi = hit[0]
        tries.append([ffmpeg, "-y", "-loglevel", "error", "-ss", "%.3f" % max(0, t0 - starts[fi]), "-i", files[fi], "-t", "%.3f" % (t1 - t0)] + enc)
    elif hit:
        part = os.path.join(work, "part.txt")
        with open(part, "w", encoding="utf-8") as f:
            for fi in hit:
                a0, a1 = starts[fi], starts[fi] + lens[fi]
                f.write("file '%s'\n" % files[fi].replace("'", "'\\''"))
                if t0 > a0:
                    f.write("inpoint %.3f\n" % (t0 - a0))
                if t1 < a1:
                    f.write("outpoint %.3f\n" % (t1 - a0))
        tries.append([ffmpeg, "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", part] + enc)
    tries.append([ffmpeg, "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", lst, "-ss", "%.2f" % t0, "-to", "%.2f" % t1] + enc)
    # 0.13.6: a damaged spot can claim "32 channels": then take only the first channel
    tries += [[x for x in c if x not in ("-ac", "1")][:-len(enc) + 2] + ["-af", "pan=mono|c0=c0", "-err_detect", "ignore_err"] + enc[2:] for c in tries[:1]]
    for k, cmd in enumerate(tries):
        r = subprocess.run(cmd, capture_output=True, text=True, creationflags=nw)
        if r.returncode == 0 and os.path.exists(out) and os.path.getsize(out) > 0:
            return
        log("cutting failed (try %d) at %.1f-%.1f s:" % (k + 1, t0, t1), (r.stderr or "")[-400:])
    log("this part of the audio is damaged; silence instead at %.0f-%.0f s" % (t0, t1))
    subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-f", "lavfi", "-i", "anullsrc=r=24000:cl=mono", "-t", "%.2f" % (t1 - t0)] + enc, check=True, creationflags=nw)


def align_words(bw, hw, heard, N=4):
    """0.15.0: line up the book's words with the heard words. Anchors first: runs of N words found exactly once in
    both, kept only where they go forward together (longest rising chain), so pages the narrator doesn't read
    (credits, contents) and words he adds (intro) are simply passed over. Then a careful walk between anchors."""
    import bisect
    def uniq(ws):
        seen, dup = {}, set()
        for k in range(len(ws) - N + 1):
            g = tuple(ws[k:k + N])
            if not all(g):
                continue
            if g in seen:
                dup.add(g)
            else:
                seen[g] = k
        return {g: k for g, k in seen.items() if g not in dup}
    ub, uh = uniq(bw), uniq(hw)
    pairs = sorted((ub[g], uh[g]) for g in ub.keys() & uh.keys())
    # longest chain rising in both (patience sort on j)
    tails, tidx, prev = [], [], [-1] * len(pairs)
    for k, (i, j) in enumerate(pairs):
        p = bisect.bisect_left(tails, j)
        if p == len(tails):
            tails.append(j)
            tidx.append(k)
        else:
            tails[p], tidx[p] = j, k
        prev[k] = tidx[p - 1] if p else -1
    chain, k = [], (tidx[-1] if tidx else -1)
    while k >= 0:
        chain.append(pairs[k])
        k = prev[k]
    chain.reverse()
    t = [None] * len(bw)
    for i, j in chain:
        for d in range(N):
            t[i + d] = (heard[j + d][1], heard[j + d][2])
    # between anchors: walk in order, only equal words get a time
    bounds = [(-N, -N)] + chain + [(len(bw), len(hw))]
    for (i0, j0), (i1, j1) in zip(bounds, bounds[1:]):
        i, j = i0 + N, j0 + N
        if i0 < 0:  # 0.15.1: before the first anchor, walk BACK from it and stop where book and audio stop agreeing
            ii, jj, miss = i1 - 1, j1 - 1, 0
            while ii >= 0 and jj >= 0 and miss < 3:
                if bw[ii] and bw[ii] == hw[jj]:
                    t[ii] = (heard[jj][1], heard[jj][2])
                    miss = 0
                else:
                    miss += 1
                ii, jj = ii - 1, jj - 1
            continue
        if i1 >= len(bw) and j1 >= len(hw) and chain:
            i1, j1 = min(i1, i + 400), min(j1, j + 400)
        while i < i1 and j < j1:
            if bw[i] and bw[i] == hw[j]:
                t[i] = (heard[j][1], heard[j][2])
                i += 1
                j += 1
                continue
            best = None
            for d in range(1, 12):
                for di, dj in ((0, d), (d, 0), (d, d)):
                    ii, jj = i + di, j + dj
                    if ii + 1 < i1 and jj + 1 < j1 and bw[ii] and bw[ii] == hw[jj] and bw[ii + 1] == hw[jj + 1]:
                        best = (ii, jj)  # 0.15.1: two words must agree, so a lone "the" in an extra sentence isn't taken
                        break
                if best:
                    break
            i, j = best if best else (i + 1, j + 1)
    log("matching: %d anchors, %d%% of words timed" % (len(chain), sum(1 for x in t if x) * 100 // max(1, len(t))))
    return t


def fill_gaps(t):
    """Words not heard clearly get times spread evenly between the heard words around them (inside a stretch of
    at most 80 words; longer stretches, like a contents page the narrator skips, stay untimed)."""
    i, n = 0, len(t)
    while i < n:
        if t[i] is not None:
            i += 1
            continue
        k = i
        while k < n and t[k] is None:
            k += 1
        if i > 0 and k < n and k - i <= 80:
            a, z = t[i - 1][1], t[k][0]
            step = max(0.0, z - a) / (k - i + 1)
            for m in range(i, k):
                x = a + step * (m - i + 1)
                t[m] = (x - step * 0.9, x)
        i = k


def make_ready(job):
    """0.11.0 (Su): a book + a real person's recording -> a normal saved book. The audio is listened to (words with
    times), the words are lined up with the book's text, and each sentence gets its time. Same format as recorded books.
    0.12.0: a whole series in one file (Harry Potter 1-7) + all its audio files at once -> one book per part, each
    getting its own stretch of the audio. Audio files are taken in name order (part 2 before part 10)."""
    ffmpeg = ensure_ffmpeg()
    work = job["work"]
    narrator = job["voice"]
    files = sorted(job["audio"], key=natural)
    # 1. listen: each file in 10-minute pieces
    heard, offset = [], 0.0
    job["chapter"] = "Checking the audio files"
    import hashlib  # 0.15.0: what was heard is kept for good (per set of audio files), so matching can be redone without listening again
    keep = os.path.join(HOME, "heard", hashlib.sha1("|".join(os.path.basename(a) + ":%d" % os.path.getsize(a) for a in files).encode()).hexdigest()[:16])
    os.makedirs(keep, exist_ok=True)
    lf = os.path.join(keep, "lens.json")  # 0.13.3: kept, so a restart doesn't check every file again
    try:
        with open(lf, encoding="utf-8") as f:
            lens = json.load(f)
        assert len(lens) == len(files)
    except Exception:
        lens = [audio_secs(ffmpeg, a) for a in files]
        with open(lf, "w", encoding="utf-8") as f:
            json.dump(lens, f)
    total = sum(lens) or 1
    log("ready recording: %d audio files, %d listened pieces kept from before" % (len(files), len([x for x in os.listdir(keep) if x.startswith("heard-")])))
    for fi, a in enumerate(files):
        secs = lens[fi]
        for p0 in range(0, int(secs) + 1, 600):
            while job.get("paused") and not job.get("cancel"):
                job["status"] = "paused"
                time.sleep(0.5)
            job["status"] = "recording"
            if job.get("cancel"):
                raise InterruptedError()
            done = offset + min(p0 + 600, secs)
            job["pct"] = round(done * 90.0 / total, 1)
            job["chapter"] = "Listening: file %d of %d" % (fi + 1, len(files))
            cache = os.path.join(keep, "heard-%d-%d.json" % (fi, p0))  # 0.12.4: kept, so a restart skips what was heard
            if not os.path.exists(cache) and os.path.exists(os.path.join(work, os.path.basename(cache))):
                shutil.copy2(os.path.join(work, os.path.basename(cache)), cache)
            if os.path.exists(cache):
                job["chapter"] = "Already heard: file %d of %d (skipping fast)" % (fi + 1, len(files))
                with open(cache, encoding="utf-8") as f:
                    heard += [tuple(x) for x in json.load(f)]
                continue
            wav = os.path.join(work, "piece.wav")
            if os.path.exists(wav):
                os.remove(wav)
            r = subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-ss", str(p0), "-t", "600", "-i", a, "-ac", "1", "-ar", "16000", wav],
                               capture_output=True, text=True, creationflags=0x08000000 if os.name == "nt" else 0)
            if r.returncode != 0:  # 0.13.6: damaged spot ("32 channels"): first channel only
                r = subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-err_detect", "ignore_err", "-ss", str(p0), "-t", "600", "-i", a,
                                    "-af", "pan=mono|c0=c0", "-ar", "16000", wav], capture_output=True, text=True, creationflags=0x08000000 if os.name == "nt" else 0)
            if r.returncode != 0 or not os.path.exists(wav) or os.path.getsize(wav) < 16000:
                # 0.13.1: the end of a file (or a damaged spot) gives no sound: nothing to hear there, carry on
                log("no sound at", os.path.basename(a), p0, "s:", (r.stderr or "")[-200:])
                got = []
            else:
                got = asr_words(wav, offset + p0)
            with open(cache + ".tmp", "w", encoding="utf-8") as f:
                json.dump(got, f)
            os.replace(cache + ".tmp", cache)
            heard += got
        offset += secs
    job["chapter"] = "Reading the book"
    with open(job["src"], "rb") as f:
        whole = books.read_book(job["name"], f.read())
    whole.pop("unsplit", None)
    parts = split_parts(whole)
    job["title"] = whole["title"]
    # 2. every part's sentences and words, in one long row (so the audio can run across books)
    norm = lambda s: re.sub(r"[^a-z0-9]", "", s.lower())
    bwords, outs = [], []
    for k, book in enumerate(parts):
        top = os.path.join(OUT, slug(book["title"]))
        folder = os.path.join(top, "v", narrator)
        os.makedirs(folder, exist_ok=True)
        chapters, imgs = [], {}
        images = book.get("images") or {}
        for ch in book["chapters"]:
            paras = []
            for p in ch.get("layout") or ch["paras"]:
                if p.startswith(books.IMG):
                    src = p[len(books.IMG):]
                    if src in images:
                        if src not in imgs:
                            ext = (src.rsplit(".", 1)[-1].lower() if "." in src else "jpg").replace("jpeg", "jpg")
                            imgs[src] = "img/i%03d.%s" % (len(imgs) + 1, ext if ext in IMG_TYPES else "jpg")
                            os.makedirs(os.path.join(folder, "img"), exist_ok=True)
                            with open(os.path.join(folder, imgs[src]), "wb") as f:
                                f.write(images[src])
                        paras.append({"img": imgs[src]})
                    continue
                sents = []
                for s in books.sentences(p):
                    idx = []
                    for tok in s.split():
                        idx.append(len(bwords))
                        bwords.append(norm(tok))
                    sents.append((s, idx))
                paras.append(sents)
            chapters.append({"title": ch["title"], "paras": paras})
        outs.append((book, top, folder, chapters))
    # 3. line them up
    job["chapter"] = "Matching words to the book"
    hw = [norm(w[0]) for w in heard]
    t = align_words(bwords, hw, heard)
    known = [i for i, x in enumerate(t) if x]
    if len(known) < len(bwords) * 0.3 and len(parts) == 1:
        raise RuntimeError("The recording doesn't seem to match this book (only %d%% of the words were found)." % (len(known) * 100 // max(1, len(bwords))))
    fill_gaps(t)
    # 4. chapters: cut the audio, write the same files as a recording (one book per part)
    lst = os.path.join(work, "all.txt")
    with open(lst, "w", encoding="utf-8") as f:
        for a in files:
            f.write("file '%s'\n" % a.replace("'", "'\\''"))
    allch = [ch for o in outs for ch in o[3]]
    starts = [sum(lens[:i]) for i in range(len(lens))]
    spans = []
    for ch in allch:
        ts = [t[i] for p in ch["paras"] if isinstance(p, list) for s, idx in p for i in idx if t[i]]
        spans.append((ts[0][0], ts[-1][1]) if ts else None)
    gi, made, missing = 0, [], []
    for k, (book, top, folder, chapters) in enumerate(outs):
        meta = {"format": 1, "title": book["title"], "author": book["author"], "voice": narrator, "engine": "ready",
                "recorder": VERSION, "cover": "cover.jpg" if book.get("cover") else None, "chapters": []}
        if book.get("series"):
            meta["series"] = book["series"]
        if book.get("cover"):
            with open(os.path.join(top, "cover.jpg"), "wb") as f:
                f.write(book["cover"])
            with open(os.path.join(top, "cover-book.jpg"), "wb") as f:
                f.write(book.get("book_cover") or book["cover"])
        n = 0
        for ch in chapters:
            ci, gi = gi, gi + 1
            if not spans[ci] or job.get("cancel"):
                continue  # not read aloud (e.g. a contents page)
            n += 1
            nxt = next((spans[j][0] for j in range(ci + 1, len(allch)) if spans[j]), None)
            t0 = max(0.0, spans[ci][0] - 0.3)
            t1 = (nxt - 0.05) if nxt else offset
            name = "ch%03d" % n
            job["chapter"] = ("Book %d of %d, chapter %d" % (k + 1, len(outs), n)) if len(outs) > 1 else "Making chapter %d" % n
            job["pct"] = round(90 + ci * 10.0 / len(allch), 1)
            m4a = os.path.join(folder, name + ".m4a")
            try:  # 0.15.0: an already made chapter is reused only if it was cut at exactly the same place
                with open(os.path.join(folder, name + ".json"), encoding="utf-8") as f:
                    same = json.load(f).get("cut") == [round(t0, 2), round(t1, 2)] and os.path.exists(m4a)
            except Exception:
                same = False
            if not same:
                # 0.13.4: only the files this chapter lies in, starting at the right spot (before, ffmpeg played the
                # whole audio from the start for every chapter, so the last chapters took ages)
                cut_audio(ffmpeg, files, starts, lens, lst, t0, t1, m4a + ".tmp.m4a", work)
                os.replace(m4a + ".tmp.m4a", m4a)
            paras_out, last = [], 0.0
            for p in ch["paras"]:
                if isinstance(p, dict):
                    paras_out.append([{"img": p["img"], "t": "", "s": round(last, 2), "e": round(last, 2), "w": []}])
                    continue
                sents = []
                for s, idx in p:
                    ws = [t[i] for i in idx if t[i]]
                    if not ws:
                        ws = [(last + t0, last + t0)]
                    a, z = max(ws[0][0] - t0, last), max(ws[-1][1] - t0, last)
                    w = [[round(max(x[0] - t0, 0), 2), round(max(x[1] - t0, 0), 2)] for x in (t[i] or (a + t0, a + t0) for i in idx)]
                    sents.append({"t": s, "s": round(a, 2), "e": round(z, 2), "w": w})
                    last = z
                paras_out.append(sents)
            info = {"title": ch["title"], "voice": narrator, "engine": "ready", "duration": round(t1 - t0, 2), "paras": paras_out,
                    "cut": [round(t0, 2), round(t1, 2)]}
            with open(os.path.join(folder, name + ".json"), "w", encoding="utf-8") as f:
                json.dump(info, f, ensure_ascii=False, separators=(",", ":"))
            meta["chapters"].append({"title": ch["title"], "audio": name + ".m4a", "text": name + ".json", "duration": info["duration"]})
        if not meta["chapters"]:  # no audio for this book (e.g. only books 1-3 were added)
            missing.append(book["title"])
            shutil.rmtree(folder, ignore_errors=True)
            continue
        meta["duration"] = round(sum(c["duration"] for c in meta["chapters"]), 2)
        with open(os.path.join(folder, "book.json"), "w", encoding="utf-8") as f:
            json.dump(meta, f, ensure_ascii=False, indent=1)
        shutil.copy2(job["src"], os.path.join(top, "source." + job["name"].rsplit(".", 1)[-1].lower()))
        made.append(folder)
    if not made:
        raise RuntimeError("The recording doesn't seem to match this book (only %d%% of the words were found)." % (len(known) * 100 // max(1, len(bwords))))
    job["folders"] = made
    job["folder"] = made[0]
    job["title"] = whole["title"] + (" (%d books)" % len(made) if len(made) > 1 else "")
    log("ready recording done:", whole["title"], narrator, len(made), "books,", "%d%% of words matched" % (len(known) * 100 // max(1, len(bwords))),
        ("no audio for: " + ", ".join(missing)) if missing else "")


READY_FILE = os.path.join(READY_DIR, "jobs.json")
READY_KEYS = ("id", "name", "title", "src", "audio", "work", "voice", "publish", "ready")


def save_ready():
    try:
        keep = [dict({k: j.get(k) for k in READY_KEYS}, status=j["status"]) for j in list(STATE["jobs"])
                if j.get("ready") and j["status"] != "done" and not j.get("remove")]
        os.makedirs(READY_DIR, exist_ok=True)
        with open(READY_FILE + ".tmp", "w", encoding="utf-8") as f:
            json.dump(keep, f)
        os.replace(READY_FILE + ".tmp", READY_FILE)
    except Exception:
        log("save_ready failed:", traceback.format_exc())


def load_ready():
    try:
        with open(READY_FILE, encoding="utf-8") as f:
            saved = json.load(f)
    except Exception:
        saved = []
    ids = set()
    for j in saved:
        if not os.path.exists(j.get("src") or ""):
            continue
        ids.add(j["id"])
        go = j.get("status") in ("waiting", "recording")
        j.update(status="waiting" if go else "stopped", pct=0, chapters=None)
        with LOCK:
            STATE["jobs"].append(j)
        if go:
            threading.Thread(target=ready_worker, args=(j,), daemon=True).start()
    for d in os.listdir(READY_DIR) if os.path.isdir(READY_DIR) else []:  # leftovers of finished or removed ones
        if d.isdigit() and d not in ids:
            shutil.rmtree(os.path.join(READY_DIR, d), ignore_errors=True)
    log("ready recordings carried on:", len(ids))


def ready_worker(job):
    save_ready()
    try:
        job["status"] = "recording"
        make_ready(job)
        job["status"], job["pct"], job["chapter"] = "done", 100, None
        shutil.rmtree(job["work"], ignore_errors=True)
        if CLOUD.signed_in() and job.get("publish", True):
            for fd in job.get("folders") or [job["folder"]]:
                upload_folder(fd)
    except InterruptedError:
        job["status"] = "stopped"
    except Exception as e:
        log("ready recording failed:", traceback.format_exc())
        job["status"], job["error"] = "failed", str(e)[:300]
    save_ready()


def relayout(info, layout):
    """0.9.7: regroup a recorded chapter's words into the book's real paragraphs (contents page, short lines),
    using each word's own timing. No new recording. Returns the new paragraphs, or None if the words don't match."""
    words, imgs = [], []
    for p in info.get("paras", []):
        if p and "img" in p[0]:
            imgs.append((len(words), p))
            continue
        for x in p:
            toks = x.get("t", "").split()
            w = x.get("w") or []
            if len(w) != len(toks):
                w = word_times(x.get("t", ""), x["s"], x["e"])
            words += [(tok, a, b) for tok, (a, b) in zip(toks, w)]
    norm = lambda s: re.sub(r"\W", "", s.lower())
    out, k, bad = [], 0, 0
    for para in layout:
        if para.startswith(books.IMG):
            continue
        sents = []
        for st in books.sentences(para):
            toks = st.split()
            got = words[k:k + len(toks)]
            if len(got) < len(toks):
                return None
            bad += sum(1 for a, g in zip(toks, got) if norm(a) != norm(g[0]))
            k += len(toks)
            sents.append({"t": st, "s": got[0][1], "e": got[-1][2], "w": [[g[1], g[2]] for g in got]})
        if sents:
            while imgs and imgs[0][0] <= k - sum(len(x["t"].split()) for x in sents):
                out.append(imgs.pop(0)[1])
            out.append(sents)
    if k != len(words) or bad > max(3, len(words) * 0.02):
        return None
    out += [p for _, p in imgs]
    return out


def relayout_file(cj, layout):
    try:
        with open(cj, encoding="utf-8") as f:
            info = json.load(f)
        new = relayout(info, layout)
        if new is None:
            log("layout kept (words differ):", cj)
            return False
        info["paras"], info["layout"] = new, 1
        with open(cj, "w", encoding="utf-8") as f:
            json.dump(info, f, ensure_ascii=False, separators=(",", ":"))
        return True
    except Exception:
        log("relayout failed:", traceback.format_exc())
        return False


def babbled(x):
    """Far longer than its words need, or sound where there are no words at all (0.9.8)."""
    if not x.get("t"):
        return False
    said = books.speakable(x["t"])
    d = x["e"] - x["s"]
    if said and len(re.sub(r"[^A-Za-z]", "", said)) >= 8 and d < 0.4:
        return True  # 0.13.6: skipped (the voice gave no audio, only a short pause): say it again too
    return d > (len(said) / 15.0 * 2 + 1.5 if said else 0.5)


def fix_book(eid):
    """0.9.7 (Su): fix a finished book without recording it again: real paragraphs from its kept book file, and the
    few sentences where the voice babbled (e.g. at "...") said again and put in place of the babble."""
    folder = entry_folder(eid)
    UPLOADS[eid] = {"status": "fixing", "pct": 0}
    try:
        with open(os.path.join(folder, "book.json"), encoding="utf-8") as f:
            m = json.load(f)
        top = os.path.dirname(os.path.dirname(folder)) if "/v/" in eid else folder
        src = next((os.path.join(top, f) for f in os.listdir(top) if f.startswith("source.")), None)
        layout = None
        if src:
            with open(src, "rb") as f:
                b = books.read_book(src, f.read())
            if m.get("series") and b.get("parts"):
                b = split_parts(b)[m["series"]["number"] - 1]
            layout = [c.get("layout") for c in b["chapters"]]
        voice, ffmpeg, fixed = m.get("voice"), ensure_ffmpeg(), 0
        n = len(m["chapters"])
        for ci, c in enumerate(m["chapters"]):
            UPLOADS[eid]["pct"] = int(ci * 100 / max(1, n))
            pg = STATE.get("progress") or {}
            if pg.get("fix") == eid:
                pg["pct"] = int((pg["k"] + ci / max(1, n)) * 100 / pg["n"])
            cj, ca = os.path.join(folder, c["text"]), os.path.join(folder, c["audio"])
            if layout and ci < len(layout) and layout[ci]:
                relayout_file(cj, layout[ci])
            with open(cj, encoding="utf-8") as f:
                info = json.load(f)
            bad = [] if m.get("engine") == "ready" else [x for p in info["paras"] for x in p if "img" not in x and babbled(x)]
            if not bad:
                continue
            while STATE["setup"] != "ready":
                time.sleep(2)
            rate = 24000
            flags = 0x08000000 if os.name == "nt" else 0
            pcm = bytearray(subprocess.run([ffmpeg, "-loglevel", "error", "-i", ca, "-ac", "1", "-ar", str(rate), "-f", "s16le", "-"],
                                           check=True, capture_output=True, creationflags=flags).stdout)
            shift = 0.0
            for p in info["paras"]:
                for x in p:
                    x["s"], x["e"] = round(x["s"] + shift, 2), round(x["e"] + shift, 2)
                    if "w" in x and x["w"]:
                        x["w"] = [[round(a + shift, 2), round(b + shift, 2)] for a, b in x["w"]]
                    if "img" in x or not babbled(x):
                        continue
                    said = books.speakable(x["t"])
                    r, clip = say_robust(said, voice) if said else (rate, b"\0\0" * int(rate * 0.3))
                    if not clip:
                        continue
                    if r != rate:  # keep it simple: only the usual rate
                        continue
                    clip = trim(clip, r) if said else clip
                    a, z = int(x["s"] * rate) * 2, int(x["e"] * rate) * 2
                    pcm[a:z] = clip
                    new_e = x["s"] + len(clip) / 2 / rate
                    shift += new_e - x["e"]
                    log("fixed babble in", cj, repr(x["t"][:60]), "%.0fs -> %.0fs" % (x["e"] - x["s"], new_e - x["s"]))
                    x["e"] = round(new_e, 2)
                    x["w"] = word_times(x["t"], x["s"], x["e"])
                    fixed += 1
            tmp = ca[:-4] + ".fix.wav"
            with wave.open(tmp, "wb") as w:
                w.setnchannels(1)
                w.setsampwidth(2)
                w.setframerate(rate)
                w.writeframes(bytes(pcm))
            encode(ffmpeg, tmp, ca)
            os.remove(tmp)
            info["duration"] = round(len(pcm) / 2 / rate, 2)
            c["duration"] = info["duration"]
            with open(cj, "w", encoding="utf-8") as f:
                json.dump(info, f, ensure_ascii=False, separators=(",", ":"))
        m["duration"] = round(sum(c.get("duration", 0) for c in m["chapters"]), 2)
        with open(os.path.join(folder, "book.json"), "w", encoding="utf-8") as f:
            json.dump(m, f, ensure_ascii=False, indent=1)
        log("fixed book", eid, "-", fixed, "babbled sentences said again", "" if src else "(no book file kept: layout not changed)")
        UPLOADS[eid] = {"status": "fixed", "fixed": fixed, "layout": bool(src)}
        if eid in load_settings().get("online_books", {}) and CLOUD.signed_in():
            upload_folder(folder)
    except Exception as e:
        log("fix failed:", traceback.format_exc())
        UPLOADS[eid] = {"status": "failed", "error": "Fix failed: " + str(e)[:200]}


def add_pictures(cj, ch):
    """Insert picture paragraphs into a chapter recorded without them (text paragraphs keep their timings)."""
    if not any(isinstance(p, dict) for p in ch["paras"]):
        return
    try:
        with open(cj, encoding="utf-8") as f:
            info = json.load(f)
        old = info.get("paras", [])
        if any(p and "img" in p[0] for p in old):
            return
        out, k = [], 0
        for p in ch["paras"]:
            if isinstance(p, dict):
                t = old[k][0]["s"] if k < len(old) and old[k] else (old[k - 1][-1]["e"] if k and old[k - 1] else 0)
                out.append([{"img": p["img"], "t": "", "s": t, "e": t, "w": []}])
            elif k < len(old):
                out.append(old[k])
                k += 1
        out += old[k:]
        info["paras"] = out
        with open(cj, "w", encoding="utf-8") as f:
            json.dump(info, f, ensure_ascii=False, separators=(",", ":"))
        log("added pictures to", cj)
    except Exception:
        log("could not add pictures:", traceback.format_exc())


def chapter_key(ch):
    """Same chapter = same title and same first words (pictures left out)."""
    first = next((p for p in ch["paras"] if isinstance(p, list) and p), [""])
    return (ch["title"].strip().lower(), " ".join(first)[:200])


def pick_reuse(cands, chars, used):
    """0.8.7: two chapters can start alike (American Revolution Part 2 got Part 1's chapter 15): the text length must match too."""
    best = None
    for path, n in cands or []:
        if path in used or abs(n - chars) > max(40, chars * 0.02):
            continue
        if best is None or abs(n - chars) < abs(best[1] - chars):
            best = (path, n)
    return best[0] if best else None


def repair_series():
    """0.8.7: fix series parts that got the wrong recording when the book was split. Part k chapter i is chapter
    (chapters of parts before k) + i of the unsplit book. Fixed parts that are on the website go up again."""
    if not os.path.isdir(OUT):
        return
    groups = {}
    for d in os.listdir(OUT):
        vdir = os.path.join(OUT, d, "v")
        for v in os.listdir(vdir) if os.path.isdir(vdir) else []:
            bj = os.path.join(vdir, v, "book.json")
            try:
                with open(bj, encoding="utf-8") as f:
                    m = json.load(f)
            except Exception:
                continue
            if m.get("series"):
                groups.setdefault((m["series"]["id"], v), []).append((m["series"]["number"], os.path.join(vdir, v), m))
    online = load_settings().get("online_books", {})
    for (sid, v), parts in groups.items():
        for num, folder, m in parts:
            try:
                part_cover(folder, m, entry_of(folder) in online)
            except Exception:
                log("cover fix failed:", traceback.format_exc())
        parts.sort(key=lambda x: x[0])
        whole = os.path.join(OUT, sid, "v", v)
        if not os.path.isdir(whole) or any(os.path.normcase(p[1]) == os.path.normcase(whole) for p in parts):
            continue
        n_whole = len([x for x in os.listdir(whole) if re.match(r"^ch\d{3}\.m4a$", x)])
        if n_whole != sum(len(p[2].get("chapters", [])) for p in parts):
            continue  # the split doesn't line up with the whole book: leave it alone
        off = 0
        for num, folder, m in parts:
            changed = False
            for i, c in enumerate(m.get("chapters", [])):
                src = os.path.join(whole, "ch%03d" % (off + i + 1))
                dst = os.path.join(folder, "ch%03d" % (i + 1))
                try:
                    if os.path.getsize(src + ".m4a") == os.path.getsize(dst + ".m4a"):
                        continue
                    shutil.copy2(src + ".m4a", dst + ".m4a")
                    shutil.copy2(src + ".json", dst + ".json")
                    with open(dst + ".json", encoding="utf-8") as f:
                        c["duration"] = json.load(f).get("duration", c.get("duration"))
                    changed = True
                    log("repaired", dst, "from", src)
                except OSError:
                    pass
            off += len(m.get("chapters", []))
            if changed:
                m["duration"] = sum(c.get("duration", 0) for c in m["chapters"])
                with open(os.path.join(folder, "book.json"), "w", encoding="utf-8") as f:
                    json.dump(m, f, ensure_ascii=False)
                if entry_of(folder) in online and CLOUD.signed_in():
                    upload_folder(folder)


def part_cover(folder, m, online):
    """0.8.8: each book of a series shows its own cover: the first picture inside it (split before 0.8.4 = series cover)."""
    if m.get("own_cover"):
        return
    pic = None
    for c in m.get("chapters", []):
        try:
            with open(os.path.join(folder, c["text"]), encoding="utf-8") as f:
                pic = next((p[0]["img"] for p in json.load(f).get("paras", []) if p and "img" in p[0]), None)
        except Exception:
            pass
        if pic:
            break
    top = os.path.dirname(os.path.dirname(folder))
    if pic and os.path.exists(os.path.join(folder, pic)):
        shutil.copy2(os.path.join(folder, pic), os.path.join(top, "cover.jpg"))
        log("own cover for", folder, "from", pic)
        if online and CLOUD.signed_in():
            with open(os.path.join(top, "cover.jpg"), "rb") as f:
                CLOUD.put_file(os.path.basename(top), "cover.jpg", f.read(), "image/jpeg")
            m["cover"] = "cover.jpg"
            CLOUD.put_file(os.path.basename(top), "v/%s/book.json" % os.path.basename(folder), json.dumps(m, ensure_ascii=False).encode(), "application/json")
    m["own_cover"] = True
    with open(os.path.join(folder, "book.json"), "w", encoding="utf-8") as f:
        json.dump(m, f, ensure_ascii=False)


def cover_files(folder, paths=False):
    """The book's real front covers for the cover picker: its own, the whole book's (a series), and the series folder's."""
    top = os.path.dirname(os.path.dirname(folder))
    cands = [("@book", os.path.join(top, "cover-book.jpg")), ("@now", os.path.join(top, "cover.jpg"))]
    try:
        with open(os.path.join(folder, "book.json"), encoding="utf-8") as f:
            sid = (json.load(f).get("series") or {}).get("id")
        if sid:
            cands += [("@series", os.path.join(OUT, sid, "cover-book.jpg")), ("@series2", os.path.join(OUT, sid, "cover.jpg"))]
    except Exception:
        pass
    out = [(k, p) for k, p in cands if os.path.exists(p)]
    return out if paths else [k for k, p in out]


SYNCED = [0]
BOOKS_CACHE = [0, []]


def sync_online():
    """0.9.5: what is really on the website (a book Su removed there no longer shows as online here)."""
    if not CLOUD.signed_in():
        return
    key = cloud._req("POST", cloud.SITE + "/api/session", {}, CLOUD.bearer(), timeout=60).get("key")
    idx = cloud._req("GET", cloud.SITE + "/api/books?k=" + urllib.parse.quote(key or ""), None, None, timeout=60)
    there = set()
    for b in idx.get("books", []) if isinstance(idx, dict) else []:
        there.add(b["id"])
        for v in b.get("voices") or []:
            there.add(b["id"] + "/v/" + v.get("name", ""))
    s = load_settings()
    on = s.get("online_books", {})
    new = {e: t for e, t in on.items() if e in there}
    for e in there:  # put up from somewhere else (or before this PC knew)
        if "/v/" in e and e not in new and os.path.exists(os.path.join(OUT, *e.split("/"), "book.json")):
            new[e] = time.strftime("%Y-%m-%d %H:%M")
    if new != on:
        s["online_books"] = new
        save_settings(s)
        log("website sync:", len(new), "books online")


def unpublish_unfinished():
    """0.9.2 (Su): only finished books stay on the website; books put up chapter by chapter come off until done."""
    if not CLOUD.signed_in():
        return
    busy = {slug(j.get("title") or "") for j in list(STATE["jobs"]) if j["status"] != "done"}
    for eid in list(load_settings().get("online_books", {})):
        folder = entry_folder(eid)
        if eid.split("/")[0] in busy or not folder or not os.path.exists(os.path.join(folder, "book.json")):
            log("taking unfinished book off the website:", eid)
            remove_book(eid)


def set_series_number(eid, n):
    """0.14.0 (Su): set which book is which number in a series; 0 = 'Not a book' (hidden, off the website).
    The others move up or down so the numbers stay 1, 2, 3... and every book's "of" is the new count."""
    folder = entry_folder(eid)
    with open(os.path.join(folder, "book.json"), encoding="utf-8") as f:
        me = json.load(f)
    sid, voice = (me.get("series") or {}).get("id"), os.path.basename(folder)
    if not sid:
        return
    sibs = []  # (eid, folder, meta) of the same series in the same voice
    for d in os.listdir(OUT):
        vf = os.path.join(OUT, d, "v", voice)
        try:
            with open(os.path.join(vf, "book.json"), encoding="utf-8") as f:
                m = json.load(f)
        except Exception:
            continue
        if (m.get("series") or {}).get("id") == sid:
            e = entry_of(vf)
            sibs.append((e, vf, me if e == eid else m))
    shown = sorted([x for x in sibs if not x[2].get("hidden") and x[0] != eid], key=lambda x: x[2]["series"].get("number", 99))
    if n > 0:
        shown.insert(min(n, len(shown) + 1) - 1, (eid, folder, me))
    me["hidden"] = n <= 0
    for i, (e, vf, m) in enumerate(shown):
        m["series"]["number"], m["series"]["of"] = i + 1, len(shown)
    if n <= 0:
        me["series"]["number"], me["series"]["of"] = 0, len(shown)
    online = load_settings().get("online_books", {})
    for e, vf, m in sibs:
        with open(os.path.join(vf, "book.json"), "w", encoding="utf-8") as f:
            json.dump(m, f, ensure_ascii=False, indent=1)
        if e in online and CLOUD.signed_in():
            try:
                if m.get("hidden"):
                    remove_book(e)
                else:
                    CLOUD.put_file(e.split("/")[0], "v/%s/book.json" % voice, json.dumps(m, ensure_ascii=False).encode(), "application/json")
            except Exception:
                log("series number upload failed:", traceback.format_exc())
    log("series numbers:", sid, [(x[2]["series"]["number"], x[0]) for x in shown], "hidden" if n <= 0 else "")


def push_revoked():
    """Everyone not approved goes on _access/revoked.json; the website refuses their keys at once."""
    items = CLOUD.list("readers")
    ok = {x["id"] for x in items if x.get("status") == "approved"}
    st = load_settings()
    bad = sorted((set(st.get("revoked") or []) | {x["id"] for x in items}) - ok)  # "Forget" keeps them shut out
    st["revoked"] = bad
    save_settings(st)
    CLOUD.put_file("_access", "revoked.json", json.dumps({"uids": bad, "at": int(time.time())}).encode(), "application/json")
    log("revoked list sent:", len(bad))


def set_cover(eid, folder, data):
    """0.9.0: Su picks a book's cover (a picture from the book or an own photo); it goes on the website too."""
    top = os.path.join(OUT, eid.split("/")[0])
    with open(os.path.join(top, "cover.jpg"), "wb") as f:
        f.write(data)
    open(os.path.join(top, ".own_cover"), "w").close()
    bj = os.path.join(folder, "book.json")
    m = None
    try:
        with open(bj, encoding="utf-8") as f:
            m = json.load(f)
        m["cover"], m["own_cover"] = "cover.jpg", True
        with open(bj, "w", encoding="utf-8") as f:
            json.dump(m, f, ensure_ascii=False)
    except Exception:
        pass
    log("new cover for", eid)
    if eid in load_settings().get("online_books", {}) and CLOUD.signed_in():
        try:
            bid = eid.split("/")[0]
            CLOUD.put_file(bid, "cover.jpg", data, "image/jpeg")
            if m and "/v/" in eid:
                CLOUD.put_file(bid, "v/%s/book.json" % eid.split("/")[-1], json.dumps(m, ensure_ascii=False).encode(), "application/json")
        except Exception:
            log("cover upload failed:", traceback.format_exc())


def reuse_index(voice, own):
    """Chapters already recorded in this voice in any book folder, by chapter_key -> [(path without extension, text length)]."""
    idx = {}
    try:
        for d in os.listdir(OUT):
            vf = os.path.join(OUT, d, "v", voice)
            if not os.path.isdir(vf) or os.path.normcase(vf) == os.path.normcase(own):
                continue
            for f in os.listdir(vf):
                if re.match(r"^ch\d{3}\.json$", f) and os.path.exists(os.path.join(vf, f[:-5] + ".m4a")):
                    try:
                        with open(os.path.join(vf, f), encoding="utf-8") as fh:
                            info = json.load(fh)
                        if info.get("voice") != voice:
                            continue
                        first = next((p for p in info.get("paras", []) if p and "img" not in p[0]), [])
                        chars = sum(len(x.get("t", "")) for p in info.get("paras", []) for x in p if "img" not in x)
                        idx.setdefault((info.get("title", "").strip().lower(), " ".join(x["t"] for x in first)[:200]), []).append((os.path.join(vf, f[:-5]), chars))
                    except Exception:
                        pass
    except Exception:
        log("reuse index failed:", traceback.format_exc())
    return idx


def remove_job_files(job):
    """Remove a book that was not finished: its half-made recordings go too (finished books stay)."""
    folder = job.get("folder") or os.path.join(OUT, slug(job["title"]))
    if os.path.isdir(folder) and not os.path.exists(os.path.join(folder, "book.json")):
        shutil.rmtree(folder, ignore_errors=True)
        log("removed unfinished book", job["title"])


class Live:
    """'Publish each chapter as it's done': the book goes on the website at once and fills in chapter by chapter."""

    def __init__(self, job, top, folder, voice, meta, titles, chars, chapters=None):
        self.chapters = chapters or []
        self.job, self.top, self.folder, self.voice = job, top, folder, voice
        self.meta, self.titles, self.chars = meta, titles, chars
        self.bid = os.path.basename(top)
        self.prefix = "v/%s/" % voice
        self.done = {}  # chapter index -> meta entry
        self.queued, self.counted = set(), set()
        self.work_chars, self.work_secs = 0, 0.0
        self.pool = ThreadPoolExecutor(max_workers=1)  # uploads one after another, never holding up the recording

    def _put(self, name, path, ctype):
        with open(path, "rb") as f:
            CLOUD.put_file(self.bid, name, f.read(), ctype)

    def _book_json(self, final=False):
        m = dict(self.meta)
        now = time.time()
        rate = self.work_secs / self.work_chars if self.work_chars else None  # seconds of work per letter
        chs, ahead = [], 0
        for i, t in enumerate(self.titles):
            if i in self.done:
                chs.append(self.done[i])
                continue
            ahead += self.chars[i]
            e = {"title": t, "pending": True}
            if i < len(self.chapters):
                e["draft"] = "ch%03d.draft.json" % (i + 1)  # text to read before the audio is made
            if rate:
                e["ready"] = int((now + rate * ahead) * 1000)
            chs.append(e)
        m["chapters"] = chs
        m["duration"] = round(sum(c.get("duration", 0) for c in chs), 2)
        if not final:
            m["recording"] = True
            if rate:
                m["eta"] = int((now + rate * ahead) * 1000)
        self.job["uploadEta"] = m.get("eta")
        return json.dumps(m, ensure_ascii=False).encode()

    def _send_book(self, final=False):
        data = self._book_json(final)
        CLOUD.put_file(self.bid, self.prefix + "book.json", data, "application/json")

    def start(self):
        def go():
            cover = os.path.join(self.top, "cover.jpg")
            if os.path.exists(cover):
                self._put("cover.jpg", cover, "image/jpeg")
            idir = os.path.join(self.folder, "img")
            for f in sorted(os.listdir(idir)) if os.path.isdir(idir) else []:
                try:
                    self._put(self.prefix + "img/" + f, os.path.join(idir, f), IMG_TYPES.get(f.rsplit(".", 1)[-1], "image/jpeg"))
                except Exception as e:
                    log("live: picture upload failed", f, e)
            for i, c in enumerate(self.chapters):  # readable text for every chapter right away
                d = {"title": c["title"], "paras": [[{"img": para["img"], "t": ""}] if isinstance(para, dict) else [{"t": x} for x in para]
                                                    for para in c["paras"]]}
                try:  # one bad draft must not keep the book off the website
                    CLOUD.put_file(self.bid, self.prefix + "ch%03d.draft.json" % (i + 1),
                                   json.dumps(d, ensure_ascii=False, separators=(",", ":")).encode(), "application/json")
                except Exception as e:
                    log("live: draft upload failed", self.bid, self.prefix, i + 1, e)
            self._send_book()
            log("live: book is on the website, chapters follow")
        self.pool.submit(safe, go)

    def chapter_done(self, ci, name, secs_so_far):
        with open(os.path.join(self.folder, name + ".json"), encoding="utf-8") as f:
            dur = json.load(f).get("duration", 0)
        if secs_so_far and ci not in self.counted:
            self.counted.add(ci)
            self.work_secs = secs_so_far
            self.work_chars += self.chars[ci]
        if ci in self.queued:
            return
        self.queued.add(ci)
        entry = {"title": self.titles[ci], "audio": name + ".m4a", "text": name + ".json", "duration": dur}

        def go():
            self._put(self.prefix + name + ".m4a", os.path.join(self.folder, name + ".m4a"), "audio/mp4")
            self._put(self.prefix + name + ".json", os.path.join(self.folder, name + ".json"), "application/json")
            self.done[ci] = entry
            self._send_book()
            self.job["uploaded"] = len(self.done)
        self.pool.submit(safe, go)

    def finish(self):
        def go():
            for i in range(len(self.titles)):  # a chapter whose upload failed gets more tries before the book is called done
                name = "ch%03d" % (i + 1)
                if i in self.done or not os.path.exists(os.path.join(self.folder, name + ".json")):
                    continue
                for attempt in range(3):
                    try:
                        with open(os.path.join(self.folder, name + ".json"), encoding="utf-8") as f:
                            dur = json.load(f).get("duration", 0)
                        self._put(self.prefix + name + ".m4a", os.path.join(self.folder, name + ".m4a"), "audio/mp4")
                        self._put(self.prefix + name + ".json", os.path.join(self.folder, name + ".json"), "application/json")
                        self.done[i] = {"title": self.titles[i], "audio": name + ".m4a", "text": name + ".json", "duration": dur}
                        break
                    except Exception as e:
                        log("live: retry upload", name, e)
                        time.sleep(5 * (attempt + 1))
            self._send_book(final=True)
            self.job["uploaded"] = len(self.done)
            eid = entry_of(self.folder)
            UPLOADS[eid] = {"status": "online", "pct": 100}
            mark_online("online_books", eid, True)
            log("live: book finished on the website", eid)
        self.pool.submit(safe, go)
        self.pool.shutdown(wait=False)  # the book shows Done now; the last uploads finish in the background


def adopt_old_chapters(top, folder, voice):
    """Before 0.5.0 chapters were saved straight in the book folder. Move those made in this voice
    into the voice folder, so a book started on an older version carries on instead of starting over."""
    try:
        for f in sorted(os.listdir(top)):
            m = re.match(r"^(ch\d{3})\.json$", f)
            if not m or os.path.exists(os.path.join(top, "book.json")):
                continue
            a, j = os.path.join(top, m.group(1) + ".m4a"), os.path.join(top, f)
            if not os.path.exists(a) or os.path.exists(os.path.join(folder, f)):
                continue
            with open(j, encoding="utf-8") as fh:
                if json.load(fh).get("voice") != voice:
                    continue
            os.replace(a, os.path.join(folder, m.group(1) + ".m4a"))
            os.replace(j, os.path.join(folder, f))
            log("kept chapter from before the update:", m.group(1))
    except OSError:
        pass


def worker(eng=None, need=None):
    eng = eng or ENGINE
    while True:
        while need and not need():
            time.sleep(2)
        job = JOBQ.get()
        if need and not need():  # the second engine went away: hand the book back
            JOBQ.put(job)
            continue
        if job.get("cancel") or job["status"] != "waiting":
            continue
        while STATE["setup"] != "ready":
            time.sleep(1)
        with LOCK:
            if job["status"] != "waiting" or job.get("_running"):
                continue  # already taken by the other engine
            job["status"], job["_running"], job["_eng"] = "recording", True, eng
        log("recording", job["title"], "on engine", 2 if eng is ENGINE2 else 1)
        try:
            record(job)
            job["status"], job["pct"] = "done", 100
            if CLOUD.signed_in() and job.get("publish", True):  # put it on the website in the background
                threading.Thread(target=upload_then, args=(job,), daemon=True).start()
        except InterruptedError:
            if job.get("_pool"):
                job["_pool"].shutdown(wait=False, cancel_futures=True)
            job["status"] = "stopped"
            if job.get("remove"):
                remove_job_files(job)
        except Exception as e:
            log("record failed:", traceback.format_exc())
            job["status"], job["error"] = "failed", str(e)[:300]
        job["_running"] = False
        if eng is ENGINE:  # the other book was paused by "one book at a time": it goes on now
            for j in STATE["jobs"]:
                if j.get("autopaused") and j["status"] == "paused":
                    j["paused"] = j["autopaused"] = False
                    break


# ---------------------------------------------------------------- the website (cloud.py)
CLOUD = cloud.Cloud(load_settings, save_settings)
UPLOADS = {}   # bookId -> {"status": uploading|online|failed, "pct", "error"}
VOICE_STATE = {}  # voice name -> uploading|online|failed


def safe(fn, *a):
    try:
        return fn(*a)
    except Exception:
        log("website task failed:", traceback.format_exc())


def mark_online(key, bid, on):
    s = load_settings()
    d = s.setdefault(key, {})
    if on:
        d[bid] = time.strftime("%Y-%m-%d %H:%M")
    else:
        d.pop(bid, None)
    save_settings(s)


def entry_of(folder):
    """'Book' (old single-voice folder) or 'Book/v/Voice'."""
    rel = os.path.relpath(folder, OUT).replace(os.sep, "/")
    return rel


def upload_folder(folder):
    eid = entry_of(folder)
    try:
        with open(os.path.join(folder, "book.json"), encoding="utf-8") as f:
            if json.load(f).get("hidden"):
                log("not uploading (marked Not a book):", eid)
                return
    except Exception:
        pass
    parts = eid.split("/")
    bid, voice = parts[0], (parts[2] if len(parts) == 3 else None)
    UPLOADS[eid] = {"status": "uploading", "pct": 0}

    def prog(i, n):
        UPLOADS[eid]["pct"] = int(i * 100 / n)
        UPLOADS[eid]["files"] = "%d of %d files" % (i, n)
    try:
        if voice:
            cover = os.path.join(OUT, bid, "cover.jpg")
            if os.path.exists(cover):
                with open(cover, "rb") as f:
                    CLOUD.put_file(bid, "cover.jpg", f.read(), "image/jpeg")
            for ext in ("epub", "pdf", "docx"):  # 0.15.4 (Su): readers can download the book itself (no audio)
                src = os.path.join(OUT, bid, "source." + ext)
                if os.path.exists(src):
                    try:
                        with open(src, "rb") as f:
                            CLOUD.put_file(bid, "source." + ext, f.read(), {"epub": "application/epub+zip", "pdf": "application/pdf"}.get(ext, "application/octet-stream"))
                    except Exception:
                        log("book file upload failed:", traceback.format_exc())
                    break
            CLOUD.upload_book(folder, bid, prog, prefix="v/%s/" % voice)
        else:
            CLOUD.upload_book(folder, bid, prog)
        UPLOADS[eid] = {"status": "online", "pct": 100}
        mark_online("online_books", eid, True)
        log("uploaded book", eid)
    except Exception as e:
        log("upload failed:", traceback.format_exc())
        UPLOADS[eid] = {"status": "failed", "error": str(e)[:300]}


def upload_then(job):
    upload_folder(job["folder"])
    if job.get("req") and UPLOADS.get(entry_of(job["folder"]), {}).get("status") == "online":
        safe(CLOUD.set_status, "bookRequests", job["req"], "done")  # the reader's request is answered
        log("request done:", job["req"])


def add_job(name, data, voice=None, req=None):
    book = books.read_book(name, data)
    job = {"id": str(int(time.time() * 1000)), "name": name, "title": book["title"], "book": book,
           "status": "waiting", "pct": 0, "chapters": len(book["chapters"]), "voice": voice or STATE["voice"], "req": req}
    keep_source(job, data)
    with LOCK:
        STATE["jobs"].append(job)
    JOBQ.put(job)
    return job


def record_request(req):
    """Download the book a reader sent with a request and put it in the recording line."""
    data = CLOUD.get_inbox(req["file"])
    voice = req.get("voice") if req.get("voice") in breeze_voices() else None
    add_job(req.get("fileName") or os.path.basename(req["file"]).split("-", 1)[-1], data, voice, req["id"])


def remove_book(eid):
    UPLOADS[eid] = {"status": "removing"}
    try:
        CLOUD.delete_book(eid)  # 'Book' removes all of it, 'Book/v/Voice' only that voice
        mark_online("online_books", eid, False)
        UPLOADS.pop(eid, None)
    except Exception as e:
        log("remove failed:", traceback.format_exc())
        UPLOADS[eid] = {"status": "failed", "error": str(e)[:300]}


def chapter_secs(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f).get("duration", 0)
    except Exception:
        return 0


def local_books():
    out = []
    online = load_settings().get("online_books", {})
    if not os.path.isdir(OUT):
        return out
    series_ids, busy = set(), set()
    for j in list(STATE["jobs"]):
        if j["status"] != "done":
            busy.add(slug(j.get("title") or ""))
    for d in os.listdir(OUT):
        for v in os.listdir(os.path.join(OUT, d, "v")) if os.path.isdir(os.path.join(OUT, d, "v")) else []:
            try:
                with open(os.path.join(OUT, d, "v", v, "book.json"), encoding="utf-8") as f:
                    sid = (json.load(f).get("series") or {}).get("id")
                if sid:
                    series_ids.add(sid)
            except Exception:
                pass
    for d in sorted(os.listdir(OUT)):
        cands = [d]
        vdir = os.path.join(OUT, d, "v")
        if os.path.isdir(vdir):
            cands += [d + "/v/" + v for v in sorted(os.listdir(vdir))]
        for eid in cands:
            bj = os.path.join(OUT, *eid.split("/"), "book.json")
            if not os.path.exists(bj) or d in busy:
                continue  # 0.9.2 (Su): the Books tab shows finished books only; the rest is on the Recording tab
            try:
                with open(bj, encoding="utf-8") as f:
                    m = json.load(f)
            except Exception:
                continue
            u = UPLOADS.get(eid, {})
            out.append({"id": eid, "title": m.get("title") or d, "voice": m.get("voice"), "series": m.get("series"), "hidden": bool(m.get("hidden")),
                        "cover": os.path.exists(os.path.join(OUT, d, "cover.jpg")),
                        "scover": int(os.path.getmtime(os.path.join(OUT, m["series"]["id"], "series-cover.jpg"))) if m.get("series") and os.path.exists(os.path.join(OUT, m["series"]["id"], "series-cover.jpg")) else 0,
                        "cv": int(os.path.getmtime(os.path.join(OUT, d, "cover.jpg"))) if os.path.exists(os.path.join(OUT, d, "cover.jpg")) else 0,
                        "chapters": [c.get("title") for c in m.get("chapters", [])],
                        "hours": round(m.get("duration", 0) / 3600, 1), "online": eid in online,
                        "up": u.get("status"), "fixed": u.get("fixed"), "pct": u.get("pct"), "files": u.get("files"), "error": u.get("error")})
    return out


def entry_folder(eid):
    parts = [os.path.basename(x) for x in (eid or "").split("/") if x not in ("", ".", "..")]
    return os.path.join(OUT, *parts) if parts else None


def sample_line(name):
    return "Hi, I'm %s, and I'm reading your book with this voice." % name.replace("_", " ")


def publish_voice(name):
    """Make the 'Hi, I'm <Name>' sample in this voice and put it (and the voice list) on the website."""
    VOICE_STATE[name] = "uploading"
    try:
        if ENGINE.kind != "breeze" or not ENGINE.url:
            raise RuntimeError("Switch to Breeze to put Breeze voices on the website")
        rate, pcm = ENGINE.say(sample_line(name), name)
        tmp = os.path.join(VOICE_DIR, "_web.wav")
        with open(tmp, "wb") as f:
            f.write(wav_bytes(rate, trim(pcm, rate)))
        m4a = os.path.join(VOICE_DIR, name + ".m4a")
        encode(ensure_ffmpeg(), tmp, m4a)
        with open(m4a, "rb") as f:
            CLOUD.put_voice(name, f.read())
        mark_online("online_voices", name, True)
        push_voice_list()
        VOICE_STATE[name] = "online"
    except Exception:
        VOICE_STATE[name] = "failed"
        raise


def push_voice_list():
    items = []
    for n in sorted(load_settings().get("online_voices", {})):
        note = ""
        try:
            with open(os.path.join(VOICE_DIR, n + ".desc"), encoding="utf-8") as f:
                note = f.read().strip()[:200]
        except OSError:
            pass
        items.append({"name": n.replace("_", " "), "file": n, "sample": n + ".m4a", "note": note})
    CLOUD.put_voice_list(items)


def unpublish_voice(name):
    CLOUD.delete_voice(name)
    mark_online("online_voices", name, False)
    push_voice_list()
    VOICE_STATE.pop(name, None)


def delete_voice_files(name):
    if name in load_settings().get("online_voices", {}):
        safe(unpublish_voice, name)
    for ext in (".wav", ".txt", ".desc", ".m4a"):
        try:
            os.remove(os.path.join(VOICE_DIR, name + ext))
        except OSError:
            pass


def rename_voice(old, new):
    """Rename a saved voice; if it was on the website, take the old one off and re-make the 'Hi, I'm <Name>' sample."""
    new = re.sub(r"[^A-Za-z0-9 _-]+", "", new).strip().replace(" ", "_")[:40]
    if not new or new == old:
        raise RuntimeError("Type a new name.")
    if os.path.exists(os.path.join(VOICE_DIR, new + ".wav")):
        raise RuntimeError("There is already a voice called " + new.replace("_", " ") + ".")
    was_online = old in load_settings().get("online_voices", {})
    for ext in (".wav", ".txt", ".desc"):
        src = os.path.join(VOICE_DIR, old + ext)
        if os.path.exists(src):
            os.replace(src, os.path.join(VOICE_DIR, new + ext))
    try:
        os.remove(os.path.join(VOICE_DIR, old + ".m4a"))
    except OSError:
        pass
    with LOCK:
        if STATE["engine"] == "breeze":
            STATE["voices"] = breeze_voices()
        if STATE["voice"] == old:
            STATE["voice"] = new
    if was_online:
        def redo():
            safe(unpublish_voice, old)
            safe(publish_voice, new)
        threading.Thread(target=redo, daemon=True).start()
    st = load_settings()
    if st.get("voice_breeze") == old:
        st["voice_breeze"] = new
        save_settings(st)
    log("voice renamed", old, "->", new)
    return new


def voices_info():
    online = load_settings().get("online_voices", {})
    out = []
    for n in breeze_voices():
        desc = ""
        try:
            with open(os.path.join(VOICE_DIR, n + ".desc"), encoding="utf-8") as f:
                desc = f.read().strip()
        except OSError:
            pass
        out.append({"name": n, "desc": desc, "online": n in online, "up": VOICE_STATE.get(n)})
    return out


def public_jobs():
    out = []
    for j in STATE["jobs"]:
        out.append({k: j.get(k) for k in ("id", "name", "title", "status", "pct", "eta", "chapter", "chapters", "error", "voice", "folder", "skipped", "note")}
                    | {"publish": j.get("publish", True), "live": j.get("live"), "uploaded": j.get("uploaded"), "uploadEta": j.get("uploadEta"),
                       "eng2": j.get("_eng") is ENGINE2})
    return out


# ---------------------------------------------------------------- the window (local web page)
HERE = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def send(self, code, body, ctype="application/json"):
        if isinstance(body, (dict, list)):
            body = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path in ("/", "/index.html"):
            with open(os.path.join(HERE, "ui.html"), "rb") as f:
                return self.send(200, f.read(), "text/html; charset=utf-8")
        if self.path.startswith("/pickaudio"):  # 0.12.2: audio chosen in a Windows dialog, used where it is (no copying)
            if not WIN:
                return self.send(400, {"error": "Open the Recorder in its own window to pick audio."})
            import webview
            folder = "folder" in self.path
            try:
                r = WIN[0].create_file_dialog(webview.FOLDER_DIALOG if folder else webview.OPEN_DIALOG, allow_multiple=not folder,
                                              file_types=() if folder else ("Audio (*.mp3;*.m4a;*.m4b;*.aac;*.wav;*.ogg;*.opus;*.flac;*.wma)", "All files (*.*)"))
            except Exception as e:
                return self.send(400, {"error": str(e)})
            paths = list(r or [])
            if folder and paths:
                top, paths = paths[0], []
                for d, _, fs in os.walk(top):
                    paths += [os.path.join(d, f) for f in fs if f.lower().rsplit(".", 1)[-1] in AUDIO_EXT]
            return self.send(200, {"paths": sorted(paths, key=natural)})
        if self.path == "/gpu":
            if time.time() - GPU_CACHE[0] < 4:
                return self.send(200, GPU_CACHE[1])
            try:
                out = subprocess.run(["nvidia-smi", "--query-gpu=name,utilization.gpu,temperature.gpu,fan.speed,memory.used,memory.total,power.draw",
                                      "--format=csv,noheader,nounits"], capture_output=True, text=True, timeout=5,
                                     creationflags=0x08000000 if os.name == "nt" else 0).stdout.strip().splitlines()[0]
                n, u, t, fan, mu, mt, pw = [x.strip() for x in out.split(",")]
                GPU_CACHE[:] = [time.time(), {"name": n, "use": u, "temp": t, "fan": fan, "mem": mu, "memTotal": mt, "power": pw}]
                return self.send(200, GPU_CACHE[1])
            except Exception as e:
                return self.send(200, {"error": str(e)[:100]})
        if self.path.startswith("/state"):
            if "ui=1" in self.path:  # only the window counts as "the window is open", not another copy checking
                LAST_POLL[0] = time.time()
                UI_SEEN[0] = True
            with LOCK:
                s = dict(STATE)
                s["jobs"] = public_jobs()
                s["signedIn"] = CLOUD.signed_in()
                s["engines"] = ENGINES_N[0]
                s["email"] = CLOUD.email()
                if (s.get("progress") or {}).get("until", 1e12) < time.time():
                    s["progress"] = STATE["progress"] = None
            return self.send(200, s)
        if self.path.startswith("/sample"):
            try:
                v = urllib.request.unquote(self.path.split("voice=")[-1])
                rate, pcm = ENGINE.say("It is a truth universally acknowledged, that a single man in possession of a good "
                                       "fortune, must be in want of a wife.", v)
                return self.send(200, wav_bytes(rate, pcm), "audio/wav")
            except Exception as e:
                return self.send(500, {"error": str(e)})
        if self.path == "/books":
            if time.time() - BOOKS_CACHE[0] < 2:
                return self.send(200, BOOKS_CACHE[1])
            if time.time() - SYNCED[0] > 60:
                SYNCED[0] = time.time()
                threading.Thread(target=safe, args=(sync_online,), daemon=True).start()
            BOOKS_CACHE[:] = [time.time(), local_books()]
            return self.send(200, BOOKS_CACHE[1])
        if self.path == "/usage":
            if time.time() - USAGE[0] > 300 or "fresh" in self.path:
                try:
                    USAGE[:] = [time.time(), CLOUD.usage() if CLOUD.signed_in() else {"error": "Sign in to see it."}]
                except Exception as e:
                    USAGE[:] = [time.time(), {"error": str(e)[:120]}]
            return self.send(200, USAGE[1])
        if self.path == "/voicelist":
            return self.send(200, voices_info())
        if self.path.startswith("/bookfile?"):
            q = urllib.parse.parse_qs(self.path.split("?", 1)[1])
            folder = entry_folder(q.get("id", [""])[0])
            f = os.path.basename(q.get("f", [""])[0])
            p = os.path.join(folder or "", f)
            if folder and f == "cover.jpg":
                for c in (p, os.path.join(OUT, os.path.basename((q.get("id", [""])[0]).split("/")[0]), "cover.jpg")):
                    if os.path.exists(c):
                        with open(c, "rb") as fh:
                            return self.send(200, fh.read(), "image/jpeg")
            if folder and f.endswith(".m4a") and os.path.exists(p):
                with open(p, "rb") as fh:
                    return self.send(200, fh.read(), "audio/mp4")
            pic = os.path.join(folder or "", "img", f)
            if folder and f.startswith("@"):
                pic = dict(cover_files(folder, True)).get(f, "")
            if folder and q.get("pic") and os.path.exists(pic):
                with open(pic, "rb") as fh:
                    return self.send(200, fh.read(), IMG_TYPES.get(f.rsplit(".", 1)[-1], "image/jpeg"))
            return self.send(404, {"error": "no file"})
        if self.path.startswith("/seriescover?"):
            sid = os.path.basename(urllib.parse.parse_qs(self.path.split("?", 1)[1]).get("sid", [""])[0])
            p = os.path.join(OUT, sid, "series-cover.jpg")
            if sid and os.path.exists(p):
                with open(p, "rb") as fh:
                    return self.send(200, fh.read(), "image/jpeg")
            return self.send(404, {"error": "no file"})
        if self.path.startswith("/bookpics?"):
            folder = entry_folder(urllib.parse.parse_qs(self.path.split("?", 1)[1]).get("id", [""])[0])
            idir = os.path.join(folder or "", "img")
            pics = [c for c in cover_files(folder) if c] if folder else []
            return self.send(200, pics + (sorted(f for f in os.listdir(idir) if f.rsplit(".", 1)[-1] in IMG_TYPES) if folder and os.path.isdir(idir) else []))
        if self.path.startswith("/voicefile"):
            n = urllib.request.unquote(self.path.split("name=")[-1])
            p = os.path.join(VOICE_DIR, os.path.basename(n) + ".wav")
            if os.path.exists(p):
                with open(p, "rb") as f:
                    return self.send(200, f.read(), "audio/wav")
            return self.send(404, {"error": "no voice"})
        if self.path in ("/readers", "/requests"):
            try:
                coll = "readers" if self.path == "/readers" else "bookRequests"
                items = CLOUD.list(coll)
                items.sort(key=lambda x: str(x.get("created") or ""), reverse=True)
                return self.send(200, items)
            except Exception as e:
                msg = str(e)
                if msg.startswith("403"):
                    msg = "Firebase said no. Paste the new rules (project files: quillsong-web/firestore-rules-ready.txt) in the Firebase console."
                return self.send(500, {"error": msg[:300]})
        if self.path == "/log":
            try:
                with open(LOG, encoding="utf-8") as f:
                    txt = f.read()[-20000:]
                ep = os.path.join(HOME, "engine-log.txt")
                if os.path.exists(ep):
                    with open(ep, encoding="utf-8", errors="replace") as f:
                        txt += "\n--- engine ---\n" + f.read()[-8000:]
            except OSError:
                txt = ""
            return self.send(200, txt.encode(), "text/plain; charset=utf-8")
        self.send(404, {"error": "not found"})

    def do_POST(self):
        BOOKS_CACHE[0] = 0
        n = int(self.headers.get("Content-Length") or 0)
        data = self.rfile.read(n)
        if self.path.startswith("/readyfile?"):  # 0.11.0: one file of a ready recording (the book, or one audio file)
            q = urllib.parse.parse_qs(self.path.split("?", 1)[1])
            jid = re.sub(r"[^0-9]", "", q.get("job", [""])[0])
            name = re.sub(r"[^A-Za-z0-9 ._()-]", "_", os.path.basename(q.get("name", ["file"])[0]))[-150:]
            if not jid:
                return self.send(400, {"error": "no job"})
            d = os.path.join(READY_DIR, jid)
            os.makedirs(d, exist_ok=True)
            with open(os.path.join(d, ("book-" if q.get("kind", [""])[0] == "book" else "a-") + name), "wb") as fh:
                fh.write(data)
            return self.send(200, {"ok": True})
        if self.path.startswith("/seriescover?"):
            q = urllib.parse.parse_qs(self.path.split("?", 1)[1])
            sid = os.path.basename(q.get("sid", [""])[0])
            if q.get("pic"):
                folder = entry_folder(q.get("id", [""])[0])
                f = q["pic"][0]
                pf = dict(cover_files(folder, True)).get(f, "") if f.startswith("@") else os.path.join(folder or "", "img", os.path.basename(f))
                if not folder or not os.path.exists(pf):
                    return self.send(400, {"error": "Picture not found."})
                with open(pf, "rb") as fh:
                    data = fh.read()
            if not sid or not data or len(data) < 200:
                return self.send(400, {"error": "No picture."})
            os.makedirs(os.path.join(OUT, sid), exist_ok=True)
            with open(os.path.join(OUT, sid, "series-cover.jpg"), "wb") as fh:
                fh.write(data)
            log("new series cover for", sid)
            if CLOUD.signed_in():
                threading.Thread(target=safe, args=(CLOUD.put_file, sid, "cover.jpg", data, "image/jpeg"), daemon=True).start()
            return self.send(200, {"ok": True})
        if self.path.startswith("/cover?"):
            q = urllib.parse.parse_qs(self.path.split("?", 1)[1])
            eid = q.get("id", [""])[0]
            folder = entry_folder(eid)
            if not folder or not os.path.isdir(folder):
                return self.send(400, {"error": "Book not found."})
            if q.get("pic"):
                pf = os.path.join(folder, "img", os.path.basename(q["pic"][0]))
                if q["pic"][0].startswith("@"):
                    pf = dict(cover_files(folder, True)).get(q["pic"][0], "")
                if not os.path.exists(pf):
                    return self.send(400, {"error": "Picture not found."})
                with open(pf, "rb") as fh:
                    data = fh.read()
            if not data or len(data) < 200:
                return self.send(400, {"error": "No picture."})
            threading.Thread(target=set_cover, args=(eid, folder, data), daemon=True).start()
            return self.send(200, {"ok": True})
        if self.path.startswith("/add"):
            name = urllib.request.unquote(self.path.split("name=")[-1])
            try:
                book = books.read_book(name, data)
            except Exception as e:
                log("read failed", name, traceback.format_exc())
                return self.send(400, {"error": str(e)})
            if not STATE["voice"]:
                return self.send(400, {"error": "Make a voice first (Make a new voice)."})
            base_id = int(time.time() * 1000)
            old_voice = resume_unsplit(book)
            for k, part in enumerate(split_parts(book)):
                job = {"id": str(base_id + k), "name": name, "title": part["title"], "book": part, "part": k if book.get("parts") else None,
                       "status": "ready", "pct": 0, "chapters": len(part["chapters"]), "voice": old_voice or STATE["voice"]}
                keep_source(job, data)
                with LOCK:
                    STATE["jobs"].append(job)
            return self.send(200, {"ok": True, "books": len(book.get("parts") or [1])})
        body = json.loads(data or b"{}")
        if self.path == "/seriesnum":
            folder = entry_folder(body.get("id"))
            if not folder or not os.path.exists(os.path.join(folder, "book.json")):
                return self.send(400, {"error": "Book not found."})
            try:
                set_series_number(body["id"], int(body.get("n") or 0))
            except Exception as e:
                log("series number failed:", traceback.format_exc())
                return self.send(400, {"error": str(e)})
            return self.send(200, {"ok": True})
        if self.path == "/readystart":
            jid = re.sub(r"[^0-9]", "", str(body.get("job", "")))
            d = os.path.join(READY_DIR, jid)
            fs = sorted(os.listdir(d)) if jid and os.path.isdir(d) else []
            bk = [f for f in fs if f.startswith("book-")]
            au = [os.path.join(d, f) for f in fs if f.startswith("a-")]
            au += [x for x in body.get("paths") or [] if isinstance(x, str) and os.path.isfile(x)]
            narrator = re.sub(r"[^A-Za-z0-9 _-]", "", body.get("narrator") or "").strip()[:40] or "Narrator"
            if not bk or not au:
                return self.send(400, {"error": "Add the book file and at least one audio file."})
            job = {"id": jid, "name": bk[0][5:], "title": bk[0][5:].rsplit(".", 1)[0], "src": os.path.join(d, bk[0]), "audio": au, "work": d,
                   "voice": narrator, "status": "waiting", "pct": 0, "chapters": None, "publish": True, "ready": True}
            with LOCK:
                STATE["jobs"].append(job)
            threading.Thread(target=ready_worker, args=(job,), daemon=True).start()
            return self.send(200, {"ok": True})
        if self.path == "/voice":
            with LOCK:
                STATE["voice"] = body["voice"]
            s = load_settings()
            s["voice_" + STATE["engine"]] = body["voice"]
            save_settings(s)
            return self.send(200, {"ok": True})
        if self.path == "/engine":
            if any(j["status"] in ("recording", "waiting") for j in STATE["jobs"]):
                return self.send(400, {"error": "Wait until the books in the list are done."})
            s = load_settings()
            s["engine"] = body["engine"]
            save_settings(s)
            set_setup("loading", "Switching voice engine…", 100)
            threading.Thread(target=setup_thread, daemon=True).start()
            return self.send(200, {"ok": True})
        if self.path == "/design":
            try:
                return self.send(200, design_voice(body["desc"]), "audio/wav")
            except Exception as e:
                log("design failed", traceback.format_exc())
                return self.send(500, {"error": str(e)[:300]})
        if self.path == "/keep":
            name = keep_voice(body.get("name") or "Narrator")
            with LOCK:
                STATE["voices"] = breeze_voices()
                STATE["voice"] = name
            s = load_settings()
            s["voice_breeze"] = name
            save_settings(s)
            return self.send(200, {"ok": True, "name": name})
        if self.path in ("/cancel", "/jobact"):
            act = body.get("action", "stop")
            for j in list(STATE["jobs"]):
                if j["id"] != body.get("id"):
                    continue
                if act == "publish":
                    j["publish"] = bool(body.get("on"))
                elif act == "uploadnow":
                    j["live"] = j["publish"] = True
                    j["note"] = "Uploading the finished chapters…"
                elif act == "live":
                    j["live"] = bool(body.get("on"))
                    if j["live"]:
                        j["publish"] = True
                elif act == "start" and j.get("ready") and j["status"] in ("stopped", "failed"):  # 0.12.4: a ready recording carries on
                    j.pop("cancel", None), j.pop("paused", None), j.pop("error", None)
                    j["status"] = "waiting"
                    threading.Thread(target=ready_worker, args=(j,), daemon=True).start()
                elif act == "start" and j["status"] in ("ready", "stopped", "failed"):
                    vs = [v for v in (body.get("voices") or []) if v in STATE["voices"]]
                    if vs:
                        j["voice"] = vs[0]
                        for v in vs[1:]:  # the same book in more voices: one more job each, in line
                            k = dict(j, id=j["id"] + "-" + v, voice=v, status="waiting", pct=0)
                            for x in ("cancel", "paused", "error", "folder", "_running", "skipped"):
                                k.pop(x, None)
                            with LOCK:
                                STATE["jobs"].append(k)
                            JOBQ.put(k)
                    j.pop("cancel", None), j.pop("paused", None), j.pop("error", None)
                    j["status"] = "waiting"
                    JOBQ.put(j)
                elif act == "voice" and j["status"] in ("ready", "stopped", "failed"):
                    j["voice"] = body.get("voice") or j["voice"]
                elif act == "pause" and j["status"] in ("recording", "waiting"):
                    j["paused"] = True
                    if j["status"] == "waiting":
                        j["status"] = "paused"
                elif act == "resume" and j["status"] == "paused":
                    j["paused"] = False
                    if not j.get("_running"):
                        j["status"] = "waiting"
                        JOBQ.put(j)
                elif act == "stop":
                    j["cancel"], j["paused"] = True, False
                    if j["status"] in ("waiting", "ready", "paused") and j.get("_running") is not True:
                        j["status"] = "stopped"
                elif act == "remove":
                    j["cancel"], j["paused"] = True, False
                    if j["status"] in ("recording", "paused") and j.get("_running"):
                        j["remove"] = True  # the recorder removes the files when it stops
                    else:
                        remove_job_files(j)
                    with LOCK:
                        STATE["jobs"].remove(j)
            return self.send(200, {"ok": True})
        if self.path == "/open":
            path = OUT
            for j in STATE["jobs"]:
                if j["id"] == body.get("id") and j.get("folder"):
                    path = j["folder"]
            os.makedirs(path, exist_ok=True)
            if os.name == "nt":
                os.startfile(path)
            return self.send(200, {"ok": True})
        if self.path == "/signin":
            try:
                CLOUD.sign_in(body.get("email", "").strip(), body.get("password", ""))
                log("signed in to the website as", CLOUD.email())
                return self.send(200, {"ok": True})
            except Exception as e:
                return self.send(400, {"error": str(e)[:300]})
        if self.path == "/resetpw":
            try:
                CLOUD.send_reset(body.get("email", ""))
                return self.send(200, {"ok": True})
            except Exception as e:
                return self.send(400, {"error": str(e)[:300]})
        if self.path == "/signout":
            CLOUD.sign_out()
            return self.send(200, {"ok": True})
        if self.path == "/book":
            bid, act = body.get("id"), body.get("action")
            folder = entry_folder(bid) or OUT
            if act == "fix" and os.path.isdir(folder):
                threading.Thread(target=fix_book, args=(bid,), daemon=True).start()
            elif act == "fixall":
                def fix_all():
                    todo = [b["id"] for b in local_books()]
                    for e in todo:  # every book shows it is in line, not only the one being fixed (0.9.9)
                        UPLOADS[e] = {"status": "fixwait"}
                    for k, e in enumerate(todo):
                        STATE["progress"] = {"text": "Fixing reading: book %d of %d" % (k + 1, len(todo)), "pct": int(k * 100 / len(todo)), "fix": e, "k": k, "n": len(todo)}
                        fix_book(e)
                    STATE["progress"] = {"text": "✓ Fixed reading in all %d books" % len(todo), "pct": 100, "until": time.time() + 20}
                threading.Thread(target=fix_all, daemon=True).start()
            elif act == "upload" and os.path.isdir(folder):
                threading.Thread(target=upload_folder, args=(folder,), daemon=True).start()
            elif act == "remove":
                threading.Thread(target=remove_book, args=(bid,), daemon=True).start()
            elif act == "delete" and folder != OUT and os.path.isdir(folder):
                shutil.rmtree(folder, ignore_errors=True)  # only this PC; the website copy stays unless taken off
                top = os.path.dirname(os.path.dirname(folder)) if "/v/" in (bid or "") else None
                if top and os.path.isdir(os.path.join(top, "v")) and not os.listdir(os.path.join(top, "v")):
                    shutil.rmtree(top, ignore_errors=True)
            elif act == "open" and os.name == "nt":
                os.startfile(folder)
            return self.send(200, {"ok": True})
        if self.path == "/voiceact":
            n, act = os.path.basename(body.get("name") or ""), body.get("action")
            if act == "publish":
                threading.Thread(target=lambda: safe(publish_voice, n), daemon=True).start()
            elif act == "unpublish":
                threading.Thread(target=lambda: safe(unpublish_voice, n), daemon=True).start()
            elif act == "rename":
                try:
                    rename_voice(n, body.get("to") or "")
                except Exception as e:
                    return self.send(400, {"error": str(e)})
            elif act == "delete":
                delete_voice_files(n)
                with LOCK:
                    STATE["voices"] = breeze_voices() if STATE["engine"] == "breeze" else STATE["voices"]
                    if STATE["voice"] == n:
                        STATE["voice"] = STATE["voices"][0] if STATE["voices"] else None
            return self.send(200, {"ok": True})
        if self.path in ("/reader", "/request"):
            coll = "readers" if self.path == "/reader" else "bookRequests"
            try:
                if body.get("status") == "delete":
                    CLOUD.delete_doc(coll, body["id"])
                else:
                    CLOUD.set_status(coll, body["id"], body["status"])
                if coll == "readers":  # 0.15.5: a removed reader (e.g. a watch) is shut out at once, not when its key runs out
                    threading.Thread(target=safe, args=(push_revoked,), daemon=True).start()
                return self.send(200, {"ok": True})
            except Exception as e:
                return self.send(400, {"error": str(e)[:300]})
        if self.path == "/recordreq":
            try:
                record_request(body)
                return self.send(200, {"ok": True})
            except Exception as e:
                log("record request failed", traceback.format_exc())
                return self.send(400, {"error": str(e)[:300]})
        if self.path == "/accept":
            s = load_settings()
            s["breeze_license"] = time.strftime("%Y-%m-%d %H:%M")
            save_settings(s)
            log("Breeze license accepted by the user")
            threading.Thread(target=setup_thread, daemon=True).start()
            return self.send(200, {"ok": True})
        if self.path == "/engines":
            st = load_settings()
            st["engines"] = 2 if int(body.get("n", 1)) == 2 else 1
            ENGINES_N[0] = st["engines"]
            save_settings(st)
            if st["engines"] == 2 and STATE.get("engine2") not in ("ready", "starting") and STATE["setup"] == "ready":
                STATE.pop("engine2Err", None)
                threading.Thread(target=start_second, daemon=True).start()
            elif st["engines"] == 1:
                STATE["engine2"] = None
                for j in STATE["jobs"]:  # Su: going back to one book at a time pauses the second book
                    if j.get("_eng") is ENGINE2 and j["status"] == "recording":
                        j["paused"], j["autopaused"] = True, True
                        j["note"] = "Paused: one book at a time. It continues when the other book is done."
                threading.Thread(target=lambda: (time.sleep(1), not any(j.get("_eng") is ENGINE2 and j["status"] in ("recording", "paused") for j in STATE["jobs"]) and ENGINE2.stop()), daemon=True).start()
            return self.send(200, {"ok": True})
        if self.path == "/focus":  # a second start brings this window to the front
            for f in ("show", "restore"):
                try:
                    getattr(WIN[0], f)() if WIN else None
                except Exception:
                    pass
            if not UI_SEEN[0]:
                open_window("http://127.0.0.1:%d/" % self.server.server_address[1])
            return self.send(200, {"ok": True})
        if self.path == "/checkupdate":
            if time.time() - LAST_UPD[0] > 60:  # at most once a minute, however often it is asked
                LAST_UPD[0] = time.time()
                check_update(once=True)
            return self.send(200, {"ok": True, "update": STATE.get("update"), "error": STATE.get("updateErr")})
        if self.path == "/update":
            if not STATE.get("update"):
                return self.send(200, {"ok": False, "error": "No update."})
            threading.Thread(target=install_update, daemon=True).start()
            return self.send(200, {"ok": True})
        if self.path == "/clearlog":
            for f in (LOG, os.path.join(HOME, "engine-log.txt")):
                try:
                    open(f, "w").close()
                except OSError:
                    pass
            return self.send(200, {"ok": True})
        if self.path == "/retry":
            threading.Thread(target=setup_thread, daemon=True).start()
            return self.send(200, {"ok": True})
        self.send(404, {"error": "not found"})


def open_window(url):
    if os.name == "nt":
        for edge in (r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
                     r"C:\Program Files\Microsoft\Edge\Application\msedge.exe"):
            if os.path.exists(edge):
                subprocess.Popen([edge, "--app=" + url, "--window-size=900,760"])
                return
    webbrowser.open(url)


def free_port():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]
    s.close()
    return p


LAST_POLL = [time.time()]
UI_SEEN = [False]
WIN = []
PORT_FILE = os.path.join(HOME, "port.txt")


def watchdog():
    """Quit when the window has been closed and nothing is recording, so the graphics card is freed."""
    while True:
        time.sleep(10)
        busy = any(j["status"] in ("waiting", "recording", "paused") for j in STATE["jobs"])
        if not busy and UI_SEEN[0] and time.time() - LAST_POLL[0] > 45:
            log("window closed, quitting")
            ENGINE.stop()
            ENGINE2.stop()
            os._exit(0)


# ---------------------------------------------------------------- self-update
RELEASES = os.environ.get("QR_RELEASES", "https://api.github.com/repos/glickshulem-stack/apps/releases?per_page=30")


def vtuple(v):
    return tuple(int(x) for x in re.findall(r"\d+", v)[:3])


RAW_VERSION = os.environ.get("QR_RAW", "https://raw.githubusercontent.com/glickshulem-stack/apps/main/recorder/recorder.py")
DL = "https://github.com/glickshulem-stack/apps/releases/download/recorder-v%s/QuillsongRecorder.exe"


def newest_from_api():
    req = urllib.request.Request(RELEASES, headers={"User-Agent": "QuillsongRecorder/" + VERSION,
                                                    "Accept": "application/vnd.github+json"})
    with urllib.request.urlopen(req, timeout=30) as r:
        rels = json.load(r)
    best = None
    for rel in rels:
        tag = rel.get("tag_name", "")
        if not tag.startswith("recorder-v") or rel.get("draft") or rel.get("prerelease"):
            continue
        asset = next((a for a in rel.get("assets", []) if a["name"] == "QuillsongRecorder.exe"), None)
        if asset and (not best or vtuple(tag) > vtuple(best[0])):
            best = (tag, asset["browser_download_url"])
    return (best[0][len("recorder-v"):], best[1]) if best else None


def newest_from_raw():
    """Backup way (GitHub's API can refuse: it allows only 60 checks an hour per home connection)."""
    req = urllib.request.Request(RAW_VERSION + "?t=%d" % time.time(), headers={"User-Agent": "QuillsongRecorder/" + VERSION})
    with urllib.request.urlopen(req, timeout=30) as r:
        m = re.search(r'^VERSION\s=\s"([0-9.]+)"', r.read(4000).decode("utf-8", "replace"), re.M)
    if not m:
        return None
    url = DL % m.group(1)
    try:  # only offer it once the program is really built and released
        urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "QuillsongRecorder", "Range": "bytes=0-0"}), timeout=30).close()
    except Exception:
        return None
    return m.group(1), url


def check_update(once=False):
    while True:
        best, errs = None, []
        for way in (newest_from_api, newest_from_raw):
            try:
                best = way()
                if best:
                    break
            except Exception as e:
                errs.append("%s: %s" % (way.__name__, e))
        if best or not errs:
            STATE["updateCheck"] = {"at": time.strftime("%H:%M"), "newest": best[0] if best else None}
            STATE.pop("updateErr", None)
            log("update check: newest", best[0] if best else None, "you have", VERSION, errs or "")
            if best and vtuple(best[0]) > vtuple(VERSION):
                STATE["update"] = {"version": best[0], "url": best[1]}
        else:
            log("update check failed:", errs)
            STATE["updateErr"] = "Could not check for updates (%s)" % "; ".join(errs)[:200]
        if once:
            return
        time.sleep(30 * 60)


def install_update():
    up = STATE.get("update") or {}
    try:
        STATE["updating"] = "Downloading the new version…"
        if ONEDIR:  # the new copy (in app-new) waits for this one to quit, then moves itself into place
            new = fetch_app(up["version"], APP_DIR)
            log("installing update", up.get("version"))
            STATE["updating"] = "Restarting…"
            save_queue()
            env = clean_env()
            env["QR_SWAP"] = "1"
            subprocess.Popen([os.path.join(new, "QuillsongRecorder.exe")], env=env, cwd=new)
            time.sleep(0.5)
            ENGINE.stop(True)  # 0.14.1: quit at once, so the new copy can replace this folder
            ENGINE2.stop(True)
            os._exit(0)
        new = os.path.join(HOME, "QuillsongRecorder-new.exe")
        download(up["url"], new, "update")
        if not getattr(sys, "frozen", False):
            STATE["updating"] = "Downloaded (not the .exe, so not installed)."
            return
        exe = sys.executable
        bat = os.path.join(HOME, "update.bat")
        with open(bat, "w") as f:
            f.write('@echo off\r\n:wait\r\ntimeout /t 2 /nobreak >nul\r\n'
                    'move /y "%s" "%s" >nul 2>&1 || goto wait\r\nstart "" "%s"\r\ndel "%%~f0"\r\n' % (new, exe, exe))
        log("installing update", up.get("version"))
        STATE["updating"] = "Restarting…"
        save_queue()  # books being recorded carry on after the restart
        subprocess.Popen(["cmd", "/c", bat], creationflags=0x08000000, env=clean_env())
        time.sleep(1.5)
        ENGINE.stop()
        ENGINE2.stop()
        os._exit(0)
    except Exception as e:
        log("update failed:", traceback.format_exc())
        STATE["updating"] = "Update failed: %s" % e


GPU_CACHE = [0, {}]
USAGE = [0, {}]
LAST_UPD = [0]
ENGINES_N = [1]
_MUTEX = []


def first_copy():
    """Only one Recorder at a time: a Windows named lock that the second copy cannot take."""
    if os.name != "nt":
        return True
    import ctypes
    h = ctypes.windll.kernel32.CreateMutexW(None, False, "QuillsongRecorderOneCopy")
    if ctypes.windll.kernel32.GetLastError() == 183:  # already exists
        return False
    _MUTEX.append(h)
    return True


def unblock_files():
    """Files unzipped from a download carry Windows' 'came from the internet' mark, and .NET then refuses to load
    the window's DLLs (Python.Runtime.dll). Remove that mark from the program's own files, like 'Unblock' does."""
    if os.name != "nt" or not ONEDIR:
        return
    n = 0
    for d, _, files in os.walk(os.path.dirname(os.path.abspath(sys.executable))):
        for f in files:
            try:
                os.remove(os.path.join(d, f) + ":Zone.Identifier")
                n += 1
            except OSError:
                pass
    if n:
        log("unblocked", n, "downloaded files")


def already_running():
    try:
        with open(PORT_FILE) as f:
            p = int(f.read().strip())
        with urllib.request.urlopen("http://127.0.0.1:%d/state" % p, timeout=2) as r:
            json.load(r)
        urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:%d/focus" % p, data=b"{}", method="POST"), timeout=5).close()
        return True
    except Exception:
        return False


def clean_env():
    """A new copy of the program must not reuse this copy's unpacked files (they vanish when it quits)."""
    env = {k: v for k, v in os.environ.items() if not k.startswith(("_MEI", "_PYI", "PYINSTALLER", "QR_HANDED", "QR_SWAP"))}
    env["PYINSTALLER_RESET_ENVIRONMENT"] = "1"
    return env


INSTALL_DIR = os.path.join(os.environ.get("LOCALAPPDATA", HOME), "QuillsongRecorder")
INSTALLED = os.path.join(INSTALL_DIR, "QuillsongRecorder.exe")  # old one-file copy (0.7.0 and before)
APP_DIR = os.path.join(INSTALL_DIR, "app")  # since 0.7.1: the program as a folder, so it starts without unpacking
APP_EXE = os.path.join(APP_DIR, "QuillsongRecorder.exe")
ONEDIR = getattr(sys, "frozen", False) and (  # the folder version unpacks nothing: its files sit beside the program
    os.path.normcase(os.path.abspath(getattr(sys, "_MEIPASS", ""))).startswith(os.path.normcase(os.path.dirname(os.path.abspath(sys.executable))))
    or os.path.normcase(os.path.abspath(sys.executable)) == os.path.normcase(APP_EXE))
DLZ = "https://github.com/glickshulem-stack/apps/releases/download/recorder-v%s/QuillsongRecorder.zip"


def fetch_app(ver, dest):
    """Download the folder version of the program and unpack it next to dest (dest + '-new'), returns that folder."""
    z = os.path.join(HOME, "app.zip")
    download(DLZ % ver, z, "Program")
    new = dest + "-new"
    here = os.path.normcase(os.path.dirname(os.path.abspath(sys.executable)))
    if here == os.path.normcase(new) or (os.path.exists(new) and not shutil.rmtree(new, ignore_errors=True) and os.path.exists(new)):
        new = dest + "-next%d" % int(time.time())  # 0.14.1: that folder is in use (running from it): unpack beside it
    with zipfile.ZipFile(z) as zz:
        zz.extractall(new)
    os.remove(z)
    if not os.path.exists(os.path.join(new, "QuillsongRecorder.exe")):
        raise RuntimeError("the program was not in the download")
    return new


def make_shortcuts(force=False):
    for link in (os.path.join(os.environ.get("APPDATA", ""), r"Microsoft\Windows\Start Menu\Programs\Quillsong Recorder.lnk"),
                 os.path.join(os.path.expanduser("~"), "Desktop", "Quillsong Recorder.lnk")):
        if force or not os.path.exists(link):
            ps = ("$s=(New-Object -ComObject WScript.Shell).CreateShortcut('%s');$s.TargetPath='%s';"
                  "$s.WorkingDirectory='%s';$s.Save()" % (link, APP_EXE, APP_DIR))
            subprocess.run(["powershell", "-NoProfile", "-Command", ps], creationflags=0x08000000, timeout=30)


def register_app():
    """Show in Windows Settings > Apps with an Uninstall button (per-user, no admin).
    Uninstall removes the program + shortcuts but keeps voices, models and books."""
    import winreg
    un = os.path.join(INSTALL_DIR, "uninstall.ps1")
    with open(un, "w") as f:
        f.write("Stop-Process -Name QuillsongRecorder -Force -ErrorAction SilentlyContinue\r\n"
                "Start-Sleep 2\r\n"
                "Remove-Item '%s' -Force -ErrorAction SilentlyContinue\r\n"
                "Remove-Item '%s' -Recurse -Force -ErrorAction SilentlyContinue\r\n"
                "Remove-Item \"$env:APPDATA\\Microsoft\\Windows\\Start Menu\\Programs\\Quillsong Recorder.lnk\" -Force -ErrorAction SilentlyContinue\r\n"
                "Remove-Item \"$env:USERPROFILE\\Desktop\\Quillsong Recorder.lnk\" -Force -ErrorAction SilentlyContinue\r\n"
                "Remove-Item 'HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\QuillsongRecorder' -Recurse -Force -ErrorAction SilentlyContinue\r\n"
                % (INSTALLED, APP_DIR))
    k = winreg.CreateKey(winreg.HKEY_CURRENT_USER, r"Software\Microsoft\Windows\CurrentVersion\Uninstall\QuillsongRecorder")
    for name, val in (("DisplayName", "Quillsong Recorder"), ("DisplayVersion", VERSION), ("Publisher", "Su"),
                      ("DisplayIcon", APP_EXE), ("InstallLocation", INSTALL_DIR),
                      ("UninstallString", 'powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "%s"' % un)):
        winreg.SetValueEx(k, name, 0, winreg.REG_SZ, val)
    for name in ("NoModify", "NoRepair"):
        winreg.SetValueEx(k, name, 0, winreg.REG_DWORD, 1)
    winreg.CloseKey(k)


def install_self():
    """Keep ONE copy in a fixed folder with Start menu + desktop shortcuts; tidy downloaded copies.
    Returns True when this copy handed over to the installed one and should quit."""
    if os.name != "nt" or not getattr(sys, "frozen", False):
        return False
    me = os.path.abspath(sys.executable)
    vf = os.path.join(INSTALL_DIR, "version.txt")
    if ONEDIR and os.environ.get("QR_SWAP"):  # finishing an update: take the place of the old folder
        try:
            tmp = APP_DIR + "-tmp"  # 0.14.1: copy first, then swap only once the old folder is fully gone
            shutil.rmtree(tmp, ignore_errors=True)
            shutil.copytree(os.path.dirname(me), tmp)
            for _ in range(90):
                shutil.rmtree(APP_DIR, ignore_errors=True)
                if not os.path.exists(APP_DIR):
                    break
                time.sleep(1)
            os.replace(tmp, APP_DIR)
            env = clean_env()
            env["QR_HANDED"] = "1"
            subprocess.Popen([APP_EXE], env=env, cwd=APP_DIR)
            return True
        except Exception:
            log("update swap failed, running from here:", traceback.format_exc())
            return False
    if ONEDIR and os.path.normcase(os.path.dirname(me)) != os.path.normcase(APP_DIR) and not os.environ.get("QR_HANDED"):
        if already_running():  # the Recorder is open already: just show it
            return True
        try:  # unzipped somewhere else (e.g. Downloads): copy the folder into place and run it from there
            here = os.path.dirname(me)
            new = APP_DIR + "-new"
            shutil.rmtree(new, ignore_errors=True)
            shutil.copytree(here, new)
            shutil.rmtree(APP_DIR, ignore_errors=True)
            os.replace(new, APP_DIR)
            log("copied folder version to", APP_DIR)
            env = clean_env()
            env["QR_HANDED"] = "1"
            subprocess.Popen([APP_EXE], env=env, cwd=APP_DIR)
            return True
        except Exception:
            log("could not copy the folder version, running from here:", traceback.format_exc())
    if ONEDIR:  # the fast folder version: tidy up and run
        try:
            with open(vf, "w") as f:
                f.write(VERSION)
            mark = os.path.join(INSTALL_DIR, "shortcuts-app.txt")
            make_shortcuts(force=not os.path.exists(mark))
            open(mark, "w").close()
            register_app()
            for old in [INSTALLED, APP_DIR + "-new", APP_DIR + "-tmp"] + [os.path.join(INSTALL_DIR, x) for x in os.listdir(INSTALL_DIR) if x.startswith("app-next")]:
                if os.path.isfile(old):
                    os.remove(old)
                elif os.path.isdir(old):
                    shutil.rmtree(old, ignore_errors=True)
        except Exception:
            log("install tidy failed:", traceback.format_exc())
        return False
    if True:  # 0.7.4: the one-file copy just runs where it is (handing over to the folder copy failed on Su's PC)
        log("running the one-file copy from", me)
        return False
    try:  # one-file copy: put the folder version in place once, then hand over to it
        os.makedirs(INSTALL_DIR, exist_ok=True)
        have = open(vf).read().strip() if os.path.exists(vf) and os.path.exists(APP_EXE) else "0"
        if vtuple(VERSION) > vtuple(have):
            new = fetch_app(VERSION, APP_DIR)
            shutil.rmtree(APP_DIR, ignore_errors=True)
            os.replace(new, APP_DIR)
            with open(vf, "w") as f:
                f.write(VERSION)
            log("installed folder version to", APP_DIR)
        if os.path.exists(APP_EXE) and os.path.normcase(me) != os.path.normcase(APP_EXE) and not os.environ.get("QR_HANDED"):
            env = clean_env()
            env["QR_HANDED"] = "1"  # never hand over twice in a row
            subprocess.Popen([APP_EXE], env=env, cwd=APP_DIR)
            return True
    except Exception:
        log("folder install failed, using the one-file copy:", traceback.format_exc())
    try:
        if os.path.normcase(me) != os.path.normcase(INSTALLED):
            os.makedirs(INSTALL_DIR, exist_ok=True)
            vf = os.path.join(INSTALL_DIR, "version.txt")
            have = open(vf).read().strip() if os.path.exists(vf) and os.path.exists(INSTALLED) else "0"
            if vtuple(VERSION) >= vtuple(have):
                shutil.copy2(me, INSTALLED)
                with open(vf, "w") as f:
                    f.write(VERSION)
                log("installed to", INSTALLED)
        for link in (os.path.join(os.environ.get("APPDATA", ""), r"Microsoft\Windows\Start Menu\Programs\Quillsong Recorder.lnk"),
                     os.path.join(os.path.expanduser("~"), "Desktop", "Quillsong Recorder.lnk")):
            if not os.path.exists(link):
                ps = ("$s=(New-Object -ComObject WScript.Shell).CreateShortcut('%s');$s.TargetPath='%s';"
                      "$s.WorkingDirectory='%s';$s.Save()" % (link, INSTALLED, INSTALL_DIR))
                subprocess.run(["powershell", "-NoProfile", "-Command", ps], creationflags=0x08000000, timeout=30)
        if os.path.normcase(me) != os.path.normcase(INSTALLED):
            subprocess.Popen([INSTALLED], env=clean_env(), cwd=INSTALL_DIR)
            return True
        with open(os.path.join(INSTALL_DIR, "version.txt"), "w") as f:
            f.write(VERSION)
        register_app()
        # running from the installed copy: remove downloaded copies like QuillsongRecorder (2).exe
        dl = os.path.join(os.path.expanduser("~"), "Downloads")
        for f in os.listdir(dl) if os.path.isdir(dl) else []:
            if re.match(r"^QuillsongRecorder( ?\(\d+\))?\.exe$", f, re.I):
                try:
                    os.remove(os.path.join(dl, f))
                    log("removed old copy", f)
                except OSError:
                    pass
    except Exception:
        log("install failed:", traceback.format_exc())
    return False


def main():
    log("start", VERSION, sys.executable, "folder" if ONEDIR else "one-file")
    if not os.environ.get("QR_PORT") and install_self():
        return
    if not os.environ.get("QR_PORT") and already_running():
        return
    if not os.environ.get("QR_PORT") and not first_copy():
        log("another Recorder is already starting; waiting for its window")
        for _ in range(20):  # the other copy is still starting: show its window once it is up
            time.sleep(1)
            if already_running():
                break
        return
    st = load_settings()
    if not st.get("engines_one_v064"):  # two engines on one graphics card proved no faster: back to one, once
        st["engines"], st["engines_one_v064"] = 1, True
        save_settings(st)
    ENGINES_N[0] = int(st.get("engines", 1))
    log("Quillsong Recorder", VERSION, "starting")
    port = int(os.environ.get("QR_PORT") or free_port())
    with open(PORT_FILE, "w") as f:
        f.write(str(port))
    threading.Thread(target=watchdog, daemon=True).start()
    srv = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    threading.Thread(target=setup_thread, daemon=True).start()
    def queue_then_saver():  # reading big books can take a while: never hold up the window for it
        load_ready()  # 0.12.4: ready recordings carry on after a restart; 0.13.3: first, so they start at once
        load_queue()
        try:
            repair_series()
        except Exception:
            log("repair failed:", traceback.format_exc())
        try:
            unpublish_unfinished()
        except Exception:
            log("unpublish failed:", traceback.format_exc())
        threading.Thread(target=queue_saver, daemon=True).start()
    threading.Thread(target=queue_then_saver, daemon=True).start()
    threading.Thread(target=worker, daemon=True).start()
    threading.Thread(target=worker, args=(ENGINE2, lambda: STATE.get("engine2") == "ready" and ENGINE2.url), daemon=True).start()
    threading.Thread(target=check_update, daemon=True).start()
    url = "http://127.0.0.1:%d/" % port
    log("window at", url)
    if os.environ.get("QR_NO_WINDOW"):
        try:
            srv.serve_forever()
        finally:
            ENGINE.stop()
            ENGINE2.stop()
        return
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    try:
        unblock_files()
        os.environ["PYTHONNET_RUNTIME"] = "netfx"  # the .NET that comes with Windows
        import webview  # its own window (Edge WebView2 inside), so it has its own taskbar icon
        if os.name == "nt":
            import ctypes
            ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID("Su.QuillsongRecorder")
        LAST_POLL[0] = time.time() + 10 ** 9  # the window closing ends the program, not the watchdog
        win = webview.create_window("Quillsong Recorder", url, width=940, height=860, min_size=(620, 500),
                                    background_color="#0f1626")

        def on_closing():
            busy = [j for j in STATE["jobs"] if j["status"] in ("waiting", "recording", "paused")]
            if not busy:
                return True
            ok = win.create_confirmation_dialog(
                "A book is still recording",
                "\"%s\" is not finished.\n\nClose anyway? It pauses now and carries on by itself "
                "when you open the Recorder again." % busy[0]["title"])
            if ok:
                save_queue()
            return bool(ok)  # False keeps the window open

        win.events.closing += on_closing
        WIN.append(win)

        def make_sure_visible():  # Su saw no window at all (0.7.0): show it, and fall back to an Edge window if it never loads
            time.sleep(3)
            for f in ("show", "restore"):
                try:
                    getattr(win, f)()
                except Exception:
                    pass
            time.sleep(90)
            if not UI_SEEN[0]:
                log("the window never loaded the page; opening it in Edge instead")
                open_window(url)
        threading.Thread(target=make_sure_visible, daemon=True).start()
        webview.start()
        log("window closed")
        threading.Timer(3, lambda: os._exit(0)).start()  # 0.12.3: never left running after the window is closed
        ENGINE.stop(True)
        ENGINE2.stop(True)
        os._exit(0)
    except Exception:
        log("own window failed, using Edge:", traceback.format_exc())
        open_window(url)
        while True:
            time.sleep(3600)
    ENGINE.stop()
    ENGINE2.stop()
    os._exit(0)


if __name__ == "__main__":
    try:
        main()
    except Exception:
        log("CRASH:", traceback.format_exc())
        raise
