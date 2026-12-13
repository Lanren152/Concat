#!/usr/bin/env bash
# 把构建产物 APK 发到 GitHub Releases，拿到公开下载链接，默认删掉本地副本。
#
#   ./scripts/publish-apk.sh <apk 路径> [--keep] [--tag vX.Y.Z] [--notes 说明]
#
# 版本号默认从文件名里的 x.y.z 取；仓库默认 Lanren152/concat-builds，
# 可用环境变量 PUBLISH_REPO=owner/repo 覆盖。令牌读 ~/.config/github/pat.txt。
set -euo pipefail

REPO="${PUBLISH_REPO:-Lanren152/concat-builds}"
TOKEN_FILE="${GITHUB_TOKEN_FILE:-$HOME/.config/github/pat.txt}"
PY="$(command -v python3 || command -v python)"

APK=""
KEEP=0
TAG=""
NOTES=""

while [ $# -gt 0 ]; do
  case "$1" in
    --keep) KEEP=1 ;;
    --tag) TAG="$2"; shift ;;
    --notes) NOTES="$2"; shift ;;
    -h|--help) sed -n '2,9p' "$0"; exit 0 ;;
    *) APK="$1" ;;
  esac
  shift
done

[ -n "$APK" ] && [ -f "$APK" ] || { echo "找不到 APK：$APK" >&2; exit 1; }
[ -f "$TOKEN_FILE" ] || { echo "找不到令牌文件：$TOKEN_FILE" >&2; exit 1; }
[ -n "$PY" ] || { echo "需要 python3" >&2; exit 1; }
TOKEN="$(tr -d '\r\n' < "$TOKEN_FILE")"

NAME="$(basename "$APK")"
if [ -z "$TAG" ]; then
  VER="$(printf '%s' "$NAME" | grep -oE '[0-9]+\.[0-9]+\.[0-9]+' | head -1 || true)"
  [ -n "$VER" ] || { echo "文件名里没有 x.y.z 版本号，用 --tag 指定" >&2; exit 1; }
  TAG="v$VER"
fi
ASSET="Concat-${TAG#v}.apk"
SIZE="$(stat -c %s "$APK")"
RESP=".publish-asset.json"

api() { curl -sS -m 60 -H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" "$@"; }

# 1. 发布记录：有就复用，没有就建
REL_ID="$(api "https://api.github.com/repos/$REPO/releases/tags/$TAG" | "$PY" -c 'import sys,json
try: print(json.load(sys.stdin).get("id",""))
except Exception: print("")')"

if [ -z "$REL_ID" ]; then
  BODY="${NOTES:-构建产物 $TAG}"
  REL_ID="$("$PY" - "$TOKEN" "$REPO" "$TAG" "$BODY" <<'PY'
import json,sys,urllib.request
tok,repo,tag,body=sys.argv[1:5]
data=json.dumps({"tag_name":tag,"name":"Concat "+tag.lstrip("v"),"body":body}).encode()
req=urllib.request.Request(f"https://api.github.com/repos/{repo}/releases",data=data,method="POST",
    headers={"Authorization":"Bearer "+tok,"Accept":"application/vnd.github+json","Content-Type":"application/json"})
print(json.load(urllib.request.urlopen(req,timeout=60))["id"])
PY
)"
  echo "已建发布 $TAG（id $REL_ID）"
else
  echo "复用发布 $TAG（id $REL_ID）"
fi

# 2. 同名附件先删掉，避免重传冲突
OLD_ID="$(api "https://api.github.com/repos/$REPO/releases/$REL_ID/assets" | "$PY" -c 'import sys,json
name=sys.argv[1]
for a in json.load(sys.stdin):
    if a.get("name")==name: print(a["id"]); break
' "$ASSET")"
if [ -n "$OLD_ID" ]; then
  api -X DELETE "https://api.github.com/repos/$REPO/releases/assets/$OLD_ID" >/dev/null
  echo "已删旧附件 $ASSET"
fi

# 3. 上传
echo "上传 $NAME（$((SIZE/1024/1024)) MB）→ $ASSET"
HTTP="$(curl -sS -m 3600 -X POST \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/vnd.android.package-archive" \
  --data-binary @"$APK" \
  "https://uploads.github.com/repos/$REPO/releases/$REL_ID/assets?name=$ASSET" \
  -o "$RESP" -w '%{http_code}')"

if [ "$HTTP" != "201" ]; then
  echo "上传失败：HTTP $HTTP" >&2
  cat "$RESP" >&2 || true
  exit 1
fi

URL="$("$PY" -c 'import json,sys;print(json.load(open(sys.argv[1]))["browser_download_url"])' "$RESP")"
STATE="$("$PY" -c 'import json,sys;print(json.load(open(sys.argv[1]))["state"])' "$RESP")"
rm -f -- "$RESP"
echo "完成：$URL（$STATE）"

# 4. 默认删本地副本，只留链接
if [ "$KEEP" = "0" ]; then
  rm -f -- "$APK"
  echo "已删除本地副本：$APK"
fi
