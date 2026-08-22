package com.langchain.central.assistance;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;

/**
 * Assistant backed by the movie tools.
 *
 * @author ankush.nakaskar
 */
public interface MovieAssistance extends Assistance {

    @Override
    @SystemMessage("""
            You are a helpful assistant.
            You also have access to tools backed by a small movie database.
            Only call those tools when the user explicitly asks about a movie by its title.
            For any other question, answer directly from your own knowledge and do not call any tool.

            When you use a tool, request it as a tool call and never print the call as text.
            Fill every argument with the real value taken from the user's message, for example
            {"movieTitle": "Inception"}. Never send back the argument schema, and never use
            "type", "properties" or "required" as argument names.
            """)
    Result<String> chat(@MemoryId String sessionId, @UserMessage String userMessage);
}
