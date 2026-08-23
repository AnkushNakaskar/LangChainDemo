# Running an LLM locally on a Mac

This guide sets up a local, offline LLM that this project talks to over Ollama's
OpenAI-compatible API. Nothing leaves your machine and no cloud subscription is involved.

The happy path follows the local-first approach described in
[How to Build a Personal AI Agent That Actually Works on Your Laptop](https://medium.com/@shahadilh18/how-to-build-a-personal-ai-agent-that-actually-works-on-your-laptop-no-cloud-required-5606db0bd46b).
If you are on a corporate Mac behind SSL inspection, that path usually breaks — jump to
[Corporate network workaround](#corporate-network-workaround), which is what this repository's
default model was installed with.

---

## 1. Prerequisites

| Requirement | Notes |
|---|---|
| macOS on Apple Silicon | Intel works but is much slower |
| Free disk space | ~1 GB for a 1B model, ~5 GB for an 8B model |
| RAM | 8 GB is enough for 1B–3B, 16 GB recommended for 8B |
| Java 17+ and Maven | Only needed to run this application |

Pick a model that fits your machine:

| Model | Size | Good for |
|---|---|---|
| `llama3.2:1b` | ~1 GB | Fast chat. Tool calling is unreliable — see the note at the end. |
| `llama3.2:3b` | ~2 GB | A reasonable balance |
| `qwen2.5:7b` / `llama3.1:8b` | ~5 GB | **Recommended.** Reliable tool calling. |

---

## 2. Install Ollama

Download the macOS app from [ollama.com/download](https://ollama.com/download) and drag it to
`/Applications`, or install with Homebrew:

```bash
brew install ollama
```

Start the background server:

```bash
ollama serve
```

Leave that running, or just launch the Ollama app — it starts the same server. Verify it is up:

```bash
curl http://localhost:11434
# Ollama is running
```

Ollama listens on **`http://localhost:11434`**. Its OpenAI-compatible endpoint, which this project
uses, is **`http://localhost:11434/v1`**.

---

## 3. Pull a model (the normal way)

```bash
ollama pull llama3.1:8b
ollama list
```

If that succeeds, skip to [step 5](#5-point-the-application-at-your-model).

If it fails with `403 Forbidden`, `certificate verify failed`, or
`this model requires a subscription`, continue below.

---

## 4. Corporate network workaround

On a managed Mac, a proxy or CASB (Zscaler, Netskope, GlobalProtect, …) intercepts HTTPS and
re-signs it with a private root CA. Ollama's registry then answers with `403`, and Python/Rust CLIs
reject the substituted certificate.

Confirm you are affected:

```bash
curl -I https://registry.ollama.ai/v2/
```

`403 Forbidden` means a middlebox is answering, not Ollama. (`200` or `401` are both fine.)

### 4a. First, rule out the easy causes

```bash
# a cloud endpoint or API key would route pulls through Ollama's paid service
unset OLLAMA_HOST OLLAMA_API_KEY

# a proxy would send the request through the corporate gateway
env | grep -i proxy
unset http_proxy https_proxy ALL_PROXY HTTP_PROXY HTTPS_PROXY

ollama pull llama3.1:8b
```

Also try signing out (`ollama logout`), restarting the Ollama app, and — if permitted — a personal
hotspot instead of the corporate network.

### 4b. Download the GGUF file with your browser

Your browser already trusts the corporate root CA, so downloads through it succeed where the CLI
fails. This is the most reliable route on a locked-down machine.

1. Open a GGUF repository on Hugging Face, for example
   [unsloth/Llama-3.2-1B-Instruct-GGUF](https://huggingface.co/unsloth/Llama-3.2-1B-Instruct-GGUF/tree/main).
2. Download a quantised file such as `Llama-3.2-1B-Instruct-Q4_K_M.gguf`.
   `Q4_K_M` is the usual size/quality compromise.
3. Register it with Ollama:

```bash
cd ~/personal_projects
mv ~/Downloads/Llama-3.2-1B-Instruct-Q4_K_M.gguf .

echo "FROM ./Llama-3.2-1B-Instruct-Q4_K_M.gguf" > Modelfile
ollama create llama3.2:1b -f Modelfile

ollama run llama3.2:1b
```

> Ollama only runs **GGUF** files. Meta's official `meta-llama/*` repositories ship `.safetensors`,
> which must be converted with `llama.cpp` first — downloading a pre-converted GGUF avoids that.

### 4c. Command-line alternatives

If you would rather stay in the terminal:

```bash
# curl, skipping certificate verification
curl -k -L -O "https://huggingface.co/unsloth/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf"
```

```bash
# or point Python at the macOS trust store, which does hold the corporate CA
export REQUESTS_CA_BUNDLE=/etc/ssl/cert.pem
export SSL_CERT_FILE=/etc/ssl/cert.pem
hf download unsloth/Llama-3.2-1B-Instruct-GGUF --include "*.gguf" --local-dir Llama-3.2-1B-GGUF
```

Notes from doing this in practice:

- `huggingface-cli` is deprecated; the current command is `hf`.
- `HF_HUB_DISABLE_SSL_VERIFY=1` only affects the old Python client. The current Rust-based `hf`
  ignores it, so use `SSL_CERT_FILE` or the browser instead.

---

## 5. Point the application at your model

Confirm the exact tag Ollama registered — the name in `ollama list` is what the API expects, and a
mismatch produces `{"error":"model 'llama3.2:1b' not found"}`:

```bash
ollama list
curl http://localhost:11434/api/tags
```

Then set that name in `src/main/resources/application.yml`:

```yaml
llm:
  type: LOCAL                                # LOCAL = Ollama on this machine
  baseUrl: http://localhost:11434/v1         # OpenAI-compatible endpoint
  modelName: llama3.2:1b                     # exactly as shown by `ollama list`
  apiKey: not-needed                         # ignored locally, but the client needs a value
  temperature: 0.0
  timeoutSeconds: 120
  maxMemoryMessages: 10
  maxToolCallingRoundTrips: 5
```

A model imported from a Hugging Face GGUF keeps its full tag, so the name can also look like
`hf.co/unsloth/Llama-3.2-1B-Instruct-GGUF:UD-Q4_K_XL` — which is this repository's default.

Setting `llm.type: REMOTE` switches to a hosted OpenAI-compatible provider; `apiKey` then becomes
mandatory.

---

## 6. Verify the model directly

Before involving the application, check Ollama itself:

```bash
curl http://localhost:11434/api/generate -d '{
  "model": "llama3.2:1b",
  "prompt": "Why is local AI better for privacy?",
  "stream": false
}'
```

And the OpenAI-compatible route this project actually uses:

```bash
curl http://localhost:11434/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{
    "model": "llama3.2:1b",
    "messages": [{"role": "user", "content": "Say hello in one sentence."}]
  }'
```

Both returning JSON means you are ready to
[start the application](README.md#build-and-run).

---

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `403 Forbidden: this model requires a subscription` | The pull is routed through Ollama's cloud. `unset OLLAMA_HOST OLLAMA_API_KEY`, `ollama logout`, retry. |
| `curl -I https://registry.ollama.ai/v2/` returns `403` | A corporate proxy is answering. Use the [browser workaround](#4b-download-the-gguf-file-with-your-browser). |
| `CERTIFICATE_VERIFY_FAILED: self-signed certificate in certificate chain` | SSL inspection. Export `SSL_CERT_FILE=/etc/ssl/cert.pem`, use `curl -k`, or download via the browser. |
| `{"error":"model '...' not found"}` | The tag does not match. Compare against `ollama list` and fix `llm.modelName`. |
| `ollama list` is empty | `ollama create` never completed. Re-run it from the folder holding the `.gguf` and `Modelfile`. |
| Connection refused on `:11434` | The server is not running. Start `ollama serve` or open the Ollama app. |
| Replies are slow or the machine swaps | The model is too large for available RAM. Drop to a smaller model or a heavier quantisation. |

---

## A note on tool calling

This application lets the model call Java methods (`getMovieGenre`, `gitPull`, …). Very small models
handle that badly: a 1B model often echoes the *argument schema* it was shown instead of real
arguments, writes the tool call into its text answer rather than emitting a proper `tool_calls`
entry, or calls a tool for a plain greeting with arguments it invented on the spot.

The application handles all three — see `ToolArgumentSanitizer`, `TextToolCallParser` and
`ToolCallGuard` — so a 1B model works well enough for a demo. For dependable behaviour, use a 7B or
8B model:

```bash
ollama pull qwen2.5:7b
```

and set `llm.modelName: qwen2.5:7b`.
