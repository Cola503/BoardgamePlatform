#!/usr/bin/env bash
# Run on the selected Ubuntu/Docker instance after confirming public access and CA terms.
set -Eeuo pipefail
trap 'echo "Deployment failed at line $LINENO" >&2' ERR
cd "$(dirname "$0")"
ip=${1:?Supply the approved public IPv4 address}
[[ "$ip" =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ && "$EUID" -eq 0 ]]
[[ "${2:-}" == --accept-letsencrypt-terms ]]
sha256sum -c files.sha256
base=/opt/boardgame
acme=/var/lib/boardgame-acme
edge=/etc/boardgame-edge
jarhash=$(sha256sum boardgame-platform.jar | cut -c1-16)
release=$base/app/$jarhash
label=io.boardgame.release
for name in boardgame-app boardgame-edge; do
    if docker inspect "$name" >/dev/null 2>&1; then
        [[ "$(docker inspect -f '{{index .Config.Labels "io.boardgame.release"}}' "$name")" == "$jarhash" ]] ||
            { echo "Existing $name is a different deployment. Left unchanged."; exit 1; }
    fi
done
if ! docker inspect boardgame-app >/dev/null 2>&1; then
    [[ -z "$(ss -Hltn 'sport = :18080')" ]] || { echo 'Application port in use'; exit 1; }
fi
if ! docker inspect boardgame-edge >/dev/null 2>&1; then
    [[ -z "$(ss -Hltn '( sport = :80 or sport = :443 )')" ]] || { echo 'Existing web listener left unchanged'; exit 1; }
fi

fetch_image() {
    docker image inspect "$1" >/dev/null 2>&1 && return 0
    echo "Fetching $1"
    docker pull -q "$1"
}
fetch_image eclipse-temurin:21-jre-jammy
fetch_image nginx:stable-alpine
fetch_image certbot/certbot:latest
install -d -m 755 "$release" "$edge" "$edge/tls" "$acme/www"
install -d -m 700 "$acme/certs"
if [[ ! -e "$base/data" ]]; then install -d -m 700 -o ubuntu -g ubuntu "$base/data"; fi
install -m 644 boardgame-platform.jar "$release/app.jar"
if ! docker inspect boardgame-app >/dev/null 2>&1; then
    docker run -d --name boardgame-app --label "$label=$jarhash" --restart unless-stopped \
        --user "$(id -u ubuntu):$(id -g ubuntu)" --network host --read-only --cap-drop ALL \
        --security-opt no-new-privileges --memory=1100m --tmpfs /tmp:rw,exec,nosuid,nodev,size=128m \
        --log-opt max-size=10m --log-opt max-file=3 \
        -v "$release/app.jar:/app.jar:ro" -v "$base/data:/data" \
        -e "PUBLIC_ORIGIN=https://$ip" -e SPRING_PROFILES_ACTIVE=cloud \
        eclipse-temurin:21-jre-jammy java -Xms64m -Xmx512m -jar /app.jar
else
    docker start boardgame-app
fi
for n in {1..40}; do
    if curl -fsS --max-time 2 http://127.0.0.1:18080/health 2>/dev/null | grep -q boardgame-platform-java; then break; fi
    sleep 1
done
curl -fsS --max-time 3 http://127.0.0.1:18080/health | grep boardgame-platform-java
echo 'Java OK'
sed "s/__ADDRESS__/$ip/g" http.conf > "$edge/nginx.conf"
if ! docker inspect boardgame-edge >/dev/null 2>&1; then
    docker run -d --name boardgame-edge --label "$label=$jarhash" --restart unless-stopped --network host \
        --log-opt max-size=10m --log-opt max-file=3 \
        -v "$edge:/etc/game:ro" -v "$acme/certs:/etc/letsencrypt:ro" -v "$acme/www:/var/www/acme:ro" \
        nginx:stable-alpine nginx -c /etc/game/nginx.conf -g 'daemon off;'
else
    docker start boardgame-edge
fi
sleep 2
docker exec boardgame-edge nginx -t -c /etc/game/nginx.conf
if ! test -s "$acme/certs/live/boardgame-ip/fullchain.pem"; then
    docker run --rm --network host -v "$acme/certs:/etc/letsencrypt" -v "$acme/www:/var/www/acme" \
        certbot/certbot:latest certonly --non-interactive --agree-tos --register-unsafely-without-email \
        --preferred-profile shortlived --webroot -w /var/www/acme --ip-address "$ip" --cert-name boardgame-ip
fi
sed "s/__ADDRESS__/$ip/g" https.conf > "$edge/tls/site.conf"
docker exec boardgame-edge nginx -t -c /etc/game/nginx.conf
docker kill --signal=HUP boardgame-edge
install -m 644 boardgame-renew.service boardgame-renew.timer /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now boardgame-renew.timer
sleep 2
curl -fsS --connect-to "$ip:443:127.0.0.1:443" --max-time 5 "https://$ip/health" | grep boardgame-platform-java
curl -fsS --connect-to "$ip:443:127.0.0.1:443" --max-time 5 "https://$ip/api/session" | grep '"public":true'
systemctl is-active boardgame-renew.timer
echo "Live: https://$ip/ release=$jarhash"
