# Matched trial quality

Use the existing agent_trials.py schedule with at least five independent repetitions. Keep model, prompt, validation, fixtures and budgets identical across arms. Record the previous release as baseline and the candidate as candidate. Plain and skills omit MCP. The tool does not invoke a model.

For fully scored tasks add a quality object with boolean compiled, runtime and evidenceFirst fields. Record integer invalidImports, fabricatedApis, wrongBindings, repairs, responseBytes, descriptorTokens, skillTokens, responseTokens, diagnosticTokens and repairTokens. Report disjoint phase counts separately from the provider usage totals. Never substitute estimated counts for actual usage. Omit the entire quality extension on legacy datasets. Do not mark an unavailable check true.

The target assessment includes failed attempts. It requires at least 95% compilation, zero fabricated APIs across all candidate attempts (including failed attempts), no increase in failed attempts versus the baseline, no paired runtime regression, an accepted output and at least 50% total token savings. An accepted row with a fabricated API, wrong binding, invalid import or failed mandatory check is invalid input. Missing quality evidence, unverified runs or insufficient repeats block the assessment.
