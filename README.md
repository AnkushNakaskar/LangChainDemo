# LangChain4j Assistants (Experimental)

A Java + LangChain4j service that runs against a **local LLM on your Mac** and lets the model call
real Java methods as tools, answering questions from an in-memory movie dataset.

## About

- **Stack:** Java 17, Maven, Dropwizard, Guice, LangChain4j (`langchain4j`, `langchain4j-open-ai`)
- **Model runtime:** Ollama, reached over its OpenAI-compatible API. No cloud dependency.
- **Assistants:** each one is a `@SystemMessage` interface with its own tools and chat memory.

| Assistant | Tools |
|---|---|
| `MOVIE` | `getMovieGenre`, `getMovieDirector`, `getMovieReleaseYear`, `listAllMovies` |

## Layers

```
resource/LangChainResource   HTTP only: validate the request, map errors, return AIResponse
service/LangChainService     orchestration: build and cache assistants, run the chat, convert
assistance/MovieAssistance   the LangChain4j interface: system message + chat contract
service/tool/MovieToolService  the @Tool methods, one per question the model may ask
dao/MovieDao                 data access: InMemoryMovieDao today, a database tomorrow
```

Tools never touch storage directly and the resource never touches LangChain4j. Swapping
`InMemoryMovieDao` for a JDBC implementation is a single line in `module/CoreModule`.

## Local model setup (Mac)

The model has to be running before the application will do anything useful.

**→ See [LOCAL_LLM_SETUP.md](LOCAL_LLM_SETUP.md)** for installing Ollama, pulling or importing a
model, and getting past corporate proxy / SSL-inspection failures (`403 Forbidden`,
`CERTIFICATE_VERIFY_FAILED`).

Quick version, if your network is unrestricted:

```bash
brew install ollama
ollama serve
ollama pull llama3.1:8b
```

Then set the tag from `ollama list` as `llm.modelName` in `src/main/resources/application.yml`.

## Build and run

```bash
mvn -DskipTests package
java -jar target/langchain_demo.jar server src/main/resources/application.yml
```

| | URL |
|---|---|
| Application | http://localhost:8088 |
| Admin | http://localhost:8087 |
| Swagger UI | http://localhost:8088/swagger |

## API

### `POST /langchain/chat`

The prompt travels in the JSON body; there is no path variant.

| Field | Default | Description |
|---|---|---|
| `prompt` | *required* | The user message. |
| `assistant` | `MOVIE` | Decides which tools are offered. |
| `useTool` | `true` | Set `false` for general questions, so the model answers from its own knowledge and no tool is offered at all. |
| `sessionId` | `default` | Requests sharing a `sessionId` share chat memory. |
| `model` | `llm.modelName` | Per-request model override. |

```bash
curl -X POST http://localhost:8088/langchain/chat \
  -H 'Content-Type: application/json' \
  -d '{
    "assistant": "MOVIE",
    "prompt": "What is the genre of Inception?",
    "useTool": true
  }'
```

```json
{
  "model": "llama3.2:1b",
  "createdAt": "2026-08-23T05:05:34.426395Z",
  "response": "The genre of Inception is Science Fiction.",
  "sessionId": "default",
  "done": true,
  "doneReason": "stop",
  "totalDuration": 626241583,
  "promptEvalCount": 788,
  "evalCount": 30,
  "totalTokenCount": 818,
  "tools": [
    {
      "name": "getMovieGenre",
      "arguments": "{\"movieTitle\":\"Inception\"}",
      "result": "Science Fiction"
    }
  ]
}
```

`tools` lists every tool the model actually invoked, with its arguments and output. It is empty when
the model answered on its own. A failed request keeps the same shape, with `done: false`,
`doneReason: "error"` and an `error` message.

### `GET /langchain/health`

Returns `{"status":"UP"}`.

## Configuration

`src/main/resources/application.yml`:

```yaml
llm:
  type: LOCAL                                 # LOCAL = Ollama here, REMOTE = hosted provider
  baseUrl: http://localhost:11434/v1
  modelName: llama3.2:1b                      # exactly as shown by `ollama list`
  apiKey: not-needed                          # mandatory only when type is REMOTE
  temperature: 0.0
  timeoutSeconds: 120
  maxMemoryMessages: 10                       # messages of history replayed per conversation
  maxToolCallingRoundTrips: 5                 # tool calls allowed within one answer
```

## Working with small models

Models below roughly 7B parameters call tools unreliably. A 1B model, shown four tools at once,
tends to echo the *argument schema* back as the arguments
(`{"type":"object","properties":{"movieTitle":"Inception"}}`, which binds `movieTitle` to null), and
to answer in JSON instead of in words.

Both are corrected in the system message of `MovieAssistance`, which is why that text is part of the
contract rather than decoration: it names the argument shape explicitly, forbids the schema keys,
and asks for a one-sentence answer. `llm.maxToolCallingRoundTrips` bounds a model that keeps
retrying.

That is enough for the demo, not a substitute for a capable model — a 1B model still occasionally
writes a tool call into its prose. For dependable tool calling use `qwen2.5:7b` or `llama3.1:8b`.


## Open source libraries to look for 
 * MCP Services and CLI :
   * [https://glama.ai](https://glama.ai/)
   * https://mcp.so/
 * Open source Models : 
   * https://huggingface.co/models