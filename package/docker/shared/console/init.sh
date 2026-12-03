#!/bin/bash

# adjust os timezone
echo 'Asia/Shanghai' > /etc/timezone

DB_HOST=${DB_HOST:-}
DB_PORT=${DB_PORT:-3306}
DB_DATABASE=${DB_DATABASE:-cdmgr}
DB_USERNAME=${DB_USERNAME:-}
DB_PASSWORD=${DB_PASSWORD:-}
WAIT_DB_TIMEOUT_SECONDS=${WAIT_DB_TIMEOUT_SECONDS:-120}

sed_replacement_escape() {
  printf '%s' "$1" | sed -e 's/[\/&\\]/\\&/g'
}

can_connect_db() {
  if command -v timeout >/dev/null 2>&1; then
    timeout 1 bash -c "</dev/tcp/$1/$2" >/dev/null 2>&1
  else
    bash -c "</dev/tcp/$1/$2" >/dev/null 2>&1
  fi
}

wait_for_db() {
  local host="$1"
  local port="$2"
  local waited=0

  echo "waiting for mysql at ${host}:${port} ..."
  until can_connect_db "$host" "$port"; do
    waited=$((waited + 1))
    if [ "$waited" -ge "$WAIT_DB_TIMEOUT_SECONDS" ]; then
      echo "mysql is still unavailable after ${WAIT_DB_TIMEOUT_SECONDS}s: ${host}:${port}" >&2
      exit 1
    fi
    sleep 1
  done
  echo "mysql is ready: ${host}:${port}"
}

sync_missing_default_conf() {
  local conf_dir=/root/cgdm/console/conf
  local default_conf_dir=/root/default_conf

  mkdir -p "$conf_dir"
  echo "sync missing default conf from ${default_conf_dir}."
  while IFS= read -r -d '' src; do
    local rel="${src#$default_conf_dir/}"
    local dst="$conf_dir/$rel"
    # The version is image metadata and must follow the running image on upgrade.
    if [ "$rel" = "version" ] && [ -f "$src" ] && [ ! -L "$src" ]; then
      cp -a --remove-destination "$src" "$dst"
    elif [ -d "$src" ] && [ ! -L "$src" ]; then
      mkdir -p "$dst"
    elif [ ! -e "$dst" ] && [ ! -L "$dst" ]; then
      mkdir -p "$(dirname "$dst")"
      cp -a "$src" "$dst"
    fi
  done < <(find "$default_conf_dir" -mindepth 1 -print0)
}

sync_missing_default_conf

# first-time config generation (Flyway handles DB init on startup)
DST_CONF_FILE=/root/cgdm/console/conf/console.properties
if [ ! -f "$DST_CONF_FILE" ]; then
  echo "first startup: generating console.properties from env."
  mkdir -p /root/cgdm/console/conf
  # 这两个是启动强依赖，必须兜底：clouddm.rsocket.console.port 写成空串会让
  # ConsoleConfig.rsocketConsolePort（int）注入失败，整个 Spring 上下文起不来。
  # 默认值与 Dockerfile 里的 ENV 保持一致。DB_HOST 刻意不兜底，它本来就允许为空，
  # 为空时下面会跳过 wait_for_db。
  APP_WEB_PORT_SED=$(sed_replacement_escape "${APP_WEB_PORT:-8222}")
  APP_WEB_JWT_SED=$(sed_replacement_escape "${APP_WEB_JWT:-}")
  APP_SERVE_NAME_SED=$(sed_replacement_escape "${APP_SERVE_NAME:-127.0.0.1}")
  APP_SERVE_PORT_SED=$(sed_replacement_escape "${APP_SERVE_PORT:-8008}")
  DB_HOST_SED=$(sed_replacement_escape "${DB_HOST:-}")
  DB_PORT_SED=$(sed_replacement_escape "${DB_PORT:-}")
  DB_DATABASE_SED=$(sed_replacement_escape "${DB_DATABASE:-}")
  DB_USERNAME_SED=$(sed_replacement_escape "${DB_USERNAME:-}")
  DB_PASSWORD_SED=$(sed_replacement_escape "${DB_PASSWORD:-}")
  CONSOLE_CROSS_ORIGINS_SED=$(sed_replacement_escape "${CONSOLE_CROSS_ORIGINS:-*}")
  REPORT_ENABLED_SED=$(sed_replacement_escape "${REPORT_ENABLED:-true}")
  UPGRADE_ENABLED_SED=$(sed_replacement_escape "${UPGRADE_ENABLED:-true}")
  sed -e "s/%APP_WEB_PORT%/$APP_WEB_PORT_SED/g" \
      -e "s/%APP_WEB_JWT%/$APP_WEB_JWT_SED/g" \
      -e "s/%APP_SERVE_NAME%/$APP_SERVE_NAME_SED/g" \
      -e "s/%APP_SERVE_PORT%/$APP_SERVE_PORT_SED/g" \
      -e "s/%DB_HOST%/$DB_HOST_SED/g" \
      -e "s/%DB_PORT%/$DB_PORT_SED/g" \
      -e "s/%DB_DATABASE%/$DB_DATABASE_SED/g" \
      -e "s/%DB_USERNAME%/$DB_USERNAME_SED/g" \
      -e "s/%DB_PASSWORD%/$DB_PASSWORD_SED/g" \
      -e "s/%CONSOLE_CROSS_ORIGINS%/$CONSOLE_CROSS_ORIGINS_SED/g" \
      -e "s/%REPORT_ENABLED%/$REPORT_ENABLED_SED/g" \
      -e "s/%UPGRADE_ENABLED%/$UPGRADE_ENABLED_SED/g" \
    /docker-entrypoint-init/copy_console.properties > "$DST_CONF_FILE"
fi

if [ -n "$DB_HOST" ]; then
  wait_for_db "$DB_HOST" "$DB_PORT"
else
  echo "DB_HOST is empty, skip mysql wait and continue with initialization bootstrap."
fi

# start console (Flyway auto-migrates DB on first boot)
mkdir -p /root/cgdm/console/logs
touch /root/cgdm/console/logs/console.log

/root/cgdm/console/bin/startup.sh
tail -f /root/cgdm/console/logs/console.log
