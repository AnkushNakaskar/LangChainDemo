# LangChain4j Documentation ChatBot (Experimental)

A minimal Java + LangChain4j chatbot that can use a **local LLM on Mac** and call tools over an in-memory movie dataset.

## About

- **Stack:** Java 17, Maven, LangChain4j (`langchain4j`, `langchain4j-open-ai`)
- **Model runtime:** Ollama (local, no cloud dependency for inference)
- **Use case:** Ask chat questions; assistant can call tool methods (genre/director/year/list movies) from in-memory map data.

## Local model setup (Mac)

Based on the local-first flow from the referenced Medium post:

1. Install Ollama.
2. Pull a model (example):
   ```bash
   ollama pull llama3.1:8b
   ```
3. Start/verify Ollama is running:
   ```bash
   ollama list
   curl http://localhost:11434/v1/
   ```

## Maven project setup

Use JDK 17+ and include LangChain4j dependencies in `pom.xml` (already present in this repo):

```xml
<dependency>
  <groupId>dev.langchain4j</groupId>
  <artifactId>langchain4j</artifactId>
  <version>1.19.0</version>
</dependency>
<dependency>
  <groupId>dev.langchain4j</groupId>
  <artifactId>langchain4j-open-ai</artifactId>
  <version>1.19.0</version>
</dependency>
```

Connect LangChain4j to local Ollama using base URL:

`http://localhost:11434/v1/`

## Run

```bash
mvn clean compile exec:java -Dexec.mainClass="com.langchain.central.LangchainApp"
```