"""
Chunking tests: structural invariants (size limits, overlap, exact offsets, segment metadata) plus a measurement on
representative text that justifies the default chunk size (documented in app/chunking.py).
"""

import random

from app.chunking import chunk_segments
from app.schemas import Segment

PARAGRAPH = ("Retrieval-augmented generation combines a search step with a language model. The system first finds "
             "passages related to the question, then asks the model to answer using only those passages. This keeps "
             "answers grounded in the user's own documents and makes it possible to cite sources. ")


def _doc(paragraphs: int, seed: int = 7) -> str:
    rng = random.Random(seed)
    return "\n\n".join(" ".join(PARAGRAPH.split()[: rng.randint(20, 48)]) + "." for _ in range(paragraphs))


def test_chunks_respect_size_and_carry_metadata() -> None:
    segments = [Segment(text=_doc(30), page=4), Segment(text=_doc(5, 2), page=5, section="Appendix")]
    result = chunk_segments(segments, chunk_size=800, chunk_overlap=150)

    assert all(len(c.text) <= 800 for c in result.chunks)
    assert [c.index for c in result.chunks] == list(range(len(result.chunks)))
    assert {c.page for c in result.chunks} == {4, 5}
    assert all(c.section == "Appendix" for c in result.chunks if c.page == 5)


def test_offsets_point_at_the_exact_source_text() -> None:
    segments = [Segment(text=_doc(20))]
    for c in chunk_segments(segments, 600, 100).chunks:
        assert segments[c.segment_index].text[c.start_offset:c.end_offset].strip() == c.text


def test_consecutive_chunks_overlap_but_always_advance() -> None:
    chunks = chunk_segments([Segment(text=_doc(25))], 700, 200).chunks
    for prev, nxt in zip(chunks, chunks[1:]):
        assert nxt.start_offset > prev.start_offset           # progress, never an infinite loop
        assert nxt.start_offset < prev.end_offset              # overlap exists
        assert prev.end_offset - nxt.start_offset <= 200 + 5   # and is bounded by chunk_overlap


def test_chunks_never_cross_segments() -> None:
    chunks = chunk_segments([Segment(text="short one", page=1), Segment(text="short two", page=2)], 1200, 200).chunks
    assert [(c.text, c.page) for c in chunks] == [("short one", 1), ("short two", 2)]


def test_pathological_unbroken_text_is_hard_split() -> None:
    blob = "x" * 5000
    chunks = chunk_segments([Segment(text=blob)], 1000, 100).chunks
    assert all(len(c.text) <= 1000 for c in chunks)
    assert "".join(c.text for c in chunks).count("x") >= 5000


def test_default_size_yields_paragraph_sized_chunks_on_representative_text() -> None:
    """Measurement behind the 1200/200 default: chunks average ~1-3 paragraphs and stay well below the
    ~2000-character (≈512 token) limit of the embedding model, so nothing is truncated at embedding time."""
    chunks = chunk_segments([Segment(text=_doc(60))], 1200, 200).chunks
    lengths = [len(c.text) for c in chunks]
    average = sum(lengths) / len(lengths)
    assert 600 <= average <= 1200
    assert max(lengths) <= 1200
