#!/usr/bin/env bash
# Run only in the isolated GitHub deployment job. Never trust a host key from the network.
set -euo pipefail
umask 077
[[ $GITHUB_SHA =~ ^[a-f0-9]{40}$ && $GITHUB_RUN_ID =~ ^[1-9][0-9]*$ ]]
[[ $ECS_IP =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]]
[[ $ECS_WG_PUBLIC_KEY =~ ^[A-Za-z0-9+/]{43}=$ && $ECS_WG_PRIVATE_KEY =~ ^[A-Za-z0-9+/]{43}=$ ]]
[[ $ECS_KNOWN_HOSTS =~ ^10\.77\.19\.1\ ssh-ed25519\ [A-Za-z0-9+/=]+$ ]]
[[ $ECS_SSH_KEY == *"BEGIN OPENSSH PRIVATE KEY"* ]]
[[ $(unzip -p campus.zip web/revision.txt) == "$GITHUB_SHA" ]]
digest=$(sha256sum campus.zip | cut -d' ' -f1)
tmp=$(mktemp -d)
cleanup() {
  sudo ip link del campus-ci 2>/dev/null || true
  rm -f -- "$tmp/wg" "$tmp/ssh" "$tmp/hosts"
  rmdir "$tmp"
}
trap cleanup EXIT
printf '%s\n' "$ECS_WG_PRIVATE_KEY" > "$tmp/wg"
printf '%s\n' "$ECS_SSH_KEY" | tr -d '\r' > "$tmp/ssh"
printf '%s\n' "$ECS_KNOWN_HOSTS" > "$tmp/hosts"
unset ECS_SSH_KEY ECS_WG_PRIVATE_KEY
sudo ip link add campus-ci type wireguard
sudo ip addr add 10.77.19.2/32 dev campus-ci
sudo wg set campus-ci private-key "$tmp/wg" peer "$ECS_WG_PUBLIC_KEY" allowed-ips 10.77.19.1/32 endpoint "$ECS_IP:51820" persistent-keepalive 25
sudo ip link set campus-ci mtu 1280 up
sudo ip route add 10.77.19.1/32 dev campus-ci
ssh -F /dev/null -T -i "$tmp/ssh" -o BatchMode=yes -o IdentitiesOnly=yes \
  -o StrictHostKeyChecking=yes -o UserKnownHostsFile="$tmp/hosts" -o GlobalKnownHostsFile=/dev/null \
  -o ConnectTimeout=20 -o ServerAliveInterval=20 -o ServerAliveCountMax=5 \
  campus-deploy@10.77.19.1 "deploy $GITHUB_SHA $digest $GITHUB_RUN_ID" < campus.zip
echo "Deployed $GITHUB_SHA / SHA256 $digest / run $GITHUB_RUN_ID" >> "$GITHUB_STEP_SUMMARY"
