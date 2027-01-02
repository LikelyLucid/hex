#!/usr/bin/env bash
# Rebase the LikelyLucid Hex fork onto Anomaly's latest default branch.
#
# - Normally: replay our fork commits on top of upstream's latest commit.
# - If upstream Android already implements TinyASR: drop our TinyASR port, reset to
#   upstream, and keep only minimal fork branding (distinct app id + launcher name).
# - Pushes only after a clean rebase, with --force-with-lease.
# - On a conflict it stops, leaves the repo in rebase state for resolution, and
#   exits non-zero. It never force-pushes a conflicted tree.
#
# Usage: scripts/fork-auto-update.sh [--check] [--no-push]
#   --check    fetch and report only; do not modify the working branch
#   --no-push  do the rebase locally, but do not push
set -euo pipefail

MODE=update
PUSH=1
for arg in "$@"; do
  case "$arg" in
    --check) MODE=check ;;
    --no-push) PUSH=0 ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) echo "unknown option: $arg" >&2; exit 2 ;;
  esac
done

UPSTREAM_URL="${UPSTREAM_URL:-https://github.com/anomalyco/hex.git}"
ORIGIN="${ORIGIN:-origin}"
BRANCH="$(git branch --show-current)"
if [ -z "$BRANCH" ]; then echo "not on a branch" >&2; exit 2; fi

if [ "$MODE" != check ] && [ -n "$(git status --porcelain)" ]; then
  echo "working tree is dirty; commit or stash first" >&2
  exit 2
fi

if ! git remote get-url upstream >/dev/null 2>&1; then
  git remote add upstream "$UPSTREAM_URL"
fi

# Keep a partial (blob:none) clone partial: fetching all upstream blobs would pull the
# desktop app's history too, far more than this Android fork needs.
FILTER=()
if git config --get extensions.partialClone >/dev/null 2>&1 || git config --get remote.origin.partialclonefilter >/dev/null 2>&1; then
  FILTER=(--filter=blob:none)
fi
git fetch "${FILTER[@]}" --prune "$ORIGIN" "+refs/heads/$BRANCH:refs/remotes/$ORIGIN/$BRANCH"
git fetch "${FILTER[@]}" --prune upstream "+refs/heads/*:refs/remotes/upstream/*"
git remote set-head upstream --auto >/dev/null 2>&1 || true
UPSTREAM_REF="$(git symbolic-ref refs/remotes/upstream/HEAD)"
UPSTREAM_NAME="${UPSTREAM_REF#refs/remotes/upstream/}"
UPSTREAM="$(git rev-parse "$UPSTREAM_REF")"
ORIGIN_REV="$(git rev-parse "$ORIGIN/$BRANCH")"
HEAD_REV="$(git rev-parse HEAD)"

# Does upstream already ship an Android TinyASR implementation?
UPSTREAM_HAS_TINYASR=0
if git grep -qiI -E 'tinyasr|tiny_asr' "$UPSTREAM" -- \
    android/app/src/main/java android/app/src/main/cpp android/app/build.gradle.kts 2>/dev/null; then
  UPSTREAM_HAS_TINYASR=1
fi

# Already based on upstream with our own TinyASR port still in place.
if [ "$UPSTREAM_HAS_TINYASR" -eq 0 ] && git merge-base --is-ancestor "$UPSTREAM" HEAD; then
  echo "SYNC_STATUS=up_to_date"
  echo "UPSTREAM=$UPSTREAM_NAME $UPSTREAM"
  echo "HEAD=$HEAD"
  exit 0
fi

# Already based on upstream after our TinyASR port was dropped.
if [ "$UPSTREAM_HAS_TINYASR" -eq 1 ] && git merge-base --is-ancestor "$UPSTREAM" HEAD &&
    ! git cat-file -e HEAD:android/app/src/main/cpp/hextinyasr.cpp 2>/dev/null; then
  echo "SYNC_STATUS=up_to_date"
  echo "UPSTREAM=$UPSTREAM_NAME $UPSTREAM"
  echo "UPSTREAM_HAS_TINYASR=1"
  echo "HEAD=$HEAD"
  exit 0
fi

echo "UPSTREAM=$UPSTREAM_NAME $UPSTREAM"
echo "UPSTREAM_HAS_TINYASR=$UPSTREAM_HAS_TINYASR"
echo "BRANCH=$BRANCH HEAD=$HEAD_REV ORIGIN=$ORIGIN_REV"

if [ "$MODE" = check ]; then
  echo "SYNC_STATUS=update_available"
  if [ "$UPSTREAM_HAS_TINYASR" -eq 1 ]; then
    echo "PLAN=drop our TinyASR integration; reset to upstream and keep minimal fork branding"
  else
    echo "PLAN=rebase our commits onto $UPSTREAM_NAME"
  fi
  exit 0
fi

BACKUP="fork-sync-backup-$(date -u +%Y%m%dT%H%M%SZ)"
git branch "$BACKUP" HEAD
echo "BACKUP_BRANCH=$BACKUP"

push_branch() {
  if [ "$PUSH" -eq 1 ]; then
    git push --force-with-lease="refs/heads/$BRANCH:$ORIGIN_REV" "$ORIGIN" "HEAD:refs/heads/$BRANCH"
    echo "PUSHED=1"
  else
    echo "PUSHED=0"
  fi
}

if [ "$UPSTREAM_HAS_TINYASR" -eq 1 ]; then
  echo "Upstream now implements TinyASR for Android; adopting upstream and dropping our port."
  git reset --hard "$UPSTREAM"
  python3 - <<'PY'
from pathlib import Path
import sys

gradle = Path("android/app/build.gradle.kts")
strings = Path("android/app/src/main/res/values/strings.xml")
if not gradle.is_file() or not strings.is_file():
    print("expected Android files not found; refusing to brand an unexpected tree", file=sys.stderr)
    sys.exit(1)

s = gradle.read_text()
if 'applicationId = "ly.anoma.hex.tinyasr"' not in s:
    old = 'applicationId = "ly.anoma.hex"'
    if old not in s:
        print("could not find upstream applicationId to brand", file=sys.stderr)
        sys.exit(1)
    s = s.replace(old, 'applicationId = "ly.anoma.hex.tinyasr"', 1)
    gradle.write_text(s)

t = strings.read_text()
if 'translatable="false">Hex TinyASR</string>' not in t:
    old = '<string name="app_name" translatable="false">Hex</string>'
    if old not in t:
        print("could not find upstream app_name to brand", file=sys.stderr)
        sys.exit(1)
    t = t.replace(old, '<string name="app_name" translatable="false">Hex TinyASR</string>', 1)
    strings.write_text(t)
PY
  if ! git diff --quiet; then
    git add android/app/build.gradle.kts android/app/src/main/res/values/strings.xml
    git -c user.name="LikelyLucid" -c user.email="likeluclid@users.noreply.github.com" \
      commit -m "fork: brand upstream as Hex TinyASR"
  fi
  echo "DROPPED_OUR_TINYASR=1"
else
  BASE="$(git merge-base HEAD "$UPSTREAM")"
  if [ "$BASE" = "$UPSTREAM" ]; then
    echo "SYNC_STATUS=up_to_date"
    exit 0
  fi
  echo "Rebasing commits after $BASE onto $UPSTREAM"
  if ! git rebase --onto "$UPSTREAM" "$BASE" "$BRANCH"; then
    echo "SYNC_STATUS=conflict"
    echo "Resolve conflicts, run 'git rebase --continue', then push or rerun this script." >&2
    exit 1
  fi
fi

if ! git merge-base --is-ancestor "$UPSTREAM" HEAD; then
  echo "internal error: rebased branch does not contain upstream $UPSTREAM" >&2
  exit 1
fi

push_branch
echo "SYNC_STATUS=synced"
echo "NEW_HEAD=$(git rev-parse HEAD)"
