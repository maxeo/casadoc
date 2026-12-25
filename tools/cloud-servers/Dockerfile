# Un'immagine sola coi server classici, ognuno nel suo contenitore: «webdav», «ssh» o «samba» (entry.sh)
FROM debian:trixie-slim
RUN apt-get update && apt-get install -y --no-install-recommends apache2 apache2-utils openssh-server samba ssl-cert && rm -rf /var/lib/apt/lists/*
COPY entry.sh webdav.conf smb.conf sshd.conf /etc/cloud/
CMD ["sh", "/etc/cloud/entry.sh", "webdav"]
