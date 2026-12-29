#!/usr/bin/env bash
# Preview from a full clone with Git and an authenticated GitHub CLI.
# Run with --apply only after merging the cleanup PR.
set -euo pipefail

repo=ChristopherProject/Aphrodite-BackEnd
cleanup=codex/cleanup-merged-13-29
die() { echo "$*" >&2; exit 1; }
[[ $# == 0 || ( $# == 1 && $1 == --apply ) ]] || die "Usage: bash $0 [--apply]"
for url in "$(git remote get-url origin)" "$(git remote get-url --push --all origin)"; do
  case "${url%.git}" in
    "https://github.com/$repo"|"git@github.com:$repo") ;;
    *) die "Expected a single origin for $repo" ;;
  esac
done
[[ $(git rev-parse --is-shallow-repository) == false ]] || die "Use a full clone"

api() { gh api --hostname github.com "repos/$repo/$1" "${@:2}"; }
git fetch --no-tags origin refs/heads/master
master=$(git rev-parse FETCH_HEAD)
# Only include the temporary branch if GitHub confirms the merge of this exact PR head.
merged=$(api "pulls?state=closed&base=master&head=ChristopherProject:$cleanup" \
  --jq '[.[] | select(.merged_at != null and .head.repo.full_name == "ChristopherProject/Aphrodite-BackEnd")] | .[0].head.sha // empty')
if [[ $# == 1 && ! $merged =~ ^[0-9a-f]{40}$ ]]; then die "Merge the cleanup PR first"; fi

branches=$(api 'branches?per_page=100' --paginate --jq '.[] | [.name, .commit.sha, .protected] | @tsv')
open=$(api 'pulls?state=open&per_page=100' --paginate --jq '.[] | .base.ref, .head.ref')
leases=()
deletions=()
plan() {
  local expected=$1 name=$2 pr=$3 row ref="refs/heads/$2"
  [[ $name == codex/* && $expected =~ ^[0-9a-f]{40}$ ]] || die "Invalid target"
  row=$(awk -v branch="$name" '$1 == branch { print $2, $3 }' <<<"$branches")
  [[ -n $row ]] || return 0
  [[ $row == "$expected false" ]] || die "Changed or protected branch: $name"
  if grep -Fxq -- "$name" <<<"$open"; then die "Open PR uses $name"; fi
  # The cleanup PR itself may have been squash-merged. All 17 old tips must be ancestors.
  if [[ $name != "$cleanup" ]]; then
    git merge-base --is-ancestor "$expected" "$master" || die "Not in master: $name"
  fi
  echo "PR $pr  $name  $expected"
  leases+=("--force-with-lease=$ref:$expected")
  deletions+=(":$ref")
}

# Only these reviewed tips are eligible. No wildcard deletions.
while read -r sha name number; do
  plan "$sha" "$name" "$number"
done <<'MERGED'
c70d196efd19d4707cb2f5b80fb9650a046f6bf0 codex/fix-messaging-feed-calls 13
2e194fe31fc269f23b9724170923c2d06da3fbbf codex/improve-chat-sync-and-feed 14
3fcb79d14febe22b3d016111f8ca7546d2e3c0cf codex/aphrodite-integration-and-operations 15
8cee0ff1caed0ac39160a65523ec08d4a918ab01 codex/aphrodite-scaling-and-recovery 16
2fa517650d47f1c9cc205678ce21e7e476c11b4c codex/aphrodite-live-voice 17
46274a854bf8c6a380b4390f231ffde7ad2e9765 codex/aphrodite-modern-ui 18
9ad9c5e85ac8281684bfd771fdd0f1f3799722e1 codex/aphrodite-complete-messenger 19
cfb5899228af2687357765fc96589e500f77d33f codex/aphrodite-beta-workflows 20
c84b31dc54a8bc7c49733c61d9bda0ffb682af70 codex/aphrodite-pilot 21
0ceabab7bbbdc742588c2638ec446961a60393dd codex/aphrodite-single-vps-privacy 22
612329223f2955ccd6996f42c4d16d1213460ab7 codex/aphrodite-protocol-conformance-v1 23
4712f5341fd22e382c9e473d74e60482396ae13f codex/aphrodite-default-e2ee 24
f5d283811ef8aaa18e50078259f957ec059b4c75 codex/open-garden-pilot 25
69e763926e41b95371994fb39d3cfafe79ff7e63 codex/open-garden-meetups 26
5469b1d1b9d1cda242397fd6a1c6eec8478e616e codex/garden-tonight 27
82b83bbe04c863e146225079998fe26d12582c18 codex/aphrodite-public-beta 28
c88ba959f1770f4fd8245e984a424cf7b9fb0a47 codex/open-garden-meet-again 29
MERGED
if [[ -n $merged ]]; then plan "$merged" "$cleanup" cleanup; fi

echo "Selected ${#deletions[@]} branch(es)"
if [[ ${#deletions[@]} == 0 || $# == 0 ]]; then exit 0; fi
# If even one ref moved between inspection and push, reject the entire batch.
git push --atomic "${leases[@]}" origin "${deletions[@]}"
remaining=$(git ls-remote --heads origin)
for deletion in "${deletions[@]}"; do
  if awk -v ref="${deletion#:}" '$2 == ref { found=1 } END { exit !found }' <<<"$remaining"; then
    die "Branch still present: ${deletion#:}"
  fi
done
