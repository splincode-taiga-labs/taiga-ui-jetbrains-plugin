#!/usr/bin/env bash
set -euo pipefail
sandbox=$(mktemp -d)
trap 'rm -rf "$sandbox"' EXIT
mkdir -p "$sandbox"/{app,plugins,config,system}
if (( $# == 0 )); then
    set -- build/distributions/*-signed.zip
fi
if [[ $# != 1 || ! -f "$1" ]]; then
    echo "Expected exactly one plugin ZIP, got: $*" >&2
    exit 1
fi
unzip -q "$1" -d "$sandbox/plugins"
printf '%s\n' '// TODO: (Taiga UI migration) Check this fixture.' > "$sandbox/app/example.ts"
cat > "$sandbox/profile.xml" <<'XML'
<profile version="1.0">
  <option name="myName" value="Release smoke"/>
  <inspection_tool class="TaigaV5MigrationTodo" enabled="true" level="WARNING" enabled_by_default="true"/>
</profile>
XML
# Pass isolated paths directly to the inspection JVM, including on IDEs
# whose shell launcher does not read WEBSTORM_PROPERTIES.
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Didea.config.path=$sandbox/config -Didea.system.path=$sandbox/system -Didea.plugins.path=$sandbox/plugins -Didea.log.path=$sandbox/log"

if [[ -n "${WEBSTORM_VERSION:-}" ]]; then
    # A missing verifier target must not silently fall back to another cached IDE.
    launcher=".intellijPlatform/ides/WS-$WEBSTORM_VERSION/bin/inspect.sh"
    if [[ ! -f "$launcher" ]]; then
        echo "Missing WebStorm launcher: $launcher" >&2
        exit 1
    fi
else
    # Prefer the newest WebStorm downloaded by Plugin Verifier over Gradle caches.
    shopt -s nullglob
    launchers=(.intellijPlatform/ides/WS-*/bin/inspect.sh .intellijPlatform/ides/[Ww]eb[Ss]torm*/bin/inspect.sh)
    cache="${GRADLE_USER_HOME:-$HOME/.gradle}/caches"
    if (( ! ${#launchers[@]} )) && [[ -d "$cache" ]]; then
        mapfile -d '' -t launchers < <(find "$cache" -type f \( -ipath '*/webstorm*/bin/inspect.sh' -o -path '*/WS-*/bin/inspect.sh' \) -print0)
    fi
    if (( ! ${#launchers[@]} )); then
        echo "WebStorm bin/inspect.sh not found in .intellijPlatform/ides or $cache" >&2
        exit 1
    fi
    launcher=$(printf '%s\n' "${launchers[@]}" | sort -V | tail -n 1)
fi
echo "Running WebStorm inspection with $launcher"
timeout 300 bash "$launcher" "$sandbox/app" "$sandbox/profile.xml" "$sandbox/out" -v2 || {
    status=$?
    echo "WebStorm inspection exited with status $status" >&2
    exit "$status"
}
report="$sandbox/out/TaigaV5MigrationTodo.xml"
if ! grep -Fq 'Review this Taiga UI migration TODO' "$report"; then
    echo "Expected TaigaV5MigrationTodo finding missing from $report" >&2
    ls -la "$sandbox/out" "$sandbox/plugins" >&2 || true
    grep -ioE '.{0,80}TaigaV5MigrationTodo.{0,100}' "$sandbox/out/.descriptions.xml" >&2 || true
    grep -Ei 'taiga|loaded custom plugins|cannot load plugin|pluginexception' "$sandbox/log/idea.log" | cut -c1-400 | tail -30 >&2 || true
    exit 1
fi
