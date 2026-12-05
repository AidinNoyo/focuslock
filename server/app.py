#!/usr/bin/env python3
"""FocusLock auth API — Python + SQLite."""

from __future__ import annotations

import os
import secrets
import sqlite3
import time
from pathlib import Path

from flask import Flask, jsonify, request
from werkzeug.security import check_password_hash, generate_password_hash

DB_PATH = Path(__file__).resolve().parent / "focuslock.db"
app = Flask(__name__)


def db() -> sqlite3.Connection:
    conn = sqlite3.connect(DB_PATH)
    conn.row_factory = sqlite3.Row
    return conn


def init_db() -> None:
    with db() as conn:
        conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS users (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                number TEXT NOT NULL UNIQUE,
                username TEXT NOT NULL UNIQUE,
                password_hash TEXT NOT NULL,
                salt TEXT NOT NULL,
                created_at REAL NOT NULL
            );
            CREATE TABLE IF NOT EXISTS tokens (
                token TEXT PRIMARY KEY,
                user_id INTEGER NOT NULL,
                created_at REAL NOT NULL,
                FOREIGN KEY(user_id) REFERENCES users(id)
            );
            """
        )


def verify_pw(row: sqlite3.Row, password: str) -> bool:
    stored = row["password_hash"]
    if stored.startswith(("pbkdf2:", "scrypt:")):
        return check_password_hash(stored, password)
    import hashlib
    return hashlib.sha256((row["salt"] + password).encode("utf-8")).hexdigest() == stored


def user_public(row: sqlite3.Row) -> dict:
    return {"id": row["id"], "username": row["username"], "number": row["number"]}


@app.get("/api/health")
def health():
    return jsonify({"ok": True, "service": "focuslock", "ts": time.time()})


@app.post("/api/register")
def register():
    data = request.get_json(silent=True) or {}
    number = str(data.get("number", "")).strip()
    username = str(data.get("username", "")).strip()
    password = str(data.get("password", ""))

    if not number or not username or not password:
        return jsonify({"ok": False, "message": "Missing fields"}), 400
    if len(password) < 4:
        return jsonify({"ok": False, "message": "Password too short"}), 400
    if len(username) < 3:
        return jsonify({"ok": False, "message": "Username too short"}), 400

    pw_hash = generate_password_hash(password)
    try:
        with db() as conn:
            cur = conn.execute(
                "INSERT INTO users(number, username, password_hash, salt, created_at) VALUES (?,?,?,?,?)",
                (number, username, pw_hash, "", time.time()),
            )
            uid = cur.lastrowid
            token = secrets.token_urlsafe(32)
            conn.execute(
                "INSERT INTO tokens(token, user_id, created_at) VALUES (?,?,?)",
                (token, uid, time.time()),
            )
            row = conn.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone()
        return jsonify({"ok": True, "message": "Registered", "token": token, "user": user_public(row)})
    except sqlite3.IntegrityError:
        return jsonify({"ok": False, "message": "Username or number already exists"}), 409


@app.post("/api/login")
def login():
    data = request.get_json(silent=True) or {}
    identifier = str(data.get("identifier", "")).strip()
    password = str(data.get("password", ""))
    if not identifier or not password:
        return jsonify({"ok": False, "message": "Missing fields"}), 400

    with db() as conn:
        rows = conn.execute(
            "SELECT * FROM users WHERE username=? OR number=?",
            (identifier, identifier),
        ).fetchall()
        matched = next((r for r in rows if verify_pw(r, password)), None)
        if not matched:
            return jsonify({"ok": False, "message": "Invalid credentials"}), 401
        token = secrets.token_urlsafe(32)
        conn.execute(
            "INSERT INTO tokens(token, user_id, created_at) VALUES (?,?,?)",
            (token, matched["id"], time.time()),
        )
    return jsonify({"ok": True, "message": "OK", "token": token, "user": user_public(matched)})


@app.post("/api/logout")
def logout():
    auth = request.headers.get("Authorization", "")
    token = auth.replace("Bearer", "").strip()
    if token:
        with db() as conn:
            conn.execute("DELETE FROM tokens WHERE token=?", (token,))
    return jsonify({"ok": True})


@app.get("/api/me")
def me():
    auth = request.headers.get("Authorization", "")
    token = auth.replace("Bearer", "").strip()
    if not token:
        return jsonify({"ok": False, "message": "Unauthorized"}), 401
    with db() as conn:
        row = conn.execute(
            """
            SELECT u.* FROM tokens t
            JOIN users u ON u.id = t.user_id
            WHERE t.token = ?
            """,
            (token,),
        ).fetchone()
        if not row:
            return jsonify({"ok": False, "message": "Unauthorized"}), 401
    return jsonify({"ok": True, "user": user_public(row)})


if __name__ == "__main__":
    init_db()
    host = os.environ.get("HOST", "0.0.0.0")
    port = int(os.environ.get("PORT", "8080"))
    debug = os.environ.get("FLASK_DEBUG", "0") == "1"
    print(f"FocusLock API on http://{host}:{port}  db={DB_PATH}  debug={debug}")
    app.run(host=host, port=port, debug=debug)
