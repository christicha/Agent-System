# JChatMind

JChatMind is a multi-user web Agent platform built with Spring Boot, Spring AI, PostgreSQL, Redis, and React. It lets users create their own agents, choose registered models and tools, bind personal knowledge bases and skills, and chat with agents through a real-time SSE interface.

The project focuses on a practical Agent workflow: configurable models, isolated user data, hybrid RAG retrieval, tool feedback validation, asynchronous document indexing, and Skill-based prompt plus knowledge expansion.

## Features

### User And Auth

- User registration and login based on JWT.
- Email verification code flow for registration and email-code login.
- JWT blacklist support for logout before token expiration.
- Current user identity is stored in request scope during each HTTP request.
- User-level data isolation for agents, chat sessions, knowledge bases, documents, and skills.

### Agent Management

- Users can create, update, delete, and select their own agents.
- Each agent can configure:
  - model
  - system prompt
  - allowed tools
  - allowed knowledge bases
  - allowed skills
  - chat options such as temperature, top-p, and context message length
- Agent execution uses a loop of planning, thinking, tool execution, and final answer.
- Final answer is identified through `FinalAnswerOutput`.
- Running answers can be interrupted from the web UI.

### Model Registry

- Chat models are registered from YAML configuration.
- Model creation uses a factory pattern:
  - OpenAI-compatible factory
  - Ollama factory
- Registered models are collected by a registry and exposed to the frontend through `/api/models`.
- Agent creation only allows selecting models already registered by the backend.
- Skill metadata extraction and Skill routing can use a separately configured model, independent from user-selectable chat models.

### Tool System

- Tools follow a shared `Tool` interface.
- Tool execution results are wrapped by `ToolResult<T>`, including:
  - success flag
  - result data
  - error message
  - retryable flag
  - retry advice for the LLM
  - retry count and max retry count
- Agent loop retries retryable tool failures up to 3 times.
- Tool feedback validation examples:
  - weather result validates JSON shape and reasonable temperature values
  - email tool verifies asynchronous send result
  - weather lookup is split into `resolve_adcode` and `weather`, forcing the agent to resolve Amap adcode before querying weather

### Knowledge Base And RAG

- Users can create isolated knowledge bases and upload documents.
- Supported document import strategies include Markdown and PDF.
- Markdown import indexes titles with vector embeddings and content with BM25.
- PDF import splits content by page and creates one vector chunk per page.
- RAG retrieval uses hybrid search:
  - vector search
  - BM25 content search
  - filename search for Chinese-heavy file names
  - RRF fusion
  - reranking with BGE reranker
- Retrieval only searches documents whose indexing status is `COMPLETED`.
- PostgreSQL `pgvector` is used for vector storage and vector indexes.
- PostgreSQL GIN indexes are used for BM25/full-text retrieval.
- `pg_trgm` indexes are used for filename fuzzy search.

### Async Document Indexing

- Document upload returns quickly after file storage and task enqueue.
- Document parsing and embedding are processed asynchronously through Redis Stream.
- Index status and progress are stored in the document table.
- Redis Stream consumer group supports retry handling and failed task marking.
- Frontend can show upload/indexing progress based on document status.

### Skill System

- Users can upload Skill zip packages.
- A valid Skill package must contain `skill/SKILL.md` or `skill/skill.md`.
- Skill metadata is extracted from README/SKILL content using a configured metadata model.
- Skill content can include prompt guidance and bundled knowledge files.
- Skill knowledge sources are indexed using the same knowledge base rules as user documents.
- During chat, a Skill router selects relevant skills from the agent's configured skill list.
- Only activated skills contribute their prompt guidance and knowledge bases to the current agent run.
- Skill lifecycle follows the uploaded Skill: deleting a Skill deletes its related knowledge source.

### Realtime Chat

- The frontend connects to backend SSE by chat session id.
- The backend pushes Agent states such as:
  - planning
  - thinking
  - executing
  - error
  - done
  - generated message
- SSE is used because the system mainly needs server-to-client streaming status updates, not bidirectional low-latency messaging.
- Chat messages are persisted in PostgreSQL.
- Recent context can be cached in Redis to reduce repeated database reads.
- The frontend loads recent messages first and supports loading older messages when scrolling upward.

## Tech Stack

### Backend

- Java 17
- Spring Boot 3.5
- Spring AI 1.1
- MyBatis
- PostgreSQL
- pgvector
- Redis
- Redis Stream
- JWT
- PDFBox
- Python scripts for local embedding, rerank, and optional OCR

### Frontend

- React 19
- TypeScript
- Vite
- Ant Design
- Ant Design X
- Tailwind CSS

### AI And Retrieval

- OpenAI-compatible chat models
- Ollama local models
- Local or remote embedding
- Local or remote reranker
- BGE embedding/rerank support
- Hybrid vector + BM25 + filename retrieval

## Project Structure

```text
JChatMind
├── jchatmind/                  # Spring Boot backend
│   ├── src/main/java/com/kama/jchatmind
│   │   ├── agent/              # Agent loop, state, output classification, tools
│   │   ├── auth/               # JWT, current user, blacklist
│   │   ├── config/             # model registry, indexes, web config
│   │   ├── controller/         # REST and SSE controllers
│   │   ├── mapper/             # MyBatis mappers
│   │   ├── service/            # business services, RAG, Skill, document indexing
│   │   └── model/              # entity, DTO, request, response, VO
│   └── src/main/resources
│       ├── mapper/             # MyBatis XML
│       ├── scripts/            # Python scripts
│       └── sql/                # database scripts
├── ui/                         # React frontend
│   └── src/
│       ├── api/                # HTTP API wrappers
│       ├── components/         # pages, views, side menu, chat UI
│       ├── contexts/           # shared frontend state
│       └── hooks/              # frontend hooks
└── data/                       # local uploaded documents and skills
```

## Database

The project uses PostgreSQL with these extensions:

```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
```

Main tables include:

- `app_user`
- `agent`
- `chat_session`
- `chat_message`
- `knowledge_base`
- `document`
- `chunk_bge_m3`
- `skill`

Use the consolidated schema:

```text
jchatmind/src/main/resources/sql/schema.sql
```

## Local Development

### Backend

Start PostgreSQL and Redis first, then update local configuration in:

```text
jchatmind/src/main/resources/application.yaml
```

Run the backend:

```powershell
cd jchatmind
$env:JAVA_HOME="C:\Users\AA\.jdks\ms-17.0.19"
.\mvnw.cmd spring-boot:run
```

The backend runs on:

```text
http://localhost:8080
```

### Frontend

The Vite dev server proxies `/api` and `/sse` to `http://localhost:8080`.

```powershell
cd ui
npm install
npm run dev
```

The frontend runs on:

```text
http://localhost:5173
```

## Production Deployment

Build backend:

```powershell
cd jchatmind
.\mvnw.cmd clean package -DskipTests
```

Run with production profile:

```powershell
java -jar target/jchatmind-0.0.1-SNAPSHOT.jar --spring.profiles.active=prod
```

Build frontend:

```powershell
cd ui
npm ci
npm run build
```

Deploy `ui/dist` with Nginx and reverse proxy:

- `/api/` to backend `/api/`
- `/sse/` to backend `/sse/`

For SSE, disable proxy buffering:

```nginx
proxy_buffering off;
proxy_cache off;
proxy_read_timeout 3600s;
```

## Configuration Notes

Recommended production configuration uses environment variables for secrets:

```yaml
spring:
  profiles:
    active: prod

DEEPSEEK_API_KEY=your-key
EMBEDDING_API_KEY=your-key
RERANKER_API_KEY=your-key
REDIS_HOST=redis
REDIS_PORT=6379
```

Do not commit real API keys, email authorization codes, or database passwords.

## Highlights

- Multi-user Agent platform with user-level isolation.
- YAML-driven model registration with factory and registry pattern.
- Tool interface plus generic `ToolResult<T>` feedback loop.
- Hybrid RAG retrieval with vector search, BM25, filename search, RRF, and rerank.
- Redis Stream asynchronous document indexing.
- Skill system that packages prompt guidance and knowledge sources.
- SSE-based Agent state push for better chat transparency.
- Redis-backed JWT blacklist and conversation context cache.

## License

See [LICENSE](LICENSE).
