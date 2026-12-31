#!/usr/bin/env python3
"""
EverPlanet QA Oracle Suite — Unified Runner & Report Generator
==============================================================
Runs all 5 deterministic QA oracles (or a selected subset) in parallel against:
  - Project Root: F:\\dev\\EverPlanet (@kr GameDb, dttb-json, devdata/csv, proto-catalog)
  - Server Root:  F:\\dev\\EverPlanet_Server (Java 21 server implementation)

Strictly read-only against client data, analysis/, automation/, and EverPlanet_Server.
Writes structured JSON to `tools/qa_oracles/results/` and Markdown report to `ORACLE_REPORT.md`.

Usage (Human / Claude Code / Antigravity QA):
  python F:\\dev\\EverPlanet\\tools\\qa_oracles\\run_all_oracles.py
  python F:\\dev\\EverPlanet\\tools\\qa_oracles\\run_all_oracles.py --only kr_data_parity,boss_lua
  python F:\\dev\\EverPlanet\\tools\\qa_oracles\\run_all_oracles.py --severity CRITICAL,HIGH --filter SkillHandlers
  python F:\\dev\\EverPlanet\\tools\\qa_oracles\\run_all_oracles.py --emit-queue-draft
"""

from __future__ import annotations

import argparse
import concurrent.futures
import datetime as dt
import json
import subprocess
import sys
import time
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
DEFAULT_PROJECT_ROOT = HERE.parent.parent
DEFAULT_SERVER_ROOT = DEFAULT_PROJECT_ROOT.parent / "EverPlanet_Server"
RESULTS_DIR = HERE / "results"
DEFAULT_REPORT_MD = HERE / "ORACLE_REPORT.md"
COMBINED_JSON = RESULTS_DIR / "combined_report.json"

ORACLES: list[dict[str, str]] = [
    {
        "id": "kr_data_parity",
        "script": "oracle_kr_data_parity.py",
        "json": "kr_data_parity.json",
        "label": "한국(@kr) 원본 데이터 ↔ Java 서버 로더 정합성",
    },
    {
        "id": "boss_lua",
        "script": "oracle_boss_lua.py",
        "json": "boss_lua.json",
        "label": "보스·특수 몬스터 Lua AI ↔ MonsterBrains 정합성",
    },
    {
        "id": "quest_npc_chains",
        "script": "oracle_quest_npc_chains.py",
        "json": "quest_npc_chains.json",
        "label": "전체 퀘스트·전직·NPC 스크립트·리액터 무결성",
    },
    {
        "id": "skill_buff_coverage",
        "script": "oracle_skill_buff_coverage.py",
        "json": "skill_buff_coverage.json",
        "label": "전 직업 스킬·버프·소환수 ↔ 서버 핸들러 정합성",
    },
    {
        "id": "packet_opcodes",
        "script": "oracle_packet_opcodes.py",
        "json": "packet_opcodes.json",
        "label": "패킷 ClassHash·핸들러 커버리지·응답 바이트 안전성",
    },
]

SEVERITY_RANK = {"CRITICAL": 0, "HIGH": 1, "MEDIUM": 2, "LOW": 3}


def run_single_oracle(
    spec: dict[str, str],
    project_root: Path,
    server_root: Path,
    substr_filter: str,
) -> dict[str, Any]:
    script_path = HERE / spec["script"]
    json_path = RESULTS_DIR / spec["json"]
    t0 = time.perf_counter()

    if not script_path.exists():
        return {
            "oracle_id": spec["id"],
            "title": spec["label"],
            "ok": False,
            "elapsed_sec": 0.0,
            "error": f"Script not found: {script_path}",
            "stats": {
                "checked_entities": 0,
                "critical_count": 0,
                "high_count": 0,
                "medium_count": 0,
                "low_count": 0,
            },
            "summary": f"스크립트 미존재: {script_path.name}",
            "findings": [],
        }

    cmd = [
        sys.executable,
        str(script_path),
        "--project-root",
        str(project_root),
        "--server-root",
        str(server_root),
        "--json",
        str(json_path),
    ]
    if substr_filter:
        cmd.extend(["--filter", substr_filter])

    proc = subprocess.run(
        cmd,
        cwd=str(HERE),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=180,
    )
    elapsed = round(time.perf_counter() - t0, 2)

    if proc.returncode != 0 or not json_path.exists():
        err_tail = ((proc.stderr or "") + "\n" + (proc.stdout or "")).strip()[-1500:]
        return {
            "oracle_id": spec["id"],
            "title": spec["label"],
            "ok": False,
            "elapsed_sec": elapsed,
            "error": f"Exit code {proc.returncode}: {err_tail}",
            "stats": {
                "checked_entities": 0,
                "critical_count": 0,
                "high_count": 0,
                "medium_count": 0,
                "low_count": 0,
            },
            "summary": f"실행 오류 (exit {proc.returncode})",
            "findings": [],
        }

    data = json.loads(json_path.read_text(encoding="utf-8"))
    data["ok"] = True
    data["elapsed_sec"] = elapsed
    data["script"] = spec["script"]
    return data


def normalize_stats(findings: list[dict[str, Any]], raw_stats: dict[str, Any] | None) -> dict[str, int]:
    counts = {"CRITICAL": 0, "HIGH": 0, "MEDIUM": 0, "LOW": 0}
    for f in findings:
        sev = str(f.get("severity", "LOW")).upper()
        counts[sev if sev in counts else "LOW"] += 1
    checked = int((raw_stats or {}).get("checked_entities", 0))
    return {
        "checked_entities": checked,
        "critical_count": counts["CRITICAL"],
        "high_count": counts["HIGH"],
        "medium_count": counts["MEDIUM"],
        "low_count": counts["LOW"],
        "total_findings": sum(counts.values()),
    }


def render_markdown_report(
    results: list[dict[str, Any]],
    project_root: Path,
    server_root: Path,
    total_elapsed: float,
    allowed_severities: set[str],
    emit_queue_draft: bool,
) -> str:
    now_str = dt.datetime.now().astimezone().isoformat(timespec="seconds")
    total_checked = sum(r["stats"]["checked_entities"] for r in results)
    tot_crit = sum(r["stats"]["critical_count"] for r in results)
    tot_high = sum(r["stats"]["high_count"] for r in results)
    tot_med = sum(r["stats"]["medium_count"] for r in results)
    tot_low = sum(r["stats"]["low_count"] for r in results)
    tot_all = tot_crit + tot_high + tot_med + tot_low

    lines: list[str] = []
    lines.append("# EverPlanet 5대 정밀 검증 오라클 전수 감사 리포트 (`ORACLE_REPORT.md`)")
    lines.append("")
    lines.append("> **용도 (For Claude Code & Antigravity QA)**:")
    lines.append("> 이 문서는 `tools/qa_oracles/run_all_oracles.py`가 한국 원본 클라이언트 데이터(`extracted/official/GameDb/@kr/`, `analysis/dttb-json/`, `devdata/csv/`)와")
    lines.append("> Java 21 서버(`F:\\dev\\EverPlanet_Server`) 소스 코드를 기계적으로 전수 대조하여 자동 생성한 정밀 검증 리포트입니다.")
    lines.append("> - **전체 재실행**: `python F:\\dev\\EverPlanet\\tools\\qa_oracles\\run_all_oracles.py`")
    lines.append("> - **단일 오라클 빠른 실행**: `python F:\\dev\\EverPlanet\\tools\\qa_oracles\\run_all_oracles.py --only <oracle_id> --no-write-md`")
    lines.append("> - **기계 판독용 통합 JSON**: `F:\\dev\\EverPlanet\\tools\\qa_oracles\\results\\combined_report.json`")
    lines.append("")
    lines.append(f"- **생성 시각**: `{now_str}` (총 실행 시간 `{total_elapsed:.2f}s`)")
    lines.append(f"- **검증 대상**: `{project_root}` ↔ `{server_root}`")
    lines.append(
        f"- **검증 엔티티 합계**: `{total_checked:,}`건 | **발견된 불일치/결함 합계**: **`{tot_all}`건** "
        f"(`CRITICAL: {tot_crit}`, `HIGH: {tot_high}`, `MEDIUM: {tot_med}`, `LOW: {tot_low}`)"
    )
    lines.append("")
    lines.append("## 1. 오라클별 요약 현황판")
    lines.append("")
    lines.append("| Oracle ID | 검증 영역 | 상태 | 검사 건수 | CRITICAL | HIGH | MEDIUM | LOW | 소요 시간 |")
    lines.append("| :--- | :--- | :---: | ---: | ---: | ---: | ---: | ---: | ---: |")
    for r in results:
        st = r["stats"]
        badge = "OK" if r.get("ok") else "ERR"
        lines.append(
            f"| `{r['oracle_id']}` | {r.get('title', '')} | `{badge}` | {st['checked_entities']:,} | "
            f"**{st['critical_count']}** | **{st['high_count']}** | {st['medium_count']} | {st['low_count']} | {r.get('elapsed_sec', 0):.2f}s |"
        )
    lines.append("")

    # Top priority index (CRITICAL + HIGH across all oracles)
    urgent: list[tuple[str, dict[str, Any]]] = []
    for r in results:
        for f in r.get("findings", []):
            sev = str(f.get("severity", "LOW")).upper()
            if sev in ("CRITICAL", "HIGH") and sev in allowed_severities:
                urgent.append((r["oracle_id"], f))
    urgent.sort(key=lambda pair: (SEVERITY_RANK.get(str(pair[1].get("severity", "LOW")).upper(), 9), str(pair[1].get("id", ""))))

    lines.append("## 2. 최우선 해결 대상 색인 (`CRITICAL` & `HIGH`)")
    lines.append("")
    if not urgent:
        lines.append("- 현재 필터 조건에서 `CRITICAL` / `HIGH` 항목이 없습니다.")
    else:
        lines.append("| ID | 심각도 | 오라클 | 서버 코드 위치 | 핵심 문제 |")
        lines.append("| :--- | :---: | :--- | :--- | :--- |")
        for oid, f in urgent:
            fid = f.get("id", "-")
            sev = str(f.get("severity", "")).upper()
            loc = str(f.get("server_location", "-")).replace("|", "\\|")
            title = str(f.get("title", "")).replace("|", "\\|")
            lines.append(f"| `{fid}` | **{sev}** | `{oid}` | `{loc}` | {title} |")
    lines.append("")

    # Detailed sections per oracle
    lines.append("## 3. 오라클별 상세 검증 결과 및 수정 가이드")
    lines.append("")
    for idx, r in enumerate(results, start=1):
        lines.append(f"### 3.{idx}. [{r['oracle_id']}] {r.get('title', '')}")
        lines.append("")
        lines.append(f"- **실행 스크립트**: `tools/qa_oracles/{r.get('script', '')}`")
        lines.append(f"- **결과 JSON**: `tools/qa_oracles/results/{r['oracle_id']}.json`")
        if not r.get("ok"):
            lines.append(f"- **오류**: `{r.get('error', '')}`")
            lines.append("")
            continue
        lines.append(f"- **요약**: {r.get('summary', '')}")
        lines.append("")

        filtered_findings = [
            f for f in r.get("findings", []) if str(f.get("severity", "LOW")).upper() in allowed_severities
        ]
        filtered_findings.sort(
            key=lambda f: (SEVERITY_RANK.get(str(f.get("severity", "LOW")).upper(), 9), str(f.get("id", "")))
        )

        if not filtered_findings:
            lines.append("_해당 심각도 조건의 발견 항목 없음._")
            lines.append("")
            continue

        for f in filtered_findings:
            fid = f.get("id", "-")
            sev = str(f.get("severity", "LOW")).upper()
            cat = f.get("category", "-")
            title = f.get("title", "")
            loc = f.get("server_location", "-")
            src = f.get("data_source", "-")
            ev = f.get("evidence", "")
            fix = f.get("suggested_fix", "")
            lines.append(f"#### `[{fid}]` ({sev} · `{cat}`) {title}")
            lines.append(f"- **서버 위치**: `{loc}`")
            lines.append(f"- **원본 데이터 근거**: `{src}`")
            lines.append(f"- **상세 증거 (CONFIRMED)**: {ev}")
            lines.append(f"- **권장 수정 방안**: {fix}")
            lines.append("")

    if emit_queue_draft and urgent:
        lines.append("## 4. 자동화 파이프라인(`board/QUEUE.md`) 등록용 태스크 초안")
        lines.append("")
        lines.append("```markdown")
        for i, (oid, f) in enumerate(urgent[:15], start=200):
            fid = f.get("id", f"ORC-{i}")
            title = f.get("title", "")
            loc = str(f.get("server_location", "")).split(":")[0].strip()
            src = str(f.get("data_source", "")).split(" ")[0].strip()
            ev_list = [p for p in [loc, src] if p and p != "-"]
            lines.append(f"## 4.{i} | [{fid}] {title}")
            lines.append("- deps: -")
            lines.append("- verify: AUTO")
            lines.append(f"- evidence: {', '.join(ev_list) if ev_list else 'tools/qa_oracles/ORACLE_REPORT.md'}")
            lines.append("- accept:")
            lines.append(f"  - {f.get('suggested_fix', '오라클 지적 사항 해결 및 JUnit 회귀 테스트 추가')}")
            lines.append(f"  - `python tools/qa_oracles/run_all_oracles.py --only {oid} --no-write-md` 재실행 시 `{fid}` 항목이 해소됨")
            lines.append("")
        lines.append("```")
        lines.append("")

    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description="Run EverPlanet 5 QA Oracles and build ORACLE_REPORT.md")
    parser.add_argument("--project-root", type=Path, default=DEFAULT_PROJECT_ROOT)
    parser.add_argument("--server-root", type=Path, default=DEFAULT_SERVER_ROOT)
    parser.add_argument("--only", type=str, default="", help="Comma-separated oracle_ids to run")
    parser.add_argument("--filter", type=str, default="", help="Substring filter passed to each oracle")
    parser.add_argument(
        "--severity",
        type=str,
        default="CRITICAL,HIGH,MEDIUM,LOW",
        help="Comma-separated severities to include in report",
    )
    parser.add_argument("--report-md", type=Path, default=DEFAULT_REPORT_MD)
    parser.add_argument("--no-write-md", action="store_true", help="Print summary & JSON without overwriting ORACLE_REPORT.md")
    parser.add_argument("--emit-queue-draft", action="store_true", help="Include QUEUE.md task blocks at bottom of report")
    parser.add_argument("--json", action="store_true", help="Print compact combined JSON summary to stdout")
    args = parser.parse_args()

    RESULTS_DIR.mkdir(parents=True, exist_ok=True)
    selected_ids = {x.strip() for x in args.only.split(",") if x.strip()}
    specs = [s for s in ORACLES if not selected_ids or s["id"] in selected_ids]
    if not specs:
        print(f"No matching oracles for --only={args.only}", file=sys.stderr)
        return 2

    allowed_severities = {x.strip().upper() for x in args.severity.split(",") if x.strip()}

    t0 = time.perf_counter()
    results_by_id: dict[str, dict[str, Any]] = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(specs)) as pool:
        fut_map = {
            pool.submit(run_single_oracle, spec, args.project_root, args.server_root, args.filter): spec["id"]
            for spec in specs
        }
        for fut in concurrent.futures.as_completed(fut_map):
            oid = fut_map[fut]
            res = fut.result()
            res["stats"] = normalize_stats(res.get("findings", []), res.get("stats"))
            results_by_id[oid] = res

    ordered_results = [results_by_id[s["id"]] for s in specs]
    total_elapsed = round(time.perf_counter() - t0, 2)

    combined = {
        "generated_at": dt.datetime.now().astimezone().isoformat(timespec="seconds"),
        "elapsed_sec": total_elapsed,
        "project_root": str(args.project_root),
        "server_root": str(args.server_root),
        "totals": {
            "checked_entities": sum(r["stats"]["checked_entities"] for r in ordered_results),
            "critical_count": sum(r["stats"]["critical_count"] for r in ordered_results),
            "high_count": sum(r["stats"]["high_count"] for r in ordered_results),
            "medium_count": sum(r["stats"]["medium_count"] for r in ordered_results),
            "low_count": sum(r["stats"]["low_count"] for r in ordered_results),
            "all_ok": all(r.get("ok", False) for r in ordered_results),
        },
        "oracles": ordered_results,
    }
    COMBINED_JSON.write_text(json.dumps(combined, ensure_ascii=False, indent=2), encoding="utf-8")

    if not args.no_write_md:
        md = render_markdown_report(
            ordered_results,
            args.project_root,
            args.server_root,
            total_elapsed,
            allowed_severities,
            emit_queue_draft=args.emit_queue_draft or (not selected_ids),
        )
        args.report_md.write_text(md, encoding="utf-8")

    if args.json:
        print(json.dumps(combined["totals"], ensure_ascii=False))
    else:
        t = combined["totals"]
        print(
            f"[QA Oracles] {len(ordered_results)} oracles finished in {total_elapsed:.2f}s | "
            f"checked={t['checked_entities']:,} | "
            f"CRITICAL={t['critical_count']} HIGH={t['high_count']} MEDIUM={t['medium_count']} LOW={t['low_count']}"
        )
        for r in ordered_results:
            st = r["stats"]
            status = "OK" if r.get("ok") else f"ERR({r.get('error', '')[:80]})"
            print(
                f"  - {r['oracle_id']:<20} [{status}] ({r.get('elapsed_sec', 0):.2f}s) "
                f"checked={st['checked_entities']:,} C={st['critical_count']} H={st['high_count']} "
                f"M={st['medium_count']} L={st['low_count']}"
            )
        if not args.no_write_md:
            print(f"Report written to: {args.report_md}")

    return 0 if combined["totals"]["all_ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
