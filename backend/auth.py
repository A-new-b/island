"""Lightweight user account authentication (scrypt password hashing + SQLite sessions)."""
import hashlib
import hmac
import os
import re
import secrets
import sqlite3

from fastapi import HTTPException

from storage import get_user_state, now_iso, save_user_state

USERNAME_RE = re.compile(r"^[A-Za-z0-9_\-\u4e00-\u9fff]{2,24}$")


def hash_password(password: str) -> str:
    salt = secrets.token_bytes(16)
    dk = hashlib.scrypt(password.encode("utf-8"), salt=salt, n=2**14, r=8, p=1, dklen=32)
    return f"scrypt${salt.hex()}${dk.hex()}"


def verify_password(password: str, stored: str) -> bool:
    try:
        algo, salt_hex, dk_hex = stored.split("$", 2)
        if algo != "scrypt":
            return False
        salt = bytes.fromhex(salt_hex)
        expected = bytes.fromhex(dk_hex)
        dk = hashlib.scrypt(password.encode("utf-8"), salt=salt, n=2**14, r=8, p=1, dklen=32)
        return hmac.compare_digest(dk, expected)
    except (ValueError, TypeError):
        return False


def create_session(db: sqlite3.Connection, user_id: int) -> str:
    token = "isl_" + secrets.token_urlsafe(32)
    ts = now_iso()
    with db:
        db.execute(
            "INSERT INTO sessions (token, user_id, created_at, last_used_at) VALUES (?,?,?,?)",
            (token, user_id, ts, ts),
        )
    return token


def ensure_user(db: sqlite3.Connection, username: str, password: str, role: str = "user") -> dict:
    """Idempotently create an account (used for admin & test user provisioning)."""
    row = db.execute(
        "SELECT id, username, role FROM users WHERE LOWER(username) = LOWER(?)",
        (username,),
    ).fetchone()
    if row:
        if role == "admin" and row["role"] != "admin":
            with db:
                db.execute("UPDATE users SET role='admin' WHERE id=?", (row["id"],))
        return {"id": row["id"], "username": row["username"], "role": role if role == "admin" else row["role"], "created": False}

    pw_hash = hash_password(password)
    ts = now_iso()
    with db:
        cur = db.execute(
            "INSERT INTO users (username, password_hash, role, created_at) VALUES (?,?,?,?)",
            (username, pw_hash, role, ts),
        )
        user_id = cur.lastrowid
    save_user_state(db, user_id, {})
    return {"id": user_id, "username": username, "role": role, "created": True}


def register_user(db: sqlite3.Connection, username: str, password: str, invite_code: str = "") -> dict:
    allow = (os.getenv("ISLAND_ALLOW_REGISTER") or "true").strip().lower() in ("1", "true", "yes", "on")
    user_count = db.execute("SELECT COUNT(*) FROM users").fetchone()[0]
    if not allow and user_count > 0:
        raise HTTPException(403, "服务器已关闭新用户注册")

    required_invite = (os.getenv("ISLAND_INVITE_CODE") or "").strip()
    if required_invite and not secrets.compare_digest(invite_code.strip(), required_invite):
        raise HTTPException(403, "邀请码不正确")

    uname = username.strip()
    if not USERNAME_RE.match(uname):
        raise HTTPException(400, "用户名需为 2-24 位中文、字母、数字或下划线")
    if len(password) < 6 or len(password) > 128:
        raise HTTPException(400, "密码长度需在 6-128 位之间")

    exists = db.execute("SELECT id FROM users WHERE LOWER(username) = LOWER(?)", (uname,)).fetchone()
    if exists:
        raise HTTPException(409, "该用户名已被注册")

    role = "admin" if user_count == 0 else "user"
    pw_hash = hash_password(password)
    ts = now_iso()
    with db:
        cur = db.execute(
            "INSERT INTO users (username, password_hash, role, created_at) VALUES (?,?,?,?)",
            (uname, pw_hash, role, ts),
        )
        user_id = cur.lastrowid
    state = save_user_state(db, user_id, {})
    token = create_session(db, user_id)
    return {"token": token, "user": {"id": user_id, "username": uname, "role": role}, "state": state}


def login_user(db: sqlite3.Connection, username: str, password: str) -> dict:
    uname = username.strip()
    row = db.execute(
        "SELECT id, username, password_hash, role FROM users WHERE LOWER(username) = LOWER(?)",
        (uname,),
    ).fetchone()
    if not row or not verify_password(password, row["password_hash"]):
        raise HTTPException(401, "用户名或密码不正确")
    token = create_session(db, row["id"])
    state = get_user_state(db, row["id"])
    return {
        "token": token,
        "user": {"id": row["id"], "username": row["username"], "role": row["role"]},
        "state": state,
    }


def logout_session(db: sqlite3.Connection, token: str) -> None:
    if not token:
        return
    with db:
        db.execute("DELETE FROM sessions WHERE token = ?", (token,))


def resolve_session(db: sqlite3.Connection, token: str) -> dict | None:
    if not token:
        return None
    row = db.execute(
        """
        SELECT s.token, u.id, u.username, u.role
        FROM sessions s
        JOIN users u ON u.id = s.user_id
        WHERE s.token = ?
        """,
        (token,),
    ).fetchone()
    if not row:
        return None
    with db:
        db.execute("UPDATE sessions SET last_used_at = ? WHERE token = ?", (now_iso(), token))
    return {"id": row["id"], "username": row["username"], "role": row["role"], "token": row["token"]}
