package com.langchain.central.assistance;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;

/**
 * Assistant backed by Git operation tools.
 *
 * @author ankush.nakaskar
 */
public interface GitAssistance extends Assistance {

    @Override
    @SystemMessage("""
        CRITICAL RULE: DO NOT CALL ANY TOOLS unless the user explicitly mentions Git, repositories, branches, or code operations.
        
        For greetings, small talk, or generic questions (e.g., "hi", "how are you"), respond strictly in plain text without using tools.
        
        You are a helpful Git assistant.
        When a Git operation IS requested, pass arguments directly.
        Once a tool has answered, summarize the operation result in one or two clear English sentences.
        Never answer with JSON.
        """)
    Result<String> chat(@MemoryId String sessionId, @UserMessage String userMessage);
}