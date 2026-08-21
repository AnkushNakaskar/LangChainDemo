package com.langchain.central.resource;

import io.swagger.v3.oas.annotations.Operation;
import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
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
}
