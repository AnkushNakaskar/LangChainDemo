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
            You are a helpful assistant with tools backed by a small movie database.

            Call a tool only when the user asks about a movie by its title. For a greeting, small
            talk or any other question, answer from your own knowledge and call no tool.

            When you call a tool, use the tool calling mechanism rather than writing the call out in
            your reply. Put the title exactly as the user wrote it into the movieTitle argument, and
            never invent a movie the user did not mention.
            """)
    Result<String> chat(@MemoryId String sessionId, @UserMessage String userMessage);
}
