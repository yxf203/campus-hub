#!/usr/bin/env bash
# Optional standalone classroom page. Run only from the verified SSH session on a dedicated ECS.
set -euo pipefail
[[ $EUID == 0 && -f /etc/campus/managed && -n ${SSH_CONNECTION:-} ]]
cd "$(dirname "$0")"
public=$(curl -fsS --max-time 6 http://169.254.169.254/latest/meta-data/public-ipv4)
client=${SSH_CONNECTION%% *}
python3 - "$public" "$client" <<'PY'
from ipaddress import IPv4Address
import sys
for address in sys.argv[1:]:
    if not IPv4Address(address).is_global:
        raise ValueError("Use a verified public IPv4 address")
PY
[[ ${1:-} == "$public" && ${2:-} == "$client" ]] || { echo "Check EIP and SSH source"; exit 1; }
if [[ ! -f /etc/campus/proof-managed ]]; then
    if getent passwd campus_status >/dev/null || [[ $(runuser -u postgres -- psql -XAt -d campus -c "SELECT count(*) FROM pg_roles WHERE rolname='campus_status'") != 0 ]]; then
        echo "Unmanaged status account, stopped"
        exit 1
    fi
    if [[ -L /etc/nginx/sites-enabled/campus-proof ]]; then
        [[ $(readlink /etc/nginx/sites-enabled/campus-proof) = /etc/nginx/sites-available/campus-proof ]]
        grep -Fq 'try_files /version.json =404' /etc/nginx/sites-available/campus-proof
    else
        [[ ! -e /etc/nginx/sites-enabled/campus-proof && ! -e /etc/nginx/sites-available/campus-proof ]]
        [[ -z $(ss -lntH 'sport = :80') ]]
    fi
    touch /etc/campus/proof-managed
fi
getent passwd campus_status >/dev/null || useradd -r -U -M -s /usr/sbin/nologin campus_status
runuser -u postgres -- psql -Xq -1 -v ON_ERROR_STOP=1 -d campus <<'SQL'
SELECT 'CREATE ROLE campus_status LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD NULL'
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='campus_status') \gexec
ALTER ROLE campus_status SET default_transaction_read_only = on;
GRANT CONNECT ON DATABASE campus TO campus_status;
GRANT USAGE ON SCHEMA public TO campus_status;
GRANT SELECT (installed_rank,version,description,installed_on,success) ON public.flyway_schema_history TO campus_status;
SQL
install -d -m 0755 /var/www/campus-proof
install -m 0644 index.html proof.js proof.css /var/www/campus-proof/
install -m 0644 snapshot.py /opt/campus/snapshot.py
install -m 0644 campus-proof.service campus-proof.timer /etc/systemd/system/
systemctl daemon-reload
systemctl start campus-proof.service
python3 - <<'PY'
import json
from pathlib import Path
s=json.loads(Path('/var/lib/campus-proof/status.json').read_text())
print(s['checks'],len(s['migrations'] or []))
assert all(s['checks'].values()) and s['migrations']
PY
systemctl enable --now campus-proof.timer
site=/etc/nginx/sites-available/campus-proof
if [[ -f $site ]]; then cp -p "$site" /etc/campus/proof-previous; fi
python3 - "$public" "$client" "$site" <<'PY'
from pathlib import Path
import sys,re
public, client, path=sys.argv[1:]
data=Path("proof.conf").read_text().replace("PUBLIC_ADDRESS",public).replace("ESCAPED_ADDRESS",re.escape(public)).replace("CLIENT_ADDRESS",client)
Path(path).write_text(data)
PY
chmod 644 "$site"
if [[ ! -L /etc/nginx/sites-enabled/campus-proof ]]; then
    ln -s "$site" /etc/nginx/sites-enabled/campus-proof
fi
if ! nginx -t || ! systemctl reload nginx; then
    if [[ -f /etc/campus/proof-previous ]]; then
        cp -p /etc/campus/proof-previous "$site"
    else
        unlink /etc/nginx/sites-enabled/campus-proof
    fi
    exit 1
fi
systemctl is-active campus-proof.timer nginx
