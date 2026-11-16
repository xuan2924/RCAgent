#!/bin/sh
set -eu
umask 077
# Hash the mounted secret instead of placing plaintext in process arguments or config.
[ -s /run/secrets/redis_password ]
hash="$(cat /run/secrets/redis_password | sha256sum | cut -d ' ' -f 1)"
printf 'user default on #%s ~* &* +@all\n' "$hash" > /tmp/rcagent-users.acl
exec redis-server --aclfile /tmp/rcagent-users.acl --maxmemory 64mb --maxmemory-policy noeviction --save '' --appendonly no
