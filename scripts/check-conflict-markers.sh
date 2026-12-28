#!/usr/bin/env bash
# Refuse a commit that still carries a conflict marker.
#
# Why this exists: resolving one conflict, running `git add -A` and committing
# leaves the *other* conflicted files staged with their markers intact, and the
# compiler becomes the reviewer. That happened on a scratch branch on 2026-12-28
# and cost an emulator run; on main it would be a broken build for everyone.
#
# Usage: as a pre-commit hook, or by hand before any commit on any branch.
set -uo pipefail

MARKERS=$(git diff --cached --name-only --diff-filter=ACM 2>/dev/null || true)
[ -n "$MARKERS" ] || exit 0

found=0
while IFS= read -r f; do
  [ -n "$f" ] || continue
  [ -f "$f" ] || continue
  # 只看真正在文件开头的标记，注释里提到它不算
  if grep -nE '^(<<<<<<< |=======$|>>>>>>> )' "$f" >/dev/null 2>&1; then
    echo "conflict marker still present: $f" >&2
    grep -nE '^(<<<<<<< |>>>>>>> )' "$f" | head -5 >&2 || true
    found=1
  fi
done <<< "$MARKERS"

if [ "$found" -ne 0 ]; then
  echo "refusing to commit: resolve the conflict and stage the file again" >&2
  exit 1
fi
exit 0
