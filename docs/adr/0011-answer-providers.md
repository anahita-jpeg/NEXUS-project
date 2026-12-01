# ADR-0011: Answer providers: extractive by default, Claude optional

**Status:** Accepted (2026-11-30, written up 2026-12-01)

## Context
Phase 10 needed something that turns retrieved passages into an answer. A hosted LLM writes the best answers but
costs money per question, sends passage text to a third party and needs an API key the project cannot assume.
A portfolio project must also run, and be testable, on a fresh machine with no paid account at all.

| Option | Answer quality | Cost | Privacy | Works offline |
|---|---|---|---|---|
| Hosted LLM only (Claude) | Prose, synthesizes across passages | Paid per question | Passages leave the machine | No |
| Local LLM (llama.cpp etc.) | Weak at the sizes that fit | Free | Local | Yes, but needs 4+ GB RAM, which this laptop does not have free |
| **Extractive (no LLM)** | Quotes the most relevant sentences; cannot synthesize | Free | Local | Yes |

## Decision
- One `AnswerProvider` protocol in `ai-service/app/llm.py`, chosen by `NEXUS_LLM_PROVIDER`:
  - `extractive` (**default**): ranks the passage sentences by similarity to the question with the same local
    embedding model (ADR-0008) and returns up to 4 as quotes with their `[n]` references. Below 0.55 similarity it
    answers "insufficient evidence". It cannot hallucinate, because it never writes text of its own.
  - `anthropic`: Claude through the official `anthropic` SDK (default model `claude-opus-5-5`, selectable with
    `NEXUS_ANTHROPIC_MODEL`). Needs `ANTHROPIC_API_KEY`.
- Both providers sit behind the same grounding rules, enforced **in code, not by the prompt**:
  citations are validated in the AI service and again in Spring Boot (only refs that were supplied survive), and
  "no passage above the threshold" short-circuits to "not found" without calling any provider.
- The provider and model are stored on every assistant message (`messages.provider`, `messages.model`) and shown in
  the UI, so a reader always knows whether an answer was quoted or written.
- Errors are classified once: transient (rate limit, timeout, 5xx → 503, retried by the caller) vs permanent
  (bad key, unknown model, refusal → 502). Nothing is persisted when answering fails.

## Consequences
+ The whole system, including every test and the live end-to-end check, runs free and offline.
+ Switching to Claude is configuration only; no code or schema change.
− Extractive answers are quotes, not explanations; questions that need synthesis across passages get a list of
  relevant sentences instead.
− The Claude path is covered by unit tests with a stubbed SDK (request shape, injection boundary, error mapping) but
  has **not been exercised live**: that needs the owner's key and approval of the cost.
