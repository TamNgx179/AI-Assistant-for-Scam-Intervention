#!/bin/sh
# Starts RabbitMQ normally, then imports definitions.json once the node is up.
#
# Why not boot-time import (definitions.local.path in rabbitmq.conf)? When boot-time
# import is configured RabbitMQ skips seeding the default user, so the user from
# RABBITMQ_DEFAULT_USER/PASS never exists. Importing after startup keeps that user
# and is idempotent on every restart.
set -e

(
  until rabbitmqctl -q await_startup >/dev/null 2>&1; do sleep 2; done
  rabbitmqctl -q import_definitions /etc/rabbitmq/definitions.json \
    && echo "scam-intervention: definitions imported" \
    || echo "scam-intervention: definitions import FAILED" >&2
) &

exec docker-entrypoint.sh rabbitmq-server
