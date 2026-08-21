package com.langchain.central.resource;

import com.langchain.central.db.MovieDataStorage;
import com.langchain.central.service.LangChainService;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import io.swagger.v3.oas.annotations.Operation;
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
            ChatModel model = OpenAiChatModel.builder()
                    .baseUrl("http://localhost:11434/v1/") // Ollama's OpenAI-compatible API endpoint
                    .modelName("llama3")                  // The model you pulled in Ollama
                    // .apiKey("sk-123") // Not strictly needed for local Ollama, but can be set to any non-empty string if the builder requires it
                    .build();

            // 2. Instantiate your custom MovieDataTool
            LangChainService movieTool = new LangChainService(new MovieDataStorage());


            MovieAssistant assistant = AiServices.builder(MovieAssistant.class)
                    .chatModel(model)
                    .tools(movieTool) // Provide your custom tool
                    .chatMemory(MessageWindowChatMemory.withMaxMessages(10)) // Keep context for 10 messages
                    .build();
            System.out.println("Inside the Langchain chat...... ");
            System.out.println("--- Movie Assistant Ready ---");
            System.out.println("Ask me about movies in my database (e.g., 'What is the genre of Inception?', 'Who directed Pulp Fiction?'). Type 'exit' to quit.");
            String assistantResponse = assistant.chat(event);
            System.out.println("Assistant: " + assistantResponse);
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
