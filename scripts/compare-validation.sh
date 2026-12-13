#!/usr/bin/env bash
set -euo pipefail

candidate=$(git rev-parse --show-toplevel)
baseline=$(cd "${1:?Pass a separate main checkout}" && git rev-parse --show-toplevel)
[[ "$baseline" != "$candidate" ]] || { echo "Use two different checkouts" >&2; exit 1; }
fixture="$candidate/test-fixtures/angular-ui-validation"
export VALIDATION_FIXTURE="$fixture"
export VALIDATION_TAIGA
VALIDATION_TAIGA=$(node -p "require('./test-fixtures/angular-ui-validation/node_modules/@taiga-ui/core/package.json').version")
(
    cd "$fixture"
    node generate-load.mjs
    node_modules/.bin/ngc -p build/load/tsconfig.json
)

run_validation() (
    cd "$1"
    test_file=src/test/kotlin/org/taigaui/designtokens/mcp/TaigaLoadBenchmarkTest.kt
    [[ ! -e "$test_file" ]] || { echo "Unexpected existing $test_file" >&2; exit 1; }
    cp "$fixture/TaigaLoadBenchmarkTest.kt" "$test_file"
    trap 'rm -f "$test_file"' EXIT
    ./gradlew test -PvalidationBenchmark -Djava.net.useSystemProxies=false \
        --tests '*testBenchmarkSelectHighlighting' --tests '*testBenchmarkDoctorApp' \
        --tests '*testBenchmarkThousandComponents' --stacktrace
    mkdir -p "$2"
    cp build/reports/validation/{doctor,editor,angular-1000}.json "$2/"
    git rev-parse HEAD > "$2/revision.txt"
)

reports="$candidate/build/comparison"
run_validation "$baseline" "$reports/main"
run_validation "$candidate" "$reports/candidate"
python3 scripts/validation_benchmark.py "$reports/candidate" --baseline "$reports/main" --load-test \
    | tee "$reports/summary.md"
