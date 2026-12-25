#!/bin/sh
# Prepara e avvia un server di prova. Utente e password sono inventati e valgono solo qui dentro.
set -e
useradd -m tester 2>/dev/null || true
echo 'tester:segreta è 1' | chpasswd
mkdir -p /data /small
case "$1" in
webdav)
  mkdir -p /data/basic /data/digest /var/lock/dav
  printf 'segreta è 1' | htpasswd -ci /etc/cloud/basic tester
  printf 'tester:casadoc:%s\n' "$(printf 'tester:casadoc:segreta è 1' | md5sum | cut -d' ' -f1)" > /etc/cloud/digest
  chown -R www-data /data /small /var/lock/dav
  a2enmod -q dav dav_fs dav_lock auth_digest ssl headers rewrite
  a2dissite -q 000-default
  cp /etc/cloud/webdav.conf /etc/apache2/sites-enabled/cloud.conf
  printf 'Listen 80\nListen 443\n' > /etc/apache2/ports.conf
  exec apache2ctl -D FOREGROUND ;;
ssh)
  mkdir -p /run/sshd /home/tester/.ssh
  printf '%s\n' "$AUTHORIZED_KEYS" > /home/tester/.ssh/authorized_keys
  chmod 700 /home/tester/.ssh && chown -R tester /home/tester /small
  exec /usr/sbin/sshd -D -e -f /etc/cloud/sshd.conf ;;
samba)
  mkdir -p /data/private /data/public /data/sealed
  chown -R tester /data /small && chmod 777 /data/public
  printf 'segreta è 1\nsegreta è 1\n' | smbpasswd -s -a tester
  # agli ospiti serve un server che non pretende la firma
  [ -z "${2:-}" ] || sed -i "s/server signing = .*/server signing = $2/" /etc/cloud/smb.conf
  exec smbd --foreground --no-process-group --debug-stdout -s /etc/cloud/smb.conf ;;
esac
