#!/bin/sh
# Topology drill on throwaway local containers. Never publishes a port, reuses
# data, or connects to configured MongoDB or Redis instances. No production secrets.
set -eu
net="aphrodite_data_$(openssl rand -hex 8)"
containers=""
docker network create --internal "$net" >/dev/null
cleanup() {
    for id in $containers; do docker rm -fv "$id" >/dev/null 2>&1 || :; done
    docker network rm "$net" >/dev/null 2>&1 || :
}
trap cleanup EXIT
for n in 1 2 3; do
    id=$(docker run -d --network "$net" --network-alias "mongo$n" --hostname "mongo$n" \
        mongo:7.0.16 mongod --replSet trial --bind_ip_all --wiredTigerCacheSizeGB 0.25)
    containers="$containers $id"
    case "$n" in
      1) first="$id" ;;
      2) second="$id" ;;
    esac
done
mongo() {
    docker exec "$first" mongosh --quiet --norc 'mongodb://127.0.0.1:27017/?directConnection=true&serverSelectionTimeoutMS=2000' --eval "$1"
}
for instance in $containers; do
    for i in $(seq 1 40); do
        if docker exec "$instance" mongosh --quiet --norc \
            'mongodb://127.0.0.1:27017/?directConnection=true&serverSelectionTimeoutMS=1000' \
            --eval 'db.adminCommand({ping:1}).ok' >/dev/null 2>&1; then break; fi
        sleep 1
    done
done
mongo 'rs.initiate({_id:"trial",members:[{_id:0,host:"mongo1:27017",priority:2},
  {_id:1,host:"mongo2:27017"},{_id:2,host:"mongo3:27017"}]})' >/dev/null
for i in $(seq 1 40); do
    if mongo 'const s=rs.status(); if(s.members[0].state!==1 ||
       s.members.filter(m=>m.state===2).length!==2) quit(1)' >/dev/null 2>&1; then break; fi
    sleep 1
done
uri='mongodb://mongo1:27017,mongo2:27017,mongo3:27017/trial?replicaSet=trial&w=majority&retryWrites=true'
docker exec "$second" mongosh "$uri" --quiet --norc --eval '
    if(db.hello().primary!=="mongo1:27017") quit(1);
    db.checks.insertOne({_id:1, value:"before"});' >/dev/null
docker stop -t 10 "$first" >/dev/null
docker exec "$second" mongosh "$uri" --quiet --norc --eval '
    if(db.hello().primary==="mongo1:27017" || db.checks.findOne({_id:1}).value!=="before") quit(1);
    db.checks.insertOne({_id:2, value:"after"});
    if(db.checks.countDocuments({})!==2) quit(1);' >/dev/null
echo 'HA_MONGO_OK elected successor and read and wrote majority data'

# Three sentinels, each sharing a failure domain with exactly one data member.
for n in 1 2 3; do
    id=$(docker run -d --network "$net" --network-alias "redis$n" redis:7.4.2-alpine \
        redis-server --save "" --appendonly no)
    containers="$containers $id"
    case "$n" in
      1) primary="$id" ;;
      2) replica="$id" ;;
    esac
    for i in $(seq 1 20); do
        if docker exec "$id" redis-cli PING 2>/dev/null | grep -q '^PONG'; then break; fi
        sleep 1
    done
    if [ "$n" = 1 ]; then
        address=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$primary")
        test -n "$address"
    else
        docker exec "$id" redis-cli REPLICAOF "$address" 6379 | grep -q '^OK'
    fi
    docker exec -i "$id" sh -ec 'cat > /tmp/ci.conf' <<EOF
port 26379
sentinel monitor aphrodite $address 6379 2
sentinel down-after-milliseconds aphrodite 2500
sentinel failover-timeout aphrodite 15000
EOF
    docker exec -d "$id" redis-server /tmp/ci.conf --sentinel
done
for i in $(seq 1 45); do
    members=$(docker exec "$replica" redis-cli -p 26379 --raw SENTINEL SENTINELS aphrodite 2>/dev/null | grep -c '^name$' || :)
    if [ "$members" = 2 ] && docker exec "$primary" redis-cli INFO replication | grep -q 'connected_slaves:2'; then break; fi
    sleep 1
done
test "$members" = 2
docker exec -i "$primary" redis-cli --raw <<EOF | grep -q '^2$'
SET marker before
WAIT 2 15000
EOF
docker stop -t 10 "$primary" >/dev/null
for i in $(seq 1 45); do
    promoted=$(docker exec "$replica" redis-cli -p 26379 --raw SENTINEL get-master-addr-by-name aphrodite | head -n 1)
    if [ -n "$promoted" ] && [ "$promoted" != "$address" ]; then
        docker exec "$replica" redis-cli -h "$promoted" --raw GET marker | grep -q '^before$'
        docker exec "$replica" redis-cli -h "$promoted" --raw SET marker after | grep -q '^OK$'
        echo 'HA_REDIS_OK Sentinel promoted a replica which served reads and writes'
        exit 0
    fi
    sleep 1
done
echo 'Redis Sentinel promotion did not complete' >&2
exit 1
