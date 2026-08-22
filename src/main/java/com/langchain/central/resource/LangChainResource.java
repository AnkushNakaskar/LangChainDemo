package com.langchain.central.resource;

import com.google.inject.Inject;
import com.langchain.central.model.AIRequest;
import com.langchain.central.model.AIResponse;
import com.langchain.central.service.LangChainService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import javax.validation.Valid;
import javax.validation.constraints.NotNull;
import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * @author ankush.nakaskar
 */
@Slf4j
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Path("/langchain")
@RequiredArgsConstructor(onConstructor = @__(@Inject))
public class LangChainResource {

    private final LangChainService langChainService;

    @GET
    @Path("/{event}")
    @Operation(summary = "API to test oLangchain ")
    public Response testLangChain(@PathParam("event") final String event) {
        log.info("Langchain testing is  {}", "start");
        try {
            langChainService.process();
            return Response.ok().entity("Success").build();
        } finally {
            log.info("langchain is  {}", "value");
        }
    }

    @POST
    @Path("/chat")
    @Operation(summary = "API to chat with Langchain ")
    @RequestBody(description = "Prompt, and optionally a model override and a sessionId")
    public AIResponse chatWithLangChain(@Valid @NotNull final AIRequest request) {
        log.info("chatting with langchain  is  {}", "start");
        try {
            final AIResponse response = langChainService.chat(request);
            log.info("Assistant responded with {} characters",
                    response.getResponse() == null ? 0 : response.getResponse().length());
            return response;
        } catch (Exception e) {
            log.error("chatting with langchain failed for prompt {}", request.getPrompt(), e);
            return AIResponse.builder()
                    .model(request.getModel())
                    .sessionId(request.getSessionId())
                    .done(false)
                    .doneReason("error")
                    .error(e.getMessage())
                    .build();
        } finally {
            log.info("langchain is  {}", "value");
        }
    }
}
