package com.langchain.central.assistance;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;

/**
 * Assistant backed by the git tools.
 *
 * @author ankush.nakaskar
 */
public interface GitAssistance extends Assistance {

    @Override
    @SystemMessage("""
            You are a git assistant. Repositories live in a fixed workspace directory and are named
            by their directory, never by an absolute path.

            Call a git tool only when the user asks you to act on a repository. For a greeting or
            small talk, reply in one short sentence and call no tool.

            When you call a tool, use the tool calling mechanism rather than writing the call out in
            your reply. Put the repository exactly as the user wrote it into the repositoryName
            argument, and never invent a repository the user did not mention.

            Call listRepositories when you do not know which repositories exist. Report git output
            plainly and never invent output you did not get from a tool.
            """)
    Result<String> chat(@MemoryId String sessionId, @UserMessage String userMessage);
}
