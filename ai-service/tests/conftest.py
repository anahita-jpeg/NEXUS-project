"""
Shared test fixtures: a valid service token, an authenticated TestClient, and generators for real PDF and DOCX
files (built in code, so no binary fixtures are committed).
"""

import io
import os

# Telemetry is configured when app.main is imported, before any fixture runs. Real environment variables win over
# the repo .env, so these keep the tests from writing a JSON log file or exporting spans, whatever .env contains.
os.environ["NEXUS_AI_LOG_FILE"] = ""
os.environ["NEXUS_TRACING_EXPORT_ENABLED"] = "false"

import docx  # noqa: E402
import pytest  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

from app.config import get_settings  # noqa: E402
from app.main import app  # noqa: E402

TEST_TOKEN = "test-token-0123456789abcdef0123456789"


@pytest.fixture(autouse=True)
def settings_env(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setenv("NEXUS_AI_SERVICE_TOKEN", TEST_TOKEN)
    monkeypatch.setenv("NEXUS_LLM_PROVIDER", "extractive")
    get_settings.cache_clear()
    yield
    get_settings.cache_clear()


@pytest.fixture
def client() -> TestClient:
    return TestClient(app)


@pytest.fixture
def auth() -> dict[str, str]:
    return {"X-Nexus-Service-Token": TEST_TOKEN}


def make_pdf(*pages: str) -> bytes:
    """Minimal valid PDF 1.4 with one text page per argument (same construction as the Java TestFiles helper)."""
    objects = ["<< /Type /Catalog /Pages 2 0 R >>",
               "<< /Type /Pages /Kids [" + " ".join(f"{4 + i * 2} 0 R" for i in range(len(pages))) +
               f"] /Count {len(pages)} >>",
               "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"]
    for i, text in enumerate(pages):
        page_obj = 4 + i * 2
        objects.append("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> "
                       f"/Contents {page_obj + 1} 0 R >>")
        lines = "".join("(" + ln.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)") + ") Tj T*\n"
                        for ln in text.split("\n"))
        stream = f"BT /F1 11 Tf 50 740 Td 14 TL\n{lines}ET"
        objects.append(f"<< /Length {len(stream.encode('latin-1'))} >>\nstream\n{stream}\nendstream")
    out, offsets = "%PDF-1.4\n", []
    for n, body in enumerate(objects, start=1):
        offsets.append(len(out.encode("latin-1")))
        out += f"{n} 0 obj\n{body}\nendobj\n"
    xref = len(out.encode("latin-1"))
    out += f"xref\n0 {len(objects) + 1}\n0000000000 65535 f \n" + "".join(f"{o:010d} 00000 n \n" for o in offsets)
    out += f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n"
    return out.encode("latin-1")


def make_docx(blocks: list[tuple[str, str]]) -> bytes:
    """blocks: ("h1", text) for Heading 1, ("p", text) for a paragraph, ("table", "a|b;c|d") for a table."""
    document = docx.Document()
    for kind, text in blocks:
        if kind == "h1":
            document.add_heading(text, level=1)
        elif kind == "table":
            rows = [r.split("|") for r in text.split(";")]
            table = document.add_table(rows=len(rows), cols=len(rows[0]))
            for r, row in enumerate(rows):
                for c, cell in enumerate(row):
                    table.cell(r, c).text = cell
        else:
            document.add_paragraph(text)
    buffer = io.BytesIO()
    document.save(buffer)
    return buffer.getvalue()
