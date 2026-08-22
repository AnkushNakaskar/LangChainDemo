package com.langchain.central.resource;

import com.langchain.central.db.MovieDataStorage;
import com.langchain.central.service.LangChainService;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import io.swagger.v3.oas.annotations.Operation;
import java.time.Duration;
import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;

/**
 * @author ankush.nakaskar
 */
@Slf4j
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Path("/langchain")
public class LangChainResource {

    /** OpenAI-compatible endpoint exposed by the local Ollama / llama.cpp server. */
    private static final String BASE_URL =
            System.getenv().getOrDefault("LLM_BASE_URL", "http://localhost:11434/v1");

    /** Local GGUF model served by Ollama (unsloth/Llama-3.2-1B-Instruct-GGUF). */
    private static final String MODEL_NAME =
            System.getenv().getOrDefault("LLM_MODEL_NAME",
                    "hf.co/unsloth/Llama-3.2-1B-Instruct-GGUF:UD-Q4_K_XL");

    private final MovieAssistant assistant;

    public LangChainResource() {
        final ChatModel model = OpenAiChatModel.builder()
                .baseUrl(BASE_URL)
                .modelName(MODEL_NAME)
                .apiKey("not-needed") // local server ignores it, but the client requires a value
                .temperature(0.0)
                .timeout(Duration.ofMinutes(2))
                .logRequests(true)
                .logResponses(true)
                .build();

        this.assistant = AiServices.builder(MovieAssistant.class)
                .chatModel(model)
                .tools(new LangChainService(new MovieDataStorage()))
                .chatMemory(MessageWindowChatMemory.withMaxMessages(10))
                .build();
    }

    @GET
    @Path("/{event}")
    @Operation(summary = "API to test oLangchain ")
    public Response testLangChain(@PathParam("event") final String event) {
        log.info("Langchain testing is  {}","start");
        try{
            System.out.println("Inside the Langchain...... ");
            return Response.ok().entity("Success").build();
        }finally {
            log.info("langchain is  {}","value");
        }
    }


    @POST
    @Path("/chat/{event}")
    @Operation(summary = "API to chat with Langchain ")
    public Response chatWithLangChain(@PathParam("event") final String event) {
        log.info("chatting with langchain  is  {}","start");
        try{
            log.info("Using local model {} at {}", MODEL_NAME, BASE_URL);
            String assistantResponse = assistant.chat(event);
            log.info("Assistant: {}", assistantResponse);
            return Response.ok().entity("Success : "+ assistantResponse).build();
        } catch (Exception e) {
            log.error("chatting with langchain  is  {}","value",e);
            throw new RuntimeException(e);
        }finally {
            log.info("langchain is  {}","value");
        }
    }


    interface MovieAssistant {
        String chat(String userMessage);
    }

}
