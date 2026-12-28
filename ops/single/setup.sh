#!/bin/sh
# Generate a persistent keyring once. Never execute site.env as a shell program.
set -eu
umask 077
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
home=${VPS_HOME:-/etc/aphrodite}
fail() { printf '%s\n' "$1" >&2; exit 1; }
case "$home" in /*) ;; *) fail "Use an absolute VPS_HOME" ;; esac
[ -d "$home" ] && [ "$(stat -c %a "$home")" = 700 ] || fail "Create the private VPS_HOME directory with mode 0700"
[ -f "$home/site.env" ] && [ "$(stat -c %a "$home/site.env")" = 600 ] || fail "Missing site.env with mode 0600"
site=$(sed -n 's/^SITE_NAME=//p' "$home/site.env")
ip=$(sed -n 's/^TURN_IPV4=//p' "$home/site.env")
printf '%s\n' "$site" | grep -Eq '^([a-z0-9][a-z0-9-]*\.)+[a-z]{2,63}$' || fail "Expected a lower-case DNS name"
printf '%s\n' "$ip" | awk -F. 'NF!=4 {exit 1} {for(i=1;i<=4;i++) if($i !~ /^[0-9]+$/ || $i>255) exit 1}' || fail "Expected a relay IPv4 address"
for name in fullchain.pem privkey.pem; do
    [ -s "$home/tls/$name" ] && [ ! -L "$home/tls/$name" ] || fail "Copy the certificate and key into VPS_HOME/tls/"
done
openssl x509 -in "$home/tls/fullchain.pem" -checkend 0 -noout >/dev/null || fail "Certificate expired"
openssl x509 -in "$home/tls/fullchain.pem" -checkhost "$site" -noout | grep -q 'does match certificate' || fail "Certificate name mismatch"
if [ ! -e "$home/keys" ]; then
    work=$(mktemp -d "$home/.keys.XXXXXXXX")
    trap 'rm -rf -- "$work"' EXIT
    root=$(openssl rand -hex 32)
    user=$(openssl rand -hex 32)
    turn=$(openssl rand -hex 32)
    if [ -e "$home/import-keys" ]; then
        # A restore or migration must retain the original app keys. All other secrets are fresh.
        key=$(cat "$home/import-keys/key")
        totp=$(cat "$home/import-keys/totp")
        for value in "$key" "$totp"; do
            case "$value" in *[!A-Za-z0-9_+=./-]*) fail "Invalid import key encoding" ;; esac
            [ "${#value}" -ge 32 ] || fail "An imported key is too short"
        done
    else
        key=$(openssl rand -hex 16)
        totp=$(openssl rand -hex 32)
    fi
    printf '%s' "$key" > "$work/key"
    printf '%s' "$totp" > "$work/totp"
    printf '{"uri":"mongodb://aphrodite:%s@mongo:27017/?authSource=aphrodite"}\n' "$user" > "$work/mongo.json"
    cat "$here/turn.conf" > "$work/turn.conf"
    printf 'static-auth-secret=%s\n' "$turn" >> "$work/turn.conf"
    # Inside a 0700 parent. Bind only this file into the unprivileged TURN container.
    chmod 0444 "$work/turn.conf"
    cat > "$work/runtime.env" <<EOF
DB_ADMIN_PASSWORD=$root
APP_DB_PASSWORD=$user
VPS_TURN=$turn
VPS_JWT=$key
VPS_TOTP=$totp
EOF
    mv -T "$work" "$home/keys"
fi
for name in key totp turn.conf mongo.json runtime.env; do
    [ -s "$home/keys/$name" ] || fail "Keyring incomplete. Recover it from a protected copy."
done
