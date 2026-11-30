"""
Chunking: splits extracted segments into overlapping passages that are small enough to embed and to put into an
LLM prompt, yet large enough to carry a complete thought.

Why chunk at all?
  * Embedding models have an input limit (bge-small: 512 tokens; text beyond that is silently truncated).
  * One vector per whole document would blur every topic in it into a single point, so retrieval needs
    passage-sized units.
  * The LLM prompt should only contain the few passages that matter, not whole documents.

Why these defaults (1200 characters, 200 overlap)?
  * ~1200 characters ≈ 250-300 English tokens: comfortably below the 512-token model limit, and about one or two
    paragraphs, which is typically one idea. Measured on the sample documents in tests/test_chunking.py.
  * Too small (e.g. 200 chars): sentences lose their context ("it increased by 4%": what did?), and retrieval
    returns fragments.
  * Too large (e.g. 4000 chars): several topics share one vector, similarity scores get diluted, and prompts get
    expensive.
  * Overlap (~15%) means a fact that straddles a boundary still appears whole in at least one chunk.

Algorithm: split each segment into "units" at natural boundaries (paragraphs, then sentences, then words, then
hard character cuts for pathological strings), then greedily pack units into chunks of at most chunk_size,
starting each new chunk with trailing units from the previous one up to chunk_overlap.
Chunks never cross segment boundaries, so every chunk has ONE page/section, which keeps citations exact.
Offsets are positions in the segment text, so a citation can be mapped back to the exact span.
"""

import re

from app.schemas import Chunk, ChunkResponse, Segment

_PARAGRAPH = re.compile(r"\n\s*\n")
_SENTENCE_END = re.compile(r"(?<=[.!?])\s+")
_WHITESPACE = re.compile(r"\s+")


def chunk_segments(segments: list[Segment], chunk_size: int, chunk_overlap: int) -> ChunkResponse:
    if chunk_overlap >= chunk_size:
        raise ValueError("chunk_overlap must be smaller than chunk_size")
    chunks: list[Chunk] = []
    for seg_index, segment in enumerate(segments):
        for start, end in _pack(_units(segment.text, chunk_size), chunk_size, chunk_overlap):
            text = segment.text[start:end].strip()
            if text:
                chunks.append(Chunk(index=len(chunks), text=text, page=segment.page, section=segment.section,
                                    segment_index=seg_index, start_offset=start, end_offset=end))
    return ChunkResponse(chunk_size=chunk_size, chunk_overlap=chunk_overlap, chunks=chunks)


def _units(text: str, max_len: int) -> list[tuple[int, int]]:
    """(start, end) spans covering the text, each at most max_len long: sentences within paragraphs.

    Units are always sentence-sized, even when a whole paragraph would fit, because the overlap is built from whole
    trailing units. With paragraph-sized units (often longer than the overlap budget), consecutive chunks would
    share nothing. Sentence units let ~200 characters of overlap actually happen.
    """
    spans: list[tuple[int, int]] = []
    for p_start, p_end in _split_keep_offsets(text, 0, len(text), _PARAGRAPH):
        for s_start, s_end in _split_keep_offsets(text, p_start, p_end, _SENTENCE_END):
            if s_end - s_start <= max_len:
                spans.append((s_start, s_end))
                continue
            spans.extend(_split_words(text, s_start, s_end, max_len))
    return spans


def _split_keep_offsets(text: str, start: int, end: int, pattern: re.Pattern) -> list[tuple[int, int]]:
    spans, cursor = [], start
    for match in pattern.finditer(text, start, end):
        if match.start() > cursor:
            spans.append((cursor, match.start()))
        cursor = match.end()
    if cursor < end:
        spans.append((cursor, end))
    return spans


def _split_words(text: str, start: int, end: int, max_len: int) -> list[tuple[int, int]]:
    spans, chunk_start, last_break = [], start, None
    for match in _WHITESPACE.finditer(text, start, end):
        if match.start() - chunk_start > max_len:
            cut = last_break if last_break and last_break > chunk_start else chunk_start + max_len
            spans.append((chunk_start, cut))
            chunk_start = cut
        last_break = match.start()
    while end - chunk_start > max_len:   # a single "word" longer than max_len (e.g. base64 blob): hard cut
        spans.append((chunk_start, chunk_start + max_len))
        chunk_start += max_len
    if chunk_start < end:
        spans.append((chunk_start, end))
    return spans


def _pack(units: list[tuple[int, int]], size: int, overlap: int) -> list[tuple[int, int]]:
    """Greedy packing of consecutive units into chunks, with overlap made of whole trailing units."""
    chunks: list[tuple[int, int]] = []
    i = 0
    while i < len(units):
        start = units[i][0]
        j = i
        while j + 1 < len(units) and units[j + 1][1] - start <= size:
            j += 1
        chunks.append((start, units[j][1]))
        if j + 1 >= len(units):
            break
        # Next chunk begins with as many trailing units of this chunk as fit in `overlap`, but must advance.
        k = j + 1
        while k - 1 > i and units[j][1] - units[k - 1][0] <= overlap:
            k -= 1
        i = k
    return chunks
