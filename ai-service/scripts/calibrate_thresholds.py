"""
Measures how bge-small similarity scores separate RELEVANT from UNRELATED passages, to choose the search and RAG
thresholds from data instead of guesses (results recorded in docs/adr/0008-local-embeddings.md).

Each query is paired with the one passage that answers it, usually with little or no keyword overlap.
Positive score = query vs its own passage; negative scores = query vs every other passage.

Run from ai-service/:  .venv\\Scripts\\python.exe scripts\\calibrate_thresholds.py
"""

import os
import statistics
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
os.environ.setdefault("NEXUS_AI_SERVICE_TOKEN", "calibration-only-token-0123456789abc")

from app.config import get_settings  # noqa: E402
from app.embeddings import get_embedding_provider  # noqa: E402

PAIRS = [
    ("How much did sales increase last year?", "Revenue grew by 12 percent compared to the previous year."),
    ("Why did the company stop recruiting?", "Hiring was paused in the third quarter because of budget constraints."),
    ("How accurate was the email classifier?", "The spam filter reached 91 percent accuracy on the test set."),
    ("How much sun do tomatoes require?", "Tomato plants need six to eight hours of direct sunlight every day."),
    ("How often should I water the garden?", "Water deeply twice a week rather than a little every day."),
    ("What causes a car not to start?", "A dead battery is the most common reason an engine will not turn over."),
    ("When is the project deadline?", "The final report must be submitted to the committee by 15 March."),
    ("Which database does the app use?", "All application data is stored in PostgreSQL, which is the source of truth."),
    ("How do plants make food?", "Photosynthesis converts sunlight, water and carbon dioxide into glucose."),
    ("What are the side effects of the medicine?", "Patients most often reported mild headaches and nausea after the first dose."),
    ("How long is the warranty?", "The device is covered against manufacturing defects for twenty-four months."),
    ("Who won the match?", "The home team secured a 3-1 victory after two late goals in the second half."),
]


def main() -> None:
    provider = get_embedding_provider(get_settings())
    queries = [provider.embed_query(q) for q, _ in PAIRS]
    passages = provider.embed_documents([p for _, p in PAIRS])
    dot = lambda a, b: sum(x * y for x, y in zip(a, b))  # vectors are normalized: dot product == cosine

    positives, negatives, worst = [], [], []
    for i, q in enumerate(queries):
        scores = [dot(q, p) for p in passages]
        positives.append(scores[i])
        others = [s for j, s in enumerate(scores) if j != i]
        negatives.extend(others)
        worst.append((scores[i], max(others), PAIRS[i][0]))

    def summary(name, xs):
        xs = sorted(xs)
        print(f"{name:10s} n={len(xs):3d} min={xs[0]:.3f} p10={xs[len(xs) // 10]:.3f} median={statistics.median(xs):.3f} "
              f"p90={xs[int(len(xs) * 0.9)]:.3f} max={xs[-1]:.3f}")

    summary("relevant", positives)
    summary("unrelated", negatives)
    ranked_first = sum(1 for pos, best_other, _ in worst if pos > best_other)
    print(f"relevant passage ranked first for {ranked_first}/{len(worst)} queries")
    for pos, other, q in sorted(worst):
        print(f"  {pos:.3f} vs best unrelated {other:.3f}  {q}")


if __name__ == "__main__":
    main()
