#!/usr/bin/env bash
# Dedicated, fresh Ubuntu 24.04 amd64 ECS. Does not change sshd, the firewall or the administrator account.
set -euo pipefail
[[ $EUID == 0 ]] || { echo "Use sudo"; exit 1; }
. /etc/os-release
[[ $ID == ubuntu && $VERSION_ID == 24.04 && $(dpkg --print-architecture) == amd64 ]]
cd "$(dirname "$0")"
export DEBIAN_FRONTEND=noninteractive
if [[ ! -f /etc/campus/managed ]]; then
  [[ ! -e /srv/campus && ! -d /etc/postgresql && ! -e /etc/campus && ! -e /etc/nginx && ! -e /etc/wireguard/campus.conf ]] ||
    { echo 'Existing installation detected. Inspect before setup.' >&2; exit 1; }
  for user in campus-deploy campus-m1 campus-m2 campus-m3; do
    if id "$user" &>/dev/null; then echo "User $user already exists"; exit 1; fi
  done
  install -d -m 0755 /etc/campus
  touch /etc/campus/managed
fi

apt-get -o Acquire::Retries=2 update
# Prevent the stock nginx site from binding public port 80, even during package installation.
if [[ ! -d /etc/nginx ]]; then
  install -d -m 0755 /etc/nginx/sites-enabled
  install -m 0644 nginx.conf /etc/nginx/sites-enabled/campus
  ln -s /dev/null /etc/nginx/sites-enabled/default
fi
apt-get install -y --no-install-recommends ca-certificates curl gnupg python3 python3-bcrypt openjdk-21-jre-headless nginx wireguard-tools sudo
if [[ ! -x /usr/lib/postgresql/18/bin/postgres ]]; then
  key=/usr/share/keyrings/campus-pgdg.asc
  curl --fail --silent --show-error --retry 2 --max-time 60 https://www.postgresql.org/media/keys/ACCC4CF8.asc -o "$key"
  [[ $(gpg --show-keys --with-colons "$key" | awk -F: '$1=="fpr"{print $10;exit}') == B97B0AFCAA1A47F044F244A07FCC7D46ACCC4CF8 ]]
  echo "deb [arch=amd64 signed-by=$key] https://apt.postgresql.org/pub/repos/apt noble-pgdg main" >/etc/apt/sources.list.d/campus-pgdg.list
  apt-get -o Acquire::Retries=2 update
  apt-get install -y --no-install-recommends postgresql-18 postgresql-client-18
fi
if [[ ! -f /etc/postgresql/18/main/postgresql.conf ]]; then pg_createcluster 18 main; fi
systemctl enable --now postgresql@18-main.service
[[ $(runuser -u postgres -- psql -XAtc "select current_setting('server_version_num')::int / 10000") == 18 ]]
for name in m1 m2 m3; do
  id "campus-$name" &>/dev/null || useradd -r -U -M -s /usr/sbin/nologin "campus-$name"
done
id campus-deploy &>/dev/null || useradd -m -U -s /bin/bash campus-deploy
install -d -m 0755 -o campus-deploy -g campus-deploy /srv/campus /srv/campus/releases
install -d -m 0700 -o campus-deploy -g campus-deploy /srv/campus/backups
install -d -m 0755 /opt/campus
install -m 0644 receive.py smoke.py /opt/campus/
python3 -B configure.py
install -m 0644 campus@.service /etc/systemd/system/
systemctl daemon-reload
systemctl enable campus@m2.service campus@m1.service campus@m3.service
for action in start stop; do
  echo "campus-deploy ALL=(root) NOPASSWD: /usr/bin/systemctl $action campus@m2.service campus@m1.service campus@m3.service"
done > /etc/campus/sudoers
visudo -cf /etc/campus/sudoers
install -m 0440 /etc/campus/sudoers /etc/sudoers.d/campus-deploy
if [[ -L /etc/nginx/sites-enabled/default && $(readlink -f /etc/nginx/sites-enabled/default) =~ ^(/etc/nginx/sites-available/default|/dev/null)$ ]]; then
  unlink /etc/nginx/sites-enabled/default
fi
install -m 0644 nginx.conf /etc/nginx/sites-enabled/campus
nginx -t
systemctl enable --now nginx
systemctl reload nginx
echo "Runtime ready. Web is bound to loopback only."
