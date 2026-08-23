# LangChain4j Assistants (Experimental)

A Java + LangChain4j service that runs against a **local LLM on your Mac** and lets the model call
real Java methods as tools — querying an in-memory movie dataset, or running git commands inside a
sandboxed workspace.

## About

- **Stack:** Java 17, Maven, Dropwizard, Guice, LangChain4j (`langchain4j`, `langchain4j-open-ai`)
- **Model runtime:** Ollama, reached over its OpenAI-compatible API. No cloud dependency.
- **Assistants:** each one is a `@SystemMessage` interface with its own tools and chat memory.

| Assistant | Tools |
|---|---|
| `MOVIE` | `getMovieGenre`, `getMovieDirector`, `getMovieReleaseYear`, `listAllMovies` |
| `GIT` | `gitClone`, `gitPull`, `gitRebase`, `gitStatus`, `listRepositories` |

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

## Chat API

`POST /langchain/chat`

| Field | Default | Description |
|---|---|---|
| `prompt` | *required* | The user message. |
| `assistant` | `MOVIE` | `MOVIE` or `GIT`. Decides which tools are offered. |
| `useTool` | `true` | Set `false` for general questions, so the model answers from its own knowledge. |
| `sessionId` | `default` | Requests sharing a `sessionId` share chat memory. |
| `model` | `llm.modelName` | Per-request model override. |

Ask about a movie:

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
  "response": "The genre of Inception is Science Fiction.",
  "sessionId": "default",
  "done": true,
  "tools": [
    {
      "name": "getMovieGenre",
      "arguments": "{\"movieTitle\":\"Inception\"}",
      "result": "Science Fiction"
    }
  ]
}
```

Run a git command:

```bash
curl -X POST http://localhost:8088/langchain/chat \
  -H 'Content-Type: application/json' \
  -d '{
    "assistant": "GIT",
    "prompt": "Please pull https://github.com/AnkushNakaskar/LangChainDemo",
    "useTool": true
  }'
```

The `tools` array lists every tool the model actually invoked, with its arguments and output. It is
absent when the model answered on its own.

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

git:
  enabled: true
  workspaceDir: /tmp/langchain-git-workspace  # git tools cannot escape this directory
  allowedHosts:
    - github.com                              # clone urls must point at an allow-listed host
  timeoutSeconds: 120
  maxOutputChars: 4000
```

The git tools execute real commands on your machine, so every argument is validated: repository
names and refs must match a conservative pattern, no argument may start with `-`, resolved paths
must stay inside `workspaceDir`, and clone urls must use `https` against an allow-listed host.
Commands go to `ProcessBuilder` as an argument list, never through a shell.

## Working with small models

Models below roughly 7B parameters call tools unreliably. Four failure modes show up constantly,
and all of them are handled:

- **Schema echoed as arguments** — the model returns `{"type":"function","properties":"Inception"}`
  instead of `{"movieTitle":"Inception"}`. `ToolArgumentSanitizer` unwraps the envelope and re-keys
  the values by the tool's real parameter names.
- **Tool call written as prose** — the model puts the call in its text answer instead of in
  `tool_calls`, so LangChain4j never executes it. `TextToolCallParser` recovers the call, runs it,
  and feeds the result back to the model.
- **Tool called for a greeting, with invented arguments** — asked only "Hi", a 1B model calls
  `gitStatus` with no repository and then retries with a made-up one such as
  `https://github.com/user/repo`. `ToolCallGuard` refuses a call whose required argument is missing,
  or whose value appears in none of the session's recent prompts (`PromptHistory`), and nothing is
  executed. Once a call has been refused, an argument-less listing is refused for the rest of the
  turn as well, since its output is only ever used to invent the next argument.
- **The answer that follows such a turn** — a refused model writes nonsense like
  `git config --get user.name`, or another tool call in JSON. When no tool call in a turn survived
  the guard, the question is put again to an assistant that has no tools at all, and that answer is
  returned instead; `llm.maxToolCallingRoundTrips` keeps the refused model from spending a hundred
  rounds getting there.

These are a safety net, not a substitute for a capable model. For dependable tool calling use
`qwen2.5:7b` or `llama3.1:8b`.
