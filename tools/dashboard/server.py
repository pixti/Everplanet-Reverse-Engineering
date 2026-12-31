#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
EverPlanet Local Autonomous Pipeline Control Dashboard Server
=============================================================
Zero-dependency Python 3 stdlib HTTP server (`ThreadingHTTPServer` bound strictly
to `127.0.0.1`) providing read-only pipeline telemetry and safe CSRF-protected
control flags compatible 100% with `automation/eternal_watchdog.ps1` and `ep-ctl.ps1`.
"""

from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
import datetime as dt
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import webbrowser
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any


DASHBOARD_DIR = Path(__file__).resolve().parent
DEFAULT_PROJECT_ROOT = DASHBOARD_DIR.parent.parent
DEFAULT_AUTOMATION_ROOT = DEFAULT_PROJECT_ROOT / "automation"
DEFAULT_SERVER_ROOT = Path(r"F:\dev\EverPlanet_Server")
DEFAULT_ORACLES_DIR = DEFAULT_PROJECT_ROOT / "tools" / "qa_oracles" / "results"

BOARD_ALLOWLIST = {
    "QUEUE": "QUEUE.md",
    "QUEUE.MD": "QUEUE.md",
    "WORK": "WORK.md",
    "WORK.MD": "WORK.md",
    "REVIEW": "REVIEW.md",
    "REVIEW.MD": "REVIEW.md",
    "DONE": "DONE.md",
    "DONE.MD": "DONE.md",
    "BLOCKED": "BLOCKED.md",
    "BLOCKED.MD": "BLOCKED.md",
    "LIVE_TEST": "LIVE_TEST.md",
    "LIVE_TEST.MD": "LIVE_TEST.md",
    "PLAN_PROPOSAL": "PLAN_PROPOSAL.md",
    "PLAN_PROPOSAL.MD": "PLAN_PROPOSAL.md",
}

CONTROL_FLAGS = ("PAUSE", "STOP", "RESUME", "SKIP")
SAFE_ID_RE = re.compile(r"^[A-Za-z0-9._-]+$")
LOG_NAME_RE = re.compile(r"^watchdog-\d{8}\.log$")
MAX_DIFF_CHARS = 1_500_000


# ─────────────────────────── Windows Process Liveness ───────────────────────────

if os.name == "nt":
    _kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    _OpenProcess = _kernel32.OpenProcess
    _OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
    _OpenProcess.restype = wintypes.HANDLE

    _GetExitCodeProcess = _kernel32.GetExitCodeProcess
    _GetExitCodeProcess.argtypes = [wintypes.HANDLE, ctypes.POINTER(wintypes.DWORD)]
    _GetExitCodeProcess.restype = wintypes.BOOL

    _QueryFullProcessImageNameW = _kernel32.QueryFullProcessImageNameW
    _QueryFullProcessImageNameW.argtypes = [
        wintypes.HANDLE,
        wintypes.DWORD,
        wintypes.LPWSTR,
        ctypes.POINTER(wintypes.DWORD),
    ]
    _QueryFullProcessImageNameW.restype = wintypes.BOOL

    _CloseHandle = _kernel32.CloseHandle
    _CloseHandle.argtypes = [wintypes.HANDLE]
    _CloseHandle.restype = wintypes.BOOL

    _PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
    _STILL_ACTIVE = 259


def check_pid_process(pid: int) -> dict[str, Any]:
    """Check if PID is alive and whether it is a PowerShell watchdog process."""
    if pid <= 0:
        return {"pid": pid, "pid_exists": False, "alive": False, "process_name": None}

    if os.name != "nt":
        try:
            os.kill(pid, 0)
            return {"pid": pid, "pid_exists": True, "alive": True, "process_name": "posix"}
        except OSError:
            return {"pid": pid, "pid_exists": False, "alive": False, "process_name": None}

    handle = _OpenProcess(_PROCESS_QUERY_LIMITED_INFORMATION, False, pid)
    if not handle:
        return {"pid": pid, "pid_exists": False, "alive": False, "process_name": None}
    try:
        exit_code = wintypes.DWORD(0)
        if not _GetExitCodeProcess(handle, ctypes.byref(exit_code)) or exit_code.value != _STILL_ACTIVE:
            return {"pid": pid, "pid_exists": False, "alive": False, "process_name": None}

        buf_len = wintypes.DWORD(1024)
        buf = ctypes.create_unicode_buffer(1024)
        proc_name = ""
        if _QueryFullProcessImageNameW(handle, 0, buf, ctypes.byref(buf_len)):
            proc_name = Path(buf.value).stem.lower()
        # Match ep-ctl.ps1: $pr.ProcessName -match 'powershell|pwsh'
        is_watchdog = bool(re.search(r"powershell|pwsh", proc_name, re.IGNORECASE))
        return {
            "pid": pid,
            "pid_exists": True,
            "alive": is_watchdog,
            "process_name": proc_name or None,
        }
    finally:
        _CloseHandle(handle)


# ─────────────────────────── Safe Concurrent File I/O ───────────────────────────

def read_text_safe(path: Path, max_bytes: int | None = None, tail: bool = False) -> str:
    """
    Concurrent-safe UTF-8 reader (errors='replace', strips UTF-8 BOM).
    Retries briefly on transient Windows File.Replace locks.
    """
    for attempt in range(3):
        try:
            if not path.is_file():
                return ""
            with open(path, "rb") as f:
                if max_bytes is not None and max_bytes > 0:
                    f.seek(0, os.SEEK_END)
                    size = f.tell()
                    if tail and size > max_bytes:
                        f.seek(size - max_bytes, os.SEEK_SET)
                        raw = f.read(max_bytes)
                        # Align to next newline when reading tail mid-line
                        nl = raw.find(b"\n")
                        if nl != -1 and nl + 1 < len(raw):
                            raw = raw[nl + 1 :]
                    else:
                        f.seek(0, os.SEEK_SET)
                        raw = f.read(max_bytes)
                else:
                    raw = f.read()
            return raw.decode("utf-8-sig", errors="replace")
        except (PermissionError, OSError):
            if attempt < 2:
                time.sleep(0.015)
            else:
                return ""
    return ""


def file_mtime_iso(path: Path) -> str | None:
    try:
        st = path.stat()
        return dt.datetime.fromtimestamp(st.st_mtime).strftime("%Y-%m-%dT%H:%M:%S")
    except OSError:
        return None


def parse_iso_dt(value: Any) -> dt.datetime | None:
    if not value or not isinstance(value, str):
        return None
    s = value.strip()
    if not s:
        return None
    if s.endswith("Z"):
        s = s[:-1] + "+00:00"
    try:
        return dt.datetime.fromisoformat(s)
    except ValueError:
        return None


def seconds_until(iso_str: Any) -> int:
    target = parse_iso_dt(iso_str)
    if target is None:
        return 0
    now = dt.datetime.now(target.tzinfo) if target.tzinfo else dt.datetime.now()
    diff = (target - now).total_seconds()
    return max(0, int(round(diff)))


def seconds_since(iso_str: Any) -> int:
    started = parse_iso_dt(iso_str)
    if started is None:
        return 0
    now = dt.datetime.now(started.tzinfo) if started.tzinfo else dt.datetime.now()
    diff = (now - started).total_seconds()
    return max(0, int(round(diff)))


def version_key(task_id: str) -> tuple[int, ...]:
    parts = []
    for tok in str(task_id).split("."):
        if tok.isdigit():
            parts.append(int(tok))
        else:
            m = re.match(r"^(\d+)", tok)
            parts.append(int(m.group(1)) if m else 0)
    return tuple(parts)


# ─────────────────────────── Config & Board Parsers ───────────────────────────

DEFAULT_CONFIG_META: dict[str, Any] = {
    "project_root": str(DEFAULT_PROJECT_ROOT),
    "server_root": str(DEFAULT_SERVER_ROOT),
    "main_branch": "master",
    "max_attempts": 3,
    "max_consecutive_blocked": 3,
    "max_consecutive_infra_errors": 6,
    "use_briefs": True,
    "timeouts": {
        "ImplementMin": 100,
        "QaMin": 50,
        "PlanMin": 40,
        "BriefMin": 25,
        "GateMin": 40,
        "VersionMin": 2,
    },
    "providers": [
        {"name": "claude", "role": "implement", "chain_order": None, "enabled": True},
        {"name": "agy", "role": "qa", "chain_order": 1, "enabled": True},
        {"name": "gemini-cli", "role": "qa", "chain_order": 2, "enabled": True},
        {"name": "gemini-aistudio", "role": "qa", "chain_order": 3, "enabled": False},
    ],
}


def _find_balanced_span(text: str, open_idx: int, open_ch: str, close_ch: str) -> tuple[str, int] | None:
    """Extract content inside balanced open_ch..close_ch while ignoring quoted literals."""
    if open_idx < 0 or open_idx >= len(text) or text[open_idx] != open_ch:
        return None
    depth = 0
    in_sq = False
    in_dq = False
    i = open_idx
    n = len(text)
    while i < n:
        ch = text[i]
        if in_sq:
            if ch == "'":
                if i + 1 < n and text[i + 1] == "'":
                    i += 2
                    continue
                in_sq = False
        elif in_dq:
            if ch == "`" and i + 1 < n:
                i += 2
                continue
            if ch == '"':
                in_dq = False
        else:
            if ch == "'":
                in_sq = True
            elif ch == '"':
                in_dq = True
            elif ch == open_ch:
                depth += 1
            elif ch == close_ch:
                depth -= 1
                if depth == 0:
                    return text[open_idx + 1 : i], i + 1
        i += 1
    return None


def parse_config_psd1(config_path: Path) -> dict[str, Any]:
    """Lightweight read-only parser for automation/config.psd1 (quote & comment safe)."""
    cfg = json.loads(json.dumps(DEFAULT_CONFIG_META))
    raw_txt = read_text_safe(config_path)
    if not raw_txt:
        return cfg

    # Strip PowerShell comments (# ...) while keeping single/double-quoted string literals intact
    txt = re.sub(r"('[^']*'|\"[^\"]*\")|#[^\r\n]*", lambda m: m.group(1) or "", raw_txt)

    m = re.search(r"(?m)^\s*ServerRoot\s*=\s*'([^']+)'", txt)
    if m:
        cfg["server_root"] = m.group(1).strip()
    m = re.search(r"(?m)^\s*ProjectRoot\s*=\s*'([^']+)'", txt)
    if m:
        cfg["project_root"] = m.group(1).strip()
    m = re.search(r"(?m)^\s*MainBranch\s*=\s*'([^']+)'", txt)
    if m:
        cfg["main_branch"] = m.group(1).strip()

    for ps_key, py_key in (
        ("MaxAttempts", "max_attempts"),
        ("MaxConsecutiveBlocked", "max_consecutive_blocked"),
        ("MaxConsecutiveInfraErrors", "max_consecutive_infra_errors"),
    ):
        m = re.search(rf"(?m)^\s*{ps_key}\s*=\s*(\d+)", txt)
        if m:
            cfg[py_key] = int(m.group(1))

    m = re.search(r"(?m)^\s*UseBriefs\s*=\s*\$(true|false)", txt, re.IGNORECASE)
    if m:
        cfg["use_briefs"] = m.group(1).lower() == "true"

    m_to = re.search(r"Timeouts\s*=\s*@\{([^}]+)\}", txt)
    if m_to:
        for km in re.finditer(r"(\w+)\s*=\s*(\d+)", m_to.group(1)):
            cfg["timeouts"][km.group(1)] = int(km.group(2))

    providers: list[dict[str, Any]] = []
    impl_hdr = re.search(r"Implementer\s*=\s*@\{", txt)
    if impl_hdr:
        span = _find_balanced_span(txt, impl_hdr.end() - 1, "{", "}")
        if span:
            block = span[0]
            nm = re.search(r"Name\s*=\s*'([^']+)'", block)
            en = re.search(r"Enabled\s*=\s*\$(true|false)", block, re.IGNORECASE)
            if nm:
                providers.append({
                    "name": nm.group(1),
                    "role": "implement",
                    "chain_order": None,
                    "enabled": False if (en and en.group(1).lower() == "false") else True,
                })

    qa_hdr = re.search(r"QaChain\s*=\s*@\(", txt)
    if qa_hdr:
        qa_span = _find_balanced_span(txt, qa_hdr.end() - 1, "(", ")")
        if qa_span:
            qa_body = qa_span[0]
            pos = 0
            order = 0
            while pos < len(qa_body):
                m_at = re.search(r"@\{", qa_body[pos:])
                if not m_at:
                    break
                brace_open = pos + m_at.end() - 1
                sub_span = _find_balanced_span(qa_body, brace_open, "{", "}")
                if not sub_span:
                    break
                block, pos = sub_span
                nm = re.search(r"Name\s*=\s*'([^']+)'", block)
                if not nm:
                    continue
                order += 1
                en = re.search(r"Enabled\s*=\s*\$(true|false)", block, re.IGNORECASE)
                providers.append({
                    "name": nm.group(1),
                    "role": "qa",
                    "chain_order": order,
                    "enabled": False if (en and en.group(1).lower() == "false") else True,
                })

    if providers:
        cfg["providers"] = providers
    return cfg


def parse_queue_markdown(text: str) -> list[dict[str, Any]]:
    """
    Exact Python port of `Read-TaskBlocks` in `eternal_watchdog.ps1` (lines 446-468),
    also preserving acceptance bullet strings for UI display.
    """
    cleaned = re.sub(r"(?s)<!--.*?-->", "", text or "")
    blocks: list[dict[str, Any]] = []
    cur: dict[str, Any] | None = None
    in_accept = False

    for line in re.split(r"\r?\n", cleaned):
        m_head = re.match(r"^##\s+(\d+(?:\.\d+)+)\s*\|\s*(.+?)\s*$", line)
        if m_head:
            if cur is not None:
                blocks.append(cur)
            cur = {
                "id": m_head.group(1),
                "title": m_head.group(2),
                "deps": [],
                "verify": "AUTO",
                "evidence": [],
                "accept": 0,
                "accept_items": [],
                "_lines": [line],
            }
            in_accept = False
            continue

        if cur is None:
            continue

        if re.match(r"^#{1,2}\s", line):
            blocks.append(cur)
            cur = None
            in_accept = False
            continue

        cur["_lines"].append(line)

        m_deps = re.match(r"^\s*-\s*deps:\s*(.*)$", line)
        m_ver = re.match(r"^\s*-\s*verify:\s*(\w+)", line)
        m_ev = re.match(r"^\s*-\s*evidence:\s*(.*)$", line)
        m_acc = re.match(r"^\s*-\s*accept:\s*(.*)$", line)

        if m_deps:
            tokens = re.split(r"[,\s]+", m_deps.group(1).strip())
            cur["deps"] = [t for t in tokens if re.match(r"^\d+(\.\d+)+$", t)]
            in_accept = False
        elif m_ver:
            cur["verify"] = m_ver.group(1).upper()
            in_accept = False
        elif m_ev:
            ev_items = [e.strip() for e in re.split(r"\s*,\s*", m_ev.group(1)) if e.strip()]
            cur["evidence"] = ev_items
            in_accept = False
        elif m_acc:
            in_accept = True
            inline = m_acc.group(1).strip()
            if inline:
                cur["accept"] += 1
                cur["accept_items"].append(inline)
        elif in_accept and re.match(r"^\s{2,}[-*]\s+\S", line):
            cur["accept"] += 1
            cur["accept_items"].append(re.sub(r"^\s*[-*]\s+", "", line).strip())

    if cur is not None:
        blocks.append(cur)

    for b in blocks:
        b["spec"] = "\n".join(b.pop("_lines")).strip()

    return blocks


def parse_live_test_markdown(text: str) -> dict[str, Any]:
    """Extract checklist metrics from LIVE_TEST.md."""
    if not text.strip():
        return {"sections": [], "total_checks": 0, "done_checks": 0}
    sections: list[dict[str, Any]] = []
    cur: dict[str, Any] | None = None
    total_checks = 0
    done_checks = 0
    for line in re.split(r"\r?\n", text):
        mh = re.match(r"^##\s+(.+?)\s*$", line)
        if mh:
            if cur:
                sections.append(cur)
            cur = {"heading": mh.group(1), "items": []}
            continue
        mc = re.match(r"^\s*-\s*\[([ xX])\]\s*(.+)$", line)
        if mc:
            checked = mc.group(1).lower() == "x"
            total_checks += 1
            if checked:
                done_checks += 1
            item = {"checked": checked, "text": mc.group(2).strip()}
            if cur is None:
                cur = {"heading": "일반 항목", "items": []}
            cur["items"].append(item)
    if cur:
        sections.append(cur)
    return {"sections": sections, "total_checks": total_checks, "done_checks": done_checks}


def extract_review_verdict(text: str) -> str | None:
    for line in re.split(r"\r?\n", text):
        s = line.strip()
        if not s:
            continue
        m = re.match(r"^\W*STATUS:\W*(PASS|FAIL|BLOCKED|PENDING)\b", s, re.IGNORECASE)
        return m.group(1).upper() if m else None
    return None


def extract_work_header(text: str) -> dict[str, str | None]:
    info: dict[str, str | None] = {"result": None, "task": None, "turn": None, "summary": None}
    for line in re.split(r"\r?\n", text)[:12]:
        if m := re.match(r"^\W*RESULT:\W*(\w+)", line, re.IGNORECASE):
            info["result"] = m.group(1).upper()
        elif m := re.match(r"^\W*TASK:\W*([\d.]+)", line, re.IGNORECASE):
            info["task"] = m.group(1)
        elif m := re.match(r"^\W*TURN:\W*([\w-]+)", line, re.IGNORECASE):
            info["turn"] = m.group(1)
        elif m := re.match(r"^\W*SUMMARY:\s*\**\s*(.+)$", line, re.IGNORECASE):
            info["summary"] = m.group(1).strip()
    return info


# ─────────────────────────── State & Telemetry Collector ───────────────────────────

class PipelineContext:
    def __init__(
        self,
        automation_root: Path,
        server_root: Path | None = None,
        oracles_dir: Path | None = None,
    ) -> None:
        self.automation_root = automation_root.resolve()
        self.config_path = self.automation_root / "config.psd1"
        cfg = parse_config_psd1(self.config_path)
        self.server_root = (server_root or Path(cfg["server_root"])).resolve()
        if oracles_dir is not None:
            self.oracles_dir = oracles_dir.resolve()
        else:
            proj = Path(cfg["project_root"])
            if not proj.exists():
                proj = self.automation_root.parent
            self.oracles_dir = (proj / "tools" / "qa_oracles" / "results").resolve()

        self._git_lock = threading.Lock()
        self._git_cache_ts = 0.0
        self._git_cache_data: dict[str, Any] | None = None

    @property
    def board_dir(self) -> Path:
        return self.automation_root / "board"

    @property
    def state_dir(self) -> Path:
        return self.automation_root / "state"

    @property
    def control_dir(self) -> Path:
        return self.automation_root / "control"

    @property
    def archive_dir(self) -> Path:
        return self.automation_root / "archive"

    @property
    def logs_dir(self) -> Path:
        return self.automation_root / "logs"

    @property
    def briefs_dir(self) -> Path:
        return self.board_dir / "briefs"

    def load_state_json(self) -> tuple[bool, dict[str, Any], str | None]:
        """
        Read state/state.json with fallback to state/state.json.bak, matching Load-State
        in eternal_watchdog.ps1. Never writes to disk.
        """
        state_file = self.state_dir / "state.json"
        bak_file = self.state_dir / "state.json.bak"
        default_state: dict[str, Any] = {
            "version": 1,
            "phase": "SELECT",
            "task": None,
            "done": [],
            "live_pending": [],
            "blocked": [],
            "briefs_tried": [],
            "providers": {},
            "counters": {
                "consecutive_blocked": 0,
                "consecutive_infra": 0,
                "plan_failures": 0,
                "turn_seq": 0,
            },
            "baseline_tests": None,
            "versions": {},
            "halt_reason": None,
            "halted_from": None,
            "waiting": None,
            "running": None,
            "updated": None,
        }

        if not state_file.is_file() and not bak_file.is_file():
            return False, default_state, None

        for candidate, source_label in ((state_file, None), (bak_file, "recovered_from_bak")):
            raw = read_text_safe(candidate)
            if not raw.strip():
                continue
            try:
                parsed = json.loads(raw)
                if isinstance(parsed, dict) and "phase" in parsed:
                    merged = dict(default_state)
                    merged.update(parsed)
                    for list_key in ("done", "live_pending", "blocked", "briefs_tried"):
                        val = merged.get(list_key)
                        if val is None:
                            merged[list_key] = []
                        elif not isinstance(val, list):
                            merged[list_key] = [val]
                    counters = dict(default_state["counters"])
                    if isinstance(merged.get("counters"), dict):
                        counters.update(merged["counters"])
                    merged["counters"] = counters
                    if not isinstance(merged.get("providers"), dict):
                        merged["providers"] = {}
                    if not isinstance(merged.get("versions"), dict):
                        merged["versions"] = {}
                    return True, merged, source_label
            except json.JSONDecodeError:
                continue

        return True, default_state, "corrupt_state_files"

    def get_watchdog_liveness(self) -> dict[str, Any]:
        pid_file = self.state_dir / "watchdog.pid"
        raw = read_text_safe(pid_file).strip()
        if not raw:
            return {"pid_file_exists": False, "pid": None, "pid_exists": False, "alive": False, "process_name": None}
        try:
            pid = int(raw)
        except ValueError:
            return {"pid_file_exists": True, "pid": None, "pid_exists": False, "alive": False, "process_name": None}
        res = check_pid_process(pid)
        res["pid_file_exists"] = True
        return res

    def get_control_flags(self) -> dict[str, str]:
        flags: dict[str, str] = {}
        if not self.control_dir.is_dir():
            return flags
        for name in CONTROL_FLAGS:
            fp = self.control_dir / name
            if fp.is_file():
                flags[name] = read_text_safe(fp, max_bytes=256).strip() or (file_mtime_iso(fp) or "active")
        return flags

    def get_recent_events(self, limit: int = 60) -> list[dict[str, Any]]:
        ev_file = self.state_dir / "events.jsonl"
        txt = read_text_safe(ev_file, max_bytes=256 * 1024, tail=True)
        if not txt.strip():
            return []
        events: list[dict[str, Any]] = []
        for line in re.split(r"\r?\n", txt):
            s = line.strip()
            if not s or not s.startswith("{"):
                continue
            try:
                obj = json.loads(s)
                if isinstance(obj, dict):
                    events.append(obj)
            except json.JSONDecodeError:
                continue
        return list(reversed(events[-limit:]))

    def _run_git_readonly(self, args: list[str]) -> tuple[int, str]:
        if not self.server_root.is_dir() or not (self.server_root / ".git").exists():
            return 1, ""
        safe_dir = str(self.server_root).replace("\\", "/")
        cmd = [
            "git.exe" if os.name == "nt" else "git",
            "--no-optional-locks",
            "-c",
            f"safe.directory={safe_dir}",
            "-C",
            str(self.server_root),
            *args,
        ]
        env = os.environ.copy()
        env["GIT_TERMINAL_PROMPT"] = "0"
        creationflags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        try:
            proc = subprocess.run(
                cmd,
                capture_output=True,
                timeout=5,
                env=env,
                creationflags=creationflags,
            )
            out = proc.stdout.decode("utf-8", errors="replace").strip()
            return proc.returncode, out
        except (OSError, subprocess.SubprocessError):
            return 1, ""

    def get_git_summary(self) -> dict[str, Any]:
        now = time.monotonic()
        with self._git_lock:
            if self._git_cache_data is not None and (now - self._git_cache_ts) < 1.5:
                return self._git_cache_data

        if not self.server_root.is_dir() or not (self.server_root / ".git").exists():
            empty = {
                "available": False,
                "server_root": str(self.server_root),
                "head_branch": None,
                "commits": [],
                "task_tags": [],
                "blocked_branches": [],
                "wip_branches": [],
            }
            with self._git_lock:
                self._git_cache_ts = now
                self._git_cache_data = empty
            return empty

        rc_head, head_branch = self._run_git_readonly(["rev-parse", "--abbrev-ref", "HEAD"])
        rc_log, raw_log = self._run_git_readonly([
            "log",
            "-n",
            "15",
            "--date=iso-strict",
            "--pretty=format:%H%x1f%h%x1f%ad%x1f%an%x1f%D%x1f%s",
        ])
        commits: list[dict[str, Any]] = []
        if rc_log == 0 and raw_log:
            for line in raw_log.splitlines():
                parts = line.split("\x1f")
                if len(parts) >= 6:
                    refs = [r.strip() for r in parts[4].split(",") if r.strip()]
                    commits.append({
                        "hash": parts[0],
                        "short": parts[1],
                        "date": parts[2],
                        "author": parts[3],
                        "refs": refs,
                        "subject": parts[5],
                    })

        rc_refs, raw_refs = self._run_git_readonly([
            "for-each-ref",
            "--sort=-creatordate",
            "--format=%(refname)%x1f%(refname:short)%x1f%(objectname:short)%x1f%(creatordate:iso-strict)%x1f%(subject)",
            "refs/tags/task/",
            "refs/heads/blocked/",
            "refs/heads/wip/",
        ])
        task_tags: list[dict[str, str]] = []
        blocked_branches: list[dict[str, str]] = []
        wip_branches: list[dict[str, str]] = []
        if rc_refs == 0 and raw_refs:
            for line in raw_refs.splitlines():
                parts = line.split("\x1f")
                if len(parts) < 5:
                    continue
                full_ref, short_ref, sha, cdate, subj = parts[:5]
                entry = {"name": short_ref, "short": sha, "date": cdate, "subject": subj}
                if full_ref.startswith("refs/tags/task/"):
                    entry["task_id"] = short_ref[len("task/") :]
                    task_tags.append(entry)
                elif full_ref.startswith("refs/heads/blocked/"):
                    raw_tid = short_ref[len("blocked/") :]
                    entry["task_id"] = re.sub(r"-\d{14}$", "", raw_tid)
                    blocked_branches.append(entry)
                elif full_ref.startswith("refs/heads/wip/"):
                    entry["task_id"] = short_ref[len("wip/") :]
                    wip_branches.append(entry)

        result = {
            "available": rc_head == 0 or rc_log == 0,
            "server_root": str(self.server_root),
            "head_branch": head_branch if rc_head == 0 else None,
            "commits": commits,
            "task_tags": task_tags,
            "blocked_branches": blocked_branches,
            "wip_branches": wip_branches,
        }
        with self._git_lock:
            self._git_cache_ts = now
            self._git_cache_data = result
        return result

    def get_archive_index(self, title_lookup: dict[str, str] | None = None) -> list[dict[str, Any]]:
        """List archived tasks & attempts, plus tasks that already have briefs."""
        title_map = title_lookup or {}
        if not title_map:
            for q in parse_queue_markdown(read_text_safe(self.board_dir / "QUEUE.md")):
                title_map[q["id"]] = q["title"]

        task_ids: set[str] = set()
        if self.archive_dir.is_dir():
            try:
                for child in self.archive_dir.iterdir():
                    if child.is_dir() and not child.name.startswith(".") and SAFE_ID_RE.match(child.name):
                        if child.name != "_plan":
                            task_ids.add(child.name)
            except OSError:
                pass
        if self.briefs_dir.is_dir():
            try:
                for bf in self.briefs_dir.glob("*.md"):
                    if SAFE_ID_RE.match(bf.stem):
                        task_ids.add(bf.stem)
            except OSError:
                pass

        items: list[dict[str, Any]] = []
        for tid in sorted(task_ids, key=version_key):
            tdir = self.archive_dir / tid
            brief_file = self.briefs_dir / f"{tid}.md"
            final_patch = tdir / "final.patch"
            attempts: list[dict[str, Any]] = []

            if tdir.is_dir():
                attempt_dirs = []
                try:
                    for ad in tdir.iterdir():
                        m = re.match(r"^attempt-(\d+)$", ad.name)
                        if ad.is_dir() and m:
                            attempt_dirs.append((int(m.group(1)), ad))
                except OSError:
                    pass
                for num, ad in sorted(attempt_dirs, key=lambda x: x[0]):
                    diff_p = ad / "attempt.diff"
                    gate_p = ad / "gate.txt"
                    work_files = sorted(ad.glob("work-*.md"), key=lambda p: p.stat().st_mtime if p.exists() else 0)
                    rev_files = sorted(ad.glob("review-*.md"), key=lambda p: p.stat().st_mtime if p.exists() else 0)
                    verdict = None
                    if rev_files:
                        verdict = extract_review_verdict(read_text_safe(rev_files[-1], max_bytes=4096))
                    diff_bytes = diff_p.stat().st_size if diff_p.is_file() else 0
                    attempts.append({
                        "attempt": ad.name,
                        "num": num,
                        "updated": file_mtime_iso(rev_files[-1] if rev_files else (gate_p if gate_p.is_file() else ad)),
                        "has_diff": diff_p.is_file(),
                        "diff_bytes": diff_bytes,
                        "has_gate": gate_p.is_file(),
                        "has_work": bool(work_files),
                        "has_review": bool(rev_files),
                        "verdict": verdict,
                    })

            items.append({
                "task": tid,
                "title": title_map.get(tid, ""),
                "has_brief": brief_file.is_file(),
                "has_final_patch": final_patch.is_file(),
                "attempts": attempts,
            })

        return items

    def get_archive_attempt(self, task_id: str, attempt_raw: str) -> dict[str, Any] | None:
        if not SAFE_ID_RE.match(task_id) or not SAFE_ID_RE.match(attempt_raw):
            return None
        attempt_name = f"attempt-{attempt_raw}" if attempt_raw.isdigit() else attempt_raw
        if not re.match(r"^attempt-\d+$", attempt_name):
            return None

        tdir = (self.archive_dir / task_id).resolve()
        adir = (tdir / attempt_name).resolve()
        if self.archive_dir.resolve() not in adir.parents:
            return None

        brief_path = (self.briefs_dir / f"{task_id}.md").resolve()
        brief_txt = read_text_safe(brief_path) if brief_path.is_file() else ""
        final_patch_path = tdir / "final.patch"
        final_patch_txt = read_text_safe(final_patch_path, max_bytes=MAX_DIFF_CHARS) if final_patch_path.is_file() else ""

        if not adir.is_dir():
            # Allow inspecting brief / final.patch even if attempt-1 hasn't been created yet
            if not brief_txt and not final_patch_txt:
                return None
            return {
                "ok": True,
                "task": task_id,
                "attempt": attempt_name,
                "exists": False,
                "attempt.diff": "",
                "diff": "",
                "diff_truncated": False,
                "gate.txt": "",
                "gate": "",
                "work": "",
                "work_file": None,
                "review": "",
                "review_file": None,
                "verdict": None,
                "brief": brief_txt,
                "final_patch": final_patch_txt,
                "files": [],
            }

        diff_path = adir / "attempt.diff"
        diff_txt = read_text_safe(diff_path, max_bytes=MAX_DIFF_CHARS + 1024)
        diff_truncated = len(diff_txt) > MAX_DIFF_CHARS
        if diff_truncated:
            diff_txt = diff_txt[:MAX_DIFF_CHARS] + "\n\n... [대용량 diff 일부 생략됨] ...\n"

        gate_txt = read_text_safe(adir / "gate.txt", max_bytes=512 * 1024)

        work_files = sorted(adir.glob("work-*.md"), key=lambda p: p.stat().st_mtime if p.exists() else 0)
        work_file = work_files[-1].name if work_files else None
        work_txt = read_text_safe(work_files[-1], max_bytes=512 * 1024) if work_files else ""

        rev_files = sorted(adir.glob("review-*.md"), key=lambda p: p.stat().st_mtime if p.exists() else 0)
        rev_file = rev_files[-1].name if rev_files else None
        rev_txt = read_text_safe(rev_files[-1], max_bytes=512 * 1024) if rev_files else ""

        file_list = []
        try:
            for fp in sorted(adir.iterdir(), key=lambda p: p.name):
                if fp.is_file():
                    file_list.append({
                        "name": fp.name,
                        "size": fp.stat().st_size,
                        "updated": file_mtime_iso(fp),
                    })
        except OSError:
            pass

        return {
            "ok": True,
            "task": task_id,
            "attempt": attempt_name,
            "exists": True,
            "attempt.diff": diff_txt,
            "diff": diff_txt,
            "diff_truncated": diff_truncated,
            "gate.txt": gate_txt,
            "gate": gate_txt,
            "work": work_txt,
            "work_file": work_file,
            "review": rev_txt,
            "review_file": rev_file,
            "verdict": extract_review_verdict(rev_txt),
            "brief": brief_txt,
            "final_patch": final_patch_txt,
            "files": file_list,
        }

    def get_qa_oracles_summary(self) -> dict[str, Any]:
        """Read-only summary of tools/qa_oracles/results/*.json if present."""
        base = {
            "dir": str(self.oracles_dir),
            "exists": self.oracles_dir.is_dir(),
            "total_files": 0,
            "pass_count": 0,
            "fail_count": 0,
            "warn_count": 0,
            "latest_updated": None,
            "items": [],
        }
        if not self.oracles_dir.is_dir():
            return base

        try:
            json_files = sorted(self.oracles_dir.glob("*.json"), key=lambda p: p.name.lower())
        except OSError:
            return base

        items: list[dict[str, Any]] = []
        latest_ts: str | None = None

        for jf in json_files:
            raw_txt = read_text_safe(jf, max_bytes=512 * 1024)
            mtime = file_mtime_iso(jf)
            if mtime and (latest_ts is None or mtime > latest_ts):
                latest_ts = mtime
            if not raw_txt.strip():
                continue
            try:
                data = json.loads(raw_txt)
            except json.JSONDecodeError as exc:
                base["warn_count"] += 1
                items.append({
                    "file": jf.name,
                    "name": jf.stem,
                    "status": "WARN",
                    "updated": mtime,
                    "metrics": {},
                    "highlights": [f"JSON 파싱 오류: {exc.msg}"],
                    "preview": None,
                })
                continue

            item = self._normalize_oracle_json(jf.name, jf.stem, mtime, data)
            st = item["status"]
            if st == "PASS":
                base["pass_count"] += 1
            elif st == "FAIL":
                base["fail_count"] += 1
            else:
                base["warn_count"] += 1
            items.append(item)

        base["total_files"] = len(items)
        base["latest_updated"] = latest_ts
        base["items"] = items
        return base

    def _normalize_oracle_json(
        self, filename: str, stem: str, mtime: str | None, data: Any
    ) -> dict[str, Any]:
        if isinstance(data, list):
            return {
                "file": filename,
                "name": stem,
                "status": "INFO",
                "updated": mtime,
                "metrics": {"items": len(data)},
                "highlights": [str(x)[:200] for x in data[:8]],
                "preview": data[:25],
            }
        if not isinstance(data, dict):
            return {
                "file": filename,
                "name": stem,
                "status": "INFO",
                "updated": mtime,
                "metrics": {},
                "highlights": [str(data)[:200]],
                "preview": data,
            }

        name = str(
            data.get("name")
            or data.get("oracle")
            or data.get("title")
            or data.get("suite")
            or stem
        )
        updated = str(
            data.get("timestamp")
            or data.get("ts")
            or data.get("generated_at")
            or data.get("updated")
            or mtime
            or ""
        ) or mtime

        # Extract numeric metrics from top-level and summary/counts/stats dicts
        metrics: dict[str, int | float] = {}
        for sub_key in ("summary", "counts", "stats", "metrics", "totals"):
            sub = data.get(sub_key)
            if isinstance(sub, dict):
                for k, v in sub.items():
                    if isinstance(v, (int, float)) and not isinstance(v, bool):
                        metrics[k] = v
        for k, v in data.items():
            if isinstance(v, (int, float)) and not isinstance(v, bool) and len(metrics) < 10:
                metrics.setdefault(k, v)

        # Infer status
        status = "INFO"
        raw_status = data.get("status") or data.get("verdict") or data.get("result")
        if isinstance(raw_status, str):
            u = raw_status.upper()
            if u in ("PASS", "PASSED", "OK", "SUCCESS", "CLEAN"):
                status = "PASS"
            elif u in ("FAIL", "FAILED", "ERROR", "MISMATCH"):
                status = "FAIL"
            elif u in ("WARN", "WARNING", "PARTIAL"):
                status = "WARN"
        elif isinstance(data.get("ok"), bool):
            status = "PASS" if data["ok"] else "FAIL"
        elif isinstance(data.get("passed"), bool):
            status = "PASS" if data["passed"] else "FAIL"
        else:
            fail_num = sum(
                int(metrics.get(k, 0))
                for k in ("failed", "failures", "errors", "mismatches", "fail", "error_count")
                if isinstance(metrics.get(k), (int, float))
            )
            warn_num = sum(
                int(metrics.get(k, 0))
                for k in ("warnings", "warn", "skipped")
                if isinstance(metrics.get(k), (int, float))
            )
            if fail_num > 0:
                status = "FAIL"
            elif warn_num > 0 and not metrics.get("passed") and not metrics.get("total"):
                status = "WARN"
            elif metrics:
                status = "PASS"

        highlights: list[str] = []
        for list_key in (
            "issues",
            "mismatches",
            "failures",
            "errors",
            "findings",
            "warnings",
            "checks",
            "cases",
            "details",
            "oracles",
            "results",
        ):
            arr = data.get(list_key)
            if isinstance(arr, list) and arr:
                ordered = list(arr)
                if list_key in ("checks", "cases", "oracles", "results"):
                    ordered.sort(
                        key=lambda x: 0
                        if isinstance(x, dict)
                        and (
                            x.get("ok") is False
                            or x.get("passed") is False
                            or str(x.get("status") or x.get("verdict") or "").upper() in ("FAIL", "FAILED", "ERROR", "WARN")
                        )
                        else 1
                    )
                for entry in ordered[:10]:
                    if isinstance(entry, str):
                        highlights.append(entry[:240])
                    elif isinstance(entry, dict):
                        label = (
                            entry.get("message")
                            or entry.get("reason")
                            or entry.get("summary")
                            or entry.get("detail")
                            or entry.get("check")
                            or entry.get("name")
                            or entry.get("id")
                            or json.dumps(entry, ensure_ascii=False)
                        )
                        est = entry.get("status") or entry.get("verdict")
                        if est is None and isinstance(entry.get("ok"), bool):
                            est = "PASS" if entry["ok"] else "FAIL"
                        prefix = f"[{est}] " if est else ""
                        highlights.append(f"{prefix}{label}"[:240])
                if highlights:
                    break

        # Keep preview compact
        preview_str = json.dumps(data, ensure_ascii=False)
        preview = data if len(preview_str) <= 60_000 else {"_note": "원본 JSON이 커서 요약만 표시합니다.", "keys": list(data.keys())}

        return {
            "file": filename,
            "name": name,
            "status": status,
            "updated": updated,
            "metrics": metrics,
            "highlights": highlights,
            "preview": preview,
        }

    def get_oracle_detail(self, filename: str) -> dict[str, Any] | None:
        if not SAFE_ID_RE.match(filename) or not filename.lower().endswith(".json"):
            return None
        target = (self.oracles_dir / filename).resolve()
        if self.oracles_dir.resolve() not in target.parents or not target.is_file():
            return None
        raw = read_text_safe(target, max_bytes=2 * 1024 * 1024)
        try:
            parsed = json.loads(raw) if raw.strip() else None
        except json.JSONDecodeError as exc:
            return {"ok": False, "file": filename, "error": f"Invalid JSON: {exc}"}
        return {"ok": True, "file": filename, "updated": file_mtime_iso(target), "data": parsed}

    def get_board_document(self, name: str) -> dict[str, Any] | None:
        canonical = BOARD_ALLOWLIST.get(name.strip().upper())
        if not canonical:
            return None
        path = self.board_dir / canonical
        exists = path.is_file()
        content = read_text_safe(path, max_bytes=1024 * 1024) if exists else ""
        res: dict[str, Any] = {
            "ok": True,
            "name": canonical,
            "exists": exists,
            "updated": file_mtime_iso(path) if exists else None,
            "size": len(content.encode("utf-8")) if exists else 0,
            "content": content,
        }
        if canonical == "LIVE_TEST.md":
            res["checklist"] = parse_live_test_markdown(content)
        elif canonical == "WORK.md":
            res["work_header"] = extract_work_header(content)
        elif canonical == "REVIEW.md":
            res["verdict"] = extract_review_verdict(content)
        return res

    def get_logs_tail(self, lines: int = 120, requested_file: str | None = None) -> dict[str, Any]:
        lines = max(1, min(2000, int(lines)))
        if not self.logs_dir.is_dir():
            return {
                "ok": True,
                "exists": False,
                "file": None,
                "available_files": [],
                "total_returned": 0,
                "lines": [],
                "content": "",
            }

        try:
            log_files = sorted(
                [p for p in self.logs_dir.glob("watchdog-*.log") if p.is_file()],
                key=lambda p: p.name,
            )
        except OSError:
            log_files = []

        available = [p.name for p in reversed(log_files)]
        if not log_files:
            return {
                "ok": True,
                "exists": False,
                "file": None,
                "available_files": [],
                "total_returned": 0,
                "lines": [],
                "content": "",
            }

        chosen = log_files[-1]
        if requested_file and LOG_NAME_RE.match(requested_file):
            for p in log_files:
                if p.name == requested_file:
                    chosen = p
                    break

        # Read up to 512KB from the tail for fast response
        raw = read_text_safe(chosen, max_bytes=512 * 1024, tail=True)
        all_lines = [ln for ln in re.split(r"\r?\n", raw) if ln != ""]
        tail_lines = all_lines[-lines:]
        return {
            "ok": True,
            "exists": True,
            "file": chosen.name,
            "updated": file_mtime_iso(chosen),
            "available_files": available,
            "total_returned": len(tail_lines),
            "lines": tail_lines,
            "content": "\n".join(tail_lines),
        }

    def build_overview(self) -> dict[str, Any]:
        cfg = parse_config_psd1(self.config_path)
        state_exists, state, state_notice = self.load_state_json()
        watchdog = self.get_watchdog_liveness()
        flags = self.get_control_flags()
        git_info = self.get_git_summary()
        events = self.get_recent_events(limit=60)
        oracles = self.get_qa_oracles_summary()

        # Enrich running & waiting timers
        running_info = None
        if isinstance(state.get("running"), dict) and state["running"]:
            r = dict(state["running"])
            r["elapsed_sec"] = seconds_since(r.get("since"))
            running_info = r

        waiting_info = None
        if isinstance(state.get("waiting"), dict) and state["waiting"]:
            w = dict(state["waiting"])
            rem = seconds_until(w.get("until"))
            w["remaining_sec"] = rem
            w["active"] = rem > 0
            waiting_info = w

        # Compute overall pipeline status badge
        alive = bool(watchdog.get("alive"))
        phase = str(state.get("phase") or "SELECT")
        has_pause = "PAUSE" in flags and "RESUME" not in flags
        has_stop = "STOP" in flags

        if not state_exists:
            status_code = "FIRST_RUN_IDLE"
            status_label = "대기 중 (아직 첫 가동 전)"
            if has_pause:
                status_label = "대기 중 (아직 첫 가동 전 · PAUSE 예약됨)"
        elif phase == "HALTED":
            status_code = "HALTED"
            status_label = "중단됨 (HALT · 수동 확인 필요)"
        elif has_stop:
            status_code = "STOPPING"
            status_label = "즉시 중단 요청됨 (STOP 처리 중)"
        elif has_pause:
            if alive and running_info:
                status_code = "PAUSING"
                status_label = "일시정지 예약됨 (현재 턴 완료 후 정지)"
            else:
                status_code = "PAUSED"
                status_label = "일시정지됨 (PAUSE)"
        elif alive:
            if waiting_info and waiting_info.get("active"):
                status_code = "WAITING"
                status_label = "실행 중 · 쿨다운/대기 중"
            else:
                status_code = "LIVE"
                status_label = f"실행 중 (PID {watchdog['pid']})"
        else:
            status_code = "IDLE"
            status_label = "정지됨 (워치독 미실행)"

        # Providers health & cooldown countdowns
        state_provs = state.get("providers") or {}
        state_vers = state.get("versions") or {}
        seen_provs: set[str] = set()
        providers_out: list[dict[str, Any]] = []

        for p_cfg in cfg["providers"]:
            pname = p_cfg["name"]
            seen_provs.add(pname)
            sp = state_provs.get(pname) if isinstance(state_provs.get(pname), dict) else {}
            cd_until = sp.get("cooldown_until")
            cd_rem = seconds_until(cd_until) if cd_until else 0
            enabled = bool(p_cfg.get("enabled", True))
            is_running = bool(running_info and running_info.get("provider") == pname)

            if not enabled:
                p_status = "DISABLED"
            elif is_running:
                p_status = "RUNNING"
            elif cd_rem > 0:
                p_status = "COOLDOWN"
            else:
                p_status = "READY"

            providers_out.append({
                "name": pname,
                "role": p_cfg["role"],
                "chain_order": p_cfg.get("chain_order"),
                "enabled": enabled,
                "status": p_status,
                "cooldown_until": cd_until,
                "cooldown_remaining_sec": cd_rem,
                "backoff_min": int(sp.get("backoff_min") or 0),
                "ok": int(sp.get("ok") or 0),
                "fail": int(sp.get("fail") or 0),
                "last": sp.get("last"),
                "version": state_vers.get(pname),
            })

        # Include any extra dynamic providers present in state.json
        for pname, sp in state_provs.items():
            if pname in seen_provs or not isinstance(sp, dict):
                continue
            cd_until = sp.get("cooldown_until")
            cd_rem = seconds_until(cd_until) if cd_until else 0
            providers_out.append({
                "name": pname,
                "role": "custom",
                "chain_order": None,
                "enabled": True,
                "status": "COOLDOWN" if cd_rem > 0 else "READY",
                "cooldown_until": cd_until,
                "cooldown_remaining_sec": cd_rem,
                "backoff_min": int(sp.get("backoff_min") or 0),
                "ok": int(sp.get("ok") or 0),
                "fail": int(sp.get("fail") or 0),
                "last": sp.get("last"),
                "version": state_vers.get(pname),
            })

        # Parse QUEUE.md and resolve exact task statuses + Select-Next prediction
        queue_path = self.board_dir / "QUEUE.md"
        raw_queue = read_text_safe(queue_path)
        queue_blocks = parse_queue_markdown(raw_queue)
        title_map = {b["id"]: b["title"] for b in queue_blocks}
        archive_idx = self.get_archive_index(title_lookup=title_map)
        archive_by_task = {a["task"]: a for a in archive_idx}

        done_set = {str(x) for x in (state.get("done") or [])}
        if not state_exists:
            # Before first run, also honor any task/* git tags if present
            for tag in git_info.get("task_tags", []):
                if tag.get("task_id"):
                    done_set.add(tag["task_id"])
        live_set = {str(x) for x in (state.get("live_pending") or [])}
        blocked_set = {str(x) for x in (state.get("blocked") or [])}
        active_task = state.get("task") if isinstance(state.get("task"), dict) else None
        active_task_id = str(active_task.get("id")) if active_task and active_task.get("id") else None

        known_ids = {b["id"] for b in queue_blocks}
        # Replicate Select-Next logic to highlight next runnable task
        next_pick_id: str | None = None
        pending_sorted = sorted(
            [b for b in queue_blocks if b["id"] not in done_set and b["id"] not in blocked_set and b["id"] != active_task_id],
            key=lambda b: version_key(b["id"]),
        )
        for cand in pending_sorted:
            bad_deps = [d for d in cand["deps"] if d in blocked_set]
            if bad_deps:
                continue
            open_deps = [d for d in cand["deps"] if d in known_ids and d not in done_set]
            if open_deps:
                continue
            next_pick_id = cand["id"]
            break

        tasks_out: list[dict[str, Any]] = []
        counts = {"total": 0, "done": 0, "live_pending": 0, "running": 0, "queued": 0, "blocked": 0}
        for b in queue_blocks:
            tid = b["id"]
            counts["total"] += 1
            if active_task_id == tid:
                t_status = "RUNNING"
                counts["running"] += 1
            elif tid in live_set:
                t_status = "LIVE_PENDING"
                counts["done"] += 1
                counts["live_pending"] += 1
            elif tid in done_set:
                t_status = "DONE"
                counts["done"] += 1
            elif tid in blocked_set:
                t_status = "BLOCKED"
                counts["blocked"] += 1
            else:
                t_status = "QUEUED"
                counts["queued"] += 1

            arch = archive_by_task.get(tid)
            open_deps = [d for d in b["deps"] if d in known_ids and d not in done_set]
            blocked_deps = [d for d in b["deps"] if d in blocked_set]

            tasks_out.append({
                "id": tid,
                "title": b["title"],
                "status": t_status,
                "is_done": tid in done_set,
                "verify": b["verify"],
                "deps": b["deps"],
                "open_deps": open_deps,
                "blocked_deps": blocked_deps,
                "next_up": tid == next_pick_id and active_task_id is None,
                "evidence": b["evidence"],
                "accept": b["accept"],
                "accept_items": b["accept_items"],
                "spec": b["spec"],
                "has_brief": (self.briefs_dir / f"{tid}.md").is_file(),
                "attempts": arch["attempts"] if arch else [],
            })

        # Enrich active task elapsed time
        task_out = None
        if active_task:
            task_out = dict(active_task)
            task_out["elapsed_sec"] = seconds_since(active_task.get("started"))
            task_out["max_attempts"] = cfg["max_attempts"]

        return {
            "ok": True,
            "server_time": dt.datetime.now().strftime("%Y-%m-%dT%H:%M:%S"),
            "status": {
                "code": status_code,
                "label": status_label,
                "state_exists": state_exists,
                "state_notice": state_notice,
            },
            "watchdog": watchdog,
            "control_flags": flags,
            "config": {
                "automation_root": str(self.automation_root),
                "server_root": str(self.server_root),
                "main_branch": cfg["main_branch"],
                "max_attempts": cfg["max_attempts"],
                "max_consecutive_blocked": cfg["max_consecutive_blocked"],
                "max_consecutive_infra_errors": cfg["max_consecutive_infra_errors"],
                "use_briefs": cfg["use_briefs"],
                "timeouts": cfg["timeouts"],
            },
            "state": {
                "version": state.get("version", 1),
                "phase": phase,
                "task": task_out,
                "running": running_info,
                "waiting": waiting_info,
                "done": state.get("done") or [],
                "live_pending": state.get("live_pending") or [],
                "blocked": state.get("blocked") or [],
                "briefs_tried": state.get("briefs_tried") or [],
                "counters": state.get("counters") or {},
                "baseline_tests": state.get("baseline_tests"),
                "halt_reason": state.get("halt_reason"),
                "halted_from": state.get("halted_from"),
                "updated": state.get("updated"),
            },
            "providers": providers_out,
            "queue": {
                "exists": queue_path.is_file(),
                "updated": file_mtime_iso(queue_path),
                "counts": counts,
                "next_pick_id": next_pick_id,
                "tasks": tasks_out,
            },
            "events": events,
            "git": git_info,
            "qa_oracles": oracles,
            "archive_count": sum(len(a["attempts"]) for a in archive_idx),
        }

    def execute_control(self, action: str) -> dict[str, Any]:
        """
        Execute control flag creation identical to automation/ep-ctl.ps1:
          pause  -> Touch PAUSE
          stop   -> Touch PAUSE + Touch STOP
          resume -> Touch RESUME
          skip   -> Touch SKIP
        """
        act = action.strip().lower()
        if act not in ("pause", "resume", "stop", "skip"):
            raise ValueError(f"Unsupported control action: {action}")

        self.control_dir.mkdir(parents=True, exist_ok=True)
        stamp = dt.datetime.now().strftime("%Y-%m-%dT%H:%M:%S")

        def touch(flag_name: str) -> None:
            target = self.control_dir / flag_name
            with open(target, "w", encoding="utf-8", newline="\n") as f:
                f.write(stamp)

        if act == "pause":
            touch("PAUSE")
            msg = "일시정지 요청됨: 현재 진행 중인 턴이 끝나면 안전하게 멈춥니다."
        elif act == "stop":
            touch("PAUSE")
            touch("STOP")
            msg = "즉시 중단 요청됨: 실행 중인 에이전트를 5초 이내에 종료하고 일시정지합니다."
        elif act == "resume":
            touch("RESUME")
            msg = "재개 요청됨: 워치독이 일시정지/HALT를 해제하고 멈췄던 단계부터 이어갑니다."
        else:  # skip
            touch("SKIP")
            msg = "태스크 건너뛰기 요청됨: 현재 태스크를 blocked 브랜치로 보관하고 다음 태스크로 넘어갑니다."

        return {
            "ok": True,
            "action": act,
            "timestamp": stamp,
            "message": msg,
            "control_flags": self.get_control_flags(),
        }


# ─────────────────────────── HTTP Server & Routing ───────────────────────────

class DashboardHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = False

    def __init__(self, server_address: tuple[str, int], context: PipelineContext) -> None:
        self.context = context
        self.index_path = DASHBOARD_DIR / "index.html"
        super().__init__(server_address, DashboardRequestHandler)


class DashboardRequestHandler(BaseHTTPRequestHandler):
    server: DashboardHTTPServer
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt: str, *args: Any) -> None:
        # Keep console quiet unless error status
        pass

    def _send_bytes(self, status: int, content_type: str, body: bytes) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store, max-age=0")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError, OSError):
            pass

    def _send_json(self, status: int, payload: dict[str, Any]) -> None:
        raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self._send_bytes(status, "application/json; charset=utf-8", raw)

    def _verify_csrf_and_origin(self) -> tuple[bool, str]:
        """
        Strict localhost CSRF protection for POST /api/control:
        1. Require custom header `X-EP-Dashboard: 1` (impossible in cross-origin simple requests).
        2. Reject cross-site `Sec-Fetch-Site` if browser sends Fetch Metadata.
        3. Validate `Origin` (or `Referer`) matches this server's localhost/127.0.0.1 port when present.
        """
        if self.headers.get("X-EP-Dashboard") != "1":
            return False, "필수 보안 헤더(X-EP-Dashboard)가 누락되었습니다."

        sec_site = (self.headers.get("Sec-Fetch-Site") or "").strip().lower()
        if sec_site and sec_site not in ("same-origin", "none"):
            return False, f"교차 출처 요청이 차단되었습니다 (Sec-Fetch-Site={sec_site})."

        bound_port = self.server.server_address[1]
        allowed_origins = {
            f"http://127.0.0.1:{bound_port}",
            f"http://localhost:{bound_port}",
        }

        origin = (self.headers.get("Origin") or "").strip().rstrip("/")
        if origin and origin.lower() not in allowed_origins:
            return False, f"허용되지 않은 Origin 입니다: {origin}"

        if not origin:
            referer = (self.headers.get("Referer") or "").strip()
            if referer:
                parsed_ref = urllib.parse.urlparse(referer)
                ref_origin = f"{parsed_ref.scheme}://{parsed_ref.netloc}".lower()
                if ref_origin not in allowed_origins:
                    return False, f"허용되지 않은 Referer 입니다: {ref_origin}"

        ctype = (self.headers.get("Content-Type") or "").lower()
        if "application/json" not in ctype:
            return False, "Content-Type 은 application/json 이어야 합니다."

        return True, ""

    def do_GET(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        path = urllib.parse.unquote(parsed.path)
        query = urllib.parse.parse_qs(parsed.query)
        ctx = self.server.context

        try:
            if path in ("/", "/index.html"):
                html = read_text_safe(self.server.index_path)
                if not html:
                    self._send_bytes(
                        HTTPStatus.NOT_FOUND,
                        "text/plain; charset=utf-8",
                        b"index.html not found",
                    )
                    return
                self._send_bytes(HTTPStatus.OK, "text/html; charset=utf-8", html.encode("utf-8"))
                return

            if path == "/favicon.ico":
                self._send_bytes(HTTPStatus.NO_CONTENT, "image/x-icon", b"")
                return

            if path == "/api/overview":
                self._send_json(HTTPStatus.OK, ctx.build_overview())
                return

            if path.startswith("/api/board/"):
                name = path[len("/api/board/") :].strip("/")
                doc = ctx.get_board_document(name)
                if doc is None:
                    self._send_json(
                        HTTPStatus.NOT_FOUND,
                        {"ok": False, "error": f"지원하지 않는 보드 문서입니다: {name}"},
                    )
                    return
                self._send_json(HTTPStatus.OK, doc)
                return

            if path in ("/api/archive", "/api/archive/"):
                self._send_json(HTTPStatus.OK, {"ok": True, "tasks": ctx.get_archive_index()})
                return

            if path.startswith("/api/archive/"):
                rel = path[len("/api/archive/") :].strip("/")
                parts = [p for p in rel.split("/") if p]
                if len(parts) != 2:
                    self._send_json(
                        HTTPStatus.BAD_REQUEST,
                        {"ok": False, "error": "/api/archive/<task>/<attempt> 형식이 필요합니다."},
                    )
                    return
                detail = ctx.get_archive_attempt(parts[0], parts[1])
                if detail is None:
                    self._send_json(
                        HTTPStatus.NOT_FOUND,
                        {"ok": False, "error": f"아카이브 항목을 찾을 수 없습니다: {rel}"},
                    )
                    return
                self._send_json(HTTPStatus.OK, detail)
                return

            if path == "/api/logs":
                raw_lines = (query.get("lines") or ["120"])[0]
                try:
                    n_lines = int(raw_lines)
                except ValueError:
                    n_lines = 120
                req_file = (query.get("file") or [None])[0]
                self._send_json(HTTPStatus.OK, ctx.get_logs_tail(lines=n_lines, requested_file=req_file))
                return

            if path in ("/api/oracles", "/api/oracles/"):
                self._send_json(HTTPStatus.OK, {"ok": True, **ctx.get_qa_oracles_summary()})
                return

            if path.startswith("/api/oracles/"):
                fname = path[len("/api/oracles/") :].strip("/")
                detail = ctx.get_oracle_detail(fname)
                if detail is None:
                    self._send_json(
                        HTTPStatus.NOT_FOUND,
                        {"ok": False, "error": f"QA 오라클 결과 파일을 찾을 수 없습니다: {fname}"},
                    )
                    return
                self._send_json(HTTPStatus.OK, detail)
                return

            self._send_json(HTTPStatus.NOT_FOUND, {"ok": False, "error": f"알 수 없는 경로: {path}"})
        except Exception as exc:
            self._send_json(
                HTTPStatus.INTERNAL_SERVER_ERROR,
                {"ok": False, "error": f"서버 내부 오류: {exc}"},
            )

    def do_POST(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        path = urllib.parse.unquote(parsed.path)

        if path != "/api/control":
            self._send_json(HTTPStatus.NOT_FOUND, {"ok": False, "error": f"알 수 없는 POST 경로: {path}"})
            return

        allowed, reason = self._verify_csrf_and_origin()
        if not allowed:
            self._send_json(HTTPStatus.FORBIDDEN, {"ok": False, "error": reason})
            return

        try:
            length = int(self.headers.get("Content-Length") or "0")
        except ValueError:
            length = 0
        if length <= 0 or length > 4096:
            self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "유효하지 않은 요청 본문 크기입니다."})
            return

        raw_body = self.rfile.read(length).decode("utf-8", errors="replace")
        try:
            payload = json.loads(raw_body)
        except json.JSONDecodeError:
            self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "요청 본문이 올바른 JSON이 아닙니다."})
            return

        action = payload.get("action") if isinstance(payload, dict) else None
        if not isinstance(action, str):
            self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "action 문자열 필드가 필요합니다."})
            return

        try:
            res = self.server.context.execute_control(action)
            self._send_json(HTTPStatus.OK, res)
        except ValueError as exc:
            self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": str(exc)})
        except Exception as exc:
            self._send_json(HTTPStatus.INTERNAL_SERVER_ERROR, {"ok": False, "error": f"제어 실패: {exc}"})


# ─────────────────────────── Automated Self-Test Suite ───────────────────────────

def _http_get_json(base_url: str, route: str) -> tuple[int, dict[str, Any]]:
    req = urllib.request.Request(f"{base_url}{route}", method="GET")
    with urllib.request.urlopen(req, timeout=8) as resp:
        body = resp.read().decode("utf-8")
        return resp.status, json.loads(body)


def _http_post_json(
    base_url: str,
    route: str,
    payload: dict[str, Any],
    headers: dict[str, str] | None = None,
) -> tuple[int, dict[str, Any]]:
    raw = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(f"{base_url}{route}", data=raw, method="POST")
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    try:
        with urllib.request.urlopen(req, timeout=8) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as err:
        return err.code, json.loads(err.read().decode("utf-8"))


def run_self_test(real_automation_root: Path, real_server_root: Path, real_oracles_dir: Path) -> int:
    print("[SELF-TEST] 1/2 임시 모의 디렉토리(%TEMP%) 전체 API + 제어 + 보안 검증 시작...")
    with tempfile.TemporaryDirectory(prefix="ep_dash_selftest_") as tmp_str:
        tmp = Path(tmp_str)
        auto = tmp / "automation"
        oracles = tmp / "qa_oracles" / "results"
        for sub in (
            auto / "board" / "briefs",
            auto / "state",
            auto / "logs",
            auto / "archive" / "4.110" / "attempt-1",
            oracles,
        ):
            sub.mkdir(parents=True, exist_ok=True)

        # Populate mock QUEUE, boards, state, events, logs, archive, and QA oracle JSON
        (auto / "board" / "QUEUE.md").write_text(
            "# QUEUE\n\n"
            "## 4.110 | JUnit 패킷 검증\n- deps: -\n- verify: LIVE\n- evidence: docs/java-server/WORK.md\n"
            "- accept:\n  - 패킷 바이트 검증\n\n"
            "## 4.111 | MoveGrids 검사\n- deps: 4.110\n- verify: AUTO\n- evidence: analysis/world/grids\n"
            "- accept:\n  - 이동 가능 셀만 선택\n",
            encoding="utf-8",
        )
        (auto / "board" / "WORK.md").write_text(
            "RESULT: DONE\nTASK: 4.111\nTURN: C00002-abcd\nSUMMARY: MoveGrids 적용 완료\n\n본문 보고서",
            encoding="utf-8",
        )
        (auto / "board" / "REVIEW.md").write_text(
            "STATUS: PENDING task=4.111 turn=Q00003-ef12\n",
            encoding="utf-8",
        )
        (auto / "board" / "DONE.md").write_text(
            "- 2026-11-08 15:00 | 4.110 | JUnit 패킷 검증 | 시도 1 | QA agy | aad7350\n",
            encoding="utf-8",
        )
        (auto / "board" / "BLOCKED.md").write_text("# BLOCKED\n", encoding="utf-8")
        (auto / "board" / "LIVE_TEST.md").write_text(
            "## 4.110 | JUnit 패킷 검증\n- [ ] K 클라이언트 실기 확인\n- [x] 패킷 캡처 대조\n",
            encoding="utf-8",
        )
        (auto / "board" / "briefs" / "4.110.md").write_text("# 사전 브리프 4.110\n핵심 오프셋 정리", encoding="utf-8")

        future_cd = (dt.datetime.now() + dt.timedelta(minutes=25)).strftime("%Y-%m-%dT%H:%M:%S")
        started_ts = (dt.datetime.now() - dt.timedelta(minutes=4)).strftime("%Y-%m-%dT%H:%M:%S")
        mock_state = {
            "version": 1,
            "phase": "QA",
            "task": {
                "id": "4.111",
                "title": "MoveGrids 검사",
                "verify": "AUTO",
                "spec": "## 4.111 | MoveGrids 검사",
                "branch": "wip/4.111",
                "base": "aad7350",
                "attempt": 1,
                "fails": 0,
                "turn_id": "C00002-abcd",
                "qa_turn": "Q00003-ef12",
                "attempt_commit": "aad7350",
                "started": started_ts,
            },
            "running": {"provider": "agy", "role": "qa", "since": started_ts},
            "done": ["4.110"],
            "live_pending": ["4.110"],
            "blocked": [],
            "briefs_tried": ["4.110", "4.111"],
            "providers": {
                "claude": {"cooldown_until": future_cd, "backoff_min": 30, "last": "QUOTA", "ok": 2, "fail": 1},
                "agy": {"cooldown_until": None, "backoff_min": 0, "last": "OK", "ok": 3, "fail": 0},
            },
            "counters": {"consecutive_blocked": 0, "consecutive_infra": 0, "plan_failures": 0, "turn_seq": 3},
            "baseline_tests": {"total": 412, "skipped": 0},
            "versions": {"claude": "claude 2.x", "agy": "agy 2.0"},
            "halt_reason": None,
            "halted_from": None,
            "waiting": None,
            "updated": started_ts,
        }
        (auto / "state" / "state.json").write_text(json.dumps(mock_state, ensure_ascii=False), encoding="utf-8")
        (auto / "state" / "watchdog.pid").write_text("99999999", encoding="utf-8")
        (auto / "state" / "events.jsonl").write_text(
            json.dumps({"ts": started_ts, "type": "task_start", "task": "4.111", "title": "MoveGrids 검사"}) + "\n"
            + json.dumps({"ts": started_ts, "type": "turn_start", "provider": "agy", "role": "qa", "task": "4.111"}) + "\n",
            encoding="utf-8",
        )
        (auto / "logs" / "watchdog-20261108.log").write_text(
            "2026-11-08 15:10:00 [INFO] watchdog 시작\n2026-11-08 15:12:00 [WARN] claude 쿨다운\n",
            encoding="utf-8",
        )

        att = auto / "archive" / "4.110" / "attempt-1"
        (att / "attempt.diff").write_text("diff --git a/A.java b/A.java\n--- a/A.java\n+++ b/A.java\n@@ -1 +1 @@\n-old\n+new\n", encoding="utf-8")
        (att / "gate.txt").write_text("task=4.110 attempt=1\nproblems: 없음\n", encoding="utf-8")
        (att / "work-C00001-1111.md").write_text("RESULT: DONE\nTASK: 4.110\nTURN: C00001-1111\nSUMMARY: ok\n", encoding="utf-8")
        (att / "review-Q00001-2222-agy.md").write_text("STATUS: PASS task=4.110 turn=Q00001-2222\n\n검증 통과\n", encoding="utf-8")

        (oracles / "packet_oracle.json").write_text(
            json.dumps({
                "name": "Packet Layout Oracle",
                "status": "PASS",
                "summary": {"total": 24, "passed": 24, "failed": 0},
                "issues": [],
            }),
            encoding="utf-8",
        )

        mock_ctx = PipelineContext(automation_root=auto, server_root=real_server_root, oracles_dir=oracles)
        httpd = DashboardHTTPServer(("127.0.0.1", 0), mock_ctx)
        port = httpd.server_address[1]
        base_url = f"http://127.0.0.1:{port}"
        thread = threading.Thread(target=httpd.serve_forever, name="mock-dashboard-test", daemon=True)
        thread.start()
        try:
            # Verify index.html
            with urllib.request.urlopen(f"{base_url}/", timeout=8) as r_html:
                assert r_html.status == 200, f"Expected 200 for /, got {r_html.status}"
                html_text = r_html.read().decode("utf-8")
                assert "EverPlanet" in html_text and "/api/overview" in html_text

            # Verify /api/overview
            st, ov = _http_get_json(base_url, "/api/overview")
            assert st == 200 and ov["ok"] is True
            assert ov["state"]["phase"] == "QA"
            assert ov["state"]["baseline_tests"]["total"] == 412
            assert ov["queue"]["counts"]["total"] == 2
            assert ov["queue"]["counts"]["live_pending"] == 1
            assert ov["queue"]["counts"]["running"] == 1
            assert ov["qa_oracles"]["total_files"] == 1
            claude_prov = next(p for p in ov["providers"] if p["name"] == "claude")
            assert claude_prov["status"] == "COOLDOWN" and claude_prov["cooldown_remaining_sec"] > 0

            # Verify all /api/board/<name>
            for bname in ("QUEUE.md", "WORK.md", "REVIEW.md", "DONE.md", "BLOCKED.md", "LIVE_TEST.md"):
                bst, bdoc = _http_get_json(base_url, f"/api/board/{bname}")
                assert bst == 200 and bdoc["ok"] is True and bdoc["exists"] is True
            assert bdoc["checklist"]["total_checks"] == 2 and bdoc["checklist"]["done_checks"] == 1

            # Verify /api/archive and /api/archive/<task>/<attempt>
            ast, arch = _http_get_json(base_url, "/api/archive")
            assert ast == 200 and len(arch["tasks"]) == 1
            dst, det = _http_get_json(base_url, "/api/archive/4.110/attempt-1")
            assert dst == 200 and "+new" in det["attempt.diff"] and det["verdict"] == "PASS" and "4.110" in det["brief"]

            # Verify /api/logs
            lst, logs = _http_get_json(base_url, "/api/logs?lines=50")
            assert lst == 200 and logs["exists"] is True and len(logs["lines"]) == 2

            # Verify /api/oracles/<file>
            ost, odet = _http_get_json(base_url, "/api/oracles/packet_oracle.json")
            assert ost == 200 and odet["ok"] is True and odet["data"]["status"] == "PASS"

            # Verify CSRF blocks unauthenticated / evil-origin POSTs
            cst_no_hdr, _ = _http_post_json(
                base_url,
                "/api/control",
                {"action": "pause"},
                headers={"Content-Type": "application/json"},
            )
            assert cst_no_hdr == 403, f"Expected 403 without CSRF header, got {cst_no_hdr}"

            cst_bad_origin, _ = _http_post_json(
                base_url,
                "/api/control",
                {"action": "pause"},
                headers={
                    "Content-Type": "application/json",
                    "X-EP-Dashboard": "1",
                    "Origin": "https://evil.example.com",
                },
            )
            assert cst_bad_origin == 403, f"Expected 403 with evil Origin, got {cst_bad_origin}"

            # Verify valid control actions in mock %TEMP% dir ONLY
            valid_hdrs = {
                "Content-Type": "application/json",
                "X-EP-Dashboard": "1",
                "Origin": base_url,
            }
            for act, expected_flags in (
                ("pause", {"PAUSE"}),
                ("stop", {"PAUSE", "STOP"}),
                ("resume", {"PAUSE", "STOP", "RESUME"}),
                ("skip", {"PAUSE", "STOP", "RESUME", "SKIP"}),
            ):
                cst_ok, cres = _http_post_json(base_url, "/api/control", {"action": act}, headers=valid_hdrs)
                assert cst_ok == 200 and cres["ok"] is True
                for flg in expected_flags:
                    assert (auto / "control" / flg).is_file(), f"Missing mock control flag {flg}"
        finally:
            httpd.shutdown()
            httpd.server_close()
            thread.join(timeout=5)
            assert not thread.is_alive(), "Mock HTTP server thread failed to stop cleanly"

    print("[SELF-TEST] 1/2 모의 디렉토리 검증 통과 (HTTP 200 + CSRF 403 + 제어 파일 일치).")

    print("[SELF-TEST] 2/2 실제 automation 디렉토리 읽기 전용(Read-Only) 검증 시작...")
    ctrl_dir = real_automation_root / "control"
    before_ctrl = sorted(p.name for p in ctrl_dir.iterdir()) if ctrl_dir.is_dir() else None

    real_ctx = PipelineContext(
        automation_root=real_automation_root,
        server_root=real_server_root,
        oracles_dir=real_oracles_dir,
    )
    httpd_real = DashboardHTTPServer(("127.0.0.1", 0), real_ctx)
    rport = httpd_real.server_address[1]
    rbase = f"http://127.0.0.1:{rport}"
    rthread = threading.Thread(target=httpd_real.serve_forever, name="real-readonly-test", daemon=True)
    rthread.start()
    try:
        st, ov = _http_get_json(rbase, "/api/overview")
        assert st == 200 and ov["ok"] is True
        assert ov["queue"]["exists"] is True and ov["queue"]["counts"]["total"] >= 3, (
            f"Expected >=3 queued tasks from real QUEUE.md, got {ov['queue']['counts']}"
        )
        if not ov["status"]["state_exists"]:
            assert "대기 중 (아직 첫 가동 전)" in ov["status"]["label"]
        prov_by_name = {p["name"]: p for p in ov["providers"]}
        for req_p in ("claude", "agy", "gemini-cli", "gemini-aistudio"):
            assert req_p in prov_by_name, f"Missing configured provider {req_p}"
        assert prov_by_name["gemini-aistudio"]["enabled"] is False
        if real_server_root.is_dir():
            assert ov["git"]["available"] is True and len(ov["git"]["commits"]) >= 1

        for bname in ("QUEUE.md", "WORK.md", "REVIEW.md", "DONE.md", "BLOCKED.md", "LIVE_TEST.md"):
            bst, bdoc = _http_get_json(rbase, f"/api/board/{bname}")
            assert bst == 200 and bdoc["ok"] is True

        ast, arch = _http_get_json(rbase, "/api/archive")
        assert ast == 200 and arch["ok"] is True

        lst, logs = _http_get_json(rbase, "/api/logs?lines=120")
        assert lst == 200 and logs["ok"] is True
    finally:
        httpd_real.shutdown()
        httpd_real.server_close()
        rthread.join(timeout=5)
        assert not rthread.is_alive(), "Real read-only HTTP server thread failed to stop cleanly"

    after_ctrl = sorted(p.name for p in ctrl_dir.iterdir()) if ctrl_dir.is_dir() else None
    assert before_ctrl == after_ctrl, "Read-only test must NEVER touch real automation/control!"

    print(
        f"[SELF-TEST] 2/2 실제 디렉토리 읽기 전용 검증 통과 "
        f"(상태='{ov['status']['label']}', 큐 태스크={ov['queue']['counts']['total']}개, "
        f"Git 커밋={len(ov['git']['commits'])}개, QA 오라클={ov['qa_oracles']['total_files']}개)."
    )
    print("SELF-TEST PASS")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="EverPlanet Local Autonomous Pipeline Control Dashboard (127.0.0.1 only)"
    )
    parser.add_argument("--port", type=int, default=3380, help="Port on 127.0.0.1 (default: 3380)")
    parser.add_argument(
        "--automation-root",
        type=Path,
        default=DEFAULT_AUTOMATION_ROOT,
        help=f"Path to automation directory (default: {DEFAULT_AUTOMATION_ROOT})",
    )
    parser.add_argument(
        "--server-root",
        type=Path,
        default=None,
        help=f"Path to EverPlanet_Server git repo (default: read from config.psd1 or {DEFAULT_SERVER_ROOT})",
    )
    parser.add_argument(
        "--oracles-dir",
        type=Path,
        default=None,
        help=f"Path to QA oracles JSON results dir (default: {DEFAULT_ORACLES_DIR})",
    )
    parser.add_argument(
        "--open-browser",
        action="store_true",
        help="Open default browser automatically once bound",
    )
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="Run automated API/CSRF/read-only verification on ephemeral port 0 and exit 0",
    )
    args = parser.parse_args(argv)

    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # type: ignore[attr-defined]
    except Exception:
        pass

    if args.self_test:
        ctx_probe = PipelineContext(args.automation_root, args.server_root, args.oracles_dir)
        return run_self_test(ctx_probe.automation_root, ctx_probe.server_root, ctx_probe.oracles_dir)

    ctx = PipelineContext(args.automation_root, args.server_root, args.oracles_dir)
    httpd = DashboardHTTPServer(("127.0.0.1", args.port), ctx)
    actual_port = httpd.server_address[1]
    url = f"http://127.0.0.1:{actual_port}"
    print(f"[EverPlanet Dashboard] Listening strictly on {url}")
    print(f"  automation : {ctx.automation_root}")
    print(f"  server git : {ctx.server_root}")
    print(f"  qa oracles : {ctx.oracles_dir}")
    print("  Press Ctrl+C to stop.")

    if args.open_browser:
        threading.Timer(0.4, lambda: webbrowser.open(url)).start()

    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\n[EverPlanet Dashboard] Shutting down...")
    finally:
        httpd.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
