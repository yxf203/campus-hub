#!/usr/bin/env bash
# Install two PUBLIC keys, never a runner private key. Use only on a dedicated ECS.
set -euo pipefail
[[ $EUID == 0 && $# == 2 && -f /etc/campus/managed ]]
wg_peer=$1
ssh_key=$(awk 'NR==1{print $1" "$2}' "$2")
[[ $wg_peer =~ ^[a-zA-Z0-9+/]{43}=$ && $ssh_key =~ ^ssh-ed25519\ [a-zA-Z0-9+/=]+$ ]]
ssh-keygen -lf "$2" >/dev/null
umask 077
install -d -m 0700 /etc/wireguard
if [[ ! -s /etc/campus/server.wg ]]; then wg genkey > /etc/campus/server.wg; fi
cat > /etc/wireguard/campus.conf <<EOF
[Interface]
Address = 10.77.19.1/32
ListenPort = 51820
PrivateKey = $(cat /etc/campus/server.wg)

[Peer]
PublicKey = $wg_peer
AllowedIPs = 10.77.19.2/32
EOF
# Keep the authorized command under root ownership in the deployment user's home.
chown root:root /home/campus-deploy
chmod 0755 /home/campus-deploy
install -d -m 0755 -o root -g root /home/campus-deploy/.ssh
printf 'from="10.77.19.2",restrict,command="/usr/bin/python3 -EBs /opt/campus/receive.py" %s\n' "$ssh_key" > /etc/campus/runner.pub
install -m 0644 -o root -g root /etc/campus/runner.pub /home/campus-deploy/.ssh/authorized_keys
systemctl enable wg-quick@campus
systemctl restart wg-quick@campus
printf 'ECS_WG_PUBLIC_KEY='
wg pubkey < /etc/campus/server.wg
awk '{ print "ECS_KNOWN_HOSTS=10.77.19.1 " $1 " " $2 }' /etc/ssh/ssh_host_ed25519_key.pub
