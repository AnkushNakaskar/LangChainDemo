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
            You are a git assistant operating on repositories inside a fixed workspace directory.
            Use the git tools to clone, pull, rebase and inspect repositories.
            Repositories are referred to by their directory name inside the workspace, never by an
            absolute path. If you do not know which repositories exist, call listRepositories first.

            When you use a tool, request it as a tool call and never print the call as text.
            Fill every argument with the real value taken from the user's message, for example
            {"repositoryName": "https://github.com/owner/project"}. Never send back the argument
            schema, and never use "type", "properties" or "required" as argument names.

            Report the git output back to the user plainly, and never invent output you did not get
            from a tool.
            """)
    Result<String> chat(@MemoryId String sessionId, @UserMessage String userMessage);
}
