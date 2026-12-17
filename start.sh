#!/bin/sh
set -eu
cd "$(dirname "$0")"
umask 077
case "${1:-}" in
 --show-token)
    test -s .env || { echo '请先初始化 .env' >&2; exit 1; }
    grep '^HOUSEHOLD_SETUP_TOKEN=.' .env | cut -d= -f2-
    exit ;;
 --init-only|'') ;;
 *) echo '用法 sh start.sh [--init-only | --show-token]' >&2; exit 1 ;;
esac
if [ ! -e .env ]; then
    db=$(openssl rand -hex 32)
    root=$(openssl rand -hex 32)
    setup=$(openssl rand -hex 32)
    (set -C; cat > .env <<EOF
HOUSEHOLD_BIND=127.0.0.1
HOUSEHOLD_PORT=21884
HOUSEHOLD_ONLINE_GOLD=false
HOUSEHOLD_DB_PASSWORD=$db
HOUSEHOLD_DB_ROOT_PASSWORD=$root
HOUSEHOLD_SETUP_TOKEN=$setup
EOF
    )
    echo '已生成本机 .env，请妥善保存，不要发给他人。'
fi
if [ "${1:-}" != '--init-only' ]; then
    docker compose up -d --build
    docker compose port app 8080
fi
echo '首次设置时运行 sh start.sh --show-token 查看本机口令。'
