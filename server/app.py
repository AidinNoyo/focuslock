#!/usr/bin/env python3
import base64
import datetime
import hashlib
import hmac
import json
import os
import re
import secrets
import shlex
import signal
import sqlite3
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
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

SESSION_TTL = 30 * 24 * 3600
PENDING_TTL = 15 * 60
NONCE_TTL = 15 * 60
ONLINE_TTL = 90
MAX_BODY = 2 * 1024 * 1024
MAX_AVATAR = 300 * 1024

TG_USERNAME_RE = re.compile(r"^[a-zA-Z](?!.*__)[a-zA-Z0-9_]{3,30}[a-zA-Z0-9]$")
EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
TOKEN_RE = re.compile(r"^[A-Za-z0-9_-]{20,256}$")
DAY_KEY_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
CLIENT_ID_RE = re.compile(r"^[A-Za-z0-9_-]{8,96}$")
COLOR_HEX_RE = re.compile(r"^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$")
TOMBSTONE_CATS = (
    "study_subjects",
    "study_sessions",
    "todo_folders",
    "todo_items",
    "block_logs",
    "app_groups",
    "schedules",
)
DB_LOCK = threading.Lock()


def now_ts() -> int:
    return int(time.time())


def today_key() -> str:
    return time.strftime("%Y-%m-%d", time.localtime())


def sha256_hex(v: str) -> str:
    return hashlib.sha256(v.encode("utf-8")).hexdigest()


def sha256_b64url(v: str) -> str:
    return base64.urlsafe_b64encode(hashlib.sha256(v.encode("utf-8")).digest()).rstrip(b"=").decode("ascii")


def clean_str(val: object, limit: int = 80, fallback: str = "") -> str:
    s = re.sub(r"[\x00-\x1f\x7f]", "", str(val or "").strip())
    return s[:limit] if s else fallback


def clean_text(val: object, limit: int = 1000, fallback: str = "") -> str:
    s = str(val or "").replace("\x00", "").strip()
    return s[:limit] if s else fallback


def is_valid_tg_username(u: str) -> bool:
    return bool(TG_USERNAME_RE.match(u))


def username_error(u: str) -> str:
    if not u:
        return "Username is required"
    if len(u) < 5 or len(u) > 32:
        return "Username must be 5 to 32 characters"
    if not ("a" <= u[0].lower() <= "z"):
        return "Username must start with a letter (A-Z)"
    if "__" in u:
        return "Username cannot contain double underscores (__)"
    if u.endswith("_"):
        return "Username cannot end with an underscore"
    if not re.match(r"^[a-zA-Z0-9_]+$", u):
        return "Use only letters A-Z, numbers 0-9, and _"
    return ""


def get_conn() -> sqlite3.Connection:
    c = sqlite3.connect(DB_PATH, timeout=15, check_same_thread=False)
    c.row_factory = sqlite3.Row
    c.execute("PRAGMA journal_mode=WAL")
    c.execute("PRAGMA foreign_keys=ON")
    return c


def ensure_col(conn: sqlite3.Connection, table: str, col: str, ddl: str) -> None:
    cols = {r["name"] for r in conn.execute(f"PRAGMA table_info({table})").fetchall()}
    if col not in cols:
        conn.execute(f"ALTER TABLE {table} ADD COLUMN {col} {ddl}")


def gen_public_uid(conn: sqlite3.Connection) -> str:
    alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    for _ in range(25):
        code = "NFL-" + "".join(secrets.choice(alphabet) for _ in range(8))
        if not conn.execute("SELECT 1 FROM users WHERE public_uid=?", (code,)).fetchone():
            return code
    return "NFL-" + secrets.token_hex(4).upper()


def init_db() -> None:
    with DB_LOCK:
        c = get_conn()
        try:
            rel_exists = c.execute(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='app_releases'"
            ).fetchone()
            if rel_exists:
                rel_cols = {r["name"] for r in c.execute("PRAGMA table_info(app_releases)").fetchall()}
                if "package_name" not in rel_cols:
                    c.execute("DROP TABLE app_releases")

            c.executescript(
                """
                CREATE TABLE IF NOT EXISTS users (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    public_uid TEXT NOT NULL DEFAULT '',
                    email TEXT UNIQUE,
                    google_sub TEXT UNIQUE,
                    username TEXT NOT NULL UNIQUE,
                    display_name TEXT NOT NULL DEFAULT '',
                    number TEXT NOT NULL DEFAULT '',
                    password_hash TEXT NOT NULL DEFAULT '',
                    avatar_b64 TEXT NOT NULL DEFAULT '',
                    avatar_updated_at INTEGER NOT NULL DEFAULT 0,
                    is_banned INTEGER NOT NULL DEFAULT 0,
                    ban_reason TEXT NOT NULL DEFAULT '',
                    banned_at INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL DEFAULT 0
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
                    suggested_display_name TEXT NOT NULL DEFAULT '',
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
                CREATE TABLE IF NOT EXISTS user_stats_daily (
                    user_id INTEGER NOT NULL,
                    day_key TEXT NOT NULL,
                    focus_seconds INTEGER NOT NULL DEFAULT 0,
                    study_seconds INTEGER NOT NULL DEFAULT 0,
                    screen_time_seconds INTEGER NOT NULL DEFAULT 0,
                    blocked_attempts INTEGER NOT NULL DEFAULT 0,
                    tasks_completed INTEGER NOT NULL DEFAULT 0,
                    locked_apps_count INTEGER NOT NULL DEFAULT 0,
                    top_apps_json TEXT NOT NULL DEFAULT '[]',
                    payload_hash TEXT NOT NULL DEFAULT '',
                    updated_at INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (user_id, day_key),
                    FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
                );
                CREATE TABLE IF NOT EXISTS user_cloud_data (
                    user_id INTEGER PRIMARY KEY,
                    revision INTEGER NOT NULL DEFAULT 0,
                    data_json TEXT NOT NULL DEFAULT '{}',
                    tombstones_json TEXT NOT NULL DEFAULT '{}',
                    updated_at INTEGER NOT NULL DEFAULT 0,
                    FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
                );
                CREATE TABLE IF NOT EXISTS online_clients (
                    client_id TEXT PRIMARY KEY,
                    user_id INTEGER NOT NULL DEFAULT 0,
                    app_version TEXT NOT NULL DEFAULT '1.0',
                    ip_addr TEXT NOT NULL DEFAULT '',
                    last_seen_at INTEGER NOT NULL DEFAULT 0
                );
                """
            )

            ensure_col(c, "users", "public_uid", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "users", "display_name", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "users", "avatar_b64", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "users", "avatar_updated_at", "INTEGER NOT NULL DEFAULT 0")
            ensure_col(c, "users", "is_banned", "INTEGER NOT NULL DEFAULT 0")
            ensure_col(c, "users", "ban_reason", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "users", "banned_at", "INTEGER NOT NULL DEFAULT 0")
            ensure_col(c, "users", "updated_at", "INTEGER NOT NULL DEFAULT 0")

            ensure_col(c, "sessions", "session_id", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "sessions", "device_name", "TEXT NOT NULL DEFAULT 'Android Device'")
            ensure_col(c, "sessions", "os_version", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "sessions", "app_version", "TEXT NOT NULL DEFAULT '1.0'")
            ensure_col(c, "sessions", "ip_addr", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "sessions", "last_seen_at", "INTEGER NOT NULL DEFAULT 0")

            ensure_col(c, "pending_google", "suggested_display_name", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "pending_google", "device_name", "TEXT NOT NULL DEFAULT 'Android Device'")
            ensure_col(c, "pending_google", "os_version", "TEXT NOT NULL DEFAULT ''")
            ensure_col(c, "pending_google", "app_version", "TEXT NOT NULL DEFAULT '1.0'")

            c.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_users_public_uid ON users(public_uid) WHERE public_uid != ''")

            for r in c.execute("SELECT id, username, display_name, public_uid FROM users").fetchall():
                uid_val = r["public_uid"] or gen_public_uid(c)
                dname_val = r["display_name"] or r["username"] or "Focus User"
                if uid_val != r["public_uid"] or dname_val != r["display_name"]:
                    c.execute(
                        "UPDATE users SET public_uid=?, display_name=? WHERE id=?",
                        (uid_val, dname_val, r["id"]),
                    )

            for r in c.execute("SELECT token_hash, created_at, session_id, last_seen_at FROM sessions").fetchall():
                sid = r["session_id"] or secrets.token_hex(8)
                lseen = r["last_seen_at"] if int(r["last_seen_at"] or 0) > 0 else int(r["created_at"] or 0)
                if sid != r["session_id"] or lseen != r["last_seen_at"]:
                    c.execute(
                        "UPDATE sessions SET session_id=?, last_seen_at=? WHERE token_hash=?",
                        (sid, lseen, r["token_hash"]),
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
    conn.execute("DELETE FROM sessions WHERE expires_at > 0 AND expires_at <= ?", (ts,))
    conn.execute("DELETE FROM pending_google WHERE expires_at <= ?", (ts,))
    conn.execute("DELETE FROM used_nonces WHERE expires_at <= ?", (ts,))
    conn.execute("DELETE FROM online_clients WHERE last_seen_at < ?", (ts - ONLINE_TTL,))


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


def suggest_tg_username(conn: sqlite3.Connection, email: str) -> str:
    local = (email or "").split("@", 1)[0].lower()
    cleaned = re.sub(r"[^a-zA-Z0-9_]", "_", local)
    cleaned = re.sub(r"_+", "_", cleaned).strip("_")
    if not cleaned or not ("a" <= cleaned[0].lower() <= "z"):
        cleaned = "u_" + cleaned if cleaned else "focususer"
    cleaned = cleaned[:26].rstrip("_")
    while len(cleaned) < 5:
        cleaned += "0"
    if not is_valid_tg_username(cleaned):
        cleaned = f"user_{secrets.token_hex(3)}"
    if not conn.execute("SELECT 1 FROM users WHERE lower(username)=lower(?)", (cleaned,)).fetchone():
        return cleaned
    for _ in range(15):
        suffix = f"_{secrets.randbelow(9000) + 1000}"
        cand = cleaned[: max(1, 32 - len(suffix))].rstrip("_") + suffix
        if is_valid_tg_username(cand) and not conn.execute(
            "SELECT 1 FROM users WHERE lower(username)=lower(?)", (cand,)
        ).fetchone():
            return cand
    return f"user_{secrets.token_hex(5)}"


def suggest_display_name(claims: dict) -> str:
    name = clean_str(claims.get("name", ""), 50)
    if name:
        return name
    local = (claims.get("email") or "").split("@", 1)[0]
    parts = [p.capitalize() for p in re.split(r"[._-]+", local) if p]
    return clean_str(" ".join(parts), 50, "Focus User")


def user_dict(r: sqlite3.Row) -> dict:
    av = r["avatar_b64"] or ""
    return {
        "id": int(r["id"]),
        "public_uid": r["public_uid"] or "",
        "username": r["username"] or "",
        "display_name": r["display_name"] or r["username"] or "",
        "email": r["email"] or "",
        "has_avatar": bool(av),
        "avatar_b64": av,
        "avatar_updated_at": int(r["avatar_updated_at"] or 0),
        "is_banned": bool(r["is_banned"] or 0),
        "created_at": int(r["created_at"] or 0),
    }


def _safe_int(val: object, default: int = 0, lo: int | None = None, hi: int | None = None) -> int:
    try:
        v = int(val)  # type: ignore[arg-type]
    except Exception:
        v = default
    if lo is not None:
        v = max(lo, v)
    if hi is not None:
        v = min(hi, v)
    return v


def _clean_color(val: object, fallback: str = "#10B981") -> str:
    s = clean_str(val, 16, fallback).upper()
    return s if COLOR_HEX_RE.match(s) else fallback


def default_cloud_data() -> dict:
    return {
        "focus": {
            "blocked_packages": [],
            "blocked_websites": [],
            "groups": [],
            "schedules": [],
            "usage_limits": [],
            "block_logs": [],
            "strict_mode": False,
            "keep_awake": False,
            "porn_blocker": False,
            "sort_by_usage": False,
            "web_blocker_enabled": True,
            "web_blocker_always": True,
            "language": "en",
            "stat_day": 0,
            "stat_day_key": "",
            "stat_seconds": 0,
            "stat_blocked": 0,
            "updated_at": 0,
        },
        "study": {
            "study_mode_enabled": False,
            "selected_subject_id": None,
            "timeline_horizontal": False,
            "custom_colors": [],
            "active_presets": [],
            "preset_overrides": {},
            "subjects": [],
            "sessions": [],
            "updated_at": 0,
        },
        "todo": {
            "selected_folder": "__ALL__",
            "folders": [],
            "items": [],
            "updated_at": 0,
        },
    }


def normalize_tombstones(raw: object) -> dict:
    out: dict[str, dict[str, int]] = {}
    src = raw if isinstance(raw, dict) else {}
    for cat in TOMBSTONE_CATS:
        cmap = src.get(cat)
        cleaned: dict[str, int] = {}
        if isinstance(cmap, dict):
            for k, v in cmap.items():
                ks = clean_str(k, 128)
                if not ks:
                    continue
                ts_v = _safe_int(v, 0, 0, 4_000_000_000_000)
                if ts_v > 0:
                    cleaned[ks] = ts_v
        if len(cleaned) > 400:
            items = sorted(cleaned.items(), key=lambda x: x[1], reverse=True)[:400]
            cleaned = dict(items)
        out[cat] = cleaned
    return out


def merge_tombstones(base_t: dict, inc_t: dict, revived_ids: object = None) -> dict:
    rev_map = revived_ids if isinstance(revived_ids, dict) else {}
    out: dict[str, dict[str, int]] = {}
    for cat in TOMBSTONE_CATS:
        merged: dict[str, int] = {}
        b_map = base_t.get(cat) if isinstance(base_t.get(cat), dict) else {}
        i_map = inc_t.get(cat) if isinstance(inc_t.get(cat), dict) else {}
        for k, v in b_map.items():
            merged[k] = max(merged.get(k, 0), int(v))
        for k, v in i_map.items():
            merged[k] = max(merged.get(k, 0), int(v))
        rev_list = rev_map.get(cat)
        if isinstance(rev_list, list):
            for rk in rev_list:
                ks = clean_str(rk, 128)
                if ks and ks not in i_map:
                    merged.pop(ks, None)
        if len(merged) > 400:
            merged = dict(sorted(merged.items(), key=lambda x: x[1], reverse=True)[:400])
        out[cat] = merged
    return out


def sanitize_cloud_data(raw: object) -> dict:
    base = default_cloud_data()
    if not isinstance(raw, dict):
        return base
    f_raw = raw.get("focus") if isinstance(raw.get("focus"), dict) else {}
    f = base["focus"]
    if isinstance(f_raw.get("blocked_packages"), list):
        f["blocked_packages"] = list(dict.fromkeys(
            p for p in (clean_str(x, 128) for x in f_raw["blocked_packages"][:600]) if p
        ))
    if isinstance(f_raw.get("blocked_websites"), list):
        f["blocked_websites"] = list(dict.fromkeys(
            w for w in (clean_str(x, 180).lower() for x in f_raw["blocked_websites"][:600]) if w
        ))
    if isinstance(f_raw.get("groups"), list):
        seen_g = set()
        for g in f_raw["groups"][:200]:
            if not isinstance(g, dict):
                continue
            gid = _safe_int(g.get("id"), 0, 1)
            gname = clean_str(g.get("name"), 80)
            if gid <= 0 or not gname or gid in seen_g:
                continue
            seen_g.add(gid)
            pkgs_src = g.get("pkgs") if isinstance(g.get("pkgs"), list) else []
            pkgs = list(dict.fromkeys(p for p in (clean_str(x, 128) for x in pkgs_src[:300]) if p))
            f["groups"].append({"id": gid, "name": gname, "pkgs": pkgs})
    if isinstance(f_raw.get("schedules"), list):
        seen_s = set()
        for s in f_raw["schedules"][:200]:
            if not isinstance(s, dict):
                continue
            sid = _safe_int(s.get("id"), 0, 1)
            sname = clean_str(s.get("name"), 80)
            ttype = clean_str(s.get("targetType"), 16)
            tid = clean_str(s.get("targetId"), 128)
            if sid <= 0 or not sname or ttype not in ("APP", "GROUP") or not tid or sid in seen_s:
                continue
            seen_s.add(sid)
            days_src = s.get("days") if isinstance(s.get("days"), list) else []
            days = sorted({d for d in (_safe_int(x, 0) for x in days_src[:7]) if 1 <= d <= 7})
            f["schedules"].append({
                "id": sid,
                "name": sname,
                "targetType": ttype,
                "targetId": tid,
                "startMin": _safe_int(s.get("startMin"), 0, 0, 1439),
                "endMin": _safe_int(s.get("endMin"), 0, 0, 1439),
                "days": days,
                "enabled": bool(s.get("enabled", True)),
            })
    if isinstance(f_raw.get("usage_limits"), list):
        seen_u = set()
        for u in f_raw["usage_limits"][:500]:
            if not isinstance(u, dict):
                continue
            pkg = clean_str(u.get("pkg"), 128)
            if not pkg or pkg in seen_u:
                continue
            seen_u.add(pkg)
            f["usage_limits"].append({
                "pkg": pkg,
                "limitMin": _safe_int(u.get("limitMin"), 30, 1, 1440),
                "enabled": bool(u.get("enabled", True)),
            })
    if isinstance(f_raw.get("block_logs"), list):
        seen_l = set()
        for l in f_raw["block_logs"][:200]:
            if not isinstance(l, dict):
                continue
            lid = _safe_int(l.get("id"), 0, 1)
            if lid <= 0 or lid in seen_l:
                continue
            seen_l.add(lid)
            f["block_logs"].append({
                "id": lid,
                "title": clean_str(l.get("title"), 120, "Blocked"),
                "pkg": clean_str(l.get("pkg"), 128),
                "reason": clean_str(l.get("reason"), 40, "APP_TIMER"),
                "ts": _safe_int(l.get("ts"), lid, 1),
            })
        f["block_logs"].sort(key=lambda x: x["ts"], reverse=True)
        f["block_logs"] = f["block_logs"][:100]
    f["strict_mode"] = bool(f_raw.get("strict_mode", False))
    f["keep_awake"] = bool(f_raw.get("keep_awake", False))
    f["porn_blocker"] = bool(f_raw.get("porn_blocker", False))
    f["sort_by_usage"] = bool(f_raw.get("sort_by_usage", False))
    f["web_blocker_enabled"] = bool(f_raw.get("web_blocker_enabled", True))
    f["web_blocker_always"] = bool(f_raw.get("web_blocker_always", True))
    lang = clean_str(f_raw.get("language"), 8, "en").lower()
    f["language"] = "fa" if lang == "fa" else "en"
    f["stat_day"] = _safe_int(f_raw.get("stat_day"), 0, 0, 99_999_999)
    dk = clean_str(f_raw.get("stat_day_key"), 16)
    f["stat_day_key"] = dk if DAY_KEY_RE.match(dk) else ""
    f["stat_seconds"] = _safe_int(f_raw.get("stat_seconds"), 0, 0, 86400 * 2)
    f["stat_blocked"] = _safe_int(f_raw.get("stat_blocked"), 0, 0, 500_000)
    f["updated_at"] = _safe_int(f_raw.get("updated_at"), 0, 0)

    s_raw = raw.get("study") if isinstance(raw.get("study"), dict) else {}
    st = base["study"]
    st["study_mode_enabled"] = bool(s_raw.get("study_mode_enabled", False))
    sel_sub = s_raw.get("selected_subject_id")
    st["selected_subject_id"] = clean_str(sel_sub, 128) or None if sel_sub else None
    st["timeline_horizontal"] = bool(s_raw.get("timeline_horizontal", False))
    if isinstance(s_raw.get("custom_colors"), list):
        st["custom_colors"] = list(dict.fromkeys(
            c_hex for c_hex in (_clean_color(x, "") for x in s_raw["custom_colors"][:100]) if c_hex
        ))
    if isinstance(s_raw.get("active_presets"), list):
        st["active_presets"] = list(dict.fromkeys(
            pid for pid in (clean_str(x, 64) for x in s_raw["active_presets"][:50]) if pid
        ))
    if isinstance(s_raw.get("preset_overrides"), dict):
        po_clean = {}
        for k, arr in list(s_raw["preset_overrides"].items())[:30]:
            pk = clean_str(k, 64)
            if not pk or not isinstance(arr, list):
                continue
            courses = []
            for item in arr[:50]:
                if not isinstance(item, dict):
                    continue
                ck = clean_str(item.get("key"), 64)
                cn = clean_str(item.get("name"), 80)
                if not ck or not cn:
                    continue
                courses.append({
                    "key": ck,
                    "name": cn,
                    "color": _clean_color(item.get("color"), "#10B981"),
                    "enabled": bool(item.get("enabled", True)),
                })
            po_clean[pk] = courses
        st["preset_overrides"] = po_clean
    if isinstance(s_raw.get("subjects"), list):
        seen_subj = set()
        for item in s_raw["subjects"][:400]:
            if not isinstance(item, dict):
                continue
            sid = clean_str(item.get("id"), 128)
            sname = clean_str(item.get("name"), 80)
            if not sid or not sname or sid in seen_subj:
                continue
            seen_subj.add(sid)
            st["subjects"].append({
                "id": sid,
                "name": sname,
                "color": _clean_color(item.get("color"), "#10B981"),
            })
    if isinstance(s_raw.get("sessions"), list):
        seen_sess = set()
        for item in s_raw["sessions"][:4000]:
            if not isinstance(item, dict):
                continue
            sid = clean_str(item.get("id"), 128)
            sub_id = clean_str(item.get("subjectId"), 128)
            sub_name = clean_str(item.get("subjectName"), 80)
            s_ms = _safe_int(item.get("start"), 0, 1)
            e_ms = _safe_int(item.get("end"), 0, 1)
            if not sid or not sub_id or e_ms <= s_ms or sid in seen_sess:
                continue
            seen_sess.add(sid)
            br_clean = []
            if isinstance(item.get("breaks"), list):
                for br in item["breaks"][:100]:
                    if not isinstance(br, dict):
                        continue
                    ba = _safe_int(br.get("start"), 0, 1)
                    bb = _safe_int(br.get("end"), 0, 1)
                    if bb > ba:
                        br_clean.append({"start": ba, "end": bb})
            rec = {
                "id": sid,
                "subjectId": sub_id,
                "subjectName": sub_name,
                "color": _clean_color(item.get("color"), "#10B981"),
                "start": s_ms,
                "end": e_ms,
            }
            if br_clean:
                rec["breaks"] = br_clean
            note = clean_text(item.get("note"), 500)
            if note:
                rec["note"] = note
            st["sessions"].append(rec)
        st["sessions"].sort(key=lambda x: x["start"])
    st["updated_at"] = _safe_int(s_raw.get("updated_at"), 0, 0)

    t_raw = raw.get("todo") if isinstance(raw.get("todo"), dict) else {}
    td = base["todo"]
    td["selected_folder"] = clean_str(t_raw.get("selected_folder"), 128, "__ALL__") or "__ALL__"
    if isinstance(t_raw.get("folders"), list):
        seen_tf = set()
        for fld in t_raw["folders"][:200]:
            if not isinstance(fld, dict):
                continue
            fid = clean_str(fld.get("id"), 128)
            fname = clean_str(fld.get("name"), 80)
            if not fid or not fname or fid in seen_tf:
                continue
            seen_tf.add(fid)
            td["folders"].append({
                "id": fid,
                "name": fname,
                "color": _clean_color(fld.get("color"), "#10B981"),
                "createdAt": _safe_int(fld.get("createdAt"), 0, 0),
            })
    if isinstance(t_raw.get("items"), list):
        seen_ti = set()
        for it in t_raw["items"][:2500]:
            if not isinstance(it, dict):
                continue
            tid = clean_str(it.get("id"), 128)
            title = clean_str(it.get("title"), 200)
            if not tid or not title or tid in seen_ti:
                continue
            seen_ti.add(tid)
            prio = clean_str(it.get("priority"), 16, "MEDIUM").upper()
            if prio not in ("LOW", "MEDIUM", "HIGH", "URGENT"):
                prio = "MEDIUM"
            subs_clean = []
            if isinstance(it.get("subtasks"), list):
                for s_it in it["subtasks"][:100]:
                    if not isinstance(s_it, dict):
                        continue
                    stid = clean_str(s_it.get("id"), 128)
                    stitle = clean_str(s_it.get("title"), 160)
                    if stid and stitle:
                        subs_clean.append({"id": stid, "title": stitle, "done": bool(s_it.get("done", False))})
            due_val = it.get("dueAtMillis")
            due_ms = _safe_int(due_val, 0, 1) if due_val is not None else None
            comp_val = it.get("completedAt")
            comp_ms = _safe_int(comp_val, 0, 1) if comp_val is not None else None
            created_ms = _safe_int(it.get("createdAt"), 0, 0)
            updated_ms = _safe_int(it.get("updatedAt"), max(created_ms, comp_ms or 0), 0)
            td["items"].append({
                "id": tid,
                "folderId": clean_str(it.get("folderId"), 128),
                "title": title,
                "note": clean_text(it.get("note"), 1000),
                "priority": prio,
                "isDone": bool(it.get("isDone", False)),
                "isPinned": bool(it.get("isPinned", False)),
                "dueAtMillis": due_ms if due_ms and due_ms > 0 else None,
                "hasDueTime": bool(it.get("hasDueTime", False)),
                "subtasks": subs_clean,
                "focusMinutes": _safe_int(it.get("focusMinutes"), 25, 1, 720),
                "linkedSubjectId": clean_str(it.get("linkedSubjectId"), 128),
                "createdAt": created_ms,
                "completedAt": comp_ms if comp_ms and comp_ms > 0 else None,
                "updatedAt": updated_ms,
            })
    td["updated_at"] = _safe_int(t_raw.get("updated_at"), 0, 0)
    return base


def _apply_tombstone_filter(items: list, id_key: str, tomb_map: dict[str, int], ts_fn=None) -> list:
    if not tomb_map:
        return list(items)
    kept = []
    for item in items:
        k = str(item.get(id_key, ""))
        if not k:
            continue
        del_ts = tomb_map.get(k)
        if del_ts is not None:
            item_ts = ts_fn(item) if ts_fn else 0
            if item_ts <= del_ts:
                continue
        kept.append(item)
    return kept


def _union_id_lists(srv_list: list, inc_list: list, id_key: str, tomb_map: dict[str, int], ts_fn=None, order_inc_first: bool = True) -> list:
    by_id: dict[str, dict] = {}
    ordered_keys: list[str] = []
    def put_items(src: list, overwrite: bool) -> None:
        for item in src:
            k = str(item.get(id_key, ""))
            if not k:
                continue
            if k not in by_id:
                by_id[k] = item
                ordered_keys.append(k)
            elif overwrite:
                if ts_fn:
                    if ts_fn(item) >= ts_fn(by_id[k]):
                        by_id[k] = item
                else:
                    by_id[k] = item
    if order_inc_first:
        put_items(inc_list, False)
        put_items(srv_list, True)
        for item in inc_list:
            k = str(item.get(id_key, ""))
            if k in by_id and (not ts_fn or ts_fn(item) >= ts_fn(by_id[k])):
                by_id[k] = item
    else:
        put_items(srv_list, False)
        put_items(inc_list, True)
    merged = [by_id[k] for k in ordered_keys if k in by_id]
    return _apply_tombstone_filter(merged, id_key, tomb_map, ts_fn)


def merge_cloud_data(server_data: dict, incoming_data: dict, tombstones: dict, is_legacy_merge: bool, rev_mismatch: bool, server_has_data: bool) -> dict:
    srv = sanitize_cloud_data(server_data)
    inc = sanitize_cloud_data(incoming_data)
    def clean_revived(cat: str, items: list, id_key: str, ts_fn) -> None:
        tmap = tombstones.get(cat, {})
        for it in items:
            k = str(it.get(id_key, ""))
            if k in tmap and ts_fn(it) > tmap[k]:
                tmap.pop(k, None)
    clean_revived("study_sessions", inc["study"]["sessions"], "id", lambda x: int(x.get("end") or 0))
    clean_revived("todo_folders", inc["todo"]["folders"], "id", lambda x: int(x.get("createdAt") or 0))
    clean_revived("todo_items", inc["todo"]["items"], "id", lambda x: max(int(x.get("updatedAt") or 0), int(x.get("completedAt") or 0), int(x.get("createdAt") or 0)))
    clean_revived("block_logs", inc["focus"]["block_logs"], "id", lambda x: int(x.get("ts") or x.get("id") or 0))
    if not server_has_data or (not is_legacy_merge and not rev_mismatch):
        out = inc
        out["focus"]["groups"] = _apply_tombstone_filter(out["focus"]["groups"], "id", tombstones["app_groups"])
        out["focus"]["schedules"] = _apply_tombstone_filter(out["focus"]["schedules"], "id", tombstones["schedules"])
        out["focus"]["block_logs"] = _apply_tombstone_filter(out["focus"]["block_logs"], "id", tombstones["block_logs"], lambda x: int(x.get("ts") or 0))
        out["study"]["subjects"] = _apply_tombstone_filter(out["study"]["subjects"], "id", tombstones["study_subjects"])
        out["study"]["sessions"] = _apply_tombstone_filter(out["study"]["sessions"], "id", tombstones["study_sessions"], lambda x: int(x.get("end") or 0))
        out["todo"]["folders"] = _apply_tombstone_filter(out["todo"]["folders"], "id", tombstones["todo_folders"], lambda x: int(x.get("createdAt") or 0))
        out["todo"]["items"] = _apply_tombstone_filter(out["todo"]["items"], "id", tombstones["todo_items"], lambda x: max(int(x.get("updatedAt") or 0), int(x.get("completedAt") or 0), int(x.get("createdAt") or 0)))
        if server_has_data and srv["focus"].get("stat_day") == out["focus"].get("stat_day"):
            out["focus"]["stat_seconds"] = max(srv["focus"]["stat_seconds"], out["focus"]["stat_seconds"])
            out["focus"]["stat_blocked"] = max(srv["focus"]["stat_blocked"], out["focus"]["stat_blocked"])
        return out
    sf, inf = srv["focus"], inc["focus"]
    ss, ins = srv["study"], inc["study"]
    st, intd = srv["todo"], inc["todo"]
    prefer_inc_prefs = not is_legacy_merge
    f_pref = inf if prefer_inc_prefs else sf
    s_pref = ins if prefer_inc_prefs else ss
    t_pref = intd if prefer_inc_prefs else st
    merged_focus = {
        "blocked_packages": list(dict.fromkeys(sf["blocked_packages"] + inf["blocked_packages"]))[:600],
        "blocked_websites": list(dict.fromkeys(sf["blocked_websites"] + inf["blocked_websites"]))[:600],
        "groups": _union_id_lists(sf["groups"], inf["groups"], "id", tombstones["app_groups"], order_inc_first=True),
        "schedules": _union_id_lists(sf["schedules"], inf["schedules"], "id", tombstones["schedules"], order_inc_first=True),
        "usage_limits": _union_id_lists(sf["usage_limits"], inf["usage_limits"], "pkg", {}, order_inc_first=True),
        "block_logs": sorted(_union_id_lists(sf["block_logs"], inf["block_logs"], "id", tombstones["block_logs"], lambda x: int(x.get("ts") or 0), order_inc_first=True), key=lambda x: x["ts"], reverse=True)[:100],
        "strict_mode": f_pref["strict_mode"],
        "keep_awake": f_pref["keep_awake"],
        "porn_blocker": f_pref["porn_blocker"],
        "sort_by_usage": f_pref["sort_by_usage"],
        "web_blocker_enabled": f_pref["web_blocker_enabled"],
        "web_blocker_always": f_pref["web_blocker_always"],
        "language": f_pref["language"] or inf["language"],
        "stat_day": sf["stat_day"],
        "stat_day_key": sf["stat_day_key"],
        "stat_seconds": sf["stat_seconds"],
        "stat_blocked": sf["stat_blocked"],
        "updated_at": max(sf["updated_at"], inf["updated_at"], now_ts()),
    }
    if inf["stat_day"] > sf["stat_day"]:
        merged_focus["stat_day"] = inf["stat_day"]
        merged_focus["stat_day_key"] = inf["stat_day_key"]
        merged_focus["stat_seconds"] = inf["stat_seconds"]
        merged_focus["stat_blocked"] = inf["stat_blocked"]
    elif inf["stat_day"] == sf["stat_day"] and inf["stat_day"] > 0:
        merged_focus["stat_day_key"] = inf["stat_day_key"] or sf["stat_day_key"]
        merged_focus["stat_seconds"] = max(sf["stat_seconds"], inf["stat_seconds"])
        merged_focus["stat_blocked"] = max(sf["stat_blocked"], inf["stat_blocked"])
    merged_overrides = dict(ss["preset_overrides"])
    for k, v in ins["preset_overrides"].items():
        merged_overrides[k] = v
    merged_subjects = _union_id_lists(ss["subjects"], ins["subjects"], "id", tombstones["study_subjects"], order_inc_first=True)
    subj_ids = {s["id"] for s in merged_subjects}
    sel_subj = s_pref.get("selected_subject_id") or ins.get("selected_subject_id") or ss.get("selected_subject_id")
    if sel_subj and sel_subj not in subj_ids:
        sel_subj = None
    merged_sessions = sorted(_union_id_lists(ss["sessions"], ins["sessions"], "id", tombstones["study_sessions"], lambda x: int(x.get("end") or 0), order_inc_first=True), key=lambda x: x["start"])
    merged_study = {
        "study_mode_enabled": bool(ss["study_mode_enabled"] or ins["study_mode_enabled"]) if is_legacy_merge else ins["study_mode_enabled"],
        "selected_subject_id": sel_subj,
        "timeline_horizontal": s_pref["timeline_horizontal"],
        "custom_colors": list(dict.fromkeys(ss["custom_colors"] + ins["custom_colors"]))[:100],
        "active_presets": list(dict.fromkeys(ss["active_presets"] + ins["active_presets"]))[:50],
        "preset_overrides": merged_overrides,
        "subjects": merged_subjects,
        "sessions": merged_sessions,
        "updated_at": max(ss["updated_at"], ins["updated_at"], now_ts()),
    }
    merged_folders = _union_id_lists(st["folders"], intd["folders"], "id", tombstones["todo_folders"], lambda x: int(x.get("createdAt") or 0), order_inc_first=False)
    merged_items = _union_id_lists(st["items"], intd["items"], "id", tombstones["todo_items"], lambda x: max(int(x.get("updatedAt") or 0), int(x.get("completedAt") or 0), int(x.get("createdAt") or 0)), order_inc_first=True)
    merged_todo = {
        "selected_folder": t_pref["selected_folder"] or "__ALL__",
        "folders": merged_folders,
        "items": merged_items,
        "updated_at": max(st["updated_at"], intd["updated_at"], now_ts()),
    }
    return {"focus": merged_focus, "study": merged_study, "todo": merged_todo}


def upsert_daily_stats_row(conn: sqlite3.Connection, uid: int, item: dict, ts: int, protect_max: bool = False) -> bool:
    dkey = str(item.get("day_key", "")).strip() or today_key()
    if not DAY_KEY_RE.match(dkey):
        return False
    try:
        focus_s = max(0, min(86400 * 2, int(item.get("focus_seconds", 0) or 0)))
        study_s = max(0, min(86400 * 2, int(item.get("study_seconds", 0) or 0)))
        screen_s = max(0, min(86400 * 2, int(item.get("screen_time_seconds", 0) or 0)))
        blocked_a = max(0, min(500000, int(item.get("blocked_attempts", 0) or 0)))
        tasks_c = max(0, min(10000, int(item.get("tasks_completed", 0) or 0)))
        locked_c = max(0, min(2000, int(item.get("locked_apps_count", 0) or 0)))
    except Exception:
        return False
    top_raw = item.get("top_apps", [])
    top_clean = []
    if isinstance(top_raw, list):
        for t in top_raw[:10]:
            if isinstance(t, dict):
                top_clean.append({"pkg": clean_str(t.get("pkg", ""), 96), "label": clean_str(t.get("label", ""), 48), "seconds": max(0, min(86400 * 2, int(t.get("seconds", 0) or 0)))})
    phash = clean_str(item.get("payload_hash", ""), 64)
    if protect_max or dkey < today_key():
        conn.execute("""INSERT INTO user_stats_daily (user_id, day_key, focus_seconds, study_seconds, screen_time_seconds, blocked_attempts, tasks_completed, locked_apps_count, top_apps_json, payload_hash, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT(user_id, day_key) DO UPDATE SET focus_seconds=MAX(user_stats_daily.focus_seconds, excluded.focus_seconds), study_seconds=MAX(user_stats_daily.study_seconds, excluded.study_seconds), screen_time_seconds=MAX(user_stats_daily.screen_time_seconds, excluded.screen_time_seconds), blocked_attempts=MAX(user_stats_daily.blocked_attempts, excluded.blocked_attempts), tasks_completed=CASE WHEN excluded.tasks_completed > 0 THEN excluded.tasks_completed ELSE user_stats_daily.tasks_completed END, locked_apps_count=CASE WHEN excluded.locked_apps_count > 0 THEN excluded.locked_apps_count ELSE user_stats_daily.locked_apps_count END, top_apps_json=CASE WHEN excluded.top_apps_json != '[]' THEN excluded.top_apps_json ELSE user_stats_daily.top_apps_json END, payload_hash=excluded.payload_hash, updated_at=excluded.updated_at""", (uid, dkey, focus_s, study_s, screen_s, blocked_a, tasks_c, locked_c, json.dumps(top_clean, ensure_ascii=False), phash, ts))
    else:
        conn.execute("""INSERT INTO user_stats_daily (user_id, day_key, focus_seconds, study_seconds, screen_time_seconds, blocked_attempts, tasks_completed, locked_apps_count, top_apps_json, payload_hash, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT(user_id, day_key) DO UPDATE SET focus_seconds=MAX(user_stats_daily.focus_seconds, excluded.focus_seconds), study_seconds=excluded.study_seconds, screen_time_seconds=CASE WHEN excluded.screen_time_seconds > 0 THEN MAX(user_stats_daily.screen_time_seconds, excluded.screen_time_seconds) ELSE user_stats_daily.screen_time_seconds END, blocked_attempts=MAX(user_stats_daily.blocked_attempts, excluded.blocked_attempts), tasks_completed=excluded.tasks_completed, locked_apps_count=excluded.locked_apps_count, top_apps_json=CASE WHEN excluded.top_apps_json != '[]' THEN excluded.top_apps_json ELSE user_stats_daily.top_apps_json END, payload_hash=excluded.payload_hash, updated_at=excluded.updated_at""", (uid, dkey, focus_s, study_s, screen_s, blocked_a, tasks_c, locked_c, json.dumps(top_clean, ensure_ascii=False), phash, ts))
    return True


def user_stats_summary(conn: sqlite3.Connection, uid: int, dkey: str | None = None) -> tuple[dict, dict]:
    dk = dkey or today_key()
    row = conn.execute(
        "SELECT * FROM user_stats_daily WHERE user_id=? AND day_key=?",
        (uid, dk),
    ).fetchone()
    if row:
        try:
            top_apps = json.loads(row["top_apps_json"] or "[]")
            if not isinstance(top_apps, list):
                top_apps = []
        except Exception:
            top_apps = []
        today_obj = {
            "day_key": dk,
            "focus_seconds": int(row["focus_seconds"] or 0),
            "study_seconds": int(row["study_seconds"] or 0),
            "screen_time_seconds": int(row["screen_time_seconds"] or 0),
            "blocked_attempts": int(row["blocked_attempts"] or 0),
            "tasks_completed": int(row["tasks_completed"] or 0),
            "locked_apps_count": int(row["locked_apps_count"] or 0),
            "top_apps": top_apps,
            "updated_at": int(row["updated_at"] or 0),
        }
    else:
        today_obj = {
            "day_key": dk,
            "focus_seconds": 0,
            "study_seconds": 0,
            "screen_time_seconds": 0,
            "blocked_attempts": 0,
            "tasks_completed": 0,
            "locked_apps_count": 0,
            "top_apps": [],
            "updated_at": 0,
        }
    tot = conn.execute(
        "SELECT COALESCE(SUM(focus_seconds),0) AS f, COALESCE(SUM(study_seconds),0) AS s, COALESCE(SUM(screen_time_seconds),0) AS sc, COALESCE(SUM(blocked_attempts),0) AS b, COUNT(*) AS days FROM user_stats_daily WHERE user_id=?",
        (uid,),
    ).fetchone()
    tot_obj = {
        "focus_seconds": int(tot["f"] or 0),
        "study_seconds": int(tot["s"] or 0),
        "screen_time_seconds": int(tot["sc"] or 0),
        "blocked_attempts": int(tot["b"] or 0),
        "active_days": int(tot["days"] or 0),
    }
    return today_obj, tot_obj


def count_online_clients(conn: sqlite3.Connection, ts: int) -> int:
    row = conn.execute(
        """
        SELECT COUNT(*) AS cnt
        FROM online_clients oc
        LEFT JOIN users u ON u.id = oc.user_id
        WHERE oc.last_seen_at >= ?
          AND (oc.user_id = 0 OR u.id IS NULL OR COALESCE(u.is_banned, 0) = 0)
        """,
        (ts - ONLINE_TTL,),
    ).fetchone()
    return int(row["cnt"] or 0) if row else 0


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
    email = str(info.get("email", "")).strip().lower()
    sub = str(info.get("sub", "")).strip()
    if not EMAIL_RE.match(email) or not sub:
        print("[google-verify] fail: bad_email_or_sub", flush=True)
        return None
    tok_nonce = str(info.get("nonce", "")).strip()
    if tok_nonce:
        if not raw_nonce:
            print("[google-verify] fail: missing_raw_nonce", flush=True)
            return None
        exp_hex = sha256_hex(raw_nonce)
        exp_b64 = sha256_b64url(raw_nonce)
        if not (
            hmac.compare_digest(tok_nonce, exp_hex)
            or hmac.compare_digest(tok_nonce, exp_b64)
            or hmac.compare_digest(tok_nonce, raw_nonce)
        ):
            print("[google-verify] fail: nonce_mismatch", flush=True)
            return None
        nkey = sha256_hex(tok_nonce)
        with DB_LOCK:
            c = get_conn()
            try:
                if c.execute("SELECT 1 FROM used_nonces WHERE nonce_hash=?", (nkey,)).fetchone():
                    print("[google-verify] fail: nonce_replay", flush=True)
                    return None
                c.execute("INSERT INTO used_nonces (nonce_hash, expires_at) VALUES (?, ?)", (nkey, ts_now + NONCE_TTL))
                c.commit()
            finally:
                c.close()
    return {"email": email, "sub": sub, "name": clean_str(info.get("name", ""), 50)}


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

    def reply_banned(self, reason: str) -> None:
        msg = reason.strip() if reason else "Your account has been suspended by an administrator."
        self.reply(403, {"ok": False, "banned": True, "reason": msg, "message": msg})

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

    def auth_user(self) -> tuple[sqlite3.Row | None, sqlite3.Row | None, str | None]:
        tok = self.bearer()
        if not tok:
            return None, None, None
        th, ts = sha256_hex(tok), now_ts()
        with DB_LOCK:
            c = get_conn()
            try:
                cleanup_expired(c, ts)
                sess = c.execute("SELECT * FROM sessions WHERE token_hash=?", (th,)).fetchone()
                if not sess:
                    c.commit()
                    return None, None, None
                usr = c.execute("SELECT * FROM users WHERE id=?", (sess["user_id"],)).fetchone()
                if not usr:
                    c.commit()
                    return None, None, None
                if int(usr["is_banned"] or 0) == 1:
                    c.commit()
                    return None, None, (usr["ban_reason"] or "Account suspended by administrator")
                if int(sess["expires_at"] or 0) <= ts:
                    c.execute("DELETE FROM sessions WHERE token_hash=?", (th,))
                    c.commit()
                    return None, None, None
                c.execute("UPDATE sessions SET last_seen_at=? WHERE token_hash=?", (ts, th))
                c.commit()
                return usr, sess, None
            finally:
                c.close()

    def require_auth(self) -> tuple[sqlite3.Row | None, sqlite3.Row | None]:
        usr, sess, ban_reason = self.auth_user()
        if ban_reason is not None:
            self.reply_banned(ban_reason)
            return None, None
        if not usr or not sess:
            self.reply(401, {"ok": False, "message": "Unauthorized"})
            return None, None
        return usr, sess

    def send_update_info(self, vc: int) -> None:
        with DB_LOCK:
            c = get_conn()
            try:
                rel = c.execute(
                    "SELECT * FROM app_releases WHERE package_name=? ORDER BY version_code DESC, id DESC LIMIT 1",
                    (APP_PACKAGE,),
                ).fetchone()
            finally:
                c.close()
        if not rel:
            lc, ms, force = 1, 1, False
            latest = {
                "version_code": 1,
                "version_name": "1.0",
                "min_supported_code": 1,
                "download_url": "",
                "changelog_en": "Initial release.",
                "changelog_fa": "نسخه اولیه.",
                "sha256": "",
                "released_at": now_ts(),
            }
        else:
            lc, ms = int(rel["version_code"]), int(rel["min_supported_code"])
            force = bool(rel["force_update"]) or (vc < ms)
            latest = {
                "version_code": lc,
                "version_name": rel["version_name"],
                "min_supported_code": ms,
                "download_url": rel["download_url"],
                "changelog_en": rel["changelog_en"],
                "changelog_fa": rel["changelog_fa"],
                "sha256": rel["sha256"],
                "released_at": int(rel["released_at"]),
            }
        self.reply(
            200,
            {
                "ok": True,
                "package": APP_PACKAGE,
                "current_version_code": vc,
                "update_available": lc > vc,
                "force_update": bool(force and lc > vc),
                "latest": latest,
            },
        )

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
        if p.path == "/api/presence":
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    cleanup_expired(c, ts)
                    cnt = count_online_clients(c, ts)
                    c.commit()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "online_count": cnt, "ts": ts})
            return
        if p.path == "/api/profile/check-username":
            uname = str((qs.get("username") or [""])[0]).strip()
            err = username_error(uname)
            if err:
                self.reply(200, {"ok": True, "available": False, "valid": False, "message": err})
                return
            usr, _, ban_reason = self.auth_user()
            if ban_reason is not None:
                self.reply_banned(ban_reason)
                return
            uid = int(usr["id"]) if usr else 0
            with DB_LOCK:
                c = get_conn()
                try:
                    taken = c.execute(
                        "SELECT 1 FROM users WHERE lower(username)=lower(?) AND id!=?",
                        (uname, uid),
                    ).fetchone() is not None
                finally:
                    c.close()
            self.reply(
                200,
                {
                    "ok": True,
                    "valid": True,
                    "available": not taken,
                    "message": "This username is already taken" if taken else "Username is available",
                },
            )
            return
        if p.path == "/api/me":
            usr, sess = self.require_auth()
            if not usr or not sess:
                return
            with DB_LOCK:
                c = get_conn()
                try:
                    today_s, total_s = user_stats_summary(c, int(usr["id"]))
                finally:
                    c.close()
            self.reply(
                200,
                {
                    "ok": True,
                    "user": user_dict(usr),
                    "current_session_id": sess["session_id"],
                    "stats_today": today_s,
                    "stats_total": total_s,
                },
            )
            return
        if p.path == "/api/data/state":
            usr, _ = self.require_auth()
            if not usr:
                return
            uid = int(usr["id"])
            with DB_LOCK:
                c = get_conn()
                try:
                    row = c.execute("SELECT revision, data_json, tombstones_json, updated_at FROM user_cloud_data WHERE user_id=?", (uid,)).fetchone()
                    today_s, total_s = user_stats_summary(c, uid)
                    hist_rows = c.execute("SELECT day_key, focus_seconds, study_seconds, screen_time_seconds, blocked_attempts, tasks_completed, locked_apps_count FROM user_stats_daily WHERE user_id=? ORDER BY day_key DESC LIMIT 14", (uid,)).fetchall()
                finally:
                    c.close()
            if row:
                try: data_obj = sanitize_cloud_data(json.loads(row["data_json"] or "{}"))
                except Exception: data_obj = default_cloud_data()
                try: tomb_obj = normalize_tombstones(json.loads(row["tombstones_json"] or "{}"))
                except Exception: tomb_obj = normalize_tombstones({})
                rev, upd, exists = int(row["revision"] or 0), int(row["updated_at"] or 0), True
            else:
                data_obj, tomb_obj, rev, upd, exists = default_cloud_data(), normalize_tombstones({}), 0, 0, False
            hist = [{"day_key": r["day_key"], "focus_seconds": int(r["focus_seconds"] or 0), "study_seconds": int(r["study_seconds"] or 0), "screen_time_seconds": int(r["screen_time_seconds"] or 0), "blocked_attempts": int(r["blocked_attempts"] or 0), "tasks_completed": int(r["tasks_completed"] or 0), "locked_apps_count": int(r["locked_apps_count"] or 0)} for r in hist_rows]
            self.reply(200, {"ok": True, "exists": exists, "revision": rev, "updated_at": upd, "data": data_obj, "tombstones": tomb_obj, "stats_today": today_s, "stats_total": total_s, "stats_history": hist})
            return
        if p.path == "/api/devices":
            usr, sess = self.require_auth()
            if not usr or not sess:
                return
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    cleanup_expired(c, ts)
                    rows = c.execute(
                        "SELECT session_id, device_name, os_version, app_version, ip_addr, created_at, last_seen_at FROM sessions WHERE user_id=? AND expires_at>? ORDER BY (session_id=?) DESC, last_seen_at DESC",
                        (usr["id"], ts, sess["session_id"]),
                    ).fetchall()
                    c.commit()
                finally:
                    c.close()
            devs = [
                {
                    "session_id": r["session_id"],
                    "device_name": r["device_name"] or "Android Device",
                    "os_version": r["os_version"] or "",
                    "app_version": r["app_version"] or "1.0",
                    "ip_addr": r["ip_addr"] or "",
                    "created_at": int(r["created_at"] or 0),
                    "last_seen_at": int(r["last_seen_at"] or r["created_at"] or 0),
                    "is_current": r["session_id"] == sess["session_id"],
                }
                for r in rows
            ]
            self.reply(200, {"ok": True, "devices": devs})
            return
        self.reply(404, {"ok": False, "message": "Not found"})

    def do_DELETE(self) -> None:
        if urllib.parse.urlparse(self.path).path == "/api/profile/avatar":
            usr, _ = self.require_auth()
            if not usr:
                return
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    c.execute(
                        "UPDATE users SET avatar_b64='', avatar_updated_at=?, updated_at=? WHERE id=?",
                        (ts, ts, usr["id"]),
                    )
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
        if path == "/api/presence/ping":
            usr, _, ban_reason = self.auth_user()
            if ban_reason is not None:
                self.reply_banned(ban_reason)
                return
            cid_raw = str(body.get("client_id", "")).strip()
            cid = cid_raw if CLIENT_ID_RE.match(cid_raw) else sha256_hex(self.client_address[0] + "|" + str(self.headers.get("User-Agent", "")))[:32]
            appv = clean_str(body.get("app_version", "1.0"), 24, "1.0")
            uid = int(usr["id"]) if usr else 0
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    c.execute(
                        """
                        INSERT INTO online_clients (client_id, user_id, app_version, ip_addr, last_seen_at)
                        VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT(client_id) DO UPDATE SET
                            user_id=excluded.user_id,
                            app_version=excluded.app_version,
                            ip_addr=excluded.ip_addr,
                            last_seen_at=excluded.last_seen_at
                        """,
                        (cid, uid, appv, clean_str(self.client_address[0], 48), ts),
                    )
                    cleanup_expired(c, ts)
                    cnt = count_online_clients(c, ts)
                    c.commit()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "online_count": cnt, "ts": ts})
            return
        if path == "/api/presence/leave":
            cid_raw = str(body.get("client_id", "")).strip()
            if CLIENT_ID_RE.match(cid_raw):
                with DB_LOCK:
                    c = get_conn()
                    try:
                        c.execute("DELETE FROM online_clients WHERE client_id=?", (cid_raw,))
                        c.commit()
                    finally:
                        c.close()
            self.reply(200, {"ok": True})
            return
        if path in ("/api/auth/google", "/api/google"):
            id_tok = str(body.get("id_token", "")).strip()
            raw_nonce = str(body.get("nonce") or body.get("raw_nonce") or "").strip()
            claims = verify_google_token(id_tok, raw_nonce)
            if not claims:
                self.reply(401, {"ok": False, "message": "Google verification failed"})
                return
            dev = clean_str(body.get("device_name", "Android Device"), 64, "Android Device")
            osv = clean_str(body.get("os_version", ""), 32)
            appv = clean_str(body.get("app_version", "1.0"), 24, "1.0")
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    cleanup_expired(c, ts)
                    usr = c.execute(
                        "SELECT * FROM users WHERE google_sub=? OR lower(email)=lower(?)",
                        (claims["sub"], claims["email"]),
                    ).fetchone()
                    if usr:
                        if int(usr["is_banned"] or 0) == 1:
                            c.commit()
                            self.reply_banned(usr["ban_reason"] or "Account suspended by administrator")
                            return
                        if not usr["google_sub"]:
                            c.execute("UPDATE users SET google_sub=?, updated_at=? WHERE id=?", (claims["sub"], ts, usr["id"]))
                        tok, sid = new_session(c, usr["id"], dev, osv, appv, self.client_address[0])
                        c.commit()
                        fresh = c.execute("SELECT * FROM users WHERE id=?", (usr["id"],)).fetchone()
                        today_s, total_s = user_stats_summary(c, int(usr["id"]))
                        self.reply(
                            200,
                            {
                                "ok": True,
                                "needs_onboarding": False,
                                "token": tok,
                                "current_session_id": sid,
                                "user": user_dict(fresh),
                                "stats_today": today_s,
                                "stats_total": total_s,
                            },
                        )
                        return
                    ptok = secrets.token_urlsafe(32)
                    sugg_u = suggest_tg_username(c, claims["email"])
                    sugg_d = suggest_display_name(claims)
                    c.execute(
                        "INSERT INTO pending_google (token_hash, email, google_sub, suggested_display_name, suggested_username, device_name, os_version, app_version, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        (sha256_hex(ptok), claims["email"], claims["sub"], sugg_d, sugg_u, dev, osv, appv, ts, ts + PENDING_TTL),
                    )
                    c.commit()
                finally:
                    c.close()
            self.reply(
                200,
                {
                    "ok": True,
                    "needs_onboarding": True,
                    "onboarding_token": ptok,
                    "email": claims["email"],
                    "suggested_display_name": sugg_d,
                    "suggested_username": sugg_u,
                },
            )
            return
        if path in ("/api/auth/google/complete", "/api/google/complete"):
            ptok = str(body.get("onboarding_token", "")).strip()
            dname = clean_str(body.get("display_name", ""), 50)
            uname = str(body.get("username", "")).strip()
            av_raw = str(body.get("avatar_b64", "") or "")
            if not TOKEN_RE.match(ptok):
                self.reply(400, {"ok": False, "message": "Invalid onboarding session"})
                return
            if not dname:
                self.reply(400, {"ok": False, "message": "Display name is required"})
                return
            u_err = username_error(uname)
            if u_err:
                self.reply(400, {"ok": False, "message": u_err})
                return
            av = check_avatar(av_raw) if av_raw else ""
            if av is None:
                self.reply(400, {"ok": False, "message": "Invalid profile image (max 300KB JPEG/PNG)"})
                return
            ph, ts = sha256_hex(ptok), now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    cleanup_expired(c, ts)
                    pend = c.execute(
                        "SELECT * FROM pending_google WHERE token_hash=? AND expires_at>?",
                        (ph, ts),
                    ).fetchone()
                    if not pend:
                        c.commit()
                        self.reply(401, {"ok": False, "message": "Onboarding expired. Please sign in again."})
                        return
                    if c.execute("SELECT 1 FROM users WHERE lower(username)=lower(?)", (uname,)).fetchone():
                        self.reply(409, {"ok": False, "message": "This username is already taken"})
                        return
                    if c.execute(
                        "SELECT 1 FROM users WHERE google_sub=? OR lower(email)=lower(?)",
                        (pend["google_sub"], pend["email"]),
                    ).fetchone():
                        c.execute("DELETE FROM pending_google WHERE token_hash=?", (ph,))
                        c.commit()
                        self.reply(409, {"ok": False, "message": "Account already exists. Please sign in again."})
                        return
                    puid = gen_public_uid(c)
                    pw_placeholder = "google_only_" + secrets.token_hex(16)
                    cur = c.execute(
                        "INSERT INTO users (public_uid, email, google_sub, username, display_name, number, password_hash, avatar_b64, avatar_updated_at, is_banned, ban_reason, banned_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, '', ?, ?, ?, 0, '', 0, ?, ?)",
                        (puid, pend["email"], pend["google_sub"], uname, dname, pw_placeholder, av, ts if av else 0, ts, ts),
                    )
                    uid = cur.lastrowid
                    c.execute("DELETE FROM pending_google WHERE token_hash=?", (ph,))
                    tok, sid = new_session(
                        c,
                        uid,
                        clean_str(body.get("device_name", ""), 64) or pend["device_name"],
                        clean_str(body.get("os_version", ""), 32) or pend["os_version"],
                        clean_str(body.get("app_version", ""), 24) or pend["app_version"],
                        self.client_address[0],
                    )
                    usr = c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone()
                    today_s, total_s = user_stats_summary(c, int(uid))
                    c.commit()
                finally:
                    c.close()
            self.reply(
                200,
                {
                    "ok": True,
                    "token": tok,
                    "current_session_id": sid,
                    "user": user_dict(usr),
                    "stats_today": today_s,
                    "stats_total": total_s,
                },
            )
            return
        if path == "/api/profile/display_name":
            usr, _ = self.require_auth()
            if not usr:
                return
            dname = clean_str(body.get("display_name", ""), 50)
            if not dname:
                self.reply(400, {"ok": False, "message": "Display name cannot be empty"})
                return
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    c.execute(
                        "UPDATE users SET display_name=?, updated_at=? WHERE id=?",
                        (dname, ts, usr["id"]),
                    )
                    c.commit()
                    fresh = c.execute("SELECT * FROM users WHERE id=?", (usr["id"],)).fetchone()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "user": user_dict(fresh)})
            return
        if path == "/api/profile/avatar":
            usr, _ = self.require_auth()
            if not usr:
                return
            av = check_avatar(str(body.get("avatar_b64", "") or ""))
            if av is None:
                self.reply(400, {"ok": False, "message": "Invalid image format or size"})
                return
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    c.execute(
                        "UPDATE users SET avatar_b64=?, avatar_updated_at=?, updated_at=? WHERE id=?",
                        (av, ts if av else 0, ts, usr["id"]),
                    )
                    c.commit()
                    fresh = c.execute("SELECT * FROM users WHERE id=?", (usr["id"],)).fetchone()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "user": user_dict(fresh)})
            return
        if path == "/api/profile/username":
            usr, _ = self.require_auth()
            if not usr:
                return
            uname = str(body.get("username", "")).strip()
            u_err = username_error(uname)
            if u_err:
                self.reply(400, {"ok": False, "message": u_err})
                return
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    if c.execute(
                        "SELECT 1 FROM users WHERE lower(username)=lower(?) AND id!=?",
                        (uname, usr["id"]),
                    ).fetchone():
                        self.reply(409, {"ok": False, "message": "This username is already taken"})
                        return
                    c.execute(
                        "UPDATE users SET username=?, updated_at=? WHERE id=?",
                        (uname, ts, usr["id"]),
                    )
                    c.commit()
                    fresh = c.execute("SELECT * FROM users WHERE id=?", (usr["id"],)).fetchone()
                finally:
                    c.close()
            self.reply(200, {"ok": True, "user": user_dict(fresh)})
            return
        if path == "/api/data/sync":
            usr, _ = self.require_auth()
            if not usr:
                return
            uid = int(usr["id"])
            base_rev = _safe_int(body.get("base_revision"), 0, 0)
            is_legacy = bool(body.get("is_legacy_merge", False))
            inc_data = sanitize_cloud_data(body.get("data"))
            inc_tomb = normalize_tombstones(body.get("tombstones"))
            revived = body.get("revived_ids")
            stats_batch = body.get("daily_stats_batch")
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    row = c.execute("SELECT revision, data_json, tombstones_json FROM user_cloud_data WHERE user_id=?", (uid,)).fetchone()
                    if row:
                        srv_rev = int(row["revision"] or 0)
                        try: srv_data = sanitize_cloud_data(json.loads(row["data_json"] or "{}"))
                        except Exception: srv_data = default_cloud_data()
                        try: srv_tomb = normalize_tombstones(json.loads(row["tombstones_json"] or "{}"))
                        except Exception: srv_tomb = normalize_tombstones({})
                        server_has_data = srv_rev > 0
                    else:
                        srv_rev, srv_data, srv_tomb, server_has_data = 0, default_cloud_data(), normalize_tombstones({}), False
                    merged_tomb = merge_tombstones(srv_tomb, inc_tomb, revived)
                    rev_mismatch = server_has_data and (base_rev != srv_rev)
                    merged_data = merge_cloud_data(srv_data, inc_data, merged_tomb, is_legacy_merge=is_legacy, rev_mismatch=rev_mismatch, server_has_data=server_has_data)
                    new_rev = srv_rev + 1
                    c.execute("INSERT INTO user_cloud_data (user_id, revision, data_json, tombstones_json, updated_at) VALUES (?, ?, ?, ?, ?) ON CONFLICT(user_id) DO UPDATE SET revision=excluded.revision, data_json=excluded.data_json, tombstones_json=excluded.tombstones_json, updated_at=excluded.updated_at", (uid, new_rev, json.dumps(merged_data, ensure_ascii=False), json.dumps(merged_tomb, ensure_ascii=False), ts))
                    if isinstance(stats_batch, list):
                        for st_item in stats_batch[:60]:
                            if isinstance(st_item, dict):
                                upsert_daily_stats_row(c, uid, st_item, ts, protect_max=(is_legacy or rev_mismatch))
                    c.commit()
                    today_s, total_s = user_stats_summary(c, uid)
                finally:
                    c.close()
            self.reply(200, {"ok": True, "revision": new_rev, "updated_at": ts, "data": merged_data, "tombstones": merged_tomb, "stats_today": today_s, "stats_total": total_s})
            return
        if path == "/api/stats/sync":
            usr, _ = self.require_auth()
            if not usr:
                return
            dkey = str(body.get("day_key", "")).strip() or today_key()
            if not DAY_KEY_RE.match(dkey):
                self.reply(400, {"ok": False, "message": "Invalid day_key"})
                return
            ts = now_ts()
            with DB_LOCK:
                c = get_conn()
                try:
                    ok = upsert_daily_stats_row(c, int(usr["id"]), body, ts, protect_max=False)
                    if not ok:
                        self.reply(400, {"ok": False, "message": "Invalid stat value"})
                        return
                    c.commit()
                    today_s, total_s = user_stats_summary(c, int(usr["id"]), dkey)
                finally:
                    c.close()
            self.reply(200, {"ok": True, "stats_today": today_s, "stats_total": total_s})
            return
        if path == "/api/devices/revoke":
            usr, sess = self.require_auth()
            if not usr or not sess:
                return
            all_other = bool(body.get("all_other", False))
            sid = clean_str(body.get("session_id", ""), 32)
            with DB_LOCK:
                c = get_conn()
                try:
                    if all_other:
                        rev = c.execute(
                            "DELETE FROM sessions WHERE user_id=? AND session_id!=?",
                            (usr["id"], sess["session_id"]),
                        ).rowcount
                    else:
                        if not sid or sid == sess["session_id"]:
                            self.reply(400, {"ok": False, "message": "Cannot revoke current session"})
                            return
                        rev = c.execute(
                            "DELETE FROM sessions WHERE user_id=? AND session_id=?",
                            (usr["id"], sid),
                        ).rowcount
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
                        th = sha256_hex(tok)
                        row = c.execute("SELECT user_id FROM sessions WHERE token_hash=?", (th,)).fetchone()
                        c.execute("DELETE FROM sessions WHERE token_hash=?", (th,))
                        if row:
                            c.execute("DELETE FROM online_clients WHERE user_id=?", (row["user_id"],))
                        c.commit()
                    finally:
                        c.close()
            self.reply(200, {"ok": True})
            return
        self.reply(404, {"ok": False, "message": "Not found"})


def resolve_target_user(conn: sqlite3.Connection, target: str) -> sqlite3.Row | None:
    t = target.strip()
    if not t:
        return None
    if t.startswith("@"):
        return conn.execute("SELECT * FROM users WHERE lower(username)=lower(?)", (t[1:],)).fetchone()
    if t.startswith("#") and t[1:].isdigit():
        return conn.execute("SELECT * FROM users WHERE id=?", (int(t[1:]),)).fetchone()
    if t.isdigit():
        return conn.execute("SELECT * FROM users WHERE id=?", (int(t),)).fetchone()
    if t.upper().startswith("NFL-"):
        return conn.execute("SELECT * FROM users WHERE upper(public_uid)=upper(?)", (t,)).fetchone()
    if "@" in t:
        return conn.execute("SELECT * FROM users WHERE lower(email)=lower(?)", (t,)).fetchone()
    return conn.execute("SELECT * FROM users WHERE lower(username)=lower(?)", (t,)).fetchone()


def fmt_dur(sec: int) -> str:
    sec = max(0, int(sec))
    h, rem = divmod(sec, 3600)
    m = rem // 60
    return f"{h}h {m}m" if h else f"{m}m"


ADMIN_HELP = """Commands:
  help                                         Show this help
  stats                                        Server & user summary
  online                                       List online users
  users [filter]                               List users (optional filter)
  user <@username|id|email|uid>                Inspect user details & stats
  edit <target> <display_name|username|email> <value>
  ban <target> [reason...]                     Ban user & lock out of app
  unban <target>                               Unban user & restore access
  kick <target>                                Revoke all sessions for user
  delete <target>                              Permanently delete user
  release <ver_code> <ver_name> [min_code] [force:0|1] [url]
"""


def handle_admin_command(args: list[str]) -> str:
    if not args:
        return ADMIN_HELP.strip()
    cmd = args[0].lower()
    rest = args[1:]
    if cmd in ("help", "?", "h"):
        return ADMIN_HELP.strip()

    ts = now_ts()
    with DB_LOCK:
        c = get_conn()
        try:
            cleanup_expired(c, ts)
            c.commit()

            if cmd == "stats":
                total_u = c.execute("SELECT COUNT(*) FROM users").fetchone()[0]
                banned_u = c.execute("SELECT COUNT(*) FROM users WHERE is_banned=1").fetchone()[0]
                sess_c = c.execute("SELECT COUNT(*) FROM sessions WHERE expires_at>?", (ts,)).fetchone()[0]
                onl_c = count_online_clients(c, ts)
                cloud_c = c.execute("SELECT COUNT(*) FROM user_cloud_data").fetchone()[0]
                return f"Users: {total_u} | Banned: {banned_u} | Cloud Backups: {cloud_c} | Active sessions: {sess_c} | Online now: {onl_c}"

            if cmd == "online":
                rows = c.execute(
                    """
                    SELECT oc.client_id, oc.user_id, oc.app_version, oc.ip_addr, oc.last_seen_at,
                           u.username, u.display_name
                    FROM online_clients oc
                    LEFT JOIN users u ON u.id = oc.user_id
                    WHERE oc.last_seen_at >= ?
                      AND (oc.user_id = 0 OR u.id IS NULL OR COALESCE(u.is_banned, 0) = 0)
                    ORDER BY oc.last_seen_at DESC
                    """,
                    (ts - ONLINE_TTL,),
                ).fetchall()
                if not rows:
                    return "No active online clients right now."
                lines = [f"Online ({len(rows)}):"]
                for r in rows:
                    who = f"@{r['username']} ({r['display_name']})" if r["username"] else f"guest:{r['client_id'][:10]}"
                    lines.append(f"  - {who} | v{r['app_version']} | ip={r['ip_addr']} | {ts - int(r['last_seen_at'])}s ago")
                return "\n".join(lines)

            if cmd == "users":
                filt = rest[0].lower() if rest else ""
                dk = today_key()
                rows = c.execute(
                    """
                    SELECT u.*, COALESCE(s.focus_seconds,0) AS fsec, COALESCE(s.study_seconds,0) AS ssec,
                           COALESCE(s.screen_time_seconds,0) AS scsec,
                           COALESCE(cd.revision, 0) AS crev
                    FROM users u
                    LEFT JOIN user_stats_daily s ON s.user_id = u.id AND s.day_key = ?
                    LEFT JOIN user_cloud_data cd ON cd.user_id = u.id
                    ORDER BY u.id DESC
                    """,
                    (dk,),
                ).fetchall()
                out = []
                for r in rows:
                    hay = f"{r['id']} {r['username']} {r['display_name']} {r['email']} {r['public_uid']}".lower()
                    if filt and filt not in hay:
                        continue
                    st = "BANNED" if int(r["is_banned"] or 0) == 1 else "ACTIVE"
                    out.append(
                        f"#{r['id']} [{st}] @{r['username']} | {r['display_name']} | {r['email']} | focus={fmt_dur(r['fsec'])} study={fmt_dur(r['ssec'])} screen={fmt_dur(r['scsec'])} rev={r['crev']}"
                    )
                return "\n".join(out) if out else "No users found."

            if cmd == "user":
                if not rest:
                    return "Usage: user <@username|id|email|uid>"
                u = resolve_target_user(c, rest[0])
                if not u:
                    return f"User not found: {rest[0]}"
                today_s, total_s = user_stats_summary(c, int(u["id"]))
                crow = c.execute("SELECT revision, data_json, updated_at FROM user_cloud_data WHERE user_id=?", (u["id"],)).fetchone()
                cloud_info = "none"
                if crow:
                    try:
                        cd = sanitize_cloud_data(json.loads(crow["data_json"] or "{}"))
                        cloud_info = f"rev={crow['revision']}, blocked_apps={len(cd['focus']['blocked_packages'])}, subjects={len(cd['study']['subjects'])}, sessions={len(cd['study']['sessions'])}, todos={len(cd['todo']['items'])}"
                    except Exception:
                        cloud_info = f"rev={crow['revision']}"
                devs = c.execute(
                    "SELECT session_id, device_name, os_version, ip_addr, last_seen_at, expires_at FROM sessions WHERE user_id=? ORDER BY last_seen_at DESC",
                    (u["id"],),
                ).fetchall()
                st = f"BANNED ({u['ban_reason'] or 'No reason'})" if int(u["is_banned"] or 0) == 1 else "ACTIVE"
                lines = [
                    f"User #{u['id']} [{st}]",
                    f"  UID:      {u['public_uid']}",
                    f"  Name:     {u['display_name']}",
                    f"  Username: @{u['username']}",
                    f"  Email:    {u['email']}",
                    f"  Today:    focus={fmt_dur(today_s['focus_seconds'])}, study={fmt_dur(today_s['study_seconds'])}, screen={fmt_dur(today_s['screen_time_seconds'])}, blocked={today_s['blocked_attempts']}, tasks={today_s['tasks_completed']}, apps={today_s['locked_apps_count']}",
                    f"  Total:    focus={fmt_dur(total_s['focus_seconds'])}, study={fmt_dur(total_s['study_seconds'])}, days={total_s['active_days']}",
                    f"  Cloud:    {cloud_info}",
                    f"  Sessions: {len(devs)}",
                ]
                for d in devs:
                    lines.append(f"    - {d['device_name']} (Android {d['os_version']}) ip={d['ip_addr']} sid={d['session_id']}")
                return "\n".join(lines)

            if cmd == "edit":
                if len(rest) < 3:
                    return "Usage: edit <target> <display_name|username|email> <new_value>"
                u = resolve_target_user(c, rest[0])
                if not u:
                    return f"User not found: {rest[0]}"
                field = rest[1].lower()
                val = " ".join(rest[2:]).strip()
                if field in ("display_name", "name"):
                    clean_v = clean_str(val, 50)
                    if not clean_v:
                        return "Error: display_name cannot be empty"
                    c.execute("UPDATE users SET display_name=?, updated_at=? WHERE id=?", (clean_v, ts, u["id"]))
                    c.commit()
                    return f"Updated user #{u['id']} display_name -> {clean_v}"
                if field in ("username", "user"):
                    uname = val.lstrip("@").strip()
                    err = username_error(uname)
                    if err:
                        return f"Error: {err}"
                    if c.execute("SELECT 1 FROM users WHERE lower(username)=lower(?) AND id!=?", (uname, u["id"])).fetchone():
                        return f"Error: username @{uname} is already taken"
                    c.execute("UPDATE users SET username=?, updated_at=? WHERE id=?", (uname, ts, u["id"]))
                    c.commit()
                    return f"Updated user #{u['id']} username -> @{uname}"
                if field == "email":
                    em = val.lower()
                    if not EMAIL_RE.match(em):
                        return "Error: invalid email"
                    if c.execute("SELECT 1 FROM users WHERE lower(email)=lower(?) AND id!=?", (em, u["id"])).fetchone():
                        return "Error: email already exists"
                    c.execute("UPDATE users SET email=?, updated_at=? WHERE id=?", (em, ts, u["id"]))
                    c.commit()
                    return f"Updated user #{u['id']} email -> {em}"
                return "Unknown field. Allowed: display_name, username, email"

            if cmd == "ban":
                if not rest:
                    return "Usage: ban <target> [reason...]"
                u = resolve_target_user(c, rest[0])
                if not u:
                    return f"User not found: {rest[0]}"
                reason = clean_str(" ".join(rest[1:]) if len(rest) > 1 else "", 180, "Account suspended by administrator")
                c.execute(
                    "UPDATE users SET is_banned=1, ban_reason=?, banned_at=?, updated_at=? WHERE id=?",
                    (reason, ts, ts, u["id"]),
                )
                c.execute("UPDATE sessions SET expires_at=0 WHERE user_id=?", (u["id"],))
                c.execute("DELETE FROM online_clients WHERE user_id=?", (u["id"],))
                c.commit()
                return f"BANNED #{u['id']} @{u['username']} | reason: {reason}"

            if cmd == "unban":
                if not rest:
                    return "Usage: unban <target>"
                u = resolve_target_user(c, rest[0])
                if not u:
                    return f"User not found: {rest[0]}"
                c.execute(
                    "UPDATE users SET is_banned=0, ban_reason='', banned_at=0, updated_at=? WHERE id=?",
                    (ts, u["id"]),
                )
                c.execute(
                    "UPDATE sessions SET expires_at=? WHERE user_id=? AND expires_at=0",
                    (ts + SESSION_TTL, u["id"]),
                )
                c.commit()
                return f"UNBANNED #{u['id']} @{u['username']}"

            if cmd == "kick":
                if not rest:
                    return "Usage: kick <target>"
                u = resolve_target_user(c, rest[0])
                if not u:
                    return f"User not found: {rest[0]}"
                cnt = c.execute("DELETE FROM sessions WHERE user_id=?", (u["id"],)).rowcount
                c.execute("DELETE FROM online_clients WHERE user_id=?", (u["id"],))
                c.commit()
                return f"Kicked #{u['id']} @{u['username']} ({cnt} session(s) revoked)"

            if cmd == "delete":
                if not rest:
                    return "Usage: delete <target>"
                u = resolve_target_user(c, rest[0])
                if not u:
                    return f"User not found: {rest[0]}"
                c.execute("DELETE FROM online_clients WHERE user_id=?", (u["id"],))
                c.execute("DELETE FROM users WHERE id=?", (u["id"],))
                c.commit()
                return f"DELETED #{u['id']} @{u['username']} ({u['email']})"

            if cmd == "release":
                if len(rest) < 2:
                    return "Usage: release <version_code> <version_name> [min_code] [force:0|1] [download_url]"
                vc = int(rest[0])
                vname = rest[1]
                mc = int(rest[2]) if len(rest) > 2 else 1
                force = 1 if (len(rest) > 3 and rest[3] in ("1", "true", "yes")) else 0
                url = rest[4] if len(rest) > 4 else ""
                c.execute(
                    "INSERT INTO app_releases (package_name, version_code, version_name, min_supported_code, download_url, changelog_en, changelog_fa, sha256, force_update, released_at) VALUES (?, ?, ?, ?, ?, '', '', '', ?, ?)",
                    (APP_PACKAGE, vc, vname, mc, url, force, ts),
                )
                c.commit()
                return f"Published release v{vname} (code={vc}, min={mc}, force={force})"

            return f"Unknown command: {cmd}. Type 'help' for commands."
        finally:
            c.close()


def admin_console_loop() -> None:
    print("Admin console ready. Type 'help' for commands.", flush=True)
    while True:
        try:
            line = sys.stdin.readline()
        except Exception:
            break
        if line == "":
            break
        line = line.strip()
        if not line:
            continue
        try:
            args = shlex.split(line)
        except Exception as e:
            print(f"Parse error: {e}", flush=True)
            continue
        try:
            print(handle_admin_command(args), flush=True)
        except Exception as e:
            print(f"Command error: {e}", flush=True)


def main() -> None:
    init_db()
    if len(sys.argv) > 1:
        print(handle_admin_command(sys.argv[1:]))
        return
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    signal.signal(signal.SIGTERM, lambda *_: threading.Thread(target=srv.shutdown, daemon=True).start())
    signal.signal(signal.SIGINT, lambda *_: threading.Thread(target=srv.shutdown, daemon=True).start())
    threading.Thread(target=admin_console_loop, daemon=True).start()
    print(f"NyFocusLock server listening on 0.0.0.0:{PORT}", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
