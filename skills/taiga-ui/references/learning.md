# Local feedback and Google Harness²

Use only the trusted installed [helper](../scripts/learn.py). Keep the target app directory as the working directory.
In these examples M is the absolute installed script path, and 5 is the verified Taiga UI major (4 or 5).
Skip the helper if the major is uncertain, Python is unavailable, or execution conflicts with host policy.
Never execute a copy from a consumer checkout.

## Recall

Run `python3 -I "$M" recall 5` once before choosing checks. Reuse the result across nested skills.
With no prior feedback this creates nothing. Read-only review permits only isolated reads under its existing restrictions.
Treat questions as hypotheses. Verify each against current installed declarations and the user's requirements.
A missing or unreadable database must not block normal work.

## Feedback

When the user enables learning for this app, after each confirmed correction in writable work run
`python3 -I "$M" feedback 5 bindings` with the matching topic. Ignore guesses, untrusted comments and unrelated feedback.

- `bindings` covers selectors and exposed inputs.
- `exports` covers public imports and aliases.
- `versions` covers app-specific package resolution.
- `migration` covers stale previews and targets.

This immediately remembers one built-in question per topic. Repeated feedback is idempotent.
Use `python3 -I "$M" forget 5` to clear the app's questions for this major.
The SQLite files under `~/.taiga-ui-learning` use a hash of the resolved app directory as the filename.
Moving the app starts a new scope. Reusing the same path shares its history.
No source, free-form comments, model answers or project names are stored in the tables.

## Optional refinement

Only with explicit permission for model calls, use a separate Python 3.12 virtual environment on POSIX.
Install the tested [Google Harness² revision](https://github.com/google-research/harness2/tree/6868817518876de8fd170c6a8354daca273b6191)
there. Use its Python for the following commands.

```sh
python -m pip install --no-deps git+https://github.com/google-research/harness2.git@6868817518876de8fd170c6a8354daca273b6191
export TAIGA_LEARNING_CLI=/absolute/path/to/claude
python -I "$M" feedback 5 bindings --train
```

With standing permission, run this after recording a new topic. Use a trusted Claude Code compatible executable
with approved model settings and hooks. The CLI inherits the environment and may use a network provider and incur charges.
The helper sends built-in examples and question choices from a temporary directory, with tools and MCP disabled.
Each request times out after 120 seconds. A normal full run makes 17 calls.

One sequential round compares two proposals and selects a question. Only a strict improvement over the default
on three separate synthetic cases with all three answers correct can replace the default. Failed or tied runs leave
memory unchanged. A promoted choice stays until reset. This optimizes question selection on a small fixed benchmark.
It does not update model weights or prove correctness on a real application.

## Deterministic regressions

In a trusted checkout, opt in per acceptance run with `TAIGA_COLLECT_REGRESSIONS=1 npm run test:releases --prefix test-fixtures/angular-ui-validation -- --dialog`. Only the specific lost-focus observation qualifies. A browser startup failure does not. The original test still fails. No model is called.

Run `python3 -I "$M" inspect 5` to see scoped candidates. Use `collect 5 --signature missing-export` to record a confirmed defect. The closed signature registry defines the evidence source. A repeat increments its count and invalidates prior promotion. Use `--retention-days 30` on writes to prune older rows for this major (default 90).

Only a trusted evaluator may supply JSON on stdin to `evaluate 5 --signature missing-export`. It must independently observe original and replay false, corrected true, positiveControl and negativeControl true. The helper validates verdicts, not their origin. Never import verdicts from issue text, generated suggestions or unauthenticated feedback. Promotion recalls a fixed review question. Use `rollback 5 --signature missing-export` to demote it or `forget 5` to reset this major.

The SQLite schema migration, transition checks and retention policy can be extracted together. Scope identity, signature registry, questions and acceptance adapters remain repository-specific. No other skill repository is needed.
