#!/usr/bin/env bash
# GitHub backup of the workspace (main) and the server repository (server*). See docs/backup.md.
#   tools/backup.sh          check only
#   tools/backup.sh --push   check, then push (never forced)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd -W 2>/dev/null || pwd)"
SERVER="${EP_SERVER_DIR:-$ROOT/../EverPlanet_Server}"
SERVER="$(cd "$SERVER" && (pwd -W 2>/dev/null || pwd))"
REMOTE="${EP_BACKUP_REMOTE:-https://github.com/pixti/Everplanet-Reverse-Engineering.git}"
AI='co-authored-by:.*(claude|anthropic|gemini|copilot|openai)|generated with \[?claude'
PUSH=0; [ "${1:-}" = "--push" ] && PUSH=1
fail() { echo "[중단] $*" >&2; exit 1; }
gw() { git -c safe.directory="$ROOT" -C "$ROOT" "$@"; }
gs() { git -c safe.directory="$SERVER" -C "$SERVER" "$@"; }

# files that must never be published, looked for in the whole history that would be pushed
check_history() {  # <git function or command...> -- <rev...>
  local g="$1"; shift
  local bad
  bad=$($g log --format= --name-only "$@" | sort -u | grep -iE '\.(exe|dll|pdb|pk|rho|dat|pin|dttb|chi|bin|jsonl|pkl|xlsx|png|bmp|log)$|^(Data|extracted|local|EverPlanet_Free_Server[^/]*)/|(^|/)(saves|fixtures)/|대화내역' || true)
  [ -z "$bad" ] || fail "올리면 안 되는 파일이 이력에 있음:"$'\n'"$bad"
  if $g log --format=%B "$@" | grep -qiE "$AI"; then fail "커밋 메시지에 AI 작성자 표시가 있음"; fi
  bad=$($g rev-list --objects "$@" | $g cat-file --batch-check='%(objecttype) %(objectsize) %(rest)' | awk '$1=="blob" && $2>5000000')
  [ -z "$bad" ] || fail "5 MB 넘는 파일: $bad"
}

[ -z "$(gw status --porcelain)" ] || echo "[주의] EverPlanet 에 커밋 안 된 변경이 있음 (백업되지 않음)"
[ -z "$(gs status --porcelain)" ] || echo "[주의] EverPlanet_Server 에 커밋 안 된 변경이 있음 (백업되지 않음)"
check_history gw main
echo "main     : $(gw rev-list --count main) 커밋, 검사 통과"

TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
PY="$(command -v python || command -v py)"
git init -q --bare "$TMP/s.git"
gt() { git -C "$TMP/s.git" "$@"; }
gs fast-export --branches | "$PY" -I "$ROOT/tools/strip_ai_trailers.py" | gt fast-import --quiet
check_history gt --branches
SPECS=()
while read -r b; do
  t="server-${b//\//-}"; [ "$b" = master ] && t=server
  [ "$(gs rev-parse "$b^{tree}")" = "$(gt rev-parse "$b^{tree}")" ] || fail "$b: 걸러 낸 사본의 파일이 원본과 다름"
  SPECS+=("refs/heads/$b:refs/heads/$t"); echo "$t : $(gt rev-list --count "$b") 커밋, 검사 통과 ($b)"
done < <(gt for-each-ref --format='%(refname:short)' refs/heads)

[ $PUSH = 1 ] || { echo "검사만 했음. 올리려면 --push"; exit 0; }
gw push "$REMOTE" main:main
gt push "$REMOTE" "${SPECS[@]}"
echo "백업 완료"
