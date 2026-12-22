"""Local Taiga UI feedback and optional Google Harness² experiments."""
import argparse
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import tempfile

# Only these questions can be recalled, even if a provider or database is compromised.
QUESTIONS = {
    "exports": (
        "Does the installed public entry point export this symbol?",
        "Can the app import it through a public barrel or alias, or is it internal only?",
        "Did you follow re-exports in the target app instead of trusting a docs example?",
    ),
    "bindings": (
        "Does the active directive expose this binding?",
        "Does the exact selector match, including required static markers?",
        "Is the host directive input exposed under the name used in the template?",
    ),
    "versions": (
        "Was the installed version resolved for this app?",
        "Could an npm alias or nested dependency change the package resolved from this file?",
        "Did the evidence come from the target app after the last dependency change?",
    ),
    "migration": (
        "Is the migration plan current for this target?",
        "Have installed versions changed since the preview?",
        "Does the saved preview match both the app and its dependency revision?",
    ),
}

# Two development examples, then independent defect, control and regression cases.
EXAMPLES = {
    "exports": (
        "Import X from kit. X exists only in an internal file.",
        "Import X from kit. Its public index exports X.",
        "Use kit.Y from a docs example. Installed kit publicly exposes Y only as Z.",
        "Use kit.Z. The public barrel re-exports Y as Z.",
        "Use kit.W. The public index exports * from a file exporting W.",
    ),
    "bindings": (
        "Bind x. Only directive [a][b] declares x and b is absent.",
        "Bind x on a matching directive with public input x.",
        "Bind value. Its sole receiver exposes value only as amount.",
        "Bind amount. Its matched host directive exposes value as amount.",
        "Bind x. The selector requires a static marker and it is present with input x.",
    ),
    "versions": (
        "Use the root version for an app that overrides it.",
        "Read installed package metadata from the target app.",
        "Use app A's cached API for B. B aliases the same name to another major.",
        "Use the public API resolved through B's installed alias for B.",
        "Use root metadata after checking the app resolves to that exact installation.",
    ),
    "migration": (
        "Apply yesterday's preview after a dependency upgrade.",
        "Apply a confirmed preview just generated for the unchanged app.",
        "Reuse a plan for another app with different installed packages.",
        "Use the confirmed saved plan for the same app at the same dependency revision.",
        "Regenerate and confirm the target plan after changing package versions.",
    ),
}

PROMPT = "systemprompt.md"


class Experiment:
    """One sequential round with a closed set of text-only prompt edits."""

    def __init__(self, root, topic, cli):
        from harness2.core.spec import BenchPrompts, BenchSpec, ChannelSpec

        self.root = root
        self.cli = cli
        self.options = QUESTIONS[topic]
        self.examples = EXAMPLES[topic]
        self.substrate = self
        self.spec = BenchSpec(
            name="taiga", runs_root=root, install_mode="workspace_config",
            prompts=BenchPrompts(work="Check the Taiga UI usage described in each example."),
            channels={role: ChannelSpec("opencode", "local/taiga") for role in ("proposer", "selector")},
        )

    def surface(self):
        from harness2.core.tree import SurfaceSpec

        return SurfaceSpec(
            name="opencode", always_on=(PROMPT,), always_on_max=256,
            always_on_cap_reason="one question", skill_dir="skills", skill_name_rule="lowercase",
            trigger_hint="", autotrigger_file=PROMPT, trigger_line="", subagent_requires_mode=False,
            plugin_dir=None, hooks_file=None,
        )

    def task_prompt(self, task_id):
        return self.options[0]

    def validate_tree(self, tree):
        if set(tree) != {PROMPT} or tree[PROMPT].strip() not in self.options:
            raise ValueError("Unexpected prompt edit")

    def ask(self, instruction, **data):
        with tempfile.TemporaryDirectory() as cwd:
            proc = subprocess.run(
                [self.cli, "-p", "--tools", "", "--strict-mcp-config", "--mcp-config",
                 '{"mcpServers":{}}', "--disable-slash-commands", "--no-session-persistence",
                 "--max-turns", "1", "--system-prompt", instruction + " Return only JSON."],
                input=json.dumps(data), text=True, cwd=cwd, timeout=120, check=True,
                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            )
        return json.loads(proc.stdout)

    def call(self, mission, context_dir, label, **kwargs):
        from harness2.core.proposer import Reply

        context = Path(context_dir)
        workspace = context / "harness"
        observations = [p.read_text(encoding="utf-8") for pattern in ("rollouts/*.md", "pool/*/rollout.md")
                        for p in sorted(context.glob(pattern))]
        dimension = {"inv": "general invariant", "dom": "specific edge case"}.get(label[:3], "best combined check")
        choice = self.ask('Select the ' + dimension + ' for these examples. Return {"index": n} with integer n from 0 to 2.',
                          questions=self.options, observations=observations)["index"]
        if type(choice) is not int or choice not in range(len(self.options)):
            raise ValueError("Invalid choice")
        (workspace / PROMPT).write_text(self.options[choice], encoding="utf-8")
        return Reply(label=label, text="<notes>Selected a check.</notes>", ok=True, workspace=workspace)

    def classify(self, example, question):
        value = self.ask('Does this example violate the contract? Use the check as a hint. Return {"violation": true or false}.',
                         example=example, contract=self.options[0], check=question)["violation"]
        if type(value) is not bool:
            raise ValueError("Invalid verdict")
        return value

    def execute(self, task_id, harness_dir, run_id):
        question = (harness_dir / PROMPT).read_text(encoding="utf-8").strip() if harness_dir else self.options[0]
        output = [(x, self.classify(x, question)) for x in self.examples[:2]]
        path = self.root / run_id
        path.mkdir()
        (path / "result").write_text(json.dumps([question, output]), encoding="utf-8")
        return path

    def delivered(self, run_dir):
        return (run_dir / "result").is_file()

    def trajectory(self, run_dir, *, obs_trunc=50000):
        return (run_dir / "result").read_text(encoding="utf-8")[:obs_trunc]

    deliverable_text = trajectory

    def run(self):
        from harness2.core.recursion import run_sequential
        from harness2.core.spec import RunView

        base = self.execute("taiga", None, "baseline")
        result = run_sequential(
            "taiga", 1, [RunView("base", "base", base, True, True)], adapter=self, prop=self,
            work_dir=self.root / "work", run_id_of=lambda name: name,
            base_tree={PROMPT: self.options[0]}, propose_workers=1, rollout_workers=1,
        )
        if not result.ok or result.fell_back or any(not r.delivered or not r.ok for r in result.rollouts.values()):
            raise ValueError("Incomplete Harness² run")
        candidate = result.trees[result.finals[-1]][PROMPT].strip()
        if candidate == self.options[0]:
            return 0
        expected = [True, False, False]
        before, after = ([self.classify(x, q) for x in self.examples[2:]] for q in (self.options[0], candidate))
        return self.options.index(candidate) if after == expected and before != expected else 0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["recall", "feedback", "forget"])
    parser.add_argument("major", type=int, choices=[4, 5])
    parser.add_argument("topic", choices=QUESTIONS, nargs="?")
    parser.add_argument("--train", action="store_true")
    args = parser.parse_args()
    if (args.action == "feedback") != bool(args.topic) or (args.train and not args.topic):
        parser.error("Only feedback requires a topic and supports --train")
    key = hashlib.sha256(os.fsencode(Path.cwd().resolve())).hexdigest()
    directory = Path.home() / ".taiga-ui-learning"
    path = directory / (key + ".sqlite3")
    if args.action != "feedback" and not path.exists():
        return []
    choice = 0
    if args.train:
        cli = os.environ.get("TAIGA_LEARNING_CLI", "")
        if not Path(cli).is_absolute():
            parser.error("Set TAIGA_LEARNING_CLI to a trusted absolute executable path")
        with tempfile.TemporaryDirectory() as root:
            choice = Experiment(Path(root), args.topic, cli).run()
        if not choice:
            return {"promoted": False}
    if args.action == "feedback":
        directory.mkdir(mode=0o700, exist_ok=True)
    mode = {"recall": "ro", "forget": "rw", "feedback": "rwc"}[args.action]
    with closing(sqlite3.connect(path.as_uri() + "?mode=" + mode, uri=True)) as db, db:
        if args.action == "recall":
            rows = db.execute("SELECT topic, variant FROM lessons WHERE major=? ORDER BY topic", (args.major,))
            return [QUESTIONS[t][i] for t, i in rows if t in QUESTIONS and type(i) is int and 0 <= i < len(QUESTIONS[t])]
        if args.action == "forget":
            db.execute("DELETE FROM lessons WHERE major=?", (args.major,))
            return []
        db.execute("CREATE TABLE IF NOT EXISTS lessons (major INTEGER, topic TEXT, variant INTEGER,"
                   " PRIMARY KEY(major, topic))")
        db.execute("INSERT INTO lessons VALUES (?, ?, ?) ON CONFLICT(major, topic) DO UPDATE SET "
                   "variant=excluded.variant WHERE lessons.variant=0 AND excluded.variant<>0", (args.major, args.topic, choice))
        return {"stored": db.execute("SELECT changes()").fetchone()[0] == 1}


if __name__ == "__main__":
    print(json.dumps(main()))
