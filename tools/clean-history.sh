#!/usr/bin/env bash
# Takes files that main no longer has out of the history of every branch and tag.
#   REMOTE=<url> HISTORY_GLOB=<path glob> [DELETE_BRANCH=<name>] [PUSH=yes] clean-history.sh <empty work folder>
# Without PUSH=yes nothing is changed on GitHub. The log names no file, commit or link.
set -euo pipefail
: "${REMOTE:?}"; : "${HISTORY_GLOB:?}"; W=${1:?}; mkdir -p "$W"; cd "$W"; W=$PWD; [ -z "$(ls -A)" ]
SPEC=":(glob)$HISTORY_GLOB"
git clone -q --mirror "$REMOTE" r.git; cd r.git
git for-each-ref --format='%(refname) %(objectname) %(tree)' refs/heads refs/tags | sort > "$W/before"
git for-each-ref --format='delete %(refname)' refs/pull | git update-ref --stdin   # GitHub keeps these read-only
first=$(git log --all --topo-order --reverse --format=%H -- "$SPEC" | sed -n 1p)
[ -n "$first" ] || { echo "nothing to remove"; exit 0; }
mapfile -t refs < <(git for-each-ref --contains "$first" --format='%(refname)' refs/heads refs/tags)
git filter-repo --force --invert-paths --path-glob "$HISTORY_GLOB" --refs "${refs[@]}" "^$first^" > "$W/filter.log" 2>&1
git for-each-ref --format='%(refname) %(objectname) %(tree)' refs/heads refs/tags | sort > "$W/after"

# checks before anything is pushed
[ -z "$(git log --all --format=%H -- "$SPEC")" ] || { echo "files are left"; exit 1; }
[ "$(cut -d' ' -f1 "$W/before")" = "$(cut -d' ' -f1 "$W/after")" ] || { echo "a branch or tag is missing"; exit 1; }
[ "$(grep '^refs/heads/main ' "$W/before" | cut -d' ' -f3)" = "$(grep '^refs/heads/main ' "$W/after" | cut -d' ' -f3)" ] || { echo "main has other files"; exit 1; }
git fsck --connectivity-only > "$W/fsck.log" 2>&1
join "$W/before" "$W/after" | awk '{k=($1~/heads/)?"branches":"tags"; n[k]++; if($2!=$4)c[k]++} END{for(k in n) print k": "n[k]", changed: "c[k]+0}'
[ "${PUSH:-}" = yes ] || { echo "dry run: nothing pushed"; exit 0; }

# all or nothing; refused when somebody pushed to one of them meanwhile
args=(); while read -r ref old _ new _; do
  [ "$old" = "$new" ] || args+=("--force-with-lease=$ref:$old" "+$ref:$ref")
done < <(join "$W/before" "$W/after" | grep -v "^refs/heads/${DELETE_BRANCH:-/} ")
if [ -n "${DELETE_BRANCH:-}" ]; then   # a branch the owner decided to delete goes in the same push
  [ "$DELETE_BRANCH" != main ]
  old=$(awk -v r="refs/heads/$DELETE_BRANCH" '$1==r{print $2}' "$W/before")
  [ -z "$old" ] || args+=("--force-with-lease=refs/heads/$DELETE_BRANCH:$old" "+:refs/heads/$DELETE_BRANCH")
fi
git config --unset-all remote.origin.mirror || true
git push -q --atomic "$REMOTE" $(printf '%s\n' "${args[@]}" | grep '^--') $(printf '%s\n' "${args[@]}" | grep '^+') > "$W/push.log" 2>&1 || { echo "push refused, nothing changed"; grep -oE '\((stale info|atomic[^)]*|[^)]*workflow[^)]*)\)' "$W/push.log" | sort | uniq -c; exit 1; }
git ls-remote "$REMOTE" 'refs/heads/*' 'refs/tags/*' | awk '$2 !~ /\^\{\}$/ {print $2" "$1}' | sort > "$W/now"
[ "$(cat "$W/now")" = "$(cut -d' ' -f1,2 "$W/after" | grep -v "^refs/heads/${DELETE_BRANCH:-/} ")" ] && echo "pushed and checked"
