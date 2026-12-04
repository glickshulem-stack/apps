"""Quillsong Recorder: turns a book into recorded audio + word timings, on Su's own PC.

Opens a small navy & gold window (a local page shown in Edge app mode).
The voice runs in CrispASR (a ready-made program for Windows + NVIDIA) with Mistral's Voxtral voice.
"""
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
import urllib.request
import wave
import webbrowser
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import books

VERSION = "0.3.2"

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
    print(line, flush=True)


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
                    set_setup("download", "%s: %.1f of %.1f GB" % (label, done / 1e9, total / 1e9), int(done * 100 / total))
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


class Engine:
    def __init__(self):
        self.proc = None
        self.kind = None
        self.url = os.environ.get("QR_ENGINE_URL")  # tests point this at a pretend engine

    def start(self, exe, kind, model=None, accept=False):
        self.kind = kind
        if os.environ.get("QR_ENGINE_URL"):
            return
        self.stop()
        os.makedirs(VOICE_DIR, exist_ok=True)
        logf = open(os.path.join(HOME, "engine-log.txt"), "w", encoding="utf-8", errors="replace")
        backend = {"breeze": "bt2-tts", "voxtral": "voxtral-tts"}[kind]
        cmd = [exe, "--server", "--backend", backend, "-m", model or "auto:q8_0", "--cache-dir", MODEL_DIR,
               "--host", "127.0.0.1", "--port", str(ENGINE_PORT), "--tts-max-input-chars", "0",
               "--voice-dir", VOICE_DIR, "--no-spoken-disclaimer", "--accept-marking-responsibility"]
        if accept:
            cmd += ["--accept-license", "other"]  # Su pressed "I accept" in the window
        log("engine start:", " ".join(cmd))
        flags = 0x08000000 if os.name == "nt" else 0  # no black console window
        self.proc = subprocess.Popen(cmd, cwd=os.path.dirname(exe), stdout=logf, stderr=subprocess.STDOUT, creationflags=flags)
        url = "http://127.0.0.1:%d" % ENGINE_PORT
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

    def stop(self):
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()
            try:
                self.proc.wait(20)
            except Exception:
                self.proc.kill()
        self.proc = None
        if not os.environ.get("QR_ENGINE_URL"):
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


def say_robust(text, voice):
    """Voices sometimes give empty audio for a sentence. Try a few harmless rewordings, then give up (None)."""
    tries = [text, text.rstrip(".!?\"'\u201d ") + "...", "And " + text[0].lower() + text[1:] if text else text,
             '"' + text + '"', text.replace(",", "")]
    last = None
    for t in tries:
        try:
            r, pcm = ENGINE.say(t, voice)
            if len(pcm) > r * 2 * 0.15:  # at least 0.15 s of sound
                if t != text:
                    log("said with rewording:", repr(t))
                return r, pcm
        except RuntimeError as e:
            last = e
            if "synthesis_failed" not in str(e) and "empty audio" not in str(e):
                raise
    log("voice failed on:", repr(text), last)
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
    return wav_bytes(rate, pcm)


def keep_voice(name):
    name = re.sub(r"[^A-Za-z0-9 _-]+", "", name).strip().replace(" ", "_")[:40] or "Narrator"
    for ext in (".wav", ".txt"):
        shutil.copyfile(os.path.join(VOICE_DIR, "_new" + ext), os.path.join(VOICE_DIR, name + ext))
    return name


SETUP_LOCK = threading.Lock()
LICENSE_TEXT = ("Breeze TTS 2 is free for non-commercial use only (BreezeBlue Research and Non-Commercial License v1.1). "
                "Recording your own books for yourself and for people you share them with privately, without "
                "charging, is non-commercial. Selling the audio or offering it as a paid service is not allowed.")


def setup_thread():
    with SETUP_LOCK:  # one start at a time, even if the engine buttons are tapped quickly
        _setup()


def _setup():
    try:
        s = load_settings()
        kind = s.get("engine", "breeze")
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
    book = job["book"]
    voice = job["voice"]
    folder = os.path.join(OUT, slug(book["title"]))
    os.makedirs(folder, exist_ok=True)
    job["folder"] = folder
    ffmpeg = ensure_ffmpeg()
    if book.get("cover"):
        with open(os.path.join(folder, "cover.jpg"), "wb") as f:
            f.write(book["cover"])
    chapters = []
    for ci, ch in enumerate(book["chapters"]):
        chapters.append({"title": ch["title"], "paras": [books.sentences(p) for p in ch["paras"]]})
    total = sum(len(s) for c in chapters for p in c["paras"] for s in p) or 1
    done = 0
    t_start = time.time()
    meta = {"format": 1, "title": book["title"], "author": book["author"], "voice": voice, "engine": ENGINE.kind,
            "recorder": VERSION, "cover": "cover.jpg" if book.get("cover") else None, "chapters": []}
    for ci, ch in enumerate(chapters):
        if job.get("cancel"):
            raise InterruptedError()
        name = "ch%03d" % (ci + 1)
        m4a = os.path.join(folder, name + ".m4a")
        cj = os.path.join(folder, name + ".json")
        chars = sum(len(s) for p in ch["paras"] for s in p)
        if os.path.exists(m4a) and os.path.exists(cj):  # already recorded earlier: resume
            with open(cj, encoding="utf-8") as f:
                info = json.load(f)
            if info.get("voice") == voice and info.get("engine", "voxtral") == ENGINE.kind:
                meta["chapters"].append({"title": ch["title"], "audio": name + ".m4a", "text": name + ".json",
                                         "duration": info["duration"]})
                done += chars
                continue
        job["chapter"] = "%d of %d" % (ci + 1, len(chapters))
        rate, pcm, t = None, bytearray(), 0.0
        paras_out = []

        def silence(sec):
            nonlocal t
            n = int(sec * rate)
            pcm.extend(b"\0\0" * n)
            t += n / rate

        for pi, para in enumerate(ch["paras"]):
            sents = []
            for si, s in enumerate(para):
                if job.get("cancel"):
                    raise InterruptedError()
                r, clip = say_robust(books.speakable(s), voice)
                if clip is None:  # the voice could not say it at all: a short pause instead of stopping the book
                    log("SKIPPED sentence (voice gave no audio):", s)
                    job.setdefault("skipped", []).append({"chapter": ch["title"], "text": s})
                    r, clip = (rate or 24000), b"\0\0" * int(0.3 * (rate or 24000))
                if rate is None:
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
                job["eta"] = int(el / max(done, 1) * (total - done))
            paras_out.append(sents)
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
    meta["duration"] = round(sum(c["duration"] for c in meta["chapters"]), 2)
    with open(os.path.join(folder, "book.json"), "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False, indent=1)


def worker():
    while True:
        job = JOBQ.get()
        if job.get("cancel"):
            job["status"] = "cancelled"
            continue
        while STATE["setup"] != "ready":
            time.sleep(1)
        job["status"] = "recording"
        try:
            record(job)
            job["status"], job["pct"] = "done", 100
        except InterruptedError:
            job["status"] = "cancelled"
        except Exception as e:
            log("record failed:", traceback.format_exc())
            job["status"], job["error"] = "failed", str(e)[:300]


def public_jobs():
    out = []
    for j in STATE["jobs"]:
        out.append({k: j.get(k) for k in ("id", "name", "title", "status", "pct", "eta", "chapter", "chapters", "error", "voice", "folder", "skipped")})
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
        if self.path == "/state":
            LAST_POLL[0] = time.time()
            with LOCK:
                s = dict(STATE)
                s["jobs"] = public_jobs()
                s["ideas"] = VOICE_IDEAS
            return self.send(200, s)
        if self.path.startswith("/sample"):
            try:
                v = urllib.request.unquote(self.path.split("voice=")[-1])
                rate, pcm = ENGINE.say("It is a truth universally acknowledged, that a single man in possession of a good "
                                       "fortune, must be in want of a wife.", v)
                return self.send(200, wav_bytes(rate, pcm), "audio/wav")
            except Exception as e:
                return self.send(500, {"error": str(e)})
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
        n = int(self.headers.get("Content-Length") or 0)
        data = self.rfile.read(n)
        if self.path.startswith("/add"):
            name = urllib.request.unquote(self.path.split("name=")[-1])
            try:
                book = books.read_book(name, data)
            except Exception as e:
                log("read failed", name, traceback.format_exc())
                return self.send(400, {"error": str(e)})
            if not STATE["voice"]:
                return self.send(400, {"error": "Make a voice first (Make a new voice)."})
            job = {"id": str(int(time.time() * 1000)), "name": name, "title": book["title"], "book": book,
                   "status": "waiting", "pct": 0, "chapters": len(book["chapters"]), "voice": STATE["voice"]}
            with LOCK:
                STATE["jobs"].append(job)
            JOBQ.put(job)
            return self.send(200, {"ok": True})
        body = json.loads(data or b"{}")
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
        if self.path == "/cancel":
            for j in STATE["jobs"]:
                if j["id"] == body.get("id"):
                    j["cancel"] = True
                    if j["status"] == "waiting":
                        j["status"] = "cancelled"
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
        if self.path == "/accept":
            s = load_settings()
            s["breeze_license"] = time.strftime("%Y-%m-%d %H:%M")
            save_settings(s)
            log("Breeze license accepted by the user")
            threading.Thread(target=setup_thread, daemon=True).start()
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
PORT_FILE = os.path.join(HOME, "port.txt")


def watchdog():
    """Quit when the window has been closed and nothing is recording, so the graphics card is freed."""
    while True:
        time.sleep(10)
        busy = any(j["status"] in ("waiting", "recording") for j in STATE["jobs"])
        if not busy and time.time() - LAST_POLL[0] > 45:
            log("window closed, quitting")
            ENGINE.stop()
            os._exit(0)


def already_running():
    try:
        with open(PORT_FILE) as f:
            p = int(f.read().strip())
        with urllib.request.urlopen("http://127.0.0.1:%d/state" % p, timeout=2) as r:
            json.load(r)
        open_window("http://127.0.0.1:%d/" % p)
        return True
    except Exception:
        return False


def main():
    if not os.environ.get("QR_PORT") and already_running():
        return
    log("Quillsong Recorder", VERSION, "starting")
    port = int(os.environ.get("QR_PORT") or free_port())
    with open(PORT_FILE, "w") as f:
        f.write(str(port))
    threading.Thread(target=watchdog, daemon=True).start()
    srv = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    threading.Thread(target=setup_thread, daemon=True).start()
    threading.Thread(target=worker, daemon=True).start()
    url = "http://127.0.0.1:%d/" % port
    log("window at", url)
    if os.environ.get("QR_NO_WINDOW"):
        try:
            srv.serve_forever()
        finally:
            ENGINE.stop()
        return
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    try:
        import webview  # its own window (Edge WebView2 inside), so it has its own taskbar icon
        if os.name == "nt":
            import ctypes
            ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID("Su.QuillsongRecorder")
        LAST_POLL[0] = time.time() + 10 ** 9  # the window closing ends the program, not the watchdog
        webview.create_window("Quillsong Recorder", url, width=940, height=860, min_size=(620, 500),
                              background_color="#0f1626")
        webview.start()
        log("window closed")
    except Exception:
        log("own window failed, using Edge:", traceback.format_exc())
        open_window(url)
        while True:
            time.sleep(3600)
    ENGINE.stop()
    os._exit(0)


if __name__ == "__main__":
    main()
