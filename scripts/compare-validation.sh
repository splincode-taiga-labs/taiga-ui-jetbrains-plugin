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
    helper=src/test/kotlin/org/taigaui/designtokens/diagnostics/ValidationBenchmark.kt
    backup=""
    cleanup() {
        rm -f "$test_file"
        if [[ -n "$backup" ]]; then
            cp "$backup" "$helper" && rm -f "$backup"
        fi
    }
    trap cleanup EXIT
    # Use identical measurement code even when main predates resource sampling.
    if ! cmp -s "$candidate/$helper" "$helper"; then
        git diff --quiet HEAD -- "$helper" || { echo "Modified benchmark helper in baseline" >&2; exit 1; }
        saved=$(mktemp)
        cp "$helper" "$saved"
        backup=$saved
        cp "$candidate/$helper" "$helper"
    fi
    cp "$fixture/TaigaLoadBenchmarkTest.kt" "$test_file"
    # Use the candidate's retry helper for both checkouts. Only Maven download
    # failures are retried; regression tests and exhausted retries still fail.
    python3 "$candidate/scripts/retry_release_build.py" --performance-benchmark
    mkdir -p "$2"
    cp build/reports/validation/{doctor,editor,angular-1000}.json "$2/"
    git rev-parse HEAD > "$2/revision.txt"
)

reports="$candidate/build/comparison"
run_validation "$baseline" "$reports/main"
run_validation "$candidate" "$reports/candidate"
python3 scripts/validation_benchmark.py "$reports/candidate" --baseline "$reports/main" --load-test \
    > "$reports/summary.md"
python3 scripts/validation_gate.py "$reports" > "$reports/gate.md"
if [[ $(cat "$reports/verdict.txt") == retry ]]; then
    run_validation "$candidate" "$reports/confirmation/candidate"
    run_validation "$baseline" "$reports/confirmation/main"
    python3 scripts/validation_benchmark.py "$reports/confirmation/candidate" \
        --baseline "$reports/confirmation/main" --load-test > "$reports/confirmation/summary.md"
    python3 scripts/validation_gate.py "$reports" --confirm > "$reports/gate.md"
fi
cat "$reports/gate.md" >> "$reports/summary.md"
cat "$reports/summary.md"
