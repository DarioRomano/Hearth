#!/bin/sh
# Hearth runs as the unprivileged "hearth" user. When started as root (the
# default), first make sure it owns the data folder: a folder mounted from
# the NAS is often created by Docker as root.
set -e
if [ "$(id -u)" = "0" ]; then
  chown -R hearth:hearth /data
  exec su hearth -s /bin/sh -c 'exec hearth serve --http=0.0.0.0:8090 --dir=/data "$@"' -- "$@"
fi
exec hearth serve --http=0.0.0.0:8090 --dir=/data "$@"
