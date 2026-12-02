#!/usr/bin/env bash
# Ship the current branch: push, wait for its Release Build, merge into main, push main, wait for main's build,
# then delete the branch. Usage: tools/loop/ship.sh   (run on a claude/* branch with everything committed)
set -euo pipefail
REPO=ichirocc/magitranslator
br=$(git rev-parse --abbrev-ref HEAD)
[[ $br == main ]] && { echo "on main; switch to a work branch"; exit 1; }
[[ -z $(git status --porcelain) ]] || { echo "uncommitted changes"; exit 1; }
python3 tools/loop/gate.py || { echo "GATE FAILED: not shipping"; exit 1; }
[[ -z $(git status --porcelain) ]] || { echo "baseline not committed (run gate.py --update and commit)"; exit 1; }
wait_ci() {  # $1 = sha
  for _ in $(seq 1 60); do
    r=$(gh api "repos/$REPO/actions/runs?head_sha=$1" --jq '.workflow_runs[]|select(.name=="Release Build")|.status+" "+(.conclusion//"")' | head -1)
    case "$r" in "completed success") echo "CI ok $1"; return 0;; completed*) echo "CI FAILED $1: $r"; return 1;; esac
    sleep 30
  done; echo "CI timeout $1"; return 1
}
git push -q -u origin "$br"
wait_ci "$(git rev-parse HEAD)"
git checkout -q main && git pull -q --ff-only origin main
git merge -q --no-ff "$br" -m "Merge $br into main"
git push -q origin main
wait_ci "$(git rev-parse HEAD)"
git branch -qd "$br"
git push -q origin --delete "$br" 2>/dev/null || echo "note: remote branch $br not deleted (no permission); delete it on GitHub"
echo "SHIPPED $br -> main $(git rev-parse --short HEAD)"
