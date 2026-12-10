#!/bin/sh
#
# Starts a throwaway Guacamole with this extension installed, for testing.
# Nothing here is meant for production: the passwords are fixed and the
# database is discarded by "dev/run.sh down".
#
#   dev/run.sh up      build the extension and start everything
#   dev/run.sh down    stop and remove everything
#
# Guacamole is then at http://localhost:8089/guacamole (guacadmin/guacadmin).
#
# Extra extension jars dropped into dev/extra/ are installed as well.
# Reservations for testing come from GUACCAL_TEST_RESERVATIONS, in the
# format documented on StaticReservationStore. GUACCAL_ENFORCE,
# GUACCAL_KICK, GUACCAL_WARNING_MINUTES, GUACCAL_ADMINS_EXEMPT,
# GUACCAL_MAX_HOURS and GUACCAL_MAX_DAYS_AHEAD set the matching guaccal-*
# settings.

set -e

VERSION=1.6.0
PORT="${GUACCAL_DEV_PORT:-8089}"
DEV="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(dirname "$DEV")"

down() {
    docker rm -f guaccal-dev-web guaccal-dev-guacd guaccal-dev-db guaccal-dev-target >/dev/null 2>&1 || true
    docker network rm guaccal-dev >/dev/null 2>&1 || true
}

up() {

    (cd "$ROOT" && ./mvnw -q -B package)

    # Guacamole's home directory: this extension, any extras, and the
    # database details for extensions that read guacamole.properties directly
    rm -rf "$DEV/home"
    mkdir -p "$DEV/home/extensions" "$DEV/initdb" "$DEV/extra"
    cp "$ROOT"/target/guaccal-[0-9]*.jar "$DEV/home/extensions/"
    cp "$DEV"/extra/*.jar "$DEV/home/extensions/" 2>/dev/null || true
    cat > "$DEV/home/guacamole.properties" <<EOF
postgresql-hostname: guaccal-dev-db
postgresql-database: guacamole
postgresql-username: guacamole
postgresql-password: guacamole
EOF
    if [ -n "$GUACCAL_EXTENSION_PRIORITY" ]; then
        echo "extension-priority: $GUACCAL_EXTENSION_PRIORITY" >> "$DEV/home/guacamole.properties"
    fi

    if [ ! -s "$DEV/initdb/001-schema.sql" ]; then
        docker run --rm "guacamole/guacamole:$VERSION" \
            /opt/guacamole/bin/initdb.sh --postgresql > "$DEV/initdb/001-schema.sql"
    fi

    down
    docker network create guaccal-dev >/dev/null

    docker run -d --name guaccal-dev-db --network guaccal-dev \
        -e POSTGRES_DB=guacamole -e POSTGRES_USER=guacamole -e POSTGRES_PASSWORD=guacamole \
        -v "$DEV/initdb:/docker-entrypoint-initdb.d:ro" \
        postgres:16 >/dev/null

    docker run -d --name guaccal-dev-guacd --network guaccal-dev \
        "guacamole/guacd:$VERSION" >/dev/null

    # Something real to connect to: an SSH server with a fixed test login
    docker run -d --name guaccal-dev-target --network guaccal-dev \
        -e PASSWORD_ACCESS=true -e USER_NAME=tester -e USER_PASSWORD=tester-pw \
        lscr.io/linuxserver/openssh-server:latest >/dev/null

    docker run -d --name guaccal-dev-web --network guaccal-dev \
        -p "127.0.0.1:$PORT:8080" \
        -e GUACD_HOSTNAME=guaccal-dev-guacd \
        -e POSTGRESQL_HOSTNAME=guaccal-dev-db \
        -e POSTGRESQL_DATABASE=guacamole \
        -e POSTGRESQL_USERNAME=guacamole \
        -e POSTGRESQL_PASSWORD=guacamole \
        -e GUACAMOLE_HOME=/guaccal-home \
        -e GUACCAL_TEST_RESERVATIONS="$GUACCAL_TEST_RESERVATIONS" \
        -e GUACCAL_ENFORCE="${GUACCAL_ENFORCE:-true}" \
        -e GUACCAL_ADMINS_EXEMPT="${GUACCAL_ADMINS_EXEMPT:-true}" \
        -e GUACCAL_KICK="${GUACCAL_KICK:-true}" \
        -e GUACCAL_WARNING_MINUTES="${GUACCAL_WARNING_MINUTES:-30}" \
        -e GUACCAL_MAX_HOURS="${GUACCAL_MAX_HOURS:-0}" \
        -e GUACCAL_MAX_DAYS_AHEAD="${GUACCAL_MAX_DAYS_AHEAD:-0}" \
        -v "$DEV/home:/guaccal-home:ro" \
        "guacamole/guacamole:$VERSION" >/dev/null

    echo "Guacamole is starting at http://localhost:$PORT/guacamole"

}

case "$1" in
    up)   up ;;
    down) down ;;
    *)    echo "usage: $0 up|down" >&2; exit 2 ;;
esac
