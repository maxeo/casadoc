#!/bin/bash
# I server veri contro cui si provano i collegamenti remoti (src/test/java/net/maxeo/casadoc/cloud): «servers.sh up» li avvia,
# «servers.sh down» li toglie con quello che contengono; coi nomi in coda solo quelli. Solo su 127.0.0.1; le credenziali sono
# inventate. Serve Docker.
set -euo pipefail
export MSYS_NO_PATHCONV=1
cd "$(dirname "$0")"
OUT=../../build/cloud-servers
S3_KEY=GK000000000000000000000001
S3_SECRET=0000000000000000000000000000000000000000000000000000000000000002
command=${1:-}
shift || true
names=${*:-s3 garage nextcloud webdav ssh samba guest}

run() { local name=$1; shift; docker run -d --name "casadoc-test-$name" --memory 512m "$@" > /dev/null; }
# aspetta che un comando riesca, al massimo 2 minuti
wait_for() { local end=$((SECONDS + 120)); until "$@" > /dev/null 2>&1; do [ $SECONDS -lt $end ] || { echo "non parte: $*" >&2; exit 1; }; sleep 0.5; done; }
port() { wait_for bash -c "exec 3<>/dev/tcp/127.0.0.1/$1"; }

start_webdav() { run webdav -p 127.0.0.1:19004:80 -p 127.0.0.1:19005:443 --tmpfs /small:size=10m casadoc-test-servers sh /etc/cloud/entry.sh webdav; port 19004; }
start_samba() { run samba -p 127.0.0.1:19007:445 --tmpfs /small:size=10m casadoc-test-servers sh /etc/cloud/entry.sh samba; port 19007; }
start_guest() { run guest -p 127.0.0.1:19008:445 casadoc-test-servers sh /etc/cloud/entry.sh samba auto; port 19008; }

start_ssh() {
  # chiavi di prova: con e senza frase, nel formato di OpenSSH e in quello vecchio
  if [ ! -f "$OUT/rsa-pem" ]; then
    ssh-keygen -q -t ed25519 -N '' -C prova -f "$OUT/ed25519"
    ssh-keygen -q -t ed25519 -N 'frase è 1' -C prova -f "$OUT/ed25519-phrase"
    ssh-keygen -q -t rsa -b 2048 -N '' -C prova -f "$OUT/rsa"
    ssh-keygen -q -t rsa -b 2048 -N 'frase è 1' -C prova -f "$OUT/rsa-phrase"
    ssh-keygen -q -t rsa -b 2048 -m PEM -N 'frase è 1' -C prova -f "$OUT/rsa-pem"
  fi
  run ssh -p 127.0.0.1:19006:22 --tmpfs /small:size=10m -e "AUTHORIZED_KEYS=$(cat "$OUT"/*.pub)" casadoc-test-servers sh /etc/cloud/entry.sh ssh
  port 19006
}

# MinIO non pubblica più le sue immagini: questa è la continuazione della comunità
start_s3() {
  run s3 -p 127.0.0.1:19001:9000 -e "MINIO_ROOT_USER=$S3_KEY" -e "MINIO_ROOT_PASSWORD=$S3_SECRET" -e MINIO_DOMAIN=s3.localhost --entrypoint sh pgsty/minio:latest \
    -c 'mkdir -p /data/casadoc && exec minio server /data'
  wait_for curl -sf http://127.0.0.1:19001/minio/health/live
}

start_garage() {
  docker create --name casadoc-test-garage --memory 512m -p 127.0.0.1:19002:3900 dxflrs/garage:v2.1.0 > /dev/null
  docker cp -q garage.toml casadoc-test-garage:/etc/garage.toml
  docker start casadoc-test-garage > /dev/null
  garage() { docker exec casadoc-test-garage /garage "$@" 2> /dev/null; }
  wait_for garage status
  garage layout assign -z here -c 10G "$(garage node id -q | cut -d@ -f1)" > /dev/null
  garage layout apply --version 1 > /dev/null
  wait_for garage key import --yes -n tester "$S3_KEY" "$S3_SECRET"
  for b in casadoc small; do
    garage bucket create $b > /dev/null
    garage bucket allow --read --write --owner $b --key tester > /dev/null
  done
  garage bucket set-quotas small --max-size 10MiB > /dev/null
}

start_nextcloud() {
  # in memoria: SQLite sul disco di Docker fa due richieste al secondo
  run nextcloud --tmpfs /var/www/html/data:uid=33,gid=33,mode=770 -p 127.0.0.1:19003:80 -e SQLITE_DATABASE=nextcloud -e NEXTCLOUD_ADMIN_USER=tester -e 'NEXTCLOUD_ADMIN_PASSWORD=segreta è 1' \
    -e 'NEXTCLOUD_TRUSTED_DOMAINS=127.0.0.1 localhost 10.0.2.2' nextcloud:stable-apache
  occ() { docker exec -u www-data -e 'OC_PASS=segreta è 1' casadoc-test-nextcloud php occ "$@"; }
  wait_for bash -c 'curl -sf http://127.0.0.1:19003/status.php | grep "\"installed\":true"'
  # senza, la prova con la password sbagliata rallenta tutte quelle dopo
  occ config:system:set auth.bruteforce.protection.enabled --value=false --type=boolean > /dev/null
  occ app:disable files_trashbin files_versions > /dev/null
  # controllare la password a ogni richiesta è la parte lenta: qui basta il minimo
  occ config:system:set hashingCost --value=4 --type=integer > /dev/null
  occ config:system:set hashingThreads --value=1 --type=integer > /dev/null
  occ user:add --password-from-env small > /dev/null
  occ user:setting small files quota '10 MB'
  # la password di un'app, come la consiglia Nextcloud: quella vera costa quasi un secondo a richiesta
  docker exec -u www-data -e 'NC_PASS=segreta è 1' casadoc-test-nextcloud php occ user:auth-tokens:add --password-from-env -n tester | tail -1 | tr -d '\r\n' > "$OUT/nextcloud-app"
}

down() { for n in $names; do docker rm -fv "casadoc-test-$n" > /dev/null 2>&1 || true; done; }

up() {
  down
  mkdir -p "$OUT"
  docker build -q -t casadoc-test-servers . > /dev/null
  local jobs=() failed=0
  for n in $names; do (start_"$n" && echo "pronto: $n") & jobs+=($!); done
  for j in "${jobs[@]}"; do wait "$j" || failed=1; done
  return $failed
}

case "$command" in
  up) up ;;
  down) down ;;
  *) echo "uso: servers.sh up|down [nomi]" >&2; exit 2 ;;
esac
