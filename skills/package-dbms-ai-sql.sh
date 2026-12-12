#!/usr/bin/env bash
# 打包 dbms-ai-sql skill 供内部分发。用法: bash skills/package-dbms-ai-sql.sh
set -euo pipefail
cd "$(dirname "$0")"

version="$(tr -d '[:space:]' < dbms-ai-sql/VERSION)"
out="dbms-ai-sql-${version}.zip"
rm -f "$out" "${out}.sha256"
zip -r "$out" dbms-ai-sql \
  -x 'dbms-ai-sql/__pycache__/*' \
     'dbms-ai-sql/*.pyc' \
     'dbms-ai-sql/.DS_Store'
sha256sum "$out" > "${out}.sha256"

echo "已生成: $(pwd)/$out"
echo "已生成: $(pwd)/${out}.sha256"