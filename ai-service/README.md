# Nexus AI service (internal)

FastAPI service that performs AI work for the Spring Boot backend. **Not a public API.**

* Binds to `127.0.0.1:8000`, one Uvicorn worker.
* Every `/v1/*` endpoint requires the `X-Nexus-Service-Token` header (value: `NEXUS_AI_SERVICE_TOKEN` in the repo-root `.env`).
* Never accesses PostgreSQL, never accepts user JWTs, never decides who may see what (see `docs/adr/0003-*`).

```powershell
# from ai-service/  (always use the venv's python; bare `python` on this machine is MSYS2 3.12)
& "$env:LOCALAPPDATA\Programs\Python\Python314\python.exe" -m venv .venv   # once
.venv\Scripts\python.exe -m pip install -r requirements.txt                 # once / after changes
.venv\Scripts\python.exe -m pytest
.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8000 --workers 1
```

Layout: `app/main.py` (routes), `app/config.py` (settings), `app/security.py` (service-token check), `tests/`.
