#!/usr/bin/env bash
set -euo pipefail
sandbox=$(mktemp -d)
trap 'rm -rf "$sandbox"' EXIT
mkdir -p "$sandbox"/{app,plugins,config,system}
unzip -q build/distributions/*-signed.zip -d "$sandbox/plugins"
printf '%s\n' '// TODO: (Taiga UI migration) Check this fixture.' > "$sandbox/app/example.ts"
cat > "$sandbox/profile.xml" <<'XML'
<profile version="1.0">
  <option name="myName" value="Release smoke"/>
  <inspection_tool class="TaigaV5MigrationTodo" enabled="true" level="WARNING" enabled_by_default="true"/>
</profile>
XML
cat > "$sandbox/idea.properties" <<PROPERTIES
idea.config.path=$sandbox/config
idea.system.path=$sandbox/system
idea.plugins.path=$sandbox/plugins
idea.log.path=$sandbox/log
PROPERTIES
export WEBSTORM_PROPERTIES="$sandbox/idea.properties"
export IDEA_PROPERTIES="$WEBSTORM_PROPERTIES"
launcher=$(find .intellijPlatform/ides "$HOME/.gradle/caches" -type f -path '*/bin/inspect.sh' -print | grep -i webstorm | head -1)
timeout 300 bash "$launcher" "$sandbox/app" "$sandbox/profile.xml" "$sandbox/out" -v2
grep -Fq 'Review this Taiga UI migration TODO' "$sandbox/out/TaigaV5MigrationTodo.xml"
