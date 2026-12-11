#!/usr/bin/env python3
import base64, hashlib, hmac, json, os, re, secrets, signal, sqlite3, sys, threading, time
import urllib.error, urllib.parse, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

APP_PACKAGE = "org.ny.focuslock"
GOOGLE_CLIENT_ID = os.environ.get(
    "GOOGLE_CLIENT_ID",
    "1087261919489-saurq05sk5c76s5rja82q7jb7cjjdi46.apps.googleusercontent.com",
).strip()
PUBLIC_HOST = os.environ.get("PUBLIC_HOST", "78.154.103.14:17394").strip()
PORT = int(os.environ.get("PORT") or os.environ.get("SERVER_PORT") or os.environ.get("APP_PORT") or "17394")
BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.environ.get("DB_PATH", os.path.join(BASE_DIR, "nyfocuslock.db"))

SESSION_TTL, PENDING_TTL, NONCE_TTL = 30 * 24 * 3600, 15 * 60, 15 * 60
MAX_BODY, MAX_AVATAR = 512 * 1024, 300 * 1024
USERNAME_RE = re.compile(r"^[a-zA-Z0-9_]{3,24}$")
EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
TOKEN_RE = re.compile(r"^[A-Za-z0-9_-]{20,256}$")
DB_LOCK = threading.Lock()


def now_ts() -> int:
    return int(time.time())


def sha256_hex(v: str) -> str:
    return hashlib.sha256(v.encode("utf-8")).hexdigest()


def hash_pw(pw: str) -> str:
    salt = secrets.token_hex(16)
    dk = hashlib.pbkdf2_hmac("sha256", pw.encode("utf-8"), salt.encode("utf-8"), 120_000)
    return f"pbkdf2_sha256$120000${salt}${dk.hex()}"


def get_conn() -> sqlite3.Connection:
    c = sqlite3.connect(DB_PATH, timeout=15, check_same_thread=False)
    c.row_factory = sqlite3.Row
    c.execute("PRAGMA journal_mode=WAL")
    c.execute("PRAGMA foreign_keys=ON")
    return c


def ensure_col(conn: sqlite3.Connection, table: str, col: str, ddl: str) -> None:
    if col not in {r["name"] for r in conn.execute(f"PRAGMA table_info({table})").fetchall()}:
        conn.execute(f"ALTER TABLE {table} ADD COLUMN {col} {ddl}")


def init_db() -> None:
    with DB_LOCK:
        c = get_conn()
        try:
            c.executescript(
                """
                CREATE TABLE IF NOT EXISTS users (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    email TEXT UNIQUE,
                    google_sub TEXT UNIQUE,
                    username TEXT NOT NULL UNIQUE,
                    number TEXT NOT NULL DEFAULT '',
                    password_hash TEXT NOT NULL,
                    avatar_b64 TEXT NOT NULL DEFAULT '',
                    avatar_updated_at INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS sessions (
                    token_hash TEXT PRIMARY KEY,
                    session_id TEXT NOT NULL DEFAULT '',
                    user_id INTEGER NOT NULL,
                    device_name TEXT NOT NULL DEFAULT 'Android Device',
                    os_version TEXT NOT NULL DEFAULT '',
                    app_version TEXT NOT NULL DEFAULT '1.0',
                    ip_addr TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    last_seen_at INTEGER NOT NULL DEFAULT 0,
                    expires_at INTEGER NOT NULL,
                    FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
                );
                CREATE TABLE IF NOT EXISTS pending_google (
                    token_hash TEXT PRIMARY KEY,
                    email TEXT NOT NULL,
                    google_sub TEXT NOT NULL,
                    suggested_username TEXT NOT NULL DEFAULT '',
                    device_name TEXT NOT NULL DEFAULT 'Android Device',
                    os_version TEXT NOT NULL DEFAULT '',
                    app_version TEXT NOT NULL DEFAULT '1.0',
                    created_at INTEGER NOT NULL,
                    expires_at INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS used_nonces (
                    nonce_hash TEXT PRIMARY KEY,
                    expires_at INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS app_releases (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    package_name TEXT NOT NULL,
                    version_code INTEGER NOT NULL,
                    version_name TEXT NOT NULL,
                    min_supported_code INTEGER NOT NULL DEFAULT 1,
                    download_url TEXT NOT NULL DEFAULT '',
                    changelog_en TEXT NOT NULL DEFAULT '',
                    changelog_fa TEXT NOT NULL DEFAULT '',
                    sha256 TEXT NOT NULL DEFAULT '',
                    force_update INTEGER NOT NULL DEFAULT 0,
                    released_at INTEGER NOT NULL
                );
                """
            )
            ensure_col(c, "users", "avatar_b64", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "users", "avatar_updated_at", "INTEGER NOT NULL DEFAULT 0")
            ensure_col(c, "sessions", "session_id", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "sessions", "device_name", "TEXT NOT NULL DEFAULT 'Android Device'")
            ensure_col(c, "sessions", "os_version", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "sessions", "app_version", "TEXT NOT NULL DEFAULT '1.0'")
            ensure_col(c, "sessions", "ip_addr", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "sessions", "last_seen_at", "INTEGER NOT NULL DEFAULT 0")
            ensure_col(c, "pending_google", "device_name", "TEXT NOT NULL DEFAULT 'Android Device'")
            ensure_col(c, "pending_google", "os_version", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "pending_google", "app_version", "TEXT NOT NULL DEFAULT '1.0'")
            for r in c.execute("SELECT token_hash FROM sessions WHERE session_id='' OR session_id IS NULL").fetchall():
                c.execute(
                    "UPDATE sessions SET session_id=?, last_seen_at=CASE WHEN last_seen_at=0 THEN created_at ELSE last_seen_at END WHERE token_hash=?",
                    (secrets.token_hex(8), r["token_hash"]),
                )
            if not c.execute("SELECT 1 FROM app_releases WHERE package_name=? LIMIT 1", (APP_PACKAGE,)).fetchone():
                c.execute(
                    "INSERT INTO app_releases (package_name, version_code, version_name, min_supported_code, download_url, changelog_en, changelog_fa, sha256, force_update, released_at) VALUES (?, 1, '1.0', 1, '', 'Initial release.', 'نسخه اولیه.', '', 0, ?)",
                    (APP_PACKAGE, now_ts()),
                )
            c.commit()
        finally:
            c.close()


def cleanup_expired(conn: sqlite3.Connection, ts: int) -> None:
    conn.execute("DELETE FROM sessions WHERE expires_at<=?", (ts,))
    conn.execute("DELETE FROM pending_google WHERE expires_at<=?", (ts,))
    conn.execute("DELETE FROM used_nonces WHERE expires_at<=?", (ts,))


def clean_str(val: object, limit: int = 80, fallback: str = "") -> str:
    s = re.sub(r"[\x00-\x1f\x7f]", "", str(val or "").strip())
    return s[:limit] if s else fallback


def check_avatar(b64_in: str) -> str | None:
    s = re.sub(r"\s+", "", str(b64_in or ""))
    if s.startswith("data:"):
        i = s.find(",")
        if i == -1:
            return None
        s = s[i + 1 :]
    if not s:
        return ""
    try:
        raw = base64.b64decode(s, validate=True)
    except Exception:
        return None
    if not (0 < len(raw) <= MAX_AVATAR):
        return None
    if not (raw.startswith(b"\xff\xd8\xff") or raw.startswith(b"\x89PNG\r\n\x1a\n")):
        return None
    return base64.b64encode(raw).decode("ascii")


def unique_username(conn: sqlite3.Connection, seed: str) -> str:
    base = re.sub(r"[^a-zA-Z0-9_]", "_", seed.split("@", 1)[0]).strip("_")[:20]
    if len(base) < 3:
        base = f"user_{secrets.token_hex(3)}"
    if not conn.execute("SELECT 1 FROM users WHERE lower(username)=lower(?)", (base,)).fetchone():
        return base
    for _ in range(10):
        cand = f"{base[:18]}_{secrets.randbelow(9000) + 1000}"
        if not conn.execute("SELECT 1 FROM users WHERE lower(username)=lower(?)", (cand,)).fetchone():
            return cand
    return f"user_{secrets.token_hex(4)}"


def user_dict(r: sqlite3.Row) -> dict:
    av = r["avatar_b64"] or ""
    return {
        "id": int(r["id"]),
        "username": r["username"] or "",
        "email": r["email"] or "",
        "number": r["number"] or "",
        "has_avatar": bool(av),
        "avatar_b64": av,
        "avatar_updated_at": int(r["avatar_updated_at"] or 0),
        "created_at": int(r["created_at"] or 0),
    }


def verify_google_token(id_token: str, raw_nonce: str) -> dict | None:
    if not id_token or len(id_token) > 8192:
        print("[google-verify] fail: bad_token_len", flush=True)
        return None
    url = "https://oauth2.googleapis.com/tokeninfo?" + urllib.parse.urlencode({"id_token": id_token})
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers={"Accept": "application/json"}), timeout=10) as resp:
            info = json.loads(resp.read(64 * 1024).decode("utf-8"))
    except urllib.error.HTTPError as e:
        print(f"[google-verify] fail: tokeninfo_http_{e.code}", flush=True)
        return None
    except Exception as e:
        print("[google-verify] fail: tokeninfo_" + type(e).__name__, flush=True)
        return None
    aud = str(info.get("aud", "")).strip()
    if aud != GOOGLE_CLIENT_ID:
        print(f"[google-verify] fail: aud_mismatch got={aud[:16]} expected={GOOGLE_CLIENT_ID[:16]}", flush=True)
        return None
    iss = str(info.get("iss", "")).strip()
    if iss not in ("accounts.google.com", "https://accounts.google.com"):
        print(f"[google-verify] fail: iss_mismatch iss={iss}", flush=True)
        return None
    try:
        exp = int(info.get("exp", 0))
    except Exception:
        exp = 0
    ts_now = now_ts()
    if exp <= ts_now - 30:
        print(f"[google-verify] fail: expired exp={exp} now={ts_now}", flush=True)
        return None
    if str(info.get("email_verified", "")).strip().lower() != "true":
        print("[google-verify] fail: email_not_verified", flush=True)
        return None
    email, sub = str(info.get("email", "")).strip().lower(), str(info.get("sub", "")).strip()
    if not EMAIL_RE.match(email) or not sub:
        print("[google-verify] fail: bad_email_or_sub", flush=True)
        return None
    tok_nonce = str(info.get("nonce", "")).strip()
    if tok_nonce:
        if not raw_nonce:
            print("[google-verify] fail: missing_raw_nonce", flush=True)
            return None
        exp_h = sha256_hex(raw_nonce)
        if not (hmac.compare_digest(tok_nonce, exp_h) or hmac.compare_digest(tok_nonce, raw_nonce)):
            print("[google-verify] fail: nonce_mismatch", flush=True)
            return None
        nkey = sha256_hex(tok_nonce)
        with DB_LOCK:
            c = get_conn()
            try:
                ts = now_ts()
                cleanup_expired(c, ts)
                if c.execute("SELECT 1 FROM used_nonces WHERE nonce_hash=?", (nkey,)).fetchone():
                    print("[google-verify] fail: nonce_replay", flush=True)
                    return None
                c.execute("INSERT INTO used_nonces (nonce_hash, expires_at) VALUES (?, ?)", (nkey, ts + NONCE_TTL))
                c.commit()
            finally:
                c.close()
    return {"email": email, "sub": sub, "name": clean_str(info.get("name", ""), 64)}


def new_session(conn: sqlite3.Connection, uid: int, dev: str, osv: str, appv: str, ip: str) -> tuple[str, str]:
    ts, tok, sid = now_ts(), secrets.token_urlsafe(36), secrets.token_hex(8)
    conn.execute(
        "INSERT INTO sessions (token_hash, session_id, user_id, device_name, os_version, app_version, ip_addr, created_at, last_seen_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (sha256_hex(tok), sid, uid, clean_str(dev, 64, "Android Device"), clean_str(osv, 32), clean_str(appv, 24, "1.0"), clean_str(ip, 48), ts, ts, ts + SESSION_TTL),
    )
    return tok, sid


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt: str, *args) -> None:
        sys.stderr.write(f"[{time.strftime('%H:%M:%S')}] {self.address_string()} - {fmt % args}\n")

    def reply(self, code: int, data: dict) -> None:
        raw = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(raw)

    def read_json(self) -> dict | None:
        try:
            n = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            return None
        if n <= 0:
            return {}
        if n > MAX_BODY:
            return None
        try:
            obj = json.loads(self.rfile.read(n).decode("utf-8"))
            return obj if isinstance(obj, dict) else None
        except Exception:
            return None

    def bearer(self) -> str:
        auth = self.headers.get("Authorization", "").strip()
        tok = auth[7:].strip() if auth.lower().startswith("bearer ") else ""
        return tok if TOKEN_RE.match(tok) else ""

    def auth_user(self) -> tuple[sqlite3.Row | None, sqlite3.Row | None]:
        tok = self.bearer()
        if not tok:
            return None, None
        th, ts = sha256_hex(tok), now_ts()
        with DB_LOCK:
            c = get_conn()
            try:
                cleanup_expired(c, ts)
                sess = c.execute("SELECT * FROM sessions WHERE token_hash=? AND expires_at>?", (th, ts)).fetchone()
                if not sess:
                    c.commit()
                    return None, None
                usr = c.execute("SELECT * FROM users WHERE id=?", (sess["user_id"],)).fetchone()
                if not usr:
                    c.commit()
                    return None, None
                c.execute("UPDATE sessions SET last_seen_at=? WHERE token_hash=?", (ts, th))
                c.commit()
                return usr, sess
            finally:
                c.close()

    def send_update_info(self, vc: int) -> None:
        with DB_LOCK:
            c = get_conn()
            try:
                rel = c.execute("SELECT * FROM app_releases WHERE package_name=? ORDER BY version_code DESC, id DESC LIMIT 1", (APP_PACKAGE,)).fetchone()
            finally:
                c.close()
        if not rel:
            lc, ms, force = 1, 1, False
            latest = {"version_code": 1, "version_name": "1.0", "min_supported_code": 1, "download_url": "", "changelog_en": "Initial release.", "changelog_fa": "نسخه اولیه.", "sha256": "", "released_at": now_ts()}
        else:
            lc, ms = int(rel["version_code"]), int(rel["min_supported_code"])
            force = bool(rel["force_update"]) or (vc < ms)
            latest = {"version_code": lc, "version_name": rel["version_name"], "min_supported_code": ms, "download_url": rel["download_url"], "changelog_en": rel["changelog_en"], "changelog_fa": rel["changelog_fa"], "sha256": rel["sha256"], "released_at": int(rel["released_at"])}
        self.reply(200, {"ok": True, "package": APP_PACKAGE, "current_version_code": vc, "update_available": lc > vc, "force_update": bool(force and lc > vc), "latest": latest})

    def do_GET(self) -> None:
        p = urllib.parse.urlparse(self.path)
        qs = urllib.parse.parse_qs(p.query)
        if p.path in ("/", "/health", "/api/health"):
            self.reply(200, {"ok": True, "service": "nyfocuslock", "port": PORT, "public_host": PUBLIC_HOST, "ts": now_ts()})
            return
        if p.path in ("/api/update/check", "/api/check-update"):
            try:
                vc = int((qs.get("version_code") or ["1"])[0])
            except Exception:
                vc = 1
            self.send_update_info(vc)
            return
        if p.path == "/api/me":
            usr, sess = self.auth_user()
            if not usr or not sess:
                self.reply(401, {"ok": False, "message": "Unauthorized"})
                return
            self.reply(200, {"ok": True, "user": user_dict(usr), "current_session_id": sess["session_id"]})
            return
        if p.path == "/api/devices":
            usr, sess = self.auth_user()
            if not usr or not sess:
                self.reply(401, {"ok": False, "message": "Unauthorized"})
                return
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    cleanup_expired(c, ts)
                    rows = c.execute(
                        "SELECT session_id, device_name, os_version, app_version, created_at, last_seen_at FROM sessions WHERE user_id=? AND expires_at>? ORDER BY (session_id=?) DESC, last_seen_at DESC",
                        (usr["id"], ts, sess["session_id"]),
                    ).fetchall()
                    c.commit()
                finally:
                    c.close()
            devs = [{"session_id": r["session_id"], "device_name": r["device_name"] or "Android Device", "os_version": r["os_version"] or "", "app_version": r["app_version"] or "1.0", "created_at": int(r["created_at"] or 0), "last_seen_at": int(r["last_seen_at"] or r["created_at"] or 0), "is_current": r["session_id"] == sess["session_id"]} for r in rows]
            self.reply(200, {"ok": True, "devices": devs})
            return
        self.reply(404, {"ok": False, "message": "Not found"})

    def do_DELETE(self) -> None:
        if urllib.parse.urlparse(self.path).path == "/api/profile/avatar":
            usr, _ = self.auth_user()
            if not usr:
                self.reply(401, {"ok": False, "message": "Unauthorized"})
                return
            with DB_LOCK:
                c = get_conn()
                try:
                    c.execute("UPDATE users SET avatar_b64='', avatar_updated_at=? WHERE id=?", (now_ts(), usr["id"]))
                    c.commit()
                    fresh = c.execute("SELECT * FROM users WHERE id=?", (usr["id"],)).fetchone()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "user": user_dict(fresh)})
            return
        self.reply(404, {"ok": False, "message": "Not found"})

    def do_POST(self) -> None:
        path = urllib.parse.urlparse(self.path).path
        body = self.read_json()
        if body is None:
            self.reply(400, {"ok": False, "message": "Invalid JSON body"})
            return
        if path in ("/api/update/check", "/api/check-update"):
            try:
                vc = int(body.get("version_code", 1))
            except Exception:
                vc = 1
            self.send_update_info(vc)
            return
        if path in ("/api/auth/google", "/api/google"):
            claims = verify_google_token(str(body.get("id_token", "")).strip(), str(body.get("nonce", "")).strip())
            if not claims:
                self.reply(401, {"ok": False, "message": "Google verification failed"})
                return
            dev, osv, appv = clean_str(body.get("device_name", "Android Device"), 64, "Android Device"), clean_str(body.get("os_version", ""), 32), clean_str(body.get("app_version", "1.0"), 24, "1.0")
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    cleanup_expired(c, ts)
                    usr = c.execute("SELECT * FROM users WHERE google_sub=? OR lower(email)=lower(?)", (claims["sub"], claims["email"])).fetchone()
                    if usr:
                        if not usr["google_sub"]:
                            c.execute("UPDATE users SET google_sub=? WHERE id=?", (claims["sub"], usr["id"]))
                        tok, sid = new_session(c, usr["id"], dev, osv, appv, self.client_address[0])
                        c.commit()
                        fresh = c.execute("SELECT * FROM users WHERE id=?", (usr["id"],)).fetchone()
                        self.reply(200, {"ok": True, "needs_onboarding": False, "token": tok, "current_session_id": sid, "user": user_dict(fresh)})
                        return
                    ptok = secrets.token_urlsafe(32)
                    sugg = unique_username(c, claims.get("name") or claims["email"])
                    c.execute(
                        "INSERT INTO pending_google (token_hash, email, google_sub, suggested_username, device_name, os_version, app_version, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        (sha256_hex(ptok), claims["email"], claims["sub"], sugg, dev, osv, appv, ts, ts + PENDING_TTL),
                    )
                    c.commit()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "needs_onboarding": True, "onboarding_token": ptok, "email": claims["email"], "suggested_username": sugg})
            return
        if path in ("/api/auth/google/complete", "/api/google/complete"):
            ptok, uname, pw, av_raw = str(body.get("onboarding_token", "")).strip(), str(body.get("username", "")).strip(), str(body.get("password", "")), str(body.get("avatar_b64", "") or "")
            if not TOKEN_RE.match(ptok):
                self.reply(400, {"ok": False, "message": "Invalid onboarding session"})
                return
            if not USERNAME_RE.match(uname):
                self.reply(400, {"ok": False, "message": "Username must be 3-24 letters, numbers, or _"})
                return
            if not (8 <= len(pw) <= 128):
                self.reply(400, {"ok": False, "message": "Password must be at least 8 characters"})
                return
            av = check_avatar(av_raw) if av_raw else ""
            if av is None:
                self.reply(400, {"ok": False, "message": "Invalid profile image"})
                return
            ph, ts = sha256_hex(ptok), now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    cleanup_expired(c, ts)
                    pend = c.execute("SELECT * FROM pending_google WHERE token_hash=? AND expires_at>?", (ph, ts)).fetchone()
                    if not pend:
                        c.commit()
                        self.reply(401, {"ok": False, "message": "Onboarding expired. Please sign in again."})
                        return
                    if c.execute("SELECT 1 FROM users WHERE lower(username)=lower(?)", (uname,)).fetchone():
                        self.reply(409, {"ok": False, "message": "This username is already taken"})
                        return
                    if c.execute("SELECT 1 FROM users WHERE google_sub=? OR lower(email)=lower(?)", (pend["google_sub"], pend["email"])).fetchone():
                        c.execute("DELETE FROM pending_google WHERE token_hash=?", (ph,))
                        c.commit()
                        self.reply(409, {"ok": False, "message": "Account already exists. Please sign in again."})
                        return
                    cur = c.execute(
                        "INSERT INTO users (email, google_sub, username, number, password_hash, avatar_b64, avatar_updated_at, created_at) VALUES (?, ?, ?, '', ?, ?, ?, ?)",
                        (pend["email"], pend["google_sub"], uname, hash_pw(pw), av, ts if av else 0, ts),
                    )
                    uid = cur.lastrowid
                    c.execute("DELETE FROM pending_google WHERE token_hash=?", (ph,))
                    tok, sid = new_session(c, uid, clean_str(body.get("device_name", ""), 64) or pend["device_name"], clean_str(body.get("os_version", ""), 32) or pend["os_version"], clean_str(body.get("app_version", ""), 24) or pend["app_version"], self.client_address[0])
                    usr = c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone()
                    c.commit()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "token": tok, "current_session_id": sid, "user": user_dict(usr)})
            return
        if path == "/api/profile/avatar":
            usr, _ = self.auth_user()
            if not usr:
                self.reply(401, {"ok": False, "message": "Unauthorized"})
                return
            av = check_avatar(str(body.get("avatar_b64", "") or ""))
            if av is None:
                self.reply(400, {"ok": False, "message": "Invalid image format or size"})
                return
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    c.execute("UPDATE users SET avatar_b64=?, avatar_updated_at=? WHERE id=?", (av, ts if av else 0, usr["id"]))
                    c.commit()
                    fresh = c.execute("SELECT * FROM users WHERE id=?", (usr["id"],)).fetchone()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "user": user_dict(fresh)})
            return
        if path == "/api/profile/username":
            usr, _ = self.auth_user()
            if not usr:
                self.reply(401, {"ok": False, "message": "Unauthorized"})
                return
            uname = str(body.get("username", "")).strip()
            if not USERNAME_RE.match(uname):
                self.reply(400, {"ok": False, "message": "Username must be 3-24 letters, numbers, or _"})
                return
            with DB_LOCK:
                c = get_conn()
                try:
                    if c.execute("SELECT 1 FROM users WHERE lower(username)=lower(?) AND id!=?", (uname, usr["id"])).fetchone():
                        self.reply(409, {"ok": False, "message": "This username is already taken"})
                        return
                    c.execute("UPDATE users SET username=? WHERE id=?", (uname, usr["id"]))
                    c.commit()
                    fresh = c.execute("SELECT * FROM users WHERE id=?", (usr["id"],)).fetchone()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "user": user_dict(fresh)})
            return
        if path == "/api/devices/revoke":
            usr, sess = self.auth_user()
            if not usr or not sess:
                self.reply(401, {"ok": False, "message": "Unauthorized"})
                return
            all_other, sid = bool(body.get("all_other", False)), clean_str(body.get("session_id", ""), 32)
            with DB_LOCK:
                c = get_conn()
                try:
                    if all_other:
                        rev = c.execute("DELETE FROM sessions WHERE user_id=? AND session_id!=?", (usr["id"], sess["session_id"])).rowcount
                    else:
                        if not sid or sid == sess["session_id"]:
                            self.reply(400, {"ok": False, "message": "Cannot revoke current session"})
                            return
                        rev = c.execute("DELETE FROM sessions WHERE user_id=? AND session_id=?", (usr["id"], sid)).rowcount
                    c.commit()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "revoked": int(rev)})
            return
        if path == "/api/logout":
            tok = self.bearer()
            if tok:
                with DB_LOCK:
                    c = get_conn()
                    try:
                        c.execute("DELETE FROM sessions WHERE token_hash=?", (sha256_hex(tok),))
                        c.commit()
                    finally:
                        c.close()
            self.reply(200, {"ok": True})
            return
        self.reply(404, {"ok": False, "message": "Not found"})


def main() -> None:
    init_db()
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    signal.signal(signal.SIGTERM, lambda *_: threading.Thread(target=srv.shutdown, daemon=True).start())
    signal.signal(signal.SIGINT, lambda *_: threading.Thread(target=srv.shutdown, daemon=True).start())
    print(f"NyFocusLock server listening on 0.0.0.0:{PORT}", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
