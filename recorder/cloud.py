"""The website side of the Recorder: Su's sign-in, uploads to the reading website, readers and book requests.

Sign-in is Su's App Vault Studio email + password (Firebase project app-vault-962b9). Only the refresh token is kept.
"""
import json
import os
import time
import urllib.parse
import urllib.request

SITE = os.environ.get("QR_SITE", "https://read.quillsong-books.workers.dev")
FB = os.environ.get("QR_FB")  # tests: one pretend server for Firebase sign-in + Firestore
API_KEY = "AIzaSyC9HRHjPw7WebTY-6OaRipAcC5rtNMH8dA"  # public web key of app-vault-962b9 (same as App Vault page)
FS = (FB or "https://firestore.googleapis.com") + "/v1/projects/app-vault-962b9/databases/(default)/documents/"
IDT = (FB or "https://identitytoolkit.googleapis.com") + "/v1/accounts:signInWithPassword?key="
STK = (FB or "https://securetoken.googleapis.com") + "/v1/token?key="
NAME_OK = __import__("re").compile(r"^[A-Za-z0-9][A-Za-z0-9 _.,'()&!-]{0,99}$")


class CloudError(Exception):
    pass


def _req(method, url, body=None, headers=None, timeout=120):
    h = {"User-Agent": "QuillsongRecorder"}
    h.update(headers or {})
    if isinstance(body, (dict, list)):
        body = json.dumps(body).encode()
        h.setdefault("Content-Type", "application/json")
    r = urllib.request.Request(url, data=body, method=method, headers=h)
    try:
        with urllib.request.urlopen(r, timeout=timeout) as resp:
            data = resp.read()
            return json.loads(data) if data[:1] in (b"{", b"[") else data
    except urllib.error.HTTPError as e:
        msg = e.read().decode("utf-8", "replace")[:400]
        raise CloudError("%s %s" % (e.code, msg))


def sign_in_error(msg):
    """Turn Firebase's code into plain words (and keep the code, so problems can be traced)."""
    codes = [
        ("INVALID_LOGIN_CREDENTIALS", "Firebase says this email and password don't match. If you reset the password, open the reset email and set the new one there first."),
        ("INVALID_PASSWORD", "Wrong password for this email."),
        ("EMAIL_NOT_FOUND", "No account with this email."),
        ("INVALID_EMAIL", "That email address isn't written right."),
        ("USER_DISABLED", "This account is turned off in Firebase."),
        ("TOO_MANY_ATTEMPTS", "Too many tries. Firebase locked sign-in for a while; wait 15 minutes, or reset the password."),
        ("OPERATION_NOT_ALLOWED", "Email + password sign-in is turned off in Firebase."),
        ("PASSWORD_LOGIN_DISABLED", "Email + password sign-in is turned off in Firebase."),
    ]
    for code, words in codes:
        if code in msg:
            return words + " (" + code + ")"
    return "Sign-in failed: " + msg[:200]


class Cloud:
    def __init__(self, settings_get, settings_put):
        self.get_s, self.put_s = settings_get, settings_put
        self.token, self.expires = None, 0

    # ---------------------------------------------------------------- sign-in
    def signed_in(self):
        return bool(self.get_s().get("cloud_refresh"))

    def email(self):
        return self.get_s().get("cloud_email")

    def sign_in(self, email, password):
        email, password = email.strip(), password.strip()
        try:
            r = _req("POST", IDT + API_KEY,
                     {"email": email, "password": password, "returnSecureToken": True})
        except CloudError as e:
            raise CloudError(sign_in_error(str(e)))
        self.token, self.expires = r["idToken"], time.time() + int(r.get("expiresIn", 3600)) - 120
        s = self.get_s()
        s["cloud_refresh"], s["cloud_email"] = r["refreshToken"], email
        self.put_s(s)
        # Stay signed in even if the readers list is refused (rules not pasted yet); the Readers tab says why.

    def send_reset(self, email):
        try:
            _req("POST", (FB or "https://identitytoolkit.googleapis.com") + "/v1/accounts:sendOobCode?key=" + API_KEY,
                 {"requestType": "PASSWORD_RESET", "email": email.strip()})
        except CloudError as e:
            raise CloudError(sign_in_error(str(e)))

    def sign_out(self):
        s = self.get_s()
        s.pop("cloud_refresh", None)
        s.pop("cloud_email", None)
        self.put_s(s)
        self.token = None

    def bearer(self):
        if not self.token or time.time() > self.expires:
            rt = self.get_s().get("cloud_refresh")
            if not rt:
                raise CloudError("Not signed in")
            body = urllib.parse.urlencode({"grant_type": "refresh_token", "refresh_token": rt}).encode()
            r = _req("POST", STK + API_KEY, body,
                     {"Content-Type": "application/x-www-form-urlencoded"})
            self.token, self.expires = r["id_token"], time.time() + int(r.get("expires_in", 3600)) - 120
        return {"Authorization": "Bearer " + self.token}

    # ---------------------------------------------------------------- website files
    def put_file(self, book_id, name, data, ctype):
        url = SITE + "/api/upload/" + urllib.parse.quote(book_id, safe="") + "/" + "/".join(urllib.parse.quote(x, safe="") for x in name.split("/"))
        for attempt in range(4):
            try:
                h = self.bearer()
                h["Content-Type"] = ctype
                return _req("PUT", url, data, h, timeout=600)
            except (CloudError, OSError) as e:
                if attempt == 3 or (isinstance(e, CloudError) and str(e)[:3] in ("400", "401", "403")):
                    raise
                time.sleep(3 * (attempt + 1))

    def upload_book(self, folder, book_id, progress=None, prefix=""):
        if not NAME_OK.match(book_id):
            raise CloudError("Book name has characters the website can't use: " + book_id)
        idir = os.path.join(folder, "img")
        files = ["img/" + f for f in sorted(os.listdir(idir))] if os.path.isdir(idir) else []  # pictures first
        files += sorted(f for f in os.listdir(folder) if f.endswith((".m4a", ".json", ".jpg")) and f != "book.json")
        files.append("book.json")  # last: it adds the book to the library list
        for i, f in enumerate(files):
            with open(os.path.join(folder, f), "rb") as fh:
                data = fh.read()
            ctype = {"m4a": "audio/mp4", "json": "application/json", "jpg": "image/jpeg", "png": "image/png",
                     "gif": "image/gif", "webp": "image/webp"}[f.rsplit(".", 1)[1]]
            try:
                self.put_file(book_id, prefix + f, data, ctype)
            except CloudError:
                if not f.startswith("img/"):
                    raise  # a picture the website can't take yet must not stop the book
            if progress:
                progress(i + 1, len(files))

    def usage(self):
        return _req("GET", SITE + "/api/usage", None, self.bearer(), timeout=60)

    def delete_book(self, book_id):
        _req("DELETE", SITE + "/api/book/" + "/".join(urllib.parse.quote(x, safe="") for x in book_id.split("/")), None, self.bearer())

    def put_voice(self, name, m4a_bytes):
        self.put_file("_voices", name + ".m4a", m4a_bytes, "audio/mp4")

    def put_voice_list(self, items):
        self.put_file("_voices", "voices.json", json.dumps(items).encode(), "application/json")

    def delete_voice(self, name):
        _req("DELETE", SITE + "/api/voice/" + urllib.parse.quote(name + ".m4a", safe=""), None, self.bearer())

    def get_inbox(self, path):
        """A book file a reader attached to a request (path like _inbox/<uid>/<time>-<name>)."""
        parts = path.split("/", 1)[1] if path.startswith("_inbox/") else path
        url = SITE + "/api/inbox/" + "/".join(urllib.parse.quote(x, safe="") for x in parts.split("/"))
        data = _req("GET", url, None, self.bearer(), timeout=600)
        return data if isinstance(data, bytes) else json.dumps(data).encode()

    # ---------------------------------------------------------------- readers + requests (Firestore REST)
    def list(self, coll, page=300):
        r = _req("GET", FS + coll + "?pageSize=%d" % page, None, self.bearer())
        out = []
        for d in r.get("documents", []) if isinstance(r, dict) else []:
            item = {"id": d["name"].rsplit("/", 1)[1]}
            for k, v in d.get("fields", {}).items():
                item[k] = next(iter(v.values())) if v else None
            out.append(item)
        return out

    def set_status(self, coll, doc_id, status):
        url = FS + coll + "/" + urllib.parse.quote(doc_id) + "?updateMask.fieldPaths=status"
        _req("PATCH", url, {"fields": {"status": {"stringValue": status}}}, self.bearer())

    def delete_doc(self, coll, doc_id):
        _req("DELETE", FS + coll + "/" + urllib.parse.quote(doc_id), None, self.bearer())
