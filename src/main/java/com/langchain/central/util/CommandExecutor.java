package com.langchain.central.util;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;

/**
 * Runs an external command and captures its output.
 *
 * <p>The command is always passed as an argument list straight to {@link ProcessBuilder}, never
 * through a shell, so nothing in the arguments can be interpreted as shell syntax.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class CommandExecutor {

    @Value
    public static class CommandResult {
        int exitCode;
        String output;
        boolean timedOut;

        public boolean isSuccess() {
            return !timedOut && exitCode == 0;
        }
    }

    /**
     * @param workingDir     directory the command runs in
     * @param timeout        how long to wait before the process is destroyed
     * @param maxOutputChars output longer than this is truncated
     * @param command        executable plus arguments, passed through without shell interpretation
     */
    public static CommandResult run(final Path workingDir,
                                    final Duration timeout,
                                    final int maxOutputChars,
                                    final List<String> command) {
        log.info("Executing command {} in {}", command, workingDir);

        File outputFile = null;
        Process process = null;
        try {
            outputFile = File.createTempFile("cmd-output-", ".log");

            final ProcessBuilder processBuilder = new ProcessBuilder(command)
                    .directory(workingDir.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(outputFile);

            // never block waiting for credentials on an interactive prompt
            final Map<String, String> env = processBuilder.environment();
            env.put("GIT_TERMINAL_PROMPT", "0");
            env.put("GIT_ASKPASS", "echo");
            env.put("SSH_ASKPASS", "echo");
            env.put("GCM_INTERACTIVE", "never");

            process = processBuilder.start();
            process.getOutputStream().close();

            final boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
                return new CommandResult(-1, truncate(read(outputFile), maxOutputChars), true);
            }
            return new CommandResult(process.exitValue(),
                    truncate(read(outputFile), maxOutputChars), false);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return new CommandResult(-1, "Command was interrupted.", false);
        } catch (IOException e) {
            log.error("Failed to execute command {}", command, e);
            return new CommandResult(-1, "Failed to execute command: " + e.getMessage(), false);
        } finally {
            if (outputFile != null && !outputFile.delete()) {
                outputFile.deleteOnExit();
            }
        }
    }

    private static String read(final File file) throws IOException {
        return Files.readString(file.toPath(), StandardCharsets.UTF_8);
    }

    private static String truncate(final String value, final int maxChars) {
        if (value == null) {
            return "";
        }
        final String trimmed = value.strip();
        if (trimmed.length() <= maxChars) {
            return trimmed;
        }
        return trimmed.substring(0, maxChars) + "\n... (output truncated)";
    }
}
