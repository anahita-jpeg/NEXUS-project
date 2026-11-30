"""
Phase 8 extraction tests with REAL files: text comes out with useful location metadata (pages, sections), and
broken inputs fail with the right permanent error codes (422).
"""

from fastapi.testclient import TestClient

from tests.conftest import make_docx, make_pdf


def _extract(client: TestClient, auth: dict, data: bytes, file_type: str, name: str = "f"):
    return client.post("/v1/extract", headers=auth, files={"file": (name, data)}, data={"file_type": file_type})


def test_pdf_keeps_page_numbers(client: TestClient, auth: dict) -> None:
    pdf = make_pdf("Revenue grew by 12 percent in 2025.", "", "The third page discusses hiring.")
    body = _extract(client, auth, pdf, "PDF").json()

    assert body["page_count"] == 3
    assert [s["page"] for s in body["segments"]] == [1, 3]   # empty page 2 skipped, numbering preserved
    assert "Revenue grew by 12 percent" in body["segments"][0]["text"]


def test_docx_groups_text_under_headings_and_includes_tables(client: TestClient, auth: dict) -> None:
    doc = make_docx([("p", "Preface text."), ("h1", "Results"), ("p", "Accuracy was 91%."),
                     ("table", "metric|value;recall|0.88"), ("h1", "Discussion"), ("p", "Limits apply.")])
    segments = _extract(client, auth, doc, "DOCX").json()["segments"]

    assert [s["section"] for s in segments] == [None, "Results", "Discussion"]
    assert "Accuracy was 91%." in segments[1]["text"]
    assert "recall | 0.88" in segments[1]["text"]


def test_markdown_splits_by_heading_but_not_inside_code_fences(client: TestClient, auth: dict) -> None:
    md = "Intro line.\n\n# Setup\nInstall it.\n```\n# not a heading\n```\n## Usage\nRun it.".encode()
    segments = _extract(client, auth, md, "MD").json()["segments"]

    assert [s["section"] for s in segments] == [None, "Setup", "Usage"]
    assert "# not a heading" in segments[1]["text"]


def test_text_is_normalized(client: TestClient, auth: dict) -> None:
    raw = "﻿Café exam-\nple\r\n\r\n\r\n\r\nend\x07".encode("utf-8")
    text = _extract(client, auth, raw, "TXT").json()["segments"][0]["text"]
    assert text == "Café example\n\nend"


def test_corrupt_pdf_is_a_permanent_error(client: TestClient, auth: dict) -> None:
    response = _extract(client, auth, b"%PDF-1.4\nthis is not really a pdf", "PDF")
    assert response.status_code == 422
    assert response.json()["error"] == "UNREADABLE"


def test_pdf_without_text_reports_no_text(client: TestClient, auth: dict) -> None:
    response = _extract(client, auth, make_pdf("", ""), "PDF")
    assert response.status_code == 422
    assert response.json()["error"] == "NO_TEXT"
    assert "OCR" in response.json()["detail"]


def test_corrupt_docx_and_invalid_utf8(client: TestClient, auth: dict) -> None:
    assert _extract(client, auth, b"PK\x03\x04garbage", "DOCX").json()["error"] == "UNREADABLE"
    assert _extract(client, auth, b"caf\xe9", "TXT").json()["error"] == "UNREADABLE"
    assert _extract(client, auth, b"   \n  ", "TXT").json()["error"] == "NO_TEXT"
