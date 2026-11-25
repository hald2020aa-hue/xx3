#!/data/data/com.termux/files/usr/bin/bash
# Upload NetRaqib sources to the user's verified GitHub repository.
set -euo pipefail

REPO="hald2020aa-hue/xx3"
SELF="$(cd "$(dirname "$0")" && pwd)"
cd "$SELF"

if [ ! -f "app/build.gradle" ] || [ ! -f ".github/workflows/build-apk.yml" ]; then
  printf '\nERROR: Project files or GitHub Actions workflow are missing.\n' >&2
  exit 1
fi

for command in git gh; do
  if ! command -v "$command" >/dev/null 2>&1; then
    printf '\nMissing %s. Install with: pkg install -y git gh\n' "$command" >&2
    exit 1
  fi
done

printf '\n== NetRaqib / %s ==\n' "$REPO"

if ! gh auth status --hostname github.com >/dev/null 2>&1; then
  printf '\nLog in to GitHub using the browser/device code.\n'
  gh auth login --hostname github.com --git-protocol https --web
fi

CURRENT="$(gh api user --jq .login 2>/dev/null || true)"
if [ "$CURRENT" != "hald2020aa-hue" ]; then
  if gh auth switch --hostname github.com --user hald2020aa-hue >/dev/null 2>&1; then
    CURRENT="$(gh api user --jq .login 2>/dev/null || true)"
  fi
fi
if [ "$CURRENT" != "hald2020aa-hue" ]; then
  printf '\nWrong GitHub account: %s. Log in as hald2020aa-hue.\n' "${CURRENT:-unknown}" >&2
  printf 'Run: gh auth login --hostname github.com --git-protocol https --web\n' >&2
  exit 1
fi

if ! gh repo view "$REPO" --json name --jq .name >/dev/null 2>&1; then
  printf '\nGitHub repo %s not accessible with your account.\n' "$REPO" >&2
  exit 1
fi

# Set up a single new source-only repository and preserve any user identity configured in Termux.
if [ ! -d .git ]; then git init -b main; fi
git checkout -B main >/dev/null
if ! git config user.name >/dev/null; then git config user.name "NetRaqib Build"; fi
if ! git config user.email >/dev/null; then git config user.email "netraqeeb@users.noreply.github.com"; fi

git add -A
if ! git diff --cached --quiet; then
  git commit -m "Add NetRaqib ARM64 and Universal Android apps"
fi

git remote remove origin >/dev/null 2>&1 || true
git remote add origin "https://github.com/${REPO}.git"
gh auth setup-git --hostname github.com

printf '\nUploading source and triggering GitHub Actions ...\n'
git push --set-upstream origin main

printf '\nSUCCESS: source pushed. Build should start automatically.\n'
printf 'Actions: https://github.com/%s/actions\n' "$REPO"
printf 'Download APKs from the successful run > Artifacts.\n'
