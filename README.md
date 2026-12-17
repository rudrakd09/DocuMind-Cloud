# DocuMind Cloud

Upload PDFs, ask questions about them, and get answers that cite the exact pages they came from.

DocuMind is a retrieval-augmented generation (RAG) service. It extracts the text of each PDF, splits it into overlapping passages, embeds them with Gemini, and stores them in PostgreSQL with pgvector. A question is embedded the same way, the nearest passages are retrieved, and Gemini writes an answer from those passages only, with numbered citations back to the source pages.

Stack: Java 21, Spring Boot 3.5, PostgreSQL 17 + pgvector (HNSW), Flyway, Google Gen AI SDK (Vertex AI), React 19 + Vite, Docker, Cloud Run, Cloud SQL.

## How it works

```mermaid
flowchart LR
  subgraph Upload
    A["PDF"] --> B["PDFBox: text per page"] --> C["Chunker: ~1200 chars, 200 overlap, page spans"]
    C --> D["gemini-embedding-001, 1536 dims"]
    D --> E[("PostgreSQL + pgvector")]
  end
  subgraph Ask
    Q["Question"] --> F["Embed as query"] --> G["HNSW cosine search, top k"]
    E --> G
    G --> H["Gemini: answer from numbered sources"]
    H --> R["Answer with citations and pages"]
  end
```

A few details that matter in practice:

- **Uploads are all-or-nothing.** Every passage is embedded before anything is written, then the document and its passages are saved in one transaction. A failure part-way leaves the previous state untouched, and re-uploading a changed file replaces all of its passages, so no stale chunks are left behind.
- **Duplicates are detected by content hash.** Uploading the same file again is a no-op. Uploading the same bytes under another name returns `409 Conflict` and names the existing document.
- **Citations carry page numbers.** Text is extracted page by page and each chunk records the pages it spans, so every answer can point to "Lab8.pdf, pages 4-5".
- **Embedding size is 1536.** pgvector's HNSW index supports at most 2000 dimensions. Gemini embeddings can be truncated (Matryoshka), and 1536 dimensions score almost the same as 3072 while using half the storage.
- **Search scoped to documents still uses the index.** On pgvector 0.8+ filtered searches turn on iterative index scans, so restricting a question to one document still returns enough results.
- **Errors are consistent.** Every failure is an RFC 9457 problem response with a readable `detail` and a stable `code` (for example `DUPLICATE_DOCUMENT`, `NO_TEXT`, `AI_RATE_LIMITED`).

## Run it locally

You need Java 21, Maven 3.9+, Node.js 22, Docker, and the Google Cloud CLI.

**1. Start the database**

```
docker compose up -d
```

This runs PostgreSQL 17 with pgvector on `localhost:5435`. The schema is created by Flyway on first start of the app.

**2. Sign in to Google Cloud (once per machine)**

```
gcloud auth application-default login
gcloud services enable aiplatform.googleapis.com --project YOUR_PROJECT_ID
```

**3. Build the UI and start the server**

Windows (CMD):

```
set GOOGLE_CLOUD_PROJECT=YOUR_PROJECT_ID
cd frontend && npm ci && npm run build && cd ..
mvn spring-boot:run
```

macOS / Linux:

```
export GOOGLE_CLOUD_PROJECT=YOUR_PROJECT_ID
(cd frontend && npm ci && npm run build)
mvn spring-boot:run
```

Open http://localhost:8080.

**Working on the UI.** Run `npm run dev` in `frontend/` and open http://localhost:5173. Vite reloads on save and forwards `/api` to the backend on port 8080.

**No Google Cloud account?** Either:

- set `DOCUMIND_AI_PROVIDER=gemini-api` and `GEMINI_API_KEY=...` with a key from Google AI Studio, or
- set `DOCUMIND_AI_PROVIDER=fake` for an offline mode that uses word-hashing embeddings and quotes the closest passages instead of writing an answer. It's meant for UI work and demos without credentials.

**Everything in Docker.** `docker compose --profile app up -d --build` builds the app image and runs it next to the database. Copy `.env.example` to `.env` first and fill in your project.

## Configuration

Every setting has a default in `src/main/resources/application.yml` and can be overridden with an environment variable.

| Variable | Default | Purpose |
|---|---|---|
| `DOCUMIND_AI_PROVIDER` | `vertex` | `vertex`, `gemini-api` or `fake` |
| `GOOGLE_CLOUD_PROJECT` | none | Project for Vertex AI (required for `vertex`) |
| `GOOGLE_CLOUD_LOCATION` | `us-central1` | Region for the embedding model |
| `GEMINI_LOCATION` | `global` | Location for the answer model; Gemini 3.x models are served from `global` |
| `GEMINI_MODEL` | `gemini-3.5-flash-lite` | Answer model |
| `EMBEDDING_MODEL` | `gemini-embedding-001` | Embedding model |
| `EMBEDDING_DIMENSIONS` | `1536` | Vector size. Fixed once the schema exists (see below) |
| `GEMINI_API_KEY` | none | Key for `gemini-api` mode |
| `GEMINI_TEMPERATURE`, `GEMINI_THINKING_LEVEL` | model defaults | Optional generation settings |
| `EMBEDDING_CONCURRENCY` | `4` | Parallel embedding calls, shared across uploads |
| `MAX_UPLOAD_SIZE` | `25MB` | Largest accepted file |
| `DOCUMIND_API_KEY` | none | When set, every API call except `/api/health` needs `X-API-Key` |
| `DOCUMIND_CORS_ORIGINS` | none | Comma-separated origins, only if the UI is hosted elsewhere |
| `SPRING_DATASOURCE_URL`, `_USERNAME`, `_PASSWORD` | local Docker database | Database connection |

Models get retired: Gemini 2.5 Flash, the original default here, was shut down on Vertex AI on 20 October 2026. If answers start failing with `AI_MODEL_NOT_FOUND`, point `GEMINI_MODEL` at a current model.

To change `EMBEDDING_DIMENSIONS` after documents are indexed, every document has to be re-embedded. The app refuses to start with a mismatched setting and prints the reset command.

## API

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/health` | Status, models in use, whether an access key is required, upload limit |
| `POST` | `/api/documents` | Upload a PDF (multipart field `file`). `201` new, `200` replaced or unchanged |
| `GET` | `/api/documents` | List documents, newest first |
| `GET` | `/api/documents/{id}` | One document |
| `DELETE` | `/api/documents/{id}` | Delete a document and its passages (`204`) |
| `DELETE` | `/api/documents?name=Lab8.pdf` | Delete by name (`204`) |
| `POST` | `/api/ask` | Ask a question |
| `GET` | `/actuator/health` | Liveness and readiness, including the database |

`POST /api/documents/upload` still works as an alias for older clients.

```
curl -F "file=@pdfs/Lab8.pdf" http://localhost:8080/api/documents

curl -H "Content-Type: application/json" -d "{\"question\": \"Which hash function was fastest?\", \"topK\": 5}" http://localhost:8080/api/ask
```

The ask request takes `question` (required, up to 2000 characters), `topK` (1-10, default 5) and `documentIds` (optional, limits the search to those documents). The response:

```json
{
  "question": "Which hash function was fastest?",
  "answer": "FarmHash was the fastest at 0.908 µs per call [1], ahead of CityHash [1][2].",
  "sources": [
    {
      "number": 1,
      "documentId": "a25b6bd1-5717-41f6-8269-89ff57a70d5a",
      "documentName": "Lab8.pdf",
      "pageStart": 4,
      "pageEnd": 5,
      "score": 0.812,
      "text": "Non-cryptographic hashes are clearly the fastest. FarmHash (0.908 µs) ..."
    }
  ]
}
```

Errors look like this:

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "This file is already indexed as 'Lab8.pdf'.",
  "instance": "/api/documents",
  "code": "DUPLICATE_DOCUMENT",
  "existingDocumentId": "a25b6bd1-5717-41f6-8269-89ff57a70d5a",
  "existingDocumentName": "Lab8.pdf"
}
```

## Tests

```
mvn verify
```

- Unit tests cover chunking, PDF extraction (generated, encrypted and image-only PDFs), filename handling and the offline providers.
- The Gemini adapters run against a local stub HTTP server through the real SDK. This checks the request shape (task type, output dimensions, system instruction), response parsing, retries on `429`, and error mapping without cloud credentials.
- Integration tests run the whole app against a real `pgvector/pgvector:pg17` container through Testcontainers. They cover upload, re-upload, replacement, rollback after a failed embedding, scoped search and deletion, plus migration of a database created by the first prototype.

Integration tests are skipped when Docker isn't running.

## Deploy to Google Cloud

`deploy/cloud-run.sh` sets up everything in one go:

- Cloud SQL for PostgreSQL 17 with pgvector
- a generated database password and app access key, both in Secret Manager
- a dedicated service account with only Vertex AI user, Cloud SQL client and secret accessor roles
- Cloud Run, built from the Dockerfile by Cloud Build

The app connects to Cloud SQL through the Cloud SQL Java connector, so the database needs no authorised networks.

Run it from Cloud Shell, which has gcloud and bash ready:

```
git clone https://github.com/YOUR_USER/DocuMind-Cloud.git
cd DocuMind-Cloud
gcloud config set project YOUR_PROJECT_ID
bash deploy/cloud-run.sh
```

It prints the service URL when it finishes. The deployed app asks for the access key on first visit:

```
gcloud secrets versions access latest --secret documind-api-key
```

The script can be re-run safely; later runs only redeploy the service.

**Cost.** Cloud Run scales to zero and costs nothing while idle. The Cloud SQL `db-f1-micro` instance runs all the time and is the main cost, around USD 10-15 a month with storage (check the Cloud SQL pricing page for your region). Vertex AI charges per token, which for a few dozen PDFs is a few cents. `bash deploy/teardown.sh` deletes everything when you're done. For a free database, any PostgreSQL with pgvector works (Neon or Supabase, for example): skip the Cloud SQL part and set `SPRING_DATASOURCE_URL`, `_USERNAME` and `_PASSWORD` on the service instead.

## Project layout

```
src/main/java/com/documind
  ai/         Embedding and answer providers (Vertex AI, Gemini API, offline), prompt
  api/        REST controllers, DTOs, error handling
  config/     Typed settings, CORS, access-key filter
  document/   PDF extraction, chunking, ingestion, pgvector repository
  qa/         Retrieval and answering
src/main/resources
  application.yml
  db/migration/   Flyway migrations
frontend/       React UI (built into src/main/resources/static)
deploy/         Cloud Run deploy and teardown scripts
```

## Upgrading from the first prototype

The first migration adopts a database created by the prototype. If the old `document_chunks` table is empty it is dropped. If it holds rows, it is renamed to `legacy_document_chunks` and kept. The Docker volume is untouched, but don't run `docker compose down -v`, which deletes it.
