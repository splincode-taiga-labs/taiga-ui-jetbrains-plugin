"""Retry only allowlisted local Gradle verification after a transient Maven download failure."""
import re
import subprocess
import sys
import time
from collections import deque

DELAYS = (20, 60)
MAVEN = re.compile(
    r"Could not (?:GET|HEAD) 'https://(?:repo\.maven\.apache\.org|repo1\.maven\.org)/maven2/[^'\s]+'\. "
    r"Received status code (?:429|500|502|503|504) from server(?:[:.]|$)"
)
PERMANENT = re.compile(
    r"There were failing tests|Compilation failed|compilation error|lint errors|"
    r"Received status code (?!429\b|500\b|502\b|503\b|504\b)\d+",
    re.IGNORECASE,
)
TASKS = ['check', 'buildPlugin', 'verifyPluginStructure', 'verifyPluginProjectConfiguration', 'verifyPlugin']


def execute(command):
    tail = deque(maxlen=4000)
    with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                          errors='replace') as process:
        for line in process.stdout:
            print(line, end='', flush=True)
            tail.append(line)
        status = process.wait()
    return status, ''.join(tail)


def run(command, execute=execute, sleep=time.sleep):
    for attempt in range(len(DELAYS) + 1):
        status, output = execute(command)
        if (status <= 0 or attempt == len(DELAYS) or 'BUILD FAILED' not in output
                or not MAVEN.search(output) or PERMANENT.search(output)):
            return 128 - status if status < 0 else status
        delay = DELAYS[attempt]
        print(f'Retrying verification after a temporary Maven Central HTTP error ({delay}s).', flush=True)
        sleep(delay)
    raise AssertionError('retry loop exhausted')


def main(command, runner=run):
    # Fixed local-only performance commands; never allow arbitrary Gradle tasks.
    if command == ['--performance-benchmark']:
        return runner(['./gradlew', 'test', '-PvalidationBenchmark', '-Djava.net.useSystemProxies=false',
                       '--tests', '*testBenchmarkSelectHighlighting', '--tests', '*testBenchmarkDoctorApp',
                       '--tests', '*testBenchmarkThousandComponents', '--stacktrace'])
    if command == ['--performance-retention']:
        return runner(['./gradlew', 'test', '--tests', '*testLeak*', '--rerun',
                       '-Djava.net.useSystemProxies=false'])
    allowed = re.compile(r'(?:-PpluginVersion=\d+\.\d+\.\d+|-PmarketplaceChannel=(?:default|beta)|'
                         r'-Djava\.net\.useSystemProxies=false|--stacktrace)')
    prefix = ['./gradlew', *TASKS]
    if command[:len(prefix)] != prefix or any(not allowed.fullmatch(arg) for arg in command[len(prefix):]):
        sys.exit('Expected the local release verification command')
    return runner(command)


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
