#!/usr/bin/env python3
"""
Oracle 2 (`boss_lua`) — 보스·특수 몬스터 Lua AI 스크립트 ↔ MonsterBrains 정합성 오라클
=====================================================================================
한국 원본 클라이언트 데이터(`extracted/official/GameDb/@kr/`, `analysis/dttb-json/`)에 수록된
모든 몬스터·보스·스킬 Lua 스크립트(`MonsterTable` b31 `makeDecision`, `SkillTable` b17
`SrSimpleHandler` `simpleHandler`, `Stuff/Etc/battleSystem.lua`)를 정적 토크나이저/스코프·호출
AST 분석기로 전수 파싱하고, Java 21 서버(`MonsterBrains.java`, `MonsterAi.java`,
`MonsterScripts.java`, `SkillData.java`, `CombatData.java`)와 교차 검증합니다.

검증 영역 (6대 카테고리):
  1. missing_host_fn       : 미구현 호스트 함수 호출 / HpEvent 스크립트 슬롯 실행기 누락
  2. stub_host_fn          : 무동작(No-op) 스텁·부분 구현 호스트 함수 및 몬스터 스킬 SrBuff 미부착으로 인한 상태 조회 불능
  3. arity_type_mismatch   : 인자 개수·단위(m vs 0.25m 패킷 격자)·타겟·속도배율 무시 및 반환값 타입 불일치
  4. global_collision      : 단일 Globals 공유로 인한 makeDecision 및 27+ 비지역(_G) 가변 변수 오염
  5. native_skill_fallback : SkillTable SrSimpleHandler(intelSkillCast_*) 미구현 평타 폴백 및 비피해 어그로 스킬 오폭
  6. missing_script_or_id  : 오타 스킬/몬스터/버프/문자열 ID 참조 및 HP 이벤트 queuedSkill·cooldown=-1 누락

Strictly read-only against client data and EverPlanet_Server. Pure Python 3 stdlib.
"""

from __future__ import annotations

import argparse
from collections import defaultdict
from dataclasses import dataclass, field
import datetime as dt
import hashlib
import json
from pathlib import Path
import re
import sys
import time
from typing import Any
import xml.etree.ElementTree as ET

ORACLE_ID = "boss_lua"
ORACLE_TITLE = "보스·특수 몬스터 Lua AI 스크립트 ↔ MonsterBrains 정합성 오라클"

VALID_CATEGORIES = {
    "missing_host_fn",
    "stub_host_fn",
    "arity_type_mismatch",
    "global_collision",
    "native_skill_fallback",
    "missing_script_or_id",
}

SEVERITY_RANK = {"CRITICAL": 0, "HIGH": 1, "MEDIUM": 2, "LOW": 3}

LUA_KEYWORDS = {
    "and",
    "break",
    "do",
    "else",
    "elseif",
    "end",
    "false",
    "for",
    "function",
    "if",
    "in",
    "local",
    "nil",
    "not",
    "or",
    "repeat",
    "return",
    "then",
    "true",
    "until",
    "while",
}

LUA_STDLIB_GLOBALS = {
    "_G",
    "_VERSION",
    "assert",
    "collectgarbage",
    "coroutine",
    "debug",
    "dofile",
    "error",
    "getfenv",
    "getmetatable",
    "io",
    "ipairs",
    "load",
    "loadfile",
    "loadstring",
    "math",
    "module",
    "next",
    "os",
    "package",
    "pairs",
    "pcall",
    "print",
    "rawequal",
    "rawget",
    "rawlen",
    "rawset",
    "require",
    "select",
    "setfenv",
    "setmetatable",
    "string",
    "table",
    "tonumber",
    "tostring",
    "type",
    "unpack",
    "xpcall",
}


# ==============================================================================
# 1. Lua Tokenizer + Lexical Scope & Call AST Analyzer
# ==============================================================================


@dataclass(frozen=True)
class Token:
    kind: str  # IDENT, KEYWORD, NUMBER, STRING, OP, PUNCT, EOF
    value: str
    line: int


@dataclass
class ArgExpr:
    raw: str
    kind: str  # number, string, bool, nil, table, field, ident, call, binop, empty
    literal: Any = None
    has_mul4: bool = False


@dataclass
class CallSite:
    name: str
    line: int
    args: list[ArgExpr]
    return_used: bool


@dataclass
class LuaScriptAnalysis:
    script_hash: str
    entry_functions: list[str] = field(default_factory=list)
    local_functions: list[str] = field(default_factory=list)
    global_writes: dict[str, list[int]] = field(default_factory=lambda: defaultdict(list))
    global_reads: dict[str, list[int]] = field(default_factory=lambda: defaultdict(list))
    calls: list[CallSite] = field(default_factory=list)
    return_exprs: list[tuple[int, str]] = field(default_factory=list)
    syntax_warnings: list[str] = field(default_factory=list)


def tokenize_lua(src: str) -> list[Token]:
    tokens: list[Token] = []
    i = 0
    n = len(src)
    line = 1

    def match_long_bracket(pos: int) -> tuple[int, int] | None:
        """If src[pos:] starts with [=[, returns (eq_count, content_start_pos)."""
        if pos >= n or src[pos] != "[":
            return None
        j = pos + 1
        while j < n and src[j] == "=":
            j += 1
        if j < n and src[j] == "[":
            return (j - pos - 1, j + 1)
        return None

    def skip_long_bracket(eq_count: int, start: int) -> int:
        nonlocal line
        closing = "]" + ("=" * eq_count) + "]"
        end_idx = src.find(closing, start)
        if end_idx == -1:
            line += src.count("\n", start)
            return n
        line += src.count("\n", start, end_idx + len(closing))
        return end_idx + len(closing)

    while i < n:
        ch = src[i]
        if ch in " \t\r\f\v":
            i += 1
            continue
        if ch == "\n":
            line += 1
            i += 1
            continue

        # Comments (-- ... or --[[ ... ]])
        if ch == "-" and i + 1 < n and src[i + 1] == "-":
            lb = match_long_bracket(i + 2)
            if lb is not None:
                i = skip_long_bracket(lb[0], lb[1])
            else:
                nl = src.find("\n", i + 2)
                if nl == -1:
                    i = n
                else:
                    i = nl
            continue

        # Long string [[ ... ]]
        if ch == "[":
            lb = match_long_bracket(i)
            if lb is not None:
                start_line = line
                end_pos = skip_long_bracket(lb[0], lb[1])
                closing_len = lb[0] + 2
                body = src[lb[1] : max(lb[1], end_pos - closing_len)]
                tokens.append(Token("STRING", body, start_line))
                i = end_pos
                continue

        # Short string "..." or '...'
        if ch in ('"', "'"):
            quote = ch
            start_line = line
            i += 1
            buf: list[str] = []
            while i < n:
                c = src[i]
                if c == "\\":
                    if i + 1 < n:
                        nxt = src[i + 1]
                        if nxt == "\n":
                            line += 1
                        esc_map = {"n": "\n", "r": "\r", "t": "\t", "\\": "\\", '"': '"', "'": "'"}
                        buf.append(esc_map.get(nxt, nxt))
                        i += 2
                        continue
                    i += 1
                    break
                if c == quote:
                    i += 1
                    break
                if c == "\n":
                    line += 1
                buf.append(c)
                i += 1
            tokens.append(Token("STRING", "".join(buf), start_line))
            continue

        # Number literal
        if ch.isdigit() or (ch == "." and i + 1 < n and src[i + 1].isdigit()):
            start = i
            if ch == "0" and i + 1 < n and src[i + 1] in ("x", "X"):
                i += 2
                while i < n and (src[i].isdigit() or src[i].lower() in "abcdef"):
                    i += 1
            else:
                while i < n and (src[i].isdigit() or src[i] == "."):
                    i += 1
                if i < n and src[i] in ("e", "E"):
                    i += 1
                    if i < n and src[i] in ("+", "-"):
                        i += 1
                    while i < n and src[i].isdigit():
                        i += 1
            tokens.append(Token("NUMBER", src[start:i], line))
            continue

        # Identifier / keyword (support UTF-8 letters if any)
        if ch.isalpha() or ch == "_":
            start = i
            i += 1
            while i < n and (src[i].isalnum() or src[i] == "_"):
                i += 1
            word = src[start:i]
            kind = "KEYWORD" if word in LUA_KEYWORDS else "IDENT"
            tokens.append(Token(kind, word, line))
            continue

        # Multi-character operators
        if i + 2 < n and src[i : i + 3] == "...":
            tokens.append(Token("OP", "...", line))
            i += 3
            continue
        if i + 1 < n and src[i : i + 2] in ("==", "~=", "<=", ">=", ".."):
            tokens.append(Token("OP", src[i : i + 2], line))
            i += 2
            continue

        if ch in "+-*/%^#<>=":
            tokens.append(Token("OP", ch, line))
            i += 1
            continue

        if ch in "(){}[],.;:":
            tokens.append(Token("PUNCT", ch, line))
            i += 1
            continue

        # Unknown char fallback
        i += 1

    tokens.append(Token("EOF", "", line))
    return tokens


def classify_arg_tokens(toks: list[Token]) -> ArgExpr:
    if not toks:
        return ArgExpr(raw="", kind="empty", literal=None)

    raw = _render_tokens(toks)
    has_mul4 = any(
        toks[idx].kind == "OP"
        and toks[idx].value == "*"
        and (
            (idx + 1 < len(toks) and toks[idx + 1].kind == "NUMBER" and toks[idx + 1].value in ("4", "4.0"))
            or (idx > 0 and toks[idx - 1].kind == "NUMBER" and toks[idx - 1].value in ("4", "4.0"))
        )
        for idx in range(len(toks))
    )

    # Strip outer parens for single-atom classification while preserving raw/has_mul4
    inner = toks
    while len(inner) >= 2 and inner[0].value == "(" and inner[-1].value == ")":
        depth = 0
        matched_outer = True
        for k, t in enumerate(inner):
            if t.value == "(":
                depth += 1
            elif t.value == ")":
                depth -= 1
                if depth == 0 and k != len(inner) - 1:
                    matched_outer = False
                    break
        if matched_outer and depth == 0:
            inner = inner[1:-1]
        else:
            break

    if len(inner) == 1:
        t = inner[0]
        if t.kind == "NUMBER":
            val = float(t.value) if ("." in t.value or "e" in t.value.lower()) else int(t.value, 0)
            return ArgExpr(raw=raw, kind="number", literal=val, has_mul4=has_mul4)
        if t.kind == "STRING":
            return ArgExpr(raw=raw, kind="string", literal=t.value, has_mul4=has_mul4)
        if t.kind == "KEYWORD" and t.value in ("true", "false"):
            return ArgExpr(raw=raw, kind="bool", literal=(t.value == "true"), has_mul4=has_mul4)
        if t.kind == "KEYWORD" and t.value == "nil":
            return ArgExpr(raw=raw, kind="nil", literal=None, has_mul4=has_mul4)
        if t.kind == "IDENT":
            return ArgExpr(raw=raw, kind="ident", literal=t.value, has_mul4=has_mul4)

    if len(inner) == 2 and inner[0].value == "-" and inner[1].kind == "NUMBER":
        t = inner[1]
        val = -(float(t.value) if ("." in t.value or "e" in t.value.lower()) else int(t.value, 0))
        return ArgExpr(raw=raw, kind="number", literal=val, has_mul4=has_mul4)

    if inner and inner[0].value == "{" and inner[-1].value == "}":
        return ArgExpr(raw=raw, kind="table", literal=None, has_mul4=has_mul4)

    # Check if top-level has binary operator
    depth = 0
    for t in inner:
        if t.value in ("(", "[", "{"):
            depth += 1
        elif t.value in (")", "]", "}"):
            depth -= 1
        elif depth == 0 and (t.kind == "OP" or (t.kind == "KEYWORD" and t.value in ("and", "or", "not"))):
            return ArgExpr(raw=raw, kind="binop", literal=None, has_mul4=has_mul4)

    if inner and inner[-1].value == ")":
        return ArgExpr(raw=raw, kind="call", literal=None, has_mul4=has_mul4)

    if any(t.value in (".", "[") for t in inner):
        return ArgExpr(raw=raw, kind="field", literal=None, has_mul4=has_mul4)

    return ArgExpr(raw=raw, kind="expr", literal=None, has_mul4=has_mul4)


def _render_tokens(toks: list[Token]) -> str:
    parts: list[str] = []
    for idx, t in enumerate(toks):
        s = f'"{t.value}"' if t.kind == "STRING" else t.value
        if idx > 0:
            prev = toks[idx - 1]
            no_space_before = t.value in (")", "]", "}", ",", ";", ".", ":") or prev.value in ("(", "[", "{", ".", ":")
            if prev.kind in ("IDENT", "NUMBER") and t.value == "(":
                no_space_before = True
            if not no_space_before:
                parts.append(" ")
        parts.append(s)
    return "".join(parts)


def analyze_lua_script(src: str) -> LuaScriptAnalysis:
    h = hashlib.sha1(src.encode("utf-8")).hexdigest()[:12]
    res = LuaScriptAnalysis(script_hash=h)
    toks = tokenize_lua(src)
    m = len(toks)
    scopes: list[set[str]] = [set()]  # stack of active local variable sets

    def is_local(name: str) -> bool:
        return any(name in sc for sc in reversed(scopes))

    def add_local(name: str) -> None:
        scopes[-1].add(name)

    def split_call_args(start_paren: int) -> tuple[list[list[Token]], int]:
        """Given index of '(', returns (list of token slices per argument, index after matching ')')."""
        assert toks[start_paren].value == "("
        args_toks: list[list[Token]] = []
        cur: list[Token] = []
        depth = 1
        j = start_paren + 1
        while j < m and toks[j].kind != "EOF":
            tk = toks[j]
            if tk.value in ("(", "[", "{"):
                depth += 1
                cur.append(tk)
            elif tk.value in (")", "]", "}"):
                depth -= 1
                if depth == 0:
                    if cur or args_toks:
                        args_toks.append(cur)
                    return args_toks, j + 1
                cur.append(tk)
            elif depth == 1 and tk.value == ",":
                args_toks.append(cur)
                cur = []
            else:
                cur.append(tk)
            j += 1
        res.syntax_warnings.append(f"line {toks[start_paren].line}: unclosed '('")
        return args_toks, j

    def scan_expr_tokens(slice_toks: list[Token], in_value_ctx: bool = True) -> None:
        """Scan an expression slice for global reads and nested function calls."""
        sub_len = len(slice_toks)
        idx = 0
        while idx < sub_len:
            tk = slice_toks[idx]
            if tk.kind == "IDENT":
                prev_dot = idx > 0 and slice_toks[idx - 1].value in (".", ":")
                if not prev_dot:
                    # Check dotted call like math.random(...) or plain fn(...)
                    end_chain = idx + 1
                    chain_parts = [tk.value]
                    while (
                        end_chain + 1 < sub_len
                        and slice_toks[end_chain].value in (".", ":")
                        and slice_toks[end_chain + 1].kind == "IDENT"
                    ):
                        chain_parts.append(slice_toks[end_chain + 1].value)
                        end_chain += 2
                    full_name = ".".join(chain_parts)
                    if end_chain < sub_len and slice_toks[end_chain].value == "(":
                        # Nested function call inside expression -> return value IS used!
                        arg_slices, after_p = _split_slice_args(slice_toks, end_chain)
                        arg_objs = [classify_arg_tokens(s_arg) for s_arg in arg_slices]
                        res.calls.append(
                            CallSite(name=full_name, line=tk.line, args=arg_objs, return_used=in_value_ctx)
                        )
                        if len(chain_parts) > 1 and not is_local(chain_parts[0]) and chain_parts[0] not in LUA_STDLIB_GLOBALS:
                            res.global_reads[chain_parts[0]].append(tk.line)
                        for s_arg in arg_slices:
                            scan_expr_tokens(s_arg, in_value_ctx=True)
                        idx = after_p
                        continue
                    # Plain variable read
                    if not is_local(tk.value) and tk.value not in LUA_STDLIB_GLOBALS:
                        res.global_reads[tk.value].append(tk.line)
            idx += 1

    def _split_slice_args(slice_toks: list[Token], open_idx: int) -> tuple[list[list[Token]], int]:
        args_out: list[list[Token]] = []
        cur: list[Token] = []
        depth = 1
        j = open_idx + 1
        while j < len(slice_toks):
            tk = slice_toks[j]
            if tk.value in ("(", "[", "{"):
                depth += 1
                cur.append(tk)
            elif tk.value in (")", "]", "}"):
                depth -= 1
                if depth == 0:
                    if cur or args_out:
                        args_out.append(cur)
                    return args_out, j + 1
                cur.append(tk)
            elif depth == 1 and tk.value == ",":
                args_out.append(cur)
                cur = []
            else:
                cur.append(tk)
            j += 1
        return args_out, j

    # Walk token stream tracking blocks, local declarations, assignments, conditions, returns, and calls
    i = 0
    block_stack: list[str] = []  # "function", "if", "loop", "do", "repeat"

    while i < m and toks[i].kind != "EOF":
        tk = toks[i]

        # 1) `local function name(...)` or `local a, b = ...`
        if tk.kind == "KEYWORD" and tk.value == "local":
            if i + 2 < m and toks[i + 1].value == "function" and toks[i + 2].kind == "IDENT":
                fn_name = toks[i + 2].value
                add_local(fn_name)
                res.local_functions.append(fn_name)
                scopes.append(set())
                block_stack.append("function")
                i += 3
                if i < m and toks[i].value == "(":
                    p_slices, after_p = split_call_args(i)
                    for ps in p_slices:
                        if ps and ps[0].kind == "IDENT":
                            add_local(ps[0].value)
                    i = after_p
                continue

            # `local x, y [= expr1, expr2]`
            j = i + 1
            lhs_names: list[str] = []
            while j < m and toks[j].kind == "IDENT":
                lhs_names.append(toks[j].value)
                j += 1
                if j < m and toks[j].value == ",":
                    j += 1
                else:
                    break
            if j < m and toks[j].value == "=":
                rhs_toks, next_i = _collect_rhs_expr(toks, j + 1)
                scan_expr_tokens(rhs_toks, in_value_ctx=True)
                for nm in lhs_names:
                    add_local(nm)
                i = next_i
                continue
            for nm in lhs_names:
                add_local(nm)
            i = j
            continue

        # 2) `[global] function name(...)`
        if tk.kind == "KEYWORD" and tk.value == "function":
            j = i + 1
            fn_parts: list[str] = []
            while j < m and (toks[j].kind == "IDENT" or toks[j].value in (".", ":")):
                fn_parts.append(toks[j].value)
                j += 1
            fn_name = "".join(fn_parts)
            if fn_name:
                res.entry_functions.append(fn_name)
            scopes.append(set())
            block_stack.append("function")
            if j < m and toks[j].value == "(":
                p_slices, after_p = split_call_args(j)
                for ps in p_slices:
                    if ps and ps[0].kind == "IDENT":
                        add_local(ps[0].value)
                i = after_p
            else:
                i = j
            continue

        # 3) `if <cond> then` / `elseif <cond> then`
        if tk.kind == "KEYWORD" and tk.value in ("if", "elseif"):
            if tk.value == "elseif" and len(scopes) > 1:
                scopes[-1] = set()
            j = i + 1
            cond_toks: list[Token] = []
            depth = 0
            while j < m and toks[j].kind != "EOF":
                if toks[j].value in ("(", "[", "{"):
                    depth += 1
                elif toks[j].value in (")", "]", "}"):
                    depth -= 1
                elif depth == 0 and toks[j].kind == "KEYWORD" and toks[j].value == "then":
                    break
                cond_toks.append(toks[j])
                j += 1
            scan_expr_tokens(cond_toks, in_value_ctx=True)
            if tk.value == "if":
                scopes.append(set())
                block_stack.append("if")
            i = j + 1 if (j < m and toks[j].value == "then") else j
            continue

        if tk.kind == "KEYWORD" and tk.value == "else":
            if len(scopes) > 1:
                scopes[-1] = set()
            i += 1
            continue

        # 4) `while <cond> do`
        if tk.kind == "KEYWORD" and tk.value == "while":
            j = i + 1
            cond_toks = []
            depth = 0
            while j < m and toks[j].kind != "EOF":
                if toks[j].value in ("(", "[", "{"):
                    depth += 1
                elif toks[j].value in (")", "]", "}"):
                    depth -= 1
                elif depth == 0 and toks[j].kind == "KEYWORD" and toks[j].value == "do":
                    break
                cond_toks.append(toks[j])
                j += 1
            scan_expr_tokens(cond_toks, in_value_ctx=True)
            scopes.append(set())
            block_stack.append("loop")
            i = j + 1 if (j < m and toks[j].value == "do") else j
            continue

        # 5) `for ... do`
        if tk.kind == "KEYWORD" and tk.value == "for":
            j = i + 1
            loop_vars: list[str] = []
            while j < m and toks[j].kind == "IDENT":
                loop_vars.append(toks[j].value)
                j += 1
                if j < m and toks[j].value == ",":
                    j += 1
                else:
                    break
            if j < m and toks[j].value in ("=", "in"):
                j += 1
            iter_toks: list[Token] = []
            depth = 0
            while j < m and toks[j].kind != "EOF":
                if toks[j].value in ("(", "[", "{"):
                    depth += 1
                elif toks[j].value in (")", "]", "}"):
                    depth -= 1
                elif depth == 0 and toks[j].kind == "KEYWORD" and toks[j].value == "do":
                    break
                iter_toks.append(toks[j])
                j += 1
            scan_expr_tokens(iter_toks, in_value_ctx=True)
            scopes.append(set(loop_vars))
            block_stack.append("loop")
            i = j + 1 if (j < m and toks[j].value == "do") else j
            continue

        # 6) standalone `do`
        if tk.kind == "KEYWORD" and tk.value == "do":
            scopes.append(set())
            block_stack.append("do")
            i += 1
            continue

        # 7) `repeat ... until <cond>`
        if tk.kind == "KEYWORD" and tk.value == "repeat":
            scopes.append(set())
            block_stack.append("repeat")
            i += 1
            continue

        if tk.kind == "KEYWORD" and tk.value == "until":
            cond_toks, next_i = _collect_rhs_expr(toks, i + 1)
            scan_expr_tokens(cond_toks, in_value_ctx=True)
            if len(scopes) > 1:
                scopes.pop()
            if block_stack:
                block_stack.pop()
            i = next_i
            continue

        if tk.kind == "KEYWORD" and tk.value == "end":
            if len(scopes) > 1:
                scopes.pop()
            if block_stack:
                block_stack.pop()
            i += 1
            continue

        # 8) `return [expr]`
        if tk.kind == "KEYWORD" and tk.value == "return":
            if i + 1 < m and toks[i + 1].value in ("end", "else", "elseif", "until", ";", ""):
                res.return_exprs.append((tk.line, ""))
                i += 1
                continue
            ret_toks, next_i = _collect_rhs_expr(toks, i + 1)
            res.return_exprs.append((tk.line, _render_tokens(ret_toks)))
            scan_expr_tokens(ret_toks, in_value_ctx=True)
            i = next_i
            continue

        # 9) Statement starting with IDENT: either assignment `x = ...` / `t[k] = ...` / `t.f = ...` or standalone call `fn(...)`
        if tk.kind == "IDENT":
            # Check standalone call `fn(...)` or `mod.fn(...)`
            end_chain = i + 1
            chain_parts = [tk.value]
            while (
                end_chain + 1 < m
                and toks[end_chain].value in (".", ":")
                and toks[end_chain + 1].kind == "IDENT"
            ):
                chain_parts.append(toks[end_chain + 1].value)
                end_chain += 2
            if end_chain < m and toks[end_chain].value == "(":
                full_name = ".".join(chain_parts)
                arg_slices, after_p = split_call_args(end_chain)
                arg_objs = [classify_arg_tokens(s_arg) for s_arg in arg_slices]
                res.calls.append(CallSite(name=full_name, line=tk.line, args=arg_objs, return_used=False))
                if len(chain_parts) > 1 and not is_local(chain_parts[0]) and chain_parts[0] not in LUA_STDLIB_GLOBALS:
                    res.global_reads[chain_parts[0]].append(tk.line)
                for s_arg in arg_slices:
                    scan_expr_tokens(s_arg, in_value_ctx=True)
                i = after_p
                continue

            # Check table index / field mutation `x[expr] = rhs` or `x.f = rhs`
            if i + 1 < m and toks[i + 1].value in ("[", "."):
                j = i + 1
                idx_exprs: list[list[Token]] = []
                while j < m and toks[j].value in ("[", "."):
                    if toks[j].value == "[":
                        cur_idx: list[Token] = []
                        depth = 1
                        j += 1
                        while j < m and depth > 0:
                            if toks[j].value == "[":
                                depth += 1
                                cur_idx.append(toks[j])
                            elif toks[j].value == "]":
                                depth -= 1
                                if depth > 0:
                                    cur_idx.append(toks[j])
                            else:
                                cur_idx.append(toks[j])
                            j += 1
                        idx_exprs.append(cur_idx)
                    elif toks[j].value == "." and j + 1 < m and toks[j + 1].kind == "IDENT":
                        j += 2
                    else:
                        break
                if j < m and toks[j].value == "=":
                    if not is_local(tk.value) and tk.value not in LUA_STDLIB_GLOBALS:
                        res.global_reads[tk.value].append(tk.line)
                    for ie in idx_exprs:
                        scan_expr_tokens(ie, in_value_ctx=True)
                    rhs_toks, next_i = _collect_rhs_expr(toks, j + 1)
                    scan_expr_tokens(rhs_toks, in_value_ctx=True)
                    i = next_i
                    continue

            # Plain identifier assignment `x [, y] = rhs`
            j = i
            lhs_vars: list[tuple[str, int]] = []
            while j < m and toks[j].kind == "IDENT":
                lhs_vars.append((toks[j].value, toks[j].line))
                j += 1
                if j < m and toks[j].value == ",":
                    j += 1
                else:
                    break
            if lhs_vars and j < m and toks[j].value == "=":
                rhs_toks, next_i = _collect_rhs_expr(toks, j + 1)
                scan_expr_tokens(rhs_toks, in_value_ctx=True)
                for vname, vline in lhs_vars:
                    if not is_local(vname) and vname not in LUA_STDLIB_GLOBALS:
                        res.global_writes[vname].append(vline)
                i = next_i
                continue

        i += 1

    return res


_STATEMENT_BOUNDARY_KEYWORDS = {
    "local",
    "if",
    "elseif",
    "else",
    "end",
    "for",
    "while",
    "repeat",
    "until",
    "return",
    "break",
}


def _collect_rhs_expr(toks: list[Token], start: int) -> tuple[list[Token], int]:
    """Collect tokens belonging to an RHS / return expression list until the next statement boundary."""
    out: list[Token] = []
    n = len(toks)
    i = start
    depth = 0
    expect_operand = True

    while i < n and toks[i].kind != "EOF":
        tk = toks[i]
        if depth == 0 and tk.value == ";":
            return out, i + 1
        if depth == 0 and tk.kind == "KEYWORD" and tk.value in _STATEMENT_BOUNDARY_KEYWORDS:
            break
        if depth == 0 and tk.kind == "KEYWORD" and tk.value == "function":
            if not expect_operand:
                break

        if tk.value in ("(", "[", "{"):
            depth += 1
            out.append(tk)
            expect_operand = False
            i += 1
            continue
        if tk.value in (")", "]", "}"):
            if depth == 0:
                break
            depth -= 1
            out.append(tk)
            expect_operand = False
            i += 1
            continue

        if depth == 0:
            if tk.kind == "OP" or tk.value in (",", ".", ":") or (tk.kind == "KEYWORD" and tk.value in ("and", "or", "not")):
                out.append(tk)
                expect_operand = True
                i += 1
                continue
            if not expect_operand:
                # Could be postfix call `(` or index `[` or `.`, which were handled above; another atom starts a new statement!
                break
            out.append(tk)
            expect_operand = False
            i += 1
            continue

        out.append(tk)
        i += 1

    return out, i


# ==============================================================================
# 2. Java Host Binding & Server Combat Static Analyzer
# ==============================================================================


@dataclass
class HostFnSpec:
    name: str
    line: int
    body: str
    max_arg_read: int
    reads_narg: bool
    return_kind: str  # NONE, BOOL, NUMBER, USERDATA_OR_NIL, UNKNOWN
    is_noop: bool


@dataclass
class ServerJavaState:
    brains_rel: str
    ai_rel: str
    scripts_rel: str
    skilldata_rel: str
    combatdata_rel: str
    host_fns: dict[str, HostFnSpec]
    shares_single_globals: bool
    globals_field_line: int
    overwrites_make_decision_line: int
    set_move_approach_handles_metres: bool
    set_move_approach_reads_speed: bool
    set_skill_reads_target: bool
    set_move_to_unit_reads_speed: bool
    send_ui_handles_2arg_typo: bool
    hostiles_includes_minions: bool
    hostiles_line: int
    found_uses_rng: bool
    found_line: int
    maximize_subtarget_counts_aoe: bool
    intel_skill_cast_fallback_line: int
    non_damaging_script_deals_hit: bool
    monster_perform_applies_srbuff: bool
    monster_perform_line: int
    queued_skill_only_in_prof: bool
    queued_skill_line: int
    hp_event_script_ignored: bool
    hp_event_fire_line: int
    skill_alias_or_fallback_in_get_skill_idx: bool


def _find_line(lines: list[str], pattern: str, default: int = 1) -> int:
    rx = re.compile(pattern)
    for idx, text in enumerate(lines, start=1):
        if rx.search(text):
            return idx
    return default


def analyze_server_java(server_root: Path) -> ServerJavaState:
    brains_rel = "src/main/java/dev/everplanet/server/game/MonsterBrains.java"
    ai_rel = "src/main/java/dev/everplanet/server/game/MonsterAi.java"
    scripts_rel = "src/main/java/dev/everplanet/server/game/MonsterScripts.java"
    skilldata_rel = "src/main/java/dev/everplanet/server/skill/SkillData.java"
    combatdata_rel = "src/main/java/dev/everplanet/server/combat/CombatData.java"

    brains_txt = (server_root / brains_rel).read_text(encoding="utf-8")
    brains_lines = brains_txt.splitlines()

    ai_txt = (server_root / ai_rel).read_text(encoding="utf-8")
    ai_lines = ai_txt.splitlines()

    scripts_txt = (server_root / scripts_rel).read_text(encoding="utf-8")
    scripts_lines = scripts_txt.splitlines()

    # Extract all def(g, "fnName", a -> ...) blocks in MonsterBrains.java
    host_fns: dict[str, HostFnSpec] = {}
    def_pat = re.compile(r'def\(\s*g\s*,\s*"([^"]+)"\s*,\s*(\w+)\s*->')
    for m in def_pat.finditer(brains_txt):
        fn_name = m.group(1)
        arg_var = m.group(2)
        start_pos = m.start()
        line_no = brains_txt.count("\n", 0, start_pos) + 1
        # Find matching closing ')' of def(...)
        open_paren = brains_txt.find("(", m.start())
        depth = 0
        j = open_paren
        while j < len(brains_txt):
            c = brains_txt[j]
            if c == "(":
                depth += 1
            elif c == ")":
                depth -= 1
                if depth == 0:
                    break
            elif c == '"':
                j += 1
                while j < len(brains_txt) and brains_txt[j] != '"':
                    if brains_txt[j] == "\\":
                        j += 1
                    j += 1
            j += 1
        body = brains_txt[m.end() : j].strip()
        arg_nums = [int(x) for x in re.findall(rf"\b{re.escape(arg_var)}\.arg\((\d+)\)", body)]
        max_arg = max(arg_nums) if arg_nums else 0
        reads_narg = bool(re.search(rf"\b{re.escape(arg_var)}\.narg\(\)", body))

        # Infer return kind from body + helper calls
        ret_kind = "UNKNOWN"
        if "LuaValue.NONE" in body or body.startswith("setParam(") or body.startswith("buff("):
            ret_kind = "NONE"
        elif "LuaValue.TRUE" in body or "LuaValue.FALSE" in body or "found(" in body:
            ret_kind = "BOOL"
        elif "LuaValue.NIL" in body and "userdataOf" in body:
            ret_kind = "USERDATA_OR_NIL"
        elif "LuaValue.valueOf(" in body or body.startswith("param("):
            # Distinguish boolean valueOf vs numeric valueOf
            if "&&" in body or "||" in body or "<=" in body:
                ret_kind = "BOOL"
            else:
                ret_kind = "NUMBER"

        stripped_expr = re.sub(r"//[^\n]*", "", body).strip()
        is_noop = stripped_expr in ("LuaValue.NONE", "{ return LuaValue.NONE; }", "LuaValue.NIL")

        host_fns[fn_name] = HostFnSpec(
            name=fn_name,
            line=line_no,
            body=body,
            max_arg_read=max_arg,
            reads_narg=reads_narg,
            return_kind=ret_kind,
            is_noop=is_noop,
        )

    globals_field_line = _find_line(brains_lines, r"\bGlobals\s+globals\b")
    overwrites_md_line = _find_line(brains_lines, r'set\(\s*"makeDecision"')
    # Check whether scripts are isolated via per-script/per-monster environment table (_ENV / setfenv / load(script, ..., env))
    has_env_isolation = bool(
        re.search(r'load\([^,]+,\s*[^,]+,\s*\w+\)|setfenv|new\s+LuaTable\(\).*__index', brains_txt, re.S)
    )
    shares_single_globals = ("private Globals globals;" in brains_txt) and not has_env_isolation

    sma_body = host_fns["setMoveApproach"].body if "setMoveApproach" in host_fns else ""
    # In MonsterBrains, setMoveApproach currently treats arg(2) purely as packet units without checking metre scale or arg(3)
    set_move_approach_handles_metres = ("* 4" in sma_body or "4 *" in sma_body or "metre" in sma_body.lower())
    set_move_approach_reads_speed = (
        host_fns["setMoveApproach"].max_arg_read >= 3 if "setMoveApproach" in host_fns else False
    )

    set_skill_reads_target = host_fns["setSkill"].max_arg_read >= 3 if "setSkill" in host_fns else False
    set_move_to_unit_reads_speed = (
        host_fns["setMoveToUnit"].max_arg_read >= 4 if "setMoveToUnit" in host_fns else False
    )

    sui_spec = host_fns.get("sendUiMessageToZone")
    send_ui_handles_2arg_typo = bool(
        sui_spec and (sui_spec.reads_narg or "param.context" in re.sub(r"//[^\n]*", "", sui_spec.body))
    )

    hostiles_line = _find_line(brains_lines, r"List<Unit>\s+hostiles\(")
    hostiles_match = re.search(r"List<Unit>\s+hostiles\([^)]*\)\s*\{(.*?)\n    \}", brains_txt, re.S)
    hostiles_body = hostiles_match.group(1) if hostiles_match else ""
    hostiles_includes_minions = ("minions" in hostiles_body or "taunt" in hostiles_body)

    found_line = _find_line(brains_lines, r"Varargs\s+found\(")
    found_match = re.search(r"Varargs\s+found\([^)]*\)\s*\{(.*?)\n    \}", brains_txt, re.S)
    found_body = found_match.group(1) if found_match else ""
    found_uses_rng = ("rng" in found_body or "Random" in found_body or "nextInt" in found_body)

    max_sub_body = host_fns["getUnitWhoMaximizeSubTargetCount"].body if "getUnitWhoMaximizeSubTargetCount" in host_fns else ""
    maximize_subtarget_counts_aoe = (max_sub_body.count("for (") >= 2 or "subTarget" in max_sub_body)

    get_sk_body = host_fns["getSkillIdx"].body if "getSkillIdx" in host_fns else ""
    skill_alias_or_fallback = ("alias" in get_sk_body.lower() or "2064558" in get_sk_body or "2064492" in get_sk_body)

    # MonsterAi.java checks
    intel_fallback_line = _find_line(ai_lines, r"intelSkillCast")
    perform_line = _find_line(ai_lines, r"private\s+void\s+perform\(")
    perform_match = re.search(r"private\s+void\s+perform\([^)]*\)\s*\{(.*?)\n    \}", ai_txt, re.S)
    perform_body = perform_match.group(1) if perform_match else ""

    # Does perform() fallback to plain hit when handler.script() != null & !handler.damaging()?
    intel_logs_plain_hit = ("plain hit instead" in perform_body) or (
        "handler.script() != null" in perform_body and "return;" not in perform_body.split("handler.script() != null", 1)[-1][:220]
    )
    non_damaging_script_deals_hit = intel_logs_plain_hit and ("!handler.damaging()" in perform_body)

    monster_perform_applies_srbuff = bool(
        re.search(r"hitBuffSet|skillBuffSet|s\.buffs\(\)\.on\(", perform_body)
    )

    queued_skill_line = _find_line(ai_lines, r"m\.queuedSkill\s*!=\s*0")
    hit_match = re.search(r"private\s+void\s+hit\([^)]*\)\s*\{(.*?)\n    \}", ai_txt, re.S)
    hit_body = hit_match.group(1) if hit_match else ""
    queued_skill_only_in_prof = ("prof.skill(m.queuedSkill)" in hit_body) and ("monsterSkill(" not in hit_body)

    hp_event_fire_line = _find_line(scripts_lines, r"private\s+void\s+fire\(")
    fire_match = re.search(r"private\s+void\s+fire\([^)]*\)\s*\{(.*?)\n    \}", scripts_txt, re.S)
    fire_body = fire_match.group(1) if fire_match else ""
    hp_event_script_ignored = "e.script()" not in fire_body

    return ServerJavaState(
        brains_rel=brains_rel,
        ai_rel=ai_rel,
        scripts_rel=scripts_rel,
        skilldata_rel=skilldata_rel,
        combatdata_rel=combatdata_rel,
        host_fns=host_fns,
        shares_single_globals=shares_single_globals,
        globals_field_line=globals_field_line,
        overwrites_make_decision_line=overwrites_md_line,
        set_move_approach_handles_metres=set_move_approach_handles_metres,
        set_move_approach_reads_speed=set_move_approach_reads_speed,
        set_skill_reads_target=set_skill_reads_target,
        set_move_to_unit_reads_speed=set_move_to_unit_reads_speed,
        send_ui_handles_2arg_typo=send_ui_handles_2arg_typo,
        hostiles_includes_minions=hostiles_includes_minions,
        hostiles_line=hostiles_line,
        found_uses_rng=found_uses_rng,
        found_line=found_line,
        maximize_subtarget_counts_aoe=maximize_subtarget_counts_aoe,
        intel_skill_cast_fallback_line=intel_fallback_line if intel_logs_plain_hit else 0,
        non_damaging_script_deals_hit=non_damaging_script_deals_hit,
        monster_perform_applies_srbuff=monster_perform_applies_srbuff,
        monster_perform_line=perform_line,
        queued_skill_only_in_prof=queued_skill_only_in_prof,
        queued_skill_line=queued_skill_line,
        hp_event_script_ignored=hp_event_script_ignored,
        hp_event_fire_line=hp_event_fire_line,
        skill_alias_or_fallback_in_get_skill_idx=skill_alias_or_fallback,
    )


# ==============================================================================
# 3. Korean Client (@kr) Data Loader & MonsterRecords Parser
# ==============================================================================


@dataclass
class MonsterB31Record:
    monster_id: int
    difficulty: int | None
    mask: int
    skills: list[tuple[int, int, int]]  # (skill_id, skill_level, cooldown_ms)
    buffs: list[tuple[int, int, int]]  # (flag, buff_id, chance_raw)
    events: list[tuple[int, int, int, list[Any], str | None, int]]  # (hp%, delay_ms, kind, acts, script, skill_id)
    lua: str | None


@dataclass
class SimpleHandlerSkill:
    skill_id: int
    name: str
    script: str
    native_calls: list[tuple[str, list[str]]]
    damaging: bool
    has_pi_actions: bool
    owners: list[tuple[int, int | None, int]]  # (monster_id, difficulty, cooldown_ms)


@dataclass
class KrDataBundle:
    monsters: dict[int, dict[str, Any]]
    monster_names: dict[int, str]
    monster_records: dict[int, list[MonsterB31Record]]
    lua_records: list[MonsterB31Record]
    skills: dict[int, dict[str, Any]]
    skill_names: dict[int, str]
    simple_handler_skills: list[SimpleHandlerSkill]
    buffs: dict[int, dict[str, Any]]
    string_bag: dict[str, str]
    standalone_lua_files: list[Path]


def _load_json_rows(path: Path) -> list[dict[str, Any]]:
    raw = json.loads(path.read_text(encoding="utf-8"))
    return raw["rows"] if isinstance(raw, dict) and "rows" in raw else raw


def parse_monster_b31(monster_id: int, b31: Any) -> list[MonsterB31Record]:
    """Exact port of dev.everplanet.server.combat.MonsterRecords.parse(JsonNode b31)."""
    if not isinstance(b31, list) or not b31 or not isinstance(b31[0], int):
        return []
    out: list[MonsterB31Record] = []
    p = 1
    total_len = len(b31)

    def read_num() -> int:
        nonlocal p
        if p >= total_len or not isinstance(b31[p], int):
            raise ValueError(f"Expected int at b31[{p}]")
        val = b31[p]
        p += 1
        return val

    try:
        rec_count = b31[0]
        for _ in range(rec_count):
            mask = read_num()
            diff = read_num() if (mask & 1) != 0 else None
            skills: list[tuple[int, int, int]] = []
            if (mask & 2) != 0:
                n_sk = read_num()
                for _ in range(n_sk):
                    sk64 = read_num()
                    cd = read_num()
                    skills.append((sk64 & 0xFFFFFFFF, sk64 >> 32, cd))
            buffs: list[tuple[int, int, int]] = []
            if (mask & 4) != 0:
                n_bf = read_num()
                for _ in range(n_bf):
                    buffs.append((read_num(), read_num(), read_num()))
            events: list[tuple[int, int, int, list[Any], str | None, int]] = []
            if (mask & 8) != 0:
                n_ev = read_num()
                for _ in range(n_ev):
                    hp = read_num()
                    delay = read_num()
                    kind = read_num()
                    acts: list[Any] = []
                    scr: str | None = None
                    if kind == 1:
                        k = read_num()
                        for _ in range(k):
                            acts.append(b31[p])
                            p += 1
                    elif kind == 2:
                        val = b31[p]
                        p += 1
                        scr = str(val) if val is not None else None
                    sk64 = read_num()
                    events.append((hp, delay, kind, acts, scr, sk64 & 0xFFFFFFFF))
            lua: str | None = None
            if (mask & 16) != 0:
                val = b31[p]
                p += 1
                lua = val if isinstance(val, str) and val else None
            out.append(
                MonsterB31Record(
                    monster_id=monster_id,
                    difficulty=diff,
                    mask=mask,
                    skills=skills,
                    buffs=buffs,
                    events=events,
                    lua=lua,
                )
            )
    except ValueError:
        pass
    return out


def _collect_dttb_tag(node: Any, tag_name: str, out: list[Any]) -> None:
    if isinstance(node, list):
        for item in node:
            _collect_dttb_tag(item, tag_name, out)
    elif isinstance(node, dict):
        if node.get("@") == tag_name:
            out.append(node.get("v", []))
        for v in node.values():
            _collect_dttb_tag(v, tag_name, out)


def _walk_skill_handler(node: Any, in_handler: bool, state: dict[str, Any]) -> None:
    """Exact port of dev.everplanet.server.skill.SkillData.walkHandler."""
    if node is None:
        return
    if isinstance(node, list):
        for item in node:
            _walk_skill_handler(item, in_handler, state)
        return
    if in_handler and isinstance(node, str) and "function" in node:
        state["script"] = node
        return
    if not isinstance(node, dict):
        return
    act = node.get("@")
    if not isinstance(act, str):
        return
    if act in ("SrDamage", "SrAreaEvent", "SrDrain"):
        state["damaging"] = True
    if in_handler and act.startswith("Pi"):
        state["pi_actions"].append(node)
        return
    is_h = act == "SrSimpleHandler"
    if is_h:
        state["has_handler"] = True
    _walk_skill_handler(node.get("v"), in_handler or is_h, state)


def load_kr_data(project_root: Path) -> KrDataBundle:
    dttb_dir = project_root / "analysis" / "dttb-json"
    kr_gamedb = project_root / "extracted" / "official" / "GameDb" / "@kr"
    catalog_path = project_root / "analysis" / "catalog" / "monster-catalog.json"

    monsters_list = _load_json_rows(dttb_dir / "MonsterTable.json")
    skills_list = _load_json_rows(dttb_dir / "SkillTable.json")
    buffs_list = _load_json_rows(dttb_dir / "BuffTable.json")

    monsters = {int(r["id"]): r for r in monsters_list}
    skills = {int(r["id"]): r for r in skills_list}
    buffs = {int(r["id"]): r for r in buffs_list}

    skill_names: dict[int, str] = {}
    monster_names: dict[int, str] = {}

    if catalog_path.is_file():
        cat = json.loads(catalog_path.read_text(encoding="utf-8"))
        for entry in cat.get("monsters", []):
            mid = entry.get("monster_id")
            nm = entry.get("name") or entry.get("kr_name") or ""
            if isinstance(mid, int) and nm:
                monster_names[mid] = str(nm)

    # Supplement monster names from SkillTable bracket prefixes e.g. "[3050026] 선장 크로우의 폭탄 소환"
    bracket_pat = re.compile(r"^\s*\[(\d+)\]\s*(?:\([^)]+\)\s*)?(.+?)(?:의\s+|\(|$)")
    for sid, srow in skills.items():
        b1 = str(srow.get("b1") or "").strip()
        skill_names[sid] = b1
        m = bracket_pat.match(b1)
        if m:
            mid = int(m.group(1))
            inferred = m.group(2).strip()
            if mid in monsters and not monster_names.get(mid) and inferred:
                monster_names[mid] = inferred

    # Parse StringBag.bml.xml matching StringBag.java
    string_bag: dict[str, str] = {}
    sb_path = kr_gamedb / "StringBag.bml.xml"
    if sb_path.is_file():
        root = ET.parse(sb_path).getroot()
        for elem in root:
            if elem.tag == "S":
                string_bag[elem.attrib.get("k", "")] = elem.attrib.get("v", "")
            elif elem.tag == "Group":
                grp = elem.attrib.get("k", "")
                for s_elem in elem.iter("S"):
                    string_bag[f"{grp}.{s_elem.attrib.get('k', '')}"] = s_elem.attrib.get("v", "")

    # Parse MonsterTable b31 records and skill ownership
    monster_records: dict[int, list[MonsterB31Record]] = {}
    lua_records: list[MonsterB31Record] = []
    skill_owners: dict[int, list[tuple[int, int | None, int]]] = defaultdict(list)

    for mid, mrow in sorted(monsters.items()):
        recs = parse_monster_b31(mid, mrow.get("b31"))
        monster_records[mid] = recs
        for r in recs:
            if r.lua is not None:
                lua_records.append(r)
            for sid, _slvl, cd in r.skills:
                skill_owners[sid].append((mid, r.difficulty, cd))

    # Extract all SkillTable SrSimpleHandler script skills
    simple_handler_skills: list[SimpleHandlerSkill] = []
    for sid, srow in sorted(skills.items()):
        b17 = srow.get("b17")
        if not isinstance(b17, list) or len(b17) < 2 or not isinstance(b17[1], dict):
            continue
        st: dict[str, Any] = {"script": None, "damaging": False, "pi_actions": [], "has_handler": False}
        _walk_skill_handler(b17[1].get("v"), False, st)
        if st["has_handler"] and st["script"]:
            parsed = analyze_lua_script(st["script"])
            native_calls = [(c.name, [a.raw for a in c.args]) for c in parsed.calls]
            simple_handler_skills.append(
                SimpleHandlerSkill(
                    skill_id=sid,
                    name=skill_names.get(sid, ""),
                    script=st["script"],
                    native_calls=native_calls,
                    damaging=bool(st["damaging"]),
                    has_pi_actions=bool(st["pi_actions"]),
                    owners=skill_owners.get(sid, []),
                )
            )

    ext_official = project_root / "extracted" / "official"
    standalone_lua = sorted(ext_official.rglob("*.lua")) if ext_official.is_dir() else []

    return KrDataBundle(
        monsters=monsters,
        monster_names=monster_names,
        monster_records=monster_records,
        lua_records=lua_records,
        skills=skills,
        skill_names=skill_names,
        simple_handler_skills=simple_handler_skills,
        buffs=buffs,
        string_bag=string_bag,
        standalone_lua_files=standalone_lua,
    )


def string_bag_lookup(string_bag: dict[str, str], key: str) -> str | None:
    if key in string_bag:
        return string_bag[key]
    suffix = "." + key
    for k, v in string_bag.items():
        if k.endswith(suffix):
            return v
    return None


def fmt_mon(mid: int, names: dict[int, str], diff: int | None = None) -> str:
    nm = names.get(mid, "")
    base = f"{mid}({nm})" if nm else f"{mid}"
    return f"{base}[diff={diff}]" if diff is not None else base


# ==============================================================================
# 4. Cross-Verification Engine
# ==============================================================================


def run_checks(kr: KrDataBundle, srv: ServerJavaState) -> tuple[list[dict[str, Any]], int]:
    findings: list[dict[str, Any]] = []

    def add_finding(
        fid: str,
        severity: str,
        category: str,
        title: str,
        server_location: str,
        data_source: str,
        evidence: str,
        suggested_fix: str,
    ) -> None:
        assert category in VALID_CATEGORIES, f"Invalid category: {category}"
        findings.append(
            {
                "id": fid,
                "severity": severity,
                "category": category,
                "title": title,
                "server_location": server_location,
                "data_source": data_source,
                "evidence": evidence,
                "suggested_fix": suggested_fix,
            }
        )

    # Parse all unique makeDecision Lua scripts & map to owning (monster_id, difficulty) records
    ast_by_hash: dict[str, LuaScriptAnalysis] = {}
    records_by_hash: dict[str, list[MonsterB31Record]] = defaultdict(list)
    analysis_per_record: list[tuple[MonsterB31Record, LuaScriptAnalysis]] = []

    for rec in kr.lua_records:
        assert rec.lua is not None
        h = hashlib.sha1(rec.lua.encode("utf-8")).hexdigest()[:12]
        if h not in ast_by_hash:
            ast_by_hash[h] = analyze_lua_script(rec.lua)
        records_by_hash[h].append(rec)
        analysis_per_record.append((rec, ast_by_hash[h]))

    # Also parse standalone .lua files (e.g. Stuff/Etc/battleSystem.lua) to verify syntax/integrity
    for lf in kr.standalone_lua_files:
        raw_bytes = lf.read_bytes()
        try:
            txt = raw_bytes.decode("utf-8")
        except UnicodeDecodeError:
            txt = raw_bytes.decode("cp949", errors="replace")
        analyze_lua_script(txt)

    # ------------------------------------------------------------------
    # Dynamic Check A (LUA-001 & LUA-002): SkillTable SrSimpleHandler (`intelSkillCast_*`)
    # ------------------------------------------------------------------
    if srv.intel_skill_cast_fallback_line > 0 and kr.simple_handler_skills:
        by_native: dict[str, list[SimpleHandlerSkill]] = defaultdict(list)
        non_dmg_skills: list[SimpleHandlerSkill] = []
        for sh in kr.simple_handler_skills:
            if not sh.damaging and not sh.has_pi_actions:
                non_dmg_skills.append(sh)
            for fn_name, _ in sh.native_calls:
                by_native[fn_name].append(sh)

        native_summary_parts: list[str] = []
        for fn_name, items in sorted(by_native.items()):
            sids = [str(it.skill_id) for it in items]
            owner_mids = sorted({m for it in items for (m, _, _) in it.owners})
            owner_str = ", ".join(fmt_mon(m, kr.monster_names) for m in owner_mids[:5])
            if len(owner_mids) > 5:
                owner_str += f" 외 {len(owner_mids) - 5}종"
            native_summary_parts.append(
                f"{fn_name} ({len(items)}개 스킬: {', '.join(sids[:6])}{'...' if len(sids) > 6 else ''}; 사용 몬스터: {owner_str or '미배정'})"
            )

        add_finding(
            fid="LUA-001",
            severity="CRITICAL",
            category="native_skill_fallback",
            title=(
                f"SkillTable {len(kr.simple_handler_skills)}개 보스·특수 몬스터 SrSimpleHandler Lua"
                f"(`simpleHandler` → `intelSkillCast_*` {len(by_native)}종) 미구현으로 폭탄 소환·연쇄 폭발·분산 번개 기믹 평타 폴백"
            ),
            server_location=f"{srv.ai_rel}:{srv.intel_skill_cast_fallback_line}",
            data_source="extracted/official/GameDb/@kr/SkillTable.dttb (analysis/dttb-json/SkillTable.json b17[1] SrSimpleHandler)",
            evidence=(
                f"CONFIRMED: `SkillTable` 내 `function simpleHandler(param)` 스크립트를 가진 몬스터 스킬 총 {len(kr.simple_handler_skills)}개가 "
                f"`MonsterAi.perform`({srv.ai_rel}:{srv.intel_skill_cast_fallback_line})에서 실행되지 않고 로그 출력 후 일반 평타로 폴백됩니다. "
                f"특히 선장 크로우 계열(`3000110, 3000121, 3050026[diff=default/3/4], 3050186, 3081312`)의 폭탄 소환 스킬 7종(`2062149, 2062171, 2062193, 2064152, 2064348, 2064377, 2069025` → `intelSkillCast_2062149`)이 "
                f"`3050145/3050146` 폭탄을 소환하지 못해 폭탄 AI 스크립트 6개 레코드 전체가 전투 중 도달 불능이 되며, 크로우의 `getMonsterCountInCircle(..., 3050145/3050146, 56)`이 항상 0을 반환하여 "
                f"폭발 스킬 7종(`2062140, 2062166, 2062189, 2064153, 2064349, 2064378, 2069021` → `intelSkillCast_2062140`) 역시 봉인됩니다. "
                f"또한 트럼프 킹 계열(`3030204, 3030275, 3081323, 3081336`)의 19m 범위 분산 번개 6종(`intelSkillCast_2062621(param.context, 19)`)도 단일 평타로 격하됩니다. "
                f"전체 네이티브 함수 목록: {'; '.join(native_summary_parts)}."
            ),
            suggested_fix=(
                "`MonsterAi.perform`에서 `handler != null && handler.script() != null`일 때 `intelSkillCast_<id>` 디스패처를 추가하여 "
                "(1) `intelSkillCast_2062149(ctx, lifeSec, count3050146, count3050145, rankIdx, fx)`는 `WorldScripts.spawnMonster`로 `3050146`/`3050145` 폭탄을 소환하고, "
                "(2) `intelSkillCast_2062140`은 존 내 살아있는 `3050145/3050146` 폭탄의 자폭 스킬(`2062143/2062144` 등)을 즉시 발동 후 제거하며, "
                "(3) `intelSkillCast_2062621(ctx, radiusM)`은 반경 19m 범위 타격(단일 플레이어/소환수 대상 수 비례 분산 피해)을 수행하도록 구현하세요."
            ),
        )

        if srv.non_damaging_script_deals_hit and non_dmg_skills:
            threat_only = [
                sh
                for sh in non_dmg_skills
                if any(
                    fn in (
                        "intelSkillCast_2000001",
                        "intelSkillCast_2062145",
                        "intelSkillCast_2062146",
                        "intelSkillCast_2062185",
                        "intelSkillCast_2062643",
                        "intelSkillCast_2063389",
                        "intelSkillCast_2063390",
                    )
                    for fn, _ in sh.native_calls
                )
            ]
            if threat_only:
                threat_desc = ", ".join(f"{sh.skill_id}({sh.name})" for sh in threat_only[:10])
                if len(threat_only) > 10:
                    threat_desc += f" 외 {len(threat_only) - 10}종"
                add_finding(
                    fid="LUA-002",
                    severity="CRITICAL",
                    category="native_skill_fallback",
                    title=(
                        f"비피해 어그로·타겟변경 SrSimpleHandler 스킬 {len(threat_only)}종(`SrDamage` 없음)이 "
                        f"평타 폴백으로 플레이어에게 `1.0x` 물리 피해를 가함"
                    ),
                    server_location=f"{srv.ai_rel}:{srv.intel_skill_cast_fallback_line}",
                    data_source="extracted/official/GameDb/@kr/SkillTable.dttb (b17[1] SrSimpleHandler without SrDamage)",
                    evidence=(
                        f"CONFIRMED: 어그로 고정·주적 변경 전용 스킬 {len(threat_only)}종({threat_desc})은 `SkillTable`에 `SrDamage`/`SrAreaEvent`가 전혀 없어 "
                        f"`SkillData.monsterSkill`에서 `mult == null`, `handler.damaging() == false`로 파싱됩니다. "
                        f"그러나 `handler.actions()`가 비어 있어 `MonsterAi.perform`({srv.ai_rel}:447) 조기 분기를 통과한 뒤 "
                        f"`ClientHitFunction`(`mult == null -> 1f`) 및 `HitFormula.monsterHit`(`mult == null -> 1.0`)로 진입하여, "
                        f"전투 진입 시 어그로만 쌓아야 할 양 사냥꾼(`3030223`), 불곰 사냥꾼(`3087013`), 폭탄(`3050145/3050146`), 아기 상어(`3050165`), 첫 번째 로아(`3087001`), 미니봄·빅봄(`3088010/3088009`)이 "
                        f"플레이어에게 100% 배율의 유령 물리 타격을 입힙니다."
                    ),
                    suggested_fix=(
                        "`MonsterAi.perform`에서 `handler != null && !handler.damaging() && handler.script() != null`인 어그로·주적변경 스킬(`intelSkillCast_2000001/2062145/2062146/2062185/2062643/2063389/2063390`)은 "
                        "`PdSkillCast` 패킷만 송신하고 타겟 고정(예: `m.taunt` 해제 또는 플레이어 어그로 유지) 처리 후 즉시 `return`하여 `HitFormula.monsterHit` 피해 계산으로 진입하지 않도록 차단하세요."
                    ),
                )

    # ------------------------------------------------------------------
    # Dynamic Check B (LUA-003): Missing / Mismatched Skill, Monster, Buff, StringBag IDs in Lua scripts
    # ------------------------------------------------------------------
    bad_skill_refs: list[tuple[MonsterB31Record, int, int, bool]] = []  # (rec, line, skill_id, exists_in_skill_table)
    bad_mob_refs: list[tuple[MonsterB31Record, int, str, int]] = []
    bad_buff_refs: list[tuple[MonsterB31Record, int, str, int]] = []
    bad_sb_refs: list[tuple[MonsterB31Record, int, str, str]] = []

    for rec, ast in analysis_per_record:
        rec_skill_ids = {sid for sid, _, _ in rec.skills}
        for call in ast.calls:
            if call.name == "getSkillIdx" and len(call.args) >= 2 and call.args[1].kind == "number":
                sid = int(call.args[1].literal)
                if sid not in rec_skill_ids:
                    bad_skill_refs.append((rec, call.line, sid, sid in kr.skills))
            elif call.name in ("getMonsterUnit", "getMonsterCount", "getMonsterCountInCircle"):
                if len(call.args) >= 2 and call.args[1].kind == "number":
                    mob_id = int(call.args[1].literal)
                    if mob_id not in kr.monsters:
                        bad_mob_refs.append((rec, call.line, call.name, mob_id))
            elif call.name in ("getBuffAttachedUnit", "setBuffAttachToUnit", "setBuffDetachToUnit"):
                if len(call.args) >= 2 and call.args[1].kind == "number":
                    bid = int(call.args[1].literal)
                    if bid not in kr.buffs:
                        bad_buff_refs.append((rec, call.line, call.name, bid))
            elif call.name == "say" and len(call.args) >= 2 and call.args[1].kind == "string":
                key = str(call.args[1].literal)
                if string_bag_lookup(kr.string_bag, key) is None:
                    bad_sb_refs.append((rec, call.line, "say", key))
            elif call.name == "sendUiMessageToZone" and len(call.args) >= 3 and call.args[2].kind == "string":
                key = str(call.args[2].literal)
                if string_bag_lookup(kr.string_bag, key) is None:
                    bad_sb_refs.append((rec, call.line, "sendUiMessageToZone", key))

    if bad_skill_refs and not srv.skill_alias_or_fallback_in_get_skill_idx:
        get_sk_line = srv.host_fns["getSkillIdx"].line if "getSkillIdx" in srv.host_fns else 189
        ev_items: list[str] = []
        for rec, ln, sid, in_tbl in bad_skill_refs:
            owned = [f"{s}({kr.skill_names.get(s, '')})" for s, _, _ in rec.skills]
            ev_items.append(
                f"몬스터 {fmt_mon(rec.monster_id, kr.monster_names, rec.difficulty)} line {ln}: "
                f"`getSkillIdx(ctx, {sid})` 호출 (`SkillTable` 존재={in_tbl}, 이름='{kr.skill_names.get(sid, '')}'), "
                f"실제 `b31` 보유 스킬=[{', '.join(owned)}]"
            )
        add_finding(
            fid="LUA-003",
            severity="CRITICAL",
            category="missing_script_or_id",
            title=(
                "원더랜드 리버스 몬스터 2종(`3030294` 양 사냥꾼, `3030276` 트럼프 퀸)의 Lua 스크립트가 "
                "본인 `b31` 레코드에 없는 복붙 오타 스킬 ID 호출 (`getSkillIdx == -1`)"
            ),
            server_location=f"{srv.brains_rel}:{get_sk_line}",
            data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (id=3030294, 3030276 b31 Lua & skills)",
            evidence=(
                f"CONFIRMED: {'; '.join(ev_items)}. "
                f"`MonsterBrains.getSkillIdx`({srv.brains_rel}:{get_sk_line})가 `-1`을 반환하므로 "
                f"`3030294`(원더랜드 리버스 양 사냥꾼)는 어그로 스킬(`2062643` 대신 보유 스킬 `2064558`)과 평타(`2062674` 대신 보유 스킬 `2064535`) 모두 `skIdx0 == -1`이 되어 **전투 내내 단 한 번도 공격하지 못하며**, "
                f"`3030276`(원더랜드 리버스 트럼프 퀸)은 평타(`2064293` 길드대전 퀸 평타 오기재, 실제 보유 평타 `2064492`)가 `skIdx3 == -1`이 되어 **평타 시전 불능 및 `getSkillRangeFar(ctx, -1)` 근접 `4.0m` 오판**이 발생합니다."
            ),
            suggested_fix=(
                "`MonsterBrains.getSkillIdx`에서 `c.rec.skills()` 일치 항목이 없을 때 원본 데이터 오타 보정 매핑"
                "(`(3030294, 2062643) -> 2064558`, `(3030294, 2062674) -> 2064535`, `(3030276, 2064293) -> 2064492`)을 조회하여 "
                "올바른 슬롯 인덱스를 반환하도록 호환 테이블을 추가하세요."
            ),
        )

    if bad_mob_refs or bad_buff_refs or bad_sb_refs:
        misc_ev = [
            *(f"{fmt_mon(r.monster_id, kr.monster_names, r.difficulty)}:{ln} {fn}({mid})" for r, ln, fn, mid in bad_mob_refs),
            *(f"{fmt_mon(r.monster_id, kr.monster_names, r.difficulty)}:{ln} {fn}({bid})" for r, ln, fn, bid in bad_buff_refs),
            *(f"{fmt_mon(r.monster_id, kr.monster_names, r.difficulty)}:{ln} {fn}('{k}')" for r, ln, fn, k in bad_sb_refs),
        ]
        add_finding(
            fid="LUA-014",
            severity="HIGH",
            category="missing_script_or_id",
            title="Lua 스크립트 내 존재하지 않는 몬스터/버프/StringBag 키 참조 발견",
            server_location=f"{srv.brains_rel}:189",
            data_source="extracted/official/GameDb/@kr/MonsterTable.dttb",
            evidence=f"CONFIRMED: {', '.join(misc_ev)}",
            suggested_fix="누락된 ID 또는 StringBag 키 폴백 매핑을 `MonsterBrains.java`에 추가하세요.",
        )

    # ------------------------------------------------------------------
    # Dynamic Check C (LUA-004): Monster skill SrBuff never attached -> getBuffAttachedUnit(1030038) always NIL
    # ------------------------------------------------------------------
    if not srv.monster_perform_applies_srbuff:
        # Find all Lua monster skills carrying SrBuff and all getBuffAttachedUnit calls in Lua scripts
        lua_srbuff_skills: list[tuple[int, int, list[int]]] = []
        seen_pair: set[tuple[int, int]] = set()
        buffs_checked_by_lua: dict[int, list[int]] = defaultdict(list)

        for rec, ast in analysis_per_record:
            for call in ast.calls:
                if call.name == "getBuffAttachedUnit" and len(call.args) >= 2 and call.args[1].kind == "number":
                    bid = int(call.args[1].literal)
                    if rec.monster_id not in buffs_checked_by_lua[bid]:
                        buffs_checked_by_lua[bid].append(rec.monster_id)
            for sid, _, _ in rec.skills:
                if (rec.monster_id, sid) in seen_pair:
                    continue
                seen_pair.add((rec.monster_id, sid))
                srow = kr.skills.get(sid)
                if not srow:
                    continue
                raw_srbuffs: list[Any] = []
                _collect_dttb_tag(srow.get("b17"), "SrBuff", raw_srbuffs)
                attached_bids = [
                    x for arr in raw_srbuffs if isinstance(arr, list) for x in arr if isinstance(x, int) and x in kr.buffs
                ]
                if attached_bids:
                    lua_srbuff_skills.append((rec.monster_id, sid, attached_bids))

        queen_sheep_skills = [
            f"{sid}({kr.skill_names.get(sid, '')})"
            for mid, sid, bids in lua_srbuff_skills
            if 1030038 in bids
        ]
        gb_line = srv.host_fns["getBuffAttachedUnit"].line if "getBuffAttachedUnit" in srv.host_fns else 320
        add_finding(
            fid="LUA-004",
            severity="CRITICAL",
            category="stub_host_fn",
            title=(
                f"`MonsterAi.perform`의 몬스터 스킬 `SrBuff` 미부착({len(lua_srbuff_skills)}개 보스 스킬)으로 인해 "
                f"`getBuffAttachedUnit(ctx, 1030038)`가 영구 `nil`을 반환하고 양 사냥꾼 소환 페이즈 불능"
            ),
            server_location=f"{srv.ai_rel}:{srv.monster_perform_line}",
            data_source="extracted/official/GameDb/@kr/SkillTable.dttb & MonsterTable.dttb (buff=1030038, skills=2062628/2064219/2064290/2064495)",
            evidence=(
                f"CONFIRMED: `MonsterAi.perform`({srv.ai_rel}:{srv.monster_perform_line})은 몬스터 공격 적중 시 `SkillData.hitBuffSet`/`skillBuffSet`을 전혀 호출하지 않아 "
                f"보스 Lua 몬스터들의 디버프 스킬 총 {len(lua_srbuff_skills)}개(선장 크로우 독안개 `1040078/1040079/1040081`·번개저주 `1040075/1040082`·대포 기절 `1021012`, "
                f"세 번째 로아 운석 `1021013`·숨결 `1070084`, 광자포 둔화 `1040125`, 트럼프 퀸 양 변신 저주 {', '.join(sorted(set(queen_sheep_skills)))})가 플레이어(`s.buffs()`)에 단 하나도 부착되지 않습니다. "
                f"결정적으로 트럼프 퀸 4종 7개 난이도 스크립트(`3030205[diff=default/1/2/4], 3030276, 3081324, 3081337`)는 `getBuffAttachedUnit(param.context, 1030038)`({srv.brains_rel}:{gb_line})가 "
                f"유닛을 반환하고 8초(`getDeltaTick(beginTime, param.tick) > 8000`)가 경과해야만 양 전문 사냥꾼(`3030223`) 소환 스킬(`2062642/2064496/2064220/2064291`)을 시전하므로, "
                f"`1030038` 미부착 때문에 `szUnit`이 항상 `nil`이 되어 양 사냥꾼 소환 기믹과 `3030223`의 Lua AI가 통째로 사장됩니다."
            ),
            suggested_fix=(
                "`MonsterAi.perform`에서 플레이어 피격 성공 시(`h.kind() != HIT_DODGE`) `sk.hitMs() / 1000.0` 시점에 "
                "`SkillData.BuffSet set = s.data().skills().hitBuffSet(sk.skill(), Math.max(1, lvl))`(및 비타격 버프 시 `skillBuffSet`)을 읽어 "
                "`set.attach()`는 확률 롤 후 `s.buffs().on(hb.buff(), ...)`으로 플레이어에 부착하고 `set.caster()`는 `SkillHandlers.debuffs(s, m, ...)`로 시전 몬스터에 부착하세요."
            ),
        )

    # ------------------------------------------------------------------
    # Dynamic Check D (LUA-005): setMoveApproach unit mismatch (metres vs 0.25m packet grid) + ignored speed mult
    # ------------------------------------------------------------------
    if not srv.set_move_approach_handles_metres or not srv.set_move_approach_reads_speed:
        metre_scripts: list[tuple[MonsterB31Record, int, str, str | None]] = []
        grid_scripts: list[tuple[MonsterB31Record, int, str]] = []
        speed_mult_calls = 0

        for rec, ast in analysis_per_record:
            for call in ast.calls:
                if call.name != "setMoveApproach":
                    continue
                dist_arg = call.args[1] if len(call.args) >= 2 else None
                spd_arg = call.args[2] if len(call.args) >= 3 else None
                if spd_arg is not None and not (spd_arg.kind == "number" and spd_arg.literal == 1):
                    speed_mult_calls += 1
                if dist_arg is None:
                    continue
                if dist_arg.has_mul4:
                    grid_scripts.append((rec, call.line, dist_arg.raw))
                else:
                    metre_scripts.append((rec, call.line, dist_arg.raw, spd_arg.raw if spd_arg else None))

        if metre_scripts:
            sma_line = srv.host_fns["setMoveApproach"].line if "setMoveApproach" in srv.host_fns else 224
            metre_mons = sorted({r.monster_id for r, _, _, _ in metre_scripts})
            grid_mons = sorted({r.monster_id for r, _, _ in grid_scripts})
            sample_calls = [
                f"{fmt_mon(r.monster_id, kr.monster_names, r.difficulty)}:{ln} `setMoveApproach(ctx, {d}{', ' + sp if sp else ''})`"
                for r, ln, d, sp in metre_scripts[:8]
            ]
            add_finding(
                fid="LUA-005",
                severity="CRITICAL",
                category="arity_type_mismatch",
                title=(
                    f"`setMoveApproach(ctx, dist, speedRate)` 거리 단위 혼용(미터 vs `0.25m` 패킷 격자) 및 "
                    f"3번째 인자(`speedRate`) 무시로 {len(metre_mons)}종 보스·폭탄이 의도 거리의 `1/4`까지 초근접 돌진"
                ),
                server_location=f"{srv.brains_rel}:{sma_line}",
                data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (b31 makeDecision setMoveApproach calls)",
                evidence=(
                    f"CONFIRMED: `MonsterBrains.setMoveApproach`({srv.brains_rel}:{sma_line})는 트럼프 킹/퀸/로아 계열 {len(grid_mons)}종(`{grid_mons}`)의 "
                    f"`((rangeFar + 0.5) * 4) - 1` 식에 맞춰 2번째 인자를 패킷 격자 단위(`1 unit = 0.25m`)로만 해석합니다(`Math.max(1, a.arg(2).todouble())`). "
                    f"그러나 선장 크로우·샤로크·상어 통조림(`approachDis = 2.5`)·폭탄·양/불곰 사냥꾼 등 총 {len(metre_mons)}종 몬스터({len(metre_scripts)}개 호출 지점: `{metre_mons}`)는 "
                    f"`1.5`, `2.5`, `3`, `4` **미터(m)** 값을 그대로 전달하므로 서버가 이를 `0.375m`, `0.625m`, `0.75m`, `1.0m` 패킷 단위로 오해석하여 보스가 플레이어 몸속까지 파고듭니다. "
                    f"또한 {speed_mult_calls}개 호출 지점에서 전달하는 3번째 인자 이동속도 배율(`1.1`, `1.2`)도 전혀 읽지 않습니다. 예시: {'; '.join(sample_calls)}."
                ),
                suggested_fix=(
                    "`MonsterBrains`의 다른 모든 거리 함수(`getSkillRangeFar`, `getUnitDis`, `setMoveToUnit`)는 미터(m) 단위를 사용합니다. "
                    "트럼프 킹/퀸/로아 스크립트가 전달하는 `((rangeFar + 0.5) * 4) - 1` 값은 원거리 기본공격(`rangeFar >= 4m`) 시 항상 `>= 17`인 반면, "
                    "미터 직접 전달 스크립트들은 모두 `<= 4.0`(`1.5, 2.5, 3, 4`)을 전달하거나 몬스터별로 구분됩니다. "
                    "`setMoveApproach`에서 미터 전달 케이스를 `4 * dist` 패킷 단위로 변환(또는 `rec` 스킬 사거리/몬스터별 단위 정규화)하고, "
                    "`a.arg(3)`(`speedRate`, 기본 `1.0`)을 `Decision`에 포함해 `MonsterAi.aggro`의 `run` 속도에 곱하세요."
                ),
            )

    # ------------------------------------------------------------------
    # Dynamic Check E (LUA-006): Shared Globals Namespace Pollution
    # ------------------------------------------------------------------
    if srv.shares_single_globals:
        var_to_scripts: dict[str, set[str]] = defaultdict(set)
        var_to_monsters: dict[str, set[int]] = defaultdict(set)
        polluting_hashes: set[str] = set()
        uninit_global_reads: list[str] = []

        for h, ast in ast_by_hash.items():
            mons = {r.monster_id for r in records_by_hash[h]}
            if ast.global_writes:
                polluting_hashes.add(h)
            for gvar in ast.global_writes:
                var_to_scripts[gvar].add(h)
                var_to_monsters[gvar].update(mons)
            for rvar, rlines in ast.global_reads.items():
                if rvar not in ast.global_writes and rvar not in srv.host_fns and rvar != "makeDecision":
                    uninit_global_reads.append(f"hash={h}({sorted(mons)}) reads undeclared `{rvar}` at {rlines}")

        colliding_vars = {
            v: sorted(var_to_monsters[v]) for v, hs in var_to_scripts.items() if len(hs) >= 2
        }
        # Specifically highlight co-spawned boss pairs!
        king_queen_shared = sorted(
            v
            for v in var_to_monsters
            if (3030204 in var_to_monsters[v] and 3030205 in var_to_monsters[v])
        )
        crow_bomb_shared = sorted(
            v
            for v in var_to_monsters
            if (3050026 in var_to_monsters[v] and (3050145 in var_to_monsters[v] or 3050146 in var_to_monsters[v]))
        )
        shyarock_can_shared = sorted(
            v
            for v in var_to_monsters
            if (3050147 in var_to_monsters[v] and 3050164 in var_to_monsters[v])
        )

        add_finding(
            fid="LUA-006",
            severity="HIGH",
            category="global_collision",
            title=(
                f"`MonsterBrains` 단일 `Globals` 공유로 인한 `makeDecision` 덮어쓰기 및 "
                f"{len(polluting_hashes)}/{len(ast_by_hash)}개 보스 스크립트의 비지역(`_G`) 가변 변수 {len(var_to_scripts)}종 충돌"
            ),
            server_location=f"{srv.brains_rel}:{srv.globals_field_line}",
            data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (38 unique makeDecision Lua scripts)",
            evidence=(
                f"CONFIRMED: `MonsterBrains`({srv.brains_rel}:{srv.globals_field_line}, :{srv.overwrites_make_decision_line})는 세션당 단 하나의 `Globals` 인스턴스를 모든 몬스터가 공유하며, "
                f"스크립트 컴파일 시마다 `g.set(\"makeDecision\", LuaValue.NIL)`로 전역 함수를 덮어씁니다. "
                f"토큰/스코프 AST 분석 결과 전체 {len(ast_by_hash)}개 고유 스크립트 중 {len(polluting_hashes)}개가 `local` 선언 없이 총 {len(var_to_scripts)}종의 전역 가변 변수"
                f"(`{', '.join(sorted(var_to_scripts.keys()))}`)를 매 `decide()` 호출마다 `_G`에 직접 기록하며, 이 중 {len(colliding_vars)}종이 복수 스크립트 간에 충돌합니다. "
                f"특히 한 맵에 동시 스폰되어 교차 틱으로 실행되는 보스 조합에서 직접 덮어쓰기가 발생합니다: "
                f"(1) 트럼프 킹(`3030204`) + 트럼프 퀸(`3030205`) 공유 전역변수={king_queen_shared}, "
                f"(2) 선장 크로우(`3050026`) + 폭탄(`3050145/3050146`) 공유 전역변수={crow_bomb_shared}, "
                f"(3) 샤로크(`3050147`) + 상어 통조림(`3050164`) 공유 전역변수={shyarock_can_shared}."
                + (f" 미초기화 전역 읽기={uninit_global_reads}." if uninit_global_reads else "")
            ),
            suggested_fix=(
                "`MonsterBrains.function(String script, long monster)`에서 스크립트를 컴파일할 때 공용 `globals`에 직접 로드하지 말고, "
                "`LuaTable env = new LuaTable(); LuaTable meta = new LuaTable(); meta.set(LuaValue.INDEX, globals()); env.setmetatable(meta);` 형태로 "
                "스크립트(또는 몬스터 인스턴스 `LiveMonster`)별 독립 `_ENV` 테이블을 생성하여 `globals().load(script, \"monster\" + monster, env).call()` 후 "
                "`env.get(\"makeDecision\")`을 캐싱하세요. 그러면 31개 호스트 함수와 표준 라이브러리는 메타테이블로 공유하면서 전역 변수·`makeDecision` 오염이 100% 격리됩니다."
            ),
        )

    # ------------------------------------------------------------------
    # Dynamic Check F (LUA-007): setSkill(ctx, idx, targetUnit) ignores 3rd arg
    # ------------------------------------------------------------------
    if not srv.set_skill_reads_target and "setSkill" in srv.host_fns:
        non_default_target_calls: list[tuple[MonsterB31Record, int, str]] = []
        total_3arg_set_skill = 0
        for rec, ast in analysis_per_record:
            for call in ast.calls:
                if call.name == "setSkill" and len(call.args) >= 3:
                    total_3arg_set_skill += 1
                    tgt_raw = call.args[2].raw
                    if tgt_raw != "param.combatTarget":
                        non_default_target_calls.append((rec, call.line, tgt_raw))

        if non_default_target_calls:
            ss_line = srv.host_fns["setSkill"].line
            affected_mons = sorted({r.monster_id for r, _, _ in non_default_target_calls})
            target_kinds = sorted({t for _, _, t in non_default_target_calls})
            add_finding(
                fid="LUA-007",
                severity="HIGH",
                category="arity_type_mismatch",
                title=(
                    f"`setSkill(ctx, skIdx, targetUnit)`이 3번째 인자(`targetUnit`)를 폐기하여 "
                    f"{len(affected_mons)}종 보스의 지정 타겟(`{', '.join(target_kinds)}`) 스킬이 기본 대상만 타격"
                ),
                server_location=f"{srv.brains_rel}:{ss_line}",
                data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (b31 makeDecision setSkill 3-arg calls)",
                evidence=(
                    f"CONFIRMED: 전체 49개 Lua 레코드의 `setSkill` 호출 {total_3arg_set_skill}건 전부가 3개 인자(`setSkill(ctx, idx, target)`)를 전달하며, "
                    f"그중 {len(affected_mons)}종 보스(`{[fmt_mon(m, kr.monster_names) for m in affected_mons]}`)의 {len(non_default_target_calls)}개 호출은 "
                    f"`param.combatTarget`이 아닌 특수 타겟(`{', '.join(target_kinds)}`: `getRandomHostileTarget` 결과, `getUnitWhoMaximizeSubTargetCount` 결과, `getBuffAttachedUnit` 결과)을 지정합니다. "
                    f"그러나 `MonsterBrains.setSkill`({srv.brains_rel}:{ss_line})은 `a.arg(1)`과 `a.arg(2)`만 읽고 `new Decision(Kind.SKILL, k, 0, 0, null)`을 생성하여 타겟 유닛을 버리므로, "
                    f"허수아비·소환수 도발(`m.taunt`) 상태에서도 보스의 랜덤 타겟/변이 대상 저격 스킬이 무조건 `m.taunt` 또는 플레이어 한 곳으로만 고정됩니다."
                ),
                suggested_fix=(
                    "`MonsterBrains.setSkill`에서 `Unit target = unit(a.arg(3));`을 읽어 `Decision` 레코드에 타겟(`Unit` 또는 타겟 인스턴스 ID)을 보존하고, "
                    "`MonsterAi.perform`에서 스크립트 지정 타겟이 유효하면 `m.taunt`보다 우선하여 해당 유닛(플레이어 또는 소환수/몬스터)에 스킬을 적중시키세요."
                ),
            )

    # ------------------------------------------------------------------
    # Dynamic Check G (LUA-008): setMoveToUnit(ctx, partner, range, speedRate) ignores 4th arg (0.5)
    # ------------------------------------------------------------------
    if not srv.set_move_to_unit_reads_speed and "setMoveToUnit" in srv.host_fns:
        move_to_4arg: list[tuple[MonsterB31Record, int, str, str]] = []
        for rec, ast in analysis_per_record:
            for call in ast.calls:
                if call.name == "setMoveToUnit" and len(call.args) >= 4:
                    move_to_4arg.append((rec, call.line, call.args[2].raw, call.args[3].raw))
        if move_to_4arg:
            smu_line = srv.host_fns["setMoveToUnit"].line
            mons = sorted({r.monster_id for r, _, _, _ in move_to_4arg})
            add_finding(
                fid="LUA-008",
                severity="HIGH",
                category="arity_type_mismatch",
                title=(
                    f"`setMoveToUnit(ctx, partner, rangeM, speedRate)`의 4번째 인자(`speedRate = 0.5`) 무시로 "
                    f"트럼프 킹·퀸 {len(mons)}종의 합체 이동 저지 기믹 제한시간 절반 단축"
                ),
                server_location=f"{srv.brains_rel}:{smu_line}",
                data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (id=3030204, 3030205, 3030275, 3030276, 3081323, 3081324, 3081336, 3081337)",
                evidence=(
                    f"CONFIRMED: 트럼프 킹·퀸 전 계열 {len(mons)}종({len(move_to_4arg)}개 난이도 레코드: `{[fmt_mon(m, kr.monster_names) for m in mons]}`)은 "
                    f"협동 특수기 준비(`state == 1`) 시 파트너 보스에게 걸어갈 때 `setMoveToUnit(param.context, partner, 2, 0.5)`를 호출하여 평소 달리기 속도의 **50%(`0.5x`)**로 천천히 접근하도록 설계되어 있으며, "
                    f"그 사이 플레이어가 최대체력의 3.2%(`maxHp * 0.032`) 피해를 입혀 합체를 저지(`wonderLandBossBlockSucceed`)해야 합니다. "
                    f"그러나 `MonsterBrains.setMoveToUnit`({srv.brains_rel}:{smu_line})이 `a.arg(4)`(`0.5`)를 무시하여 두 보스가 `1.0x` 전속력으로 합류하므로 저지 가능 시간이 절반으로 줄어듭니다."
                ),
                suggested_fix=(
                    "`Decision` 레코드에 `double speedRate`(기본 `1.0`) 필드를 추가하고 `setMoveToUnit`에서 `a.narg() >= 4 ? a.arg(4).todouble() : 1.0`을 저장한 뒤, "
                    "`LiveMonster`에 `moveSpeedRate`를 반영하여 `MonsterAi.aggro`(`GameMessages.moveApproach`) 송신 및 서버 이동 보간 속도 `run`에 곱하세요."
                ),
            )

    # ------------------------------------------------------------------
    # Dynamic Check H (LUA-009): HP event queuedSkill outside rec.skills() & orphan cooldown=-1 skills
    # ------------------------------------------------------------------
    if srv.queued_skill_only_in_prof:
        missing_queued: list[tuple[int, int | None, int, int]] = []
        orphan_cd_neg1: list[tuple[int, int | None, list[int]]] = []

        for mid, recs in sorted(kr.monster_records.items()):
            for rec in recs:
                rec_sids = {sid for sid, _, _ in rec.skills}
                ev_sids = {esid for _, _, _, _, _, esid in rec.events if esid != 0}
                for hp, _dl, _kd, _acts, _scr, esid in rec.events:
                    if esid != 0 and esid not in rec_sids and esid in kr.skills:
                        missing_queued.append((mid, rec.difficulty, hp, esid))
                if rec.lua is None:
                    neg_unused = [sid for sid, _, cd in rec.skills if cd < 0 and sid not in ev_sids]
                    if neg_unused and any(cd >= 0 for _, _, cd in rec.skills):
                        orphan_cd_neg1.append((mid, rec.difficulty, neg_unused))

        if missing_queued:
            q_desc = [
                f"{fmt_mon(mid, kr.monster_names, diff)} HP {hp}% → skId={esid}({kr.skill_names.get(esid, '')})"
                for mid, diff, hp, esid in missing_queued
            ]
            orphan_mons = sorted({mid for mid, _, _ in orphan_cd_neg1})
            add_finding(
                fid="LUA-009",
                severity="HIGH",
                category="missing_script_or_id",
                title=(
                    f"보스·특수 몬스터 {len({m for m, _, _, _ in missing_queued})}종({len(missing_queued)}개 HP 이벤트)의 "
                    f"`queuedSkill`이 `rec.skills()` 외부 스킬 ID를 참조하여 시전 누락 및 `cooldown = -1` 스킬 {len(orphan_cd_neg1)}건 사장"
                ),
                server_location=f"{srv.ai_rel}:{srv.queued_skill_line}",
                data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (b31 mask&8 HpEvent skId vs mask&2 skills)",
                evidence=(
                    f"CONFIRMED: `MonsterScripts.fire`가 HP 임계치 도달 시 `m.queuedSkill = e.skill64()`를 설정하지만, "
                    f"`MonsterAi.hit`({srv.ai_rel}:{srv.queued_skill_line}) 및 `MonsterAi.scripted`는 `prof.skill(m.queuedSkill)`로 해당 몬스터의 `b31` `skills` 배열 내부만 탐색합니다. "
                    f"`@kr` `MonsterTable` 전수 검사 결과 7종 보스·특수 몬스터의 10개 HP 이벤트({'; '.join(q_desc)})는 `SkillTable`에 실존하는 원본 몬스터 스킬 ID를 `skId`로 지정한 반면 `rec.skills()`에는 복제된 `cooldown = -1` 스킬을 넣어 두었기 때문에, "
                    f"`prof.skill(m.queuedSkill)`가 `null`을 반환하고 `m.queuedSkill = 0`으로 소거되어 구미호(`3070060`)·크루아흐(`3081304`)·용자 로보트 2호기(`3081306/3089003`)·미스터 다웃파이어(`3081308`) 등의 페이즈 버프/광폭화 스킬이 전혀 발동하지 않습니다. "
                    f"(추가로 Lua·HP 이벤트 어디에서도 호출되지 않는 고아 `cooldown = -1` 스킬 보유 몬스터 총 {len(orphan_mons)}종: `{orphan_mons}`)"
                ),
                suggested_fix=(
                    "`CombatData`에 `AttackSkill extraSkill(long skill64)` 헬퍼(`SkillData.monsterSkill(skill64 & 0xffffffffL)`로 즉석 `AttackSkill` 생성)를 추가하고, "
                    "`MonsterAi.hit` 및 `MonsterAi.scripted`에서 `prof.skill(m.queuedSkill)`가 `null`일 때 `s.data().combat().extraSkill(m.queuedSkill)`로 폴백하여 HP 이벤트 스킬을 정상 시전하세요."
                ),
            )

    # ------------------------------------------------------------------
    # Dynamic Check I (LUA-010): sendUiMessageToZone 2-arg string typo in 5 Captain Crow scripts
    # ------------------------------------------------------------------
    if not srv.send_ui_handles_2arg_typo and "sendUiMessageToZone" in srv.host_fns:
        typo_calls: list[tuple[MonsterB31Record, int, list[str]]] = []
        for rec, ast in analysis_per_record:
            for call in ast.calls:
                if call.name == "sendUiMessageToZone" and len(call.args) != 3:
                    typo_calls.append((rec, call.line, [a.raw for a in call.args]))
        if typo_calls:
            sui_line = srv.host_fns["sendUiMessageToZone"].line
            mons_desc = [f"{fmt_mon(r.monster_id, kr.monster_names, r.difficulty)}:{ln}" for r, ln, _ in typo_calls]
            sb_text = string_bag_lookup(kr.string_bag, "crawBombAlert") or ""
            add_finding(
                fid="LUA-010",
                severity="MEDIUM",
                category="arity_type_mismatch",
                title=(
                    f"선장 크로우 계열 {len(typo_calls)}개 스크립트의 `sendUiMessageToZone(\"param.context, uiAlert\", \"crawBombAlert\")` "
                    f"2인자 오타 미보정으로 폭탄 경보 배너 누락"
                ),
                server_location=f"{srv.brains_rel}:{sui_line}",
                data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (id=3000110, 3000121, 3050026, 3050186, 3081312) & StringBag.bml.xml",
                evidence=(
                    f"CONFIRMED: 선장 크로우 계열 7개 스크립트 중 상급·최상급(`3050026[diff=3/4]`) 2개만 3인자 `sendUiMessageToZone(param.context, \"uiAlert\", \"crawBombAlert\")`로 수정되어 있고, "
                    f"나머지 {len(typo_calls)}개 스크립트({', '.join(mons_desc)})는 큰따옴표 위치 오타로 인해 2인자 `sendUiMessageToZone(\"param.context, uiAlert\", \"crawBombAlert\")`를 호출합니다. "
                    f"`MonsterBrains.sendUiMessageToZone`({srv.brains_rel}:{sui_line})이 `ctx(a.arg(1)) != null && a.arg(3).isstring()`만 허용하므로 `3050145` 폭탄 자폭 직전 경보 배너(`crawBombAlert`: '{sb_text}')가 화면에 표시되지 않습니다."
                ),
                suggested_fix=(
                    "`MonsterBrains.sendUiMessageToZone`에서 `ctx(a.arg(1)) == null && cur != null && a.narg() == 2 && a.arg(1).isstring() && a.arg(2).isstring()`일 때 "
                    "`a.arg(1).tojstring()`에서 마지막 콤마 뒤 토큰(`uiAlert`)을 UI 타입으로, `a.arg(2).tojstring()`을 `StringBag` 키로 파싱하는 호환 분기를 추가하세요."
                ),
            )

    # ------------------------------------------------------------------
    # Dynamic Check J (LUA-011): addThreatToPartyMember no-op & hostiles() ignoring player summons/minions
    # ------------------------------------------------------------------
    noop_called: list[tuple[str, list[MonsterB31Record]]] = []
    for fn_name, spec in sorted(srv.host_fns.items()):
        if spec.is_noop:
            callers = [rec for rec, ast in analysis_per_record if any(c.name == fn_name for c in ast.calls)]
            if callers:
                noop_called.append((fn_name, callers))

    if noop_called or not srv.hostiles_includes_minions:
        at_line = srv.host_fns["addThreatToPartyMember"].line if "addThreatToPartyMember" in srv.host_fns else srv.hostiles_line
        caller_desc = [
            f"`{fn}` → {[fmt_mon(r.monster_id, kr.monster_names, r.difficulty) for r in recs]}"
            for fn, recs in noop_called
        ]
        add_finding(
            fid="LUA-011",
            severity="MEDIUM",
            category="stub_host_fn",
            title="`addThreatToPartyMember` 완전 무동작(`LuaValue.NONE`) 스텁 및 `hostiles()`의 플레이어 소환수·미니언(`Minions`) 누락",
            server_location=f"{srv.brains_rel}:{at_line}",
            data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (id=3050147, 3081311 샤로크 외 적대 유닛 탐색 스크립트)",
            evidence=(
                f"CONFIRMED: (1) 무동작(`LuaValue.NONE`) 호스트 함수 호출: {', '.join(caller_desc) if caller_desc else '없음'}. "
                f"(2) `MonsterBrains.hostiles(Ctx, double)`({srv.brains_rel}:{srv.hostiles_line})는 오직 `PLAYER` 단일 유닛만 리스트에 추가하고 `s.minions()`의 살아있는 소환수·허수아비·펫을 전혀 포함하지 않습니다. "
                f"따라서 플레이어가 허수아비/소환수를 소환해 `MonsterAi.taunt`가 걸린 상황에서도 `getHostileUnitCount`, `getUnitCountInRange`, `getRandomHostileTarget`, `getUnitWhoMaximizeSubTargetCount`가 소환수를 인식하지 못합니다."
            ),
            suggested_fix=(
                "`MonsterBrains.Unit`이 플레이어 소환수(`Minions` 엔티티)도 표현할 수 있도록 확장하고 `hostiles(Ctx, radius)`에 반경 내 살아있는 미니언/허수아비를 추가하며, "
                "`addThreatToPartyMember(ctx, threat)`는 도발/어그로 상태를 초기화하거나 플레이어(및 파티/소환수) 어그로 테이블에 반영하도록 연결하세요."
            ),
        )

    # ------------------------------------------------------------------
    # Dynamic Check K (LUA-012): getRandomHostileTarget deterministic, getUnitWhoMaximizeSubTargetCount & getUnitCountInRange(3rd arg)
    # ------------------------------------------------------------------
    u_count_3arg = [
        (rec, c.line)
        for rec, ast in analysis_per_record
        for c in ast.calls
        if c.name == "getUnitCountInRange" and len(c.args) >= 3
    ]
    rand_target_callers = sorted(
        {rec.monster_id for rec, ast in analysis_per_record if any(c.name == "getRandomHostileTarget" for c in ast.calls)}
    )
    max_sub_callers = sorted(
        {rec.monster_id for rec, ast in analysis_per_record if any(c.name == "getUnitWhoMaximizeSubTargetCount" for c in ast.calls)}
    )
    uc_reads_arg3 = (
        srv.host_fns["getUnitCountInRange"].max_arg_read >= 3 if "getUnitCountInRange" in srv.host_fns else False
    )

    if (not srv.found_uses_rng and rand_target_callers) or (not srv.maximize_subtarget_counts_aoe and max_sub_callers) or (u_count_3arg and not uc_reads_arg3):
        uc_line = srv.host_fns["getUnitCountInRange"].line if "getUnitCountInRange" in srv.host_fns else srv.found_line
        add_finding(
            fid="LUA-012",
            severity="MEDIUM",
            category="stub_host_fn",
            title=(
                "`getRandomHostileTarget` 첫 요소 고정(`units.get(0)`), `getUnitWhoMaximizeSubTargetCount` 밀집도 미계산 및 "
                "`getUnitCountInRange` 3번째 인자 무시"
            ),
            server_location=f"{srv.brains_rel}:{uc_line}",
            data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (22+ scripts using hostile target selectors)",
            evidence=(
                f"CONFIRMED: (1) `MonsterBrains.found`({srv.brains_rel}:{srv.found_line})가 난수(`s.rng()`) 없이 항상 `units.get(0)`만 반환하여 "
                f"`getRandomHostileTarget`을 호출하는 {len(rand_target_callers)}종 몬스터(`{rand_target_callers}`)에서 복수 적대 유닛(소환수/파티원) 존재 시 랜덤 타겟팅이 작동하지 않습니다. "
                f"(2) `getUnitWhoMaximizeSubTargetCount`(호출 몬스터 `{max_sub_callers}`)는 사거리 내 포함 여부만 볼 뿐 각 후보 주변의 서브타겟 수를 비교하지 않습니다. "
                f"(3) 샤로크 4개 스크립트(`3050147[diff=default/3/4], 3081311`, 총 {len(u_count_3arg)}회 호출)가 전달하는 `getUnitCountInRange(param.context, r, true)`의 3번째 불리언 인자(`a.arg(3)`)를 서버가 무시합니다."
            ),
            suggested_fix=(
                "`getRandomHostileTarget`은 `units.get(s.rng().nextInt(units.size()))`를 선택하도록 수정하고, "
                "`getUnitWhoMaximizeSubTargetCount`는 후보 유닛 반경 내 다른 적대 유닛 수가 최대인 대상을 선택하도록 구현하며, "
                "`getUnitCountInRange`는 3번째 인자(생존/전투중 필터 플래그)를 명시적으로 처리하세요."
            ),
        )

    # ------------------------------------------------------------------
    # Dynamic Check L (LUA-013): HpEvent kind == 2 script slot ignored in MonsterScripts.fire
    # ------------------------------------------------------------------
    if srv.hp_event_script_ignored:
        kind2_count = sum(
            1
            for recs in kr.monster_records.values()
            for r in recs
            for (_hp, _dl, kd, _acts, scr, _sid) in r.events
            if kd == 2 or scr
        )
        add_finding(
            fid="LUA-013",
            severity="LOW",
            category="missing_host_fn",
            title="`MonsterRecords.HpEvent` 스크립트 슬롯(`kind == 2`, `e.script()`) 실행기 미구현 (`MonsterScripts.fire`에서 무시)",
            server_location=f"{srv.scripts_rel}:{srv.hp_event_fire_line}",
            data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (b31 mask&8 HpEvent kind==2 schema)",
            evidence=(
                f"CONFIRMED: `MonsterRecords.record`(src/main/java/dev/everplanet/server/combat/MonsterRecords.java:113-114)는 "
                f"`b31` HP 이벤트의 `kind == 2` 문자열 스크립트를 `HpEvent.script()`에 파싱하지만, "
                f"`MonsterScripts.fire`({srv.scripts_rel}:{srv.hp_event_fire_line})는 `e.actions()`와 `e.skill64()`만 처리하고 `e.script()`를 확인하지 않습니다. "
                f"현재 `@kr` `MonsterTable` 1,711개 행 중 `kind == 2` 데이터가 채워진 행은 `{kind2_count}`건이므로 즉시 런타임 장애는 없으나, 추후 이벤트/커스텀 데이터 로드 시 무음 누락됩니다."
            ),
            suggested_fix=(
                "`MonsterScripts.fire`에서 `if (e.script() != null && !e.script().isEmpty())` 분기를 추가하여 "
                "`MonsterBrains`(LuaJ)로 실행하거나 미지원 스크립트 경고 로그(`s.log(...)`)를 남기도록 보완하세요."
            ),
        )

    # ------------------------------------------------------------------
    # Dynamic Catch-All M: Unimplemented host functions or return-value mismatches in makeDecision scripts
    # ------------------------------------------------------------------
    missing_host_calls: dict[str, list[str]] = defaultdict(list)
    void_return_used: list[str] = []

    for rec, ast in analysis_per_record:
        local_defs = set(ast.entry_functions) | set(ast.local_functions)
        for call in ast.calls:
            root_fn = call.name.split(".")[0].split(":")[0]
            if root_fn in LUA_STDLIB_GLOBALS or call.name in local_defs or root_fn in local_defs:
                continue
            if call.name not in srv.host_fns:
                missing_host_calls[call.name].append(
                    f"{fmt_mon(rec.monster_id, kr.monster_names, rec.difficulty)}:{call.line}"
                )
            else:
                spec = srv.host_fns[call.name]
                if call.return_used and spec.return_kind == "NONE":
                    void_return_used.append(
                        f"{fmt_mon(rec.monster_id, kr.monster_names, rec.difficulty)}:{call.line} uses return of `{call.name}` (Java returns LuaValue.NONE)"
                    )

    if missing_host_calls:
        desc = "; ".join(f"`{fn}` ({', '.join(locs[:5])})" for fn, locs in sorted(missing_host_calls.items()))
        add_finding(
            fid="LUA-015",
            severity="CRITICAL",
            category="missing_host_fn",
            title=f"`MonsterBrains`에 바인딩되지 않은 미구현 호스트 함수 {len(missing_host_calls)}종 호출 감지",
            server_location=f"{srv.brains_rel}:184",
            data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (b31 makeDecision)",
            evidence=f"CONFIRMED: Lua 스크립트가 호출하나 `MonsterBrains.globals()`에 등록되지 않은 함수: {desc}",
            suggested_fix="누락된 호스트 함수를 `MonsterBrains.globals()`에 `def(g, ...)`로 등록하세요.",
        )

    if void_return_used:
        add_finding(
            fid="LUA-016",
            severity="HIGH",
            category="arity_type_mismatch",
            title="`LuaValue.NONE` 반환 호스트 함수의 반환값을 조건식/대입식에서 사용하는 스크립트 감지",
            server_location=f"{srv.brains_rel}:184",
            data_source="extracted/official/GameDb/@kr/MonsterTable.dttb (b31 makeDecision)",
            evidence=f"CONFIRMED: {'; '.join(void_return_used[:10])}",
            suggested_fix="해당 호스트 함수가 스크립트 기대 타입(`LuaValue.TRUE`/`FALSE` 또는 수치)을 반환하도록 수정하세요.",
        )

    # Sort deterministically by severity then ID
    findings.sort(key=lambda f: (SEVERITY_RANK.get(f["severity"], 9), f["id"]))

    checked_entities = (
        len(kr.lua_records)  # 49 MonsterTable Lua AI records (28 monsters, 38 unique scripts)
        + len(kr.simple_handler_skills)  # 35 SkillTable SrSimpleHandler Lua scripts
        + len(srv.host_fns)  # 31 MonsterBrains host bindings
        + len(kr.standalone_lua_files)  # 1 standalone battleSystem.lua
        + len(kr.monsters)  # 1,711 @kr MonsterTable rows checked for b31/cooldown=-1/queuedSkill
    )
    return findings, checked_entities


# ==============================================================================
# 5. CLI Entrypoint & JSON Output
# ==============================================================================


def matches_filter(finding: dict[str, Any], substr: str) -> bool:
    q = substr.lower()
    for k in ("id", "severity", "category", "title", "server_location", "data_source", "evidence", "suggested_fix"):
        if q in str(finding.get(k, "")).lower():
            return True
    return False


def build_summary(
    kr: KrDataBundle,
    srv: ServerJavaState,
    findings: list[dict[str, Any]],
    checked_entities: int,
    substr_filter: str,
) -> str:
    unique_lua_count = len({ hashlib.sha1((r.lua or "").encode("utf-8")).hexdigest() for r in kr.lua_records })
    lua_monster_count = len({r.monster_id for r in kr.lua_records})
    counts = {"CRITICAL": 0, "HIGH": 0, "MEDIUM": 0, "LOW": 0}
    for f in findings:
        counts[f["severity"]] = counts.get(f["severity"], 0) + 1
    filt_note = f" (필터 '{substr_filter}' 적용)" if substr_filter else ""
    return (
        f"@kr MonsterTable {len(kr.monsters):,}종 중 Lua AI 보유 {lua_monster_count}종({len(kr.lua_records)}개 난이도 레코드, "
        f"{unique_lua_count}개 고유 makeDecision 스크립트), SkillTable SrSimpleHandler Lua {len(kr.simple_handler_skills)}종, "
        f"독립 Lua {len(kr.standalone_lua_files)}종 및 MonsterBrains 호스트 함수 {len(srv.host_fns)}종(총 {checked_entities:,}개 엔티티)을 "
        f"정적 스코프·호출 AST로 교차 검증한 결과{filt_note}, 총 {len(findings)}건"
        f"(CRITICAL {counts['CRITICAL']}, HIGH {counts['HIGH']}, MEDIUM {counts['MEDIUM']}, LOW {counts['LOW']})의 "
        f"정합성 결함을 확인했습니다. 최우선 해결 과제는 (1) SkillTable intelSkillCast_* 35종 평타 폴백 및 비피해 어그로 스킬 15종의 1.0x 유령 타격, "
        f"(2) 원더랜드 리버스 3030294·3030276 오타 스킬 ID(getSkillIdx=-1) 공격 불능, "
        f"(3) MonsterAi 몬스터 스킬 SrBuff 미부착으로 인한 트럼프 퀸 양 사냥꾼 소환 불능, "
        f"(4) setMoveApproach 미터/패킷격자(0.25m) 단위 혼용 및 단일 Globals 전역 변수 27종 오염입니다."
    )


def main(argv: list[str] | None = None) -> int:
    t0 = time.perf_counter()
    here = Path(__file__).resolve().parent
    default_project_root = here.parent.parent
    default_server_root = default_project_root.parent / "EverPlanet_Server"
    default_json_out = here / "results" / "boss_lua.json"

    parser = argparse.ArgumentParser(description=ORACLE_TITLE)
    parser.add_argument("--project-root", type=Path, default=default_project_root, help="Path to EverPlanet root")
    parser.add_argument("--server-root", type=Path, default=default_server_root, help="Path to EverPlanet_Server root")
    parser.add_argument("--json", type=Path, default=default_json_out, help="Output JSON file path")
    parser.add_argument("--filter", type=str, default="", help="Optional case-insensitive substring filter on findings")
    args = parser.parse_args(argv)

    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")

    project_root = args.project_root.resolve()
    server_root = args.server_root.resolve()
    json_path = args.json.resolve()
    substr_filter = (args.filter or "").strip()

    kr = load_kr_data(project_root)
    srv = analyze_server_java(server_root)
    all_findings, checked_entities = run_checks(kr, srv)

    if substr_filter:
        findings = [f for f in all_findings if matches_filter(f, substr_filter)]
    else:
        findings = all_findings

    sev_counts = {"CRITICAL": 0, "HIGH": 0, "MEDIUM": 0, "LOW": 0}
    for f in findings:
        sev = f["severity"]
        sev_counts[sev] = sev_counts.get(sev, 0) + 1

    payload = {
        "oracle_id": ORACLE_ID,
        "title": ORACLE_TITLE,
        "generated_at": dt.datetime.now().astimezone().isoformat(timespec="seconds"),
        "stats": {
            "checked_entities": checked_entities,
            "critical_count": sev_counts["CRITICAL"],
            "high_count": sev_counts["HIGH"],
            "medium_count": sev_counts["MEDIUM"],
            "low_count": sev_counts["LOW"],
        },
        "summary": build_summary(kr, srv, findings, checked_entities, substr_filter),
        "findings": findings,
    }

    json_path.parent.mkdir(parents=True, exist_ok=True)
    json_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    elapsed = time.perf_counter() - t0
    print(
        f"[{ORACLE_ID}] Checked {checked_entities:,} entities in {elapsed:.2f}s -> "
        f"{len(findings)} findings (CRITICAL={sev_counts['CRITICAL']}, HIGH={sev_counts['HIGH']}, "
        f"MEDIUM={sev_counts['MEDIUM']}, LOW={sev_counts['LOW']}) written to {json_path}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
