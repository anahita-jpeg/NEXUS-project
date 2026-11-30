"""
Text extraction: turns an uploaded file's bytes into normalized text segments that keep their location
(page for PDFs, nearest heading for DOCX/Markdown), so citations can later point to "report.pdf, page 3"
or "notes.docx, section Results".

Errors are raised as ExtractionError with a machine-readable code. The API maps them to HTTP 422, and Spring Boot
treats 422 as a PERMANENT failure: retrying a corrupt or scanned file will not help.

Safety limits:
  * PDF page cap (max_pdf_pages).
  * DOCX: total UNCOMPRESSED size of the zip is checked before parsing (zip bombs: a few KB that inflate to GBs).
  * total extracted characters are capped.
"""

import io
import re
import unicodedata
import zipfile

import docx
from docx.table import Table
from docx.text.paragraph import Paragraph
from pypdf import PdfReader
from pypdf.errors import PdfReadError

from app.config import Settings
from app.schemas import ExtractResponse, Segment


class ExtractionError(Exception):
    def __init__(self, code: str, detail: str):
        super().__init__(detail)
        self.code = code
        self.detail = detail


_CONTROL = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")
_HYPHEN_BREAK = re.compile(r"(\w)-\n(\w)")
_MANY_BLANK_LINES = re.compile(r"\n{3,}")
_TRAILING_SPACE = re.compile(r"[ \t]+\n")
_MD_HEADING = re.compile(r"^(#{1,6})\s+(.+?)\s*#*\s*$")


def normalize(text: str) -> str:
    """Unicode NFC, unified newlines, no control characters, re-joined hyphenated line breaks, tidy blank lines."""
    text = unicodedata.normalize("NFC", text).replace("\r\n", "\n").replace("\r", "\n")
    text = _CONTROL.sub("", text)
    text = _HYPHEN_BREAK.sub(r"\1\2", text)
    text = _TRAILING_SPACE.sub("\n", text)
    text = _MANY_BLANK_LINES.sub("\n\n", text)
    return text.strip()


def extract(data: bytes, file_type: str, settings: Settings) -> ExtractResponse:
    if not data:
        raise ExtractionError("EMPTY", "The file is empty")
    if file_type == "PDF":
        segments, pages = _extract_pdf(data, settings)
    elif file_type == "DOCX":
        segments, pages = _extract_docx(data, settings), None
    elif file_type in ("TXT", "MD"):
        text = _decode_text(data)
        segments = _split_markdown(text) if file_type == "MD" else [Segment(text=normalize(text))]
        pages = None
    else:
        raise ExtractionError("UNSUPPORTED", f"Unsupported file type {file_type}")

    segments = [s for s in segments if s.text.strip()]
    total = sum(len(s.text) for s in segments)
    if total == 0:
        hint = " (it may be a scanned PDF; OCR is not supported)" if file_type == "PDF" else ""
        raise ExtractionError("NO_TEXT", "No extractable text was found in the document" + hint)
    if total > settings.max_extracted_chars:
        raise ExtractionError("TOO_LARGE", f"Document text exceeds {settings.max_extracted_chars} characters")
    return ExtractResponse(file_type=file_type, page_count=pages, char_count=total, segments=segments)


def _extract_pdf(data: bytes, settings: Settings) -> tuple[list[Segment], int]:
    try:
        reader = PdfReader(io.BytesIO(data))
        if reader.is_encrypted:
            # Many "encrypted" PDFs only restrict printing/copying and open with an empty password.
            try:
                if not reader.decrypt(""):
                    raise ExtractionError("ENCRYPTED", "The PDF is password-protected")
            except ExtractionError:
                raise
            except Exception as exc:  # pypdf raises various errors for unsupported encryption
                raise ExtractionError("ENCRYPTED", "The PDF is password-protected") from exc
        page_count = len(reader.pages)
        if page_count > settings.max_pdf_pages:
            raise ExtractionError("TOO_LARGE", f"The PDF has {page_count} pages (limit {settings.max_pdf_pages})")
        segments = []
        for number, page in enumerate(reader.pages, start=1):
            text = normalize(page.extract_text() or "")
            if text:
                segments.append(Segment(text=text, page=number))
        return segments, page_count
    except ExtractionError:
        raise
    except (PdfReadError, ValueError, KeyError, TypeError, AttributeError) as exc:
        raise ExtractionError("UNREADABLE", "The PDF is corrupt or could not be parsed") from exc


def _extract_docx(data: bytes, settings: Settings) -> list[Segment]:
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            infos = archive.infolist()
            if len(infos) > 10_000 or sum(i.file_size for i in infos) > settings.max_docx_uncompressed_bytes:
                raise ExtractionError("TOO_LARGE", "The DOCX expands to an unreasonable size")
        document = docx.Document(io.BytesIO(data))
    except ExtractionError:
        raise
    except Exception as exc:  # zipfile.BadZipFile, KeyError (missing parts), lxml errors...
        raise ExtractionError("UNREADABLE", "The DOCX is corrupt or could not be parsed") from exc

    # Group body content (paragraphs AND tables, in document order) under the most recent heading.
    segments: list[Segment] = []
    section: str | None = None
    buffer: list[str] = []

    def flush() -> None:
        if buffer:
            segments.append(Segment(text=normalize("\n".join(buffer)), section=section))
            buffer.clear()

    for block in document.iter_inner_content():
        if isinstance(block, Paragraph):
            style = (block.style.name if block.style is not None else "") or ""
            text = block.text.strip()
            if not text:
                continue
            if style.startswith("Heading") or style == "Title":
                flush()
                section = text[:200]
                buffer.append(text)
            else:
                buffer.append(text)
        elif isinstance(block, Table):
            for row in block.rows:
                cells = [c.text.strip() for c in row.cells]
                if any(cells):
                    buffer.append(" | ".join(cells))
    flush()
    return segments


def _decode_text(data: bytes) -> str:
    try:
        return data.decode("utf-8-sig")  # -sig strips a UTF-8 byte-order mark if present
    except UnicodeDecodeError as exc:
        raise ExtractionError("UNREADABLE", "The text file is not valid UTF-8") from exc


def _split_markdown(text: str) -> list[Segment]:
    """One segment per heading section. Lines inside ``` fenced code blocks are never treated as headings."""
    segments: list[Segment] = []
    section: str | None = None
    lines: list[str] = []
    in_fence = False
    for line in text.replace("\r\n", "\n").split("\n"):
        if line.lstrip().startswith("```"):
            in_fence = not in_fence
        match = None if in_fence else _MD_HEADING.match(line)
        if match:
            if lines:
                segments.append(Segment(text=normalize("\n".join(lines)), section=section))
            section = match.group(2)[:200]
            lines = [line]
        else:
            lines.append(line)
    if lines:
        segments.append(Segment(text=normalize("\n".join(lines)), section=section))
    return segments
