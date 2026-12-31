#!/usr/bin/env bash
# 一键发布到 GitHub：建仓库 → 推代码 → 传 APK 到 Release → 开 Pages
# 用法：GH_TOKEN=ghp_xxx bash publish.sh [仓库名]
set -euo pipefail

TOKEN="${GH_TOKEN:?用法：GH_TOKEN=xxx bash publish.sh [仓库名]}"
REPO="${1:-doubao-board-games}"
API="https://api.github.com"
APK="docs/board-games-v1.13.apk"
TAG="v1.13"
AUTH=(-H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28")

cd "$(dirname "$0")"

login=$(curl -sf "${AUTH[@]}" "$API/user" | python3 -c 'import sys,json;print(json.load(sys.stdin)["login"])')
echo "→ 账号：$login"

code=$(curl -s -o /tmp/_repo.json -w '%{http_code}' "${AUTH[@]}" "$API/repos/$login/$REPO")
if [ "$code" = "200" ]; then
  echo "→ 仓库已存在：$login/$REPO"
else
  curl -sf -X POST "${AUTH[@]}" "$API/user/repos" \
    -d "{\"name\":\"$REPO\",\"description\":\"双人对战棋类小游戏合集（Android APK，支持蓝牙联机与聊天）\",\"homepage\":\"https://$login.github.io/$REPO/\",\"private\":false,\"has_issues\":true}"
  echo "→ 已创建仓库：$login/$REPO"
fi

# ---- 代码 ----
if [ ! -d .git ]; then git init -q; fi
git config user.email "$login@users.noreply.github.com"
git config user.name "$login"
git add -A
git commit -qm "release $TAG: 双人对战棋局（六款棋 + 蓝牙联机 + 聊天）" || true
git branch -M main
git remote remove origin 2>/dev/null || true
git remote add origin "https://x-access-token:$TOKEN@github.com/$login/$REPO.git"
git push -u origin main --force
echo "→ 代码已推送"

# ---- Release ----
rel=$(curl -s "${AUTH[@]}" "$API/repos/$login/$REPO/releases/tags/$TAG")
rel_id=$(printf '%s' "$rel" | python3 -c 'import sys,json;d=json.load(sys.stdin);print(d.get("id") or "")')
if [ -z "$rel_id" ]; then
  rel=$(curl -sf -X POST "${AUTH[@]}" "$API/repos/$login/$REPO/releases" \
    -d "{\"tag_name\":\"$TAG\",\"name\":\"v1.13 · 双人对战棋局\",\"body\":\"六款棋类，同屏轮流或蓝牙联机对战；本次新增蓝牙聊天模块（不暂停对局 + 后台通知）。\",\"draft\":false,\"prerelease\":false}")
  rel_id=$(printf '%s' "$rel" | python3 -c 'import sys,json;print(json.load(sys.stdin)["id"])')
  echo "→ 已创建 Release $TAG"
fi
up=$(curl -sf "${AUTH[@]}" "$API/repos/$login/$REPO/releases/$rel_id" | python3 -c 'import sys,json;print(json.load(sys.stdin)["upload_url"].split("{")[0])')
curl -sf -X POST "$up?name=board-games-$TAG.apk" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/vnd.android.package-archive" \
  --data-binary @"$APK" >/dev/null
echo "→ APK 已上传到 Release"

# ---- Pages ----
curl -s -X POST "${AUTH[@]}" "$API/repos/$login/$REPO/pages" \
  -d '{"source":{"branch":"main","path":"/docs"}}' >/dev/null || true
curl -s -X PUT "${AUTH[@]}" "$API/repos/$login/$REPO/pages" \
  -d '{"source":{"branch":"main","path":"/docs"}}' >/dev/null || true
echo "→ Pages 已开启（main /docs）"

echo
echo "仓库：https://github.com/$login/$REPO"
echo "下载页：https://$login.github.io/$REPO/   （首次构建需 1–2 分钟）"
