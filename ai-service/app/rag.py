"""
Post-processing of generated answers: citation validation and the insufficient-evidence decision.

Citations are validated IN CODE, never trusted from the model:
  * every [n] in the answer is parsed;
  * any n that was not one of the supplied passage refs is removed from the text and from cited_refs;
  * the returned cited_refs therefore always refer to real passages that Spring Boot supplied (and had already
    authorized), so the frontend can link each citation to an actual chunk.
"""

import re

from app.llm import INSUFFICIENT

_CITATION = re.compile(r"\[(\d{1,3})\]")


def validate_citations(answer: str, allowed_refs: set[int]) -> tuple[str, list[int]]:
    cited: list[int] = []

    def keep_or_drop(match: re.Match) -> str:
        ref = int(match.group(1))
        if ref in allowed_refs:
            if ref not in cited:
                cited.append(ref)
            return match.group(0)
        return ""   # invented reference: remove it

    cleaned = _CITATION.sub(keep_or_drop, answer)
    cleaned = re.sub(r"[ \t]{2,}", " ", cleaned).strip()
    return cleaned, cited


def is_insufficient(answer: str) -> bool:
    return not answer.strip() or answer.strip().upper().startswith(INSUFFICIENT)
