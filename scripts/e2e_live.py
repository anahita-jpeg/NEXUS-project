"""
Live end-to-end check against the RUNNING stack (PostgreSQL + Spring Boot + AI service + Qdrant).
Nothing is mocked: real uploads, real background processing, real embeddings, real vector search.

Run (services started with scripts/start-nexus.ps1):
    ai-service\\.venv\\Scripts\\python.exe scripts\\e2e_live.py

It creates throwaway users with random emails and deletes its workspaces at the end. Exits non-zero on failure.
"""

import sys
import time
import uuid
from pathlib import Path

import httpx

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "ai-service"))
from tests.conftest import make_docx, make_pdf  # noqa: E402  (reuse the real-file generators)

API = "http://127.0.0.1:8080/api/v1"
client = httpx.Client(timeout=60)
failures: list[str] = []


def check(condition: bool, label: str) -> None:
    print(("  PASS " if condition else "  FAIL ") + label)
    if not condition:
        failures.append(label)


def new_user() -> dict:
    email = f"e2e-{uuid.uuid4().hex[:10]}@example.com"
    password = "e2e-password-123"
    r = client.post(f"{API}/auth/register", json={"email": email, "password": password, "displayName": "E2E"})
    r.raise_for_status()
    token = client.post(f"{API}/auth/login", json={"email": email, "password": password}).json()["accessToken"]
    return {"Authorization": f"Bearer {token}"}


def wait_completed(auth: dict, doc_id: str, timeout: float = 180) -> dict:
    deadline = time.time() + timeout
    seen = []
    while time.time() < deadline:
        doc = client.get(f"{API}/documents/{doc_id}", headers=auth).json()
        if not seen or seen[-1] != doc["status"]:
            seen.append(doc["status"])
        if doc["status"] in ("COMPLETED", "FAILED"):
            doc["_seen"] = seen
            return doc
        time.sleep(0.5)
    raise TimeoutError(f"document {doc_id} stuck; statuses seen: {seen}")


def main() -> int:
    print("== Setup")
    alice, bob = new_user(), new_user()
    ws = client.post(f"{API}/workspaces", json={"name": "E2E research"}, headers=alice).json()["id"]
    proj = client.post(f"{API}/workspaces/{ws}/projects", json={"name": "Reports"}, headers=alice).json()["id"]
    bob_ws = client.post(f"{API}/workspaces", json={"name": "Bob's"}, headers=bob).json()["id"]

    files = {
        "annual-report.pdf": (make_pdf(
            "Annual report 2025. Revenue grew by 12 percent compared to the previous year.",
            "Hiring was paused in the third quarter because of budget constraints."), "application/pdf"),
        "experiment.docx": (make_docx([("h1", "Method"), ("p", "We trained the classifier on 5,000 labelled emails."),
                                       ("h1", "Results"), ("p", "The spam filter reached 91 percent accuracy on the test set.")]),
                            "application/octet-stream"),
        "garden.md": (b"# Tomatoes\n\nTomato plants need six to eight hours of direct sunlight every day.\n\n"
                      b"# Watering\n\nWater deeply twice a week rather than a little every day.", "text/markdown"),
    }
    print("== Upload + asynchronous processing")
    doc_ids = {}
    for name, (data, ctype) in files.items():
        r = client.post(f"{API}/projects/{proj}/documents", headers=alice, files={"file": (name, data, ctype)})
        check(r.status_code == 201 and r.json()["status"] == "QUEUED", f"upload {name} -> 201 QUEUED")
        doc_ids[name] = r.json()["id"]
    t0 = time.time()
    for name, doc_id in doc_ids.items():
        doc = wait_completed(alice, doc_id)
        check(doc["status"] == "COMPLETED" and doc["chunkCount"] > 0,
              f"{name} COMPLETED with {doc['chunkCount']} chunk(s); statuses seen {doc['_seen']}")
    print(f"  (all processed in {time.time() - t0:.1f}s)")
    pdf = client.get(f"{API}/documents/{doc_ids['annual-report.pdf']}", headers=alice).json()
    check(pdf["pageCount"] == 2, "PDF page count recorded (2)")

    print("== Semantic search (no keyword overlap needed)")
    cases = [("How much did sales increase last year?", "annual-report.pdf", 1),
             ("How accurate was the email classifier?", "experiment.docx", None),
             ("How much sun do tomatoes require?", "garden.md", None),
             ("Why did the company stop recruiting?", "annual-report.pdf", 2)]
    for query, expected_file, expected_page in cases:
        r = client.post(f"{API}/workspaces/{ws}/search", json={"query": query, "limit": 3}, headers=alice)
        results = r.json()["results"]
        top = results[0] if results else None
        ok = top is not None and top["filename"] == expected_file and (expected_page is None or top["page"] == expected_page)
        detail = f"{top['filename']} p{top['page']} s={top['score']} sec={top['section']}" if top else "no results"
        check(ok, f"'{query}' -> {detail}")
    docx_hit = client.post(f"{API}/workspaces/{ws}/search", json={"query": "spam filter accuracy"}, headers=alice).json()
    check(docx_hit["results"] and docx_hit["results"][0]["section"] == "Results", "DOCX hit carries its section heading")
    unrelated = client.post(f"{API}/workspaces/{ws}/search", json={"query": "medieval castle architecture"}, headers=alice).json()
    check(len(unrelated["results"]) == 0, f"unrelated query returns nothing above threshold ({len(unrelated['results'])})")

    print("== Isolation")
    check(client.post(f"{API}/workspaces/{ws}/search", json={"query": "revenue"}, headers=bob).status_code == 404,
          "Bob cannot search Alice's workspace (404)")
    bob_results = client.post(f"{API}/workspaces/{bob_ws}/search", json={"query": "revenue growth"}, headers=bob).json()["results"]
    check(bob_results == [], "Bob's own workspace search never returns Alice's chunks")
    check(client.post(f"{API}/workspaces/{ws}/search", json={"query": "revenue", "projectIds": [str(uuid.uuid4())]},
                      headers=alice).status_code == 404, "unknown/foreign projectId filter is rejected (404)")

    print("== Conversations: grounded answers with real retrieval + the configured answer provider")
    conv = client.post(f"{API}/workspaces/{ws}/conversations", json={}, headers=alice).json()["id"]
    ex = client.post(f"{API}/conversations/{conv}/messages", headers=alice,
                     json={"content": "How much did sales increase last year?"})
    check(ex.status_code == 201, f"ask -> 201 ({ex.status_code})")
    answer = ex.json()["answer"]
    print(f"     provider={answer['provider']} grounded={answer['grounded']}\n     answer: {answer['content'][:160]!r}")
    check(answer["grounded"] is True and "12 percent" in answer["content"], "answer is grounded and contains the fact")
    cites = answer["citations"]
    check(len(cites) >= 1 and cites[0]["documentName"] == "annual-report.pdf" and cites[0]["page"] == 1,
          f"citation points to annual-report.pdf page 1 ({[(c['documentName'], c['page']) for c in cites]})")
    check(all(f"[{c['ref']}]" in answer["content"] for c in cites), "every citation's [n] marker appears in the answer")
    off_topic = client.post(f"{API}/conversations/{conv}/messages", headers=alice,
                            json={"content": "What is the boiling point of mercury?"}).json()["answer"]
    check(off_topic["grounded"] is False and off_topic["citations"] == [],
          f"insufficient evidence is reported, not invented ({off_topic['content'][:80]!r})")
    detail = client.get(f"{API}/conversations/{conv}", headers=alice).json()
    check(len(detail["messages"]) == 4 and detail["conversation"]["title"].startswith("How much did sales"),
          "conversation history persisted (4 messages, auto title)")
    check(client.get(f"{API}/conversations/{conv}", headers=bob).status_code == 404, "Bob cannot read Alice's conversation")
    check(client.post(f"{API}/conversations/{conv}/messages", headers=bob, json={"content": "hi"}).status_code == 404,
          "Bob cannot post into Alice's conversation")

    print("== Deletion removes knowledge")
    client.delete(f"{API}/documents/{doc_ids['garden.md']}", headers=alice)
    after = client.post(f"{API}/workspaces/{ws}/search", json={"query": "How much sun do tomatoes require?"}, headers=alice).json()
    check(all(r["filename"] != "garden.md" for r in after["results"]), "deleted document no longer appears in search")

    print("== Cleanup")
    client.delete(f"{API}/workspaces/{ws}", headers=alice)
    client.delete(f"{API}/workspaces/{bob_ws}", headers=bob)
    print(f"\n{'ALL PASSED' if not failures else f'{len(failures)} FAILED'}")
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main())
