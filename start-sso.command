#!/usr/bin/env bash
cd "$(dirname "$0")" || exit 1
export SSO_OPEN_BROWSER=1
exec bash ./start-sso.sh
