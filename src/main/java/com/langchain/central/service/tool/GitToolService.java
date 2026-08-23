package com.langchain.central.service.tool;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.langchain.central.config.GitConfig;
import com.langchain.central.util.CommandExecutor;
import com.langchain.central.util.CommandExecutor.CommandResult;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;

/**
 * Tools that run git commands inside a fixed workspace directory.
 *
 * <p>These execute real processes on behalf of a language model, so every argument is validated
 * before use:
 * <ul>
 *   <li>repository names and refs must match a conservative character set,</li>
 *   <li>no argument may start with {@code -}, which would otherwise be read as a git option,</li>
 *   <li>resolved paths must stay inside the configured workspace,</li>
 *   <li>clone URLs must point at an allow-listed host.</li>
 * </ul>
 * Commands are handed to {@link ProcessBuilder} as an argument list, never to a shell.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@Singleton
public class GitToolService implements ToolService {

    /** Repository directory names: a single path segment, no dots-only navigation. */
    private static final Pattern REPO_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$");

    /** Branch and remote names. Slashes are allowed for refs such as feature/login. */
    private static final Pattern REF_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._/-]{0,99}$");

    private final GitConfig gitConfig;
    private final Path workspace;

    @Inject
    public GitToolService(final GitConfig gitConfig) {
        this.gitConfig = gitConfig;
        this.workspace = Paths.get(gitConfig.getWorkspaceDir()).toAbsolutePath().normalize();
    }

    @Tool("Clone a git repository into the workspace. Returns the git output.")
    public String gitClone(@P("HTTPS url of the repository to clone") String repositoryUrl) {
        if (!gitConfig.isEnabled()) {
            return "Git tools are disabled.";
        }
        if (!isValidRepositoryUrl(repositoryUrl)) {
            return "Rejected: repository url is not a permitted https url. Allowed hosts: "
                    + gitConfig.getAllowedHosts();
        }

        final String directoryName = directoryNameFrom(repositoryUrl);
        if (directoryName == null) {
            return "Rejected: could not derive a safe directory name from '" + repositoryUrl + "'.";
        }

        final Path target = resolveInWorkspace(directoryName);
        if (target == null) {
            return "Rejected: directory name escapes the workspace.";
        }
        if (Files.exists(target)) {
            return "Directory '" + directoryName + "' already exists in the workspace.";
        }
        if (!ensureWorkspaceExists()) {
            return "Could not create the git workspace directory.";
        }
        return execute(workspace, List.of("git", "clone", "--", repositoryUrl, directoryName));
    }

    @Tool("Run git pull in a repository that is already in the workspace. Returns the git output.")
    public String gitPull(@P("Repository directory name inside the workspace, or its https url")
                          String repositoryName) {
        log.info("Tool called: gitPull for repository {}", repositoryName);
        final String name = toRepositoryName(repositoryName);
        final Path repository = validRepository(name);
        if (repository == null) {
            return repositoryProblem(repositoryName, name);
        }
        return execute(repository, List.of("git", "pull"));
    }

    @Tool("Rebase the current branch of a workspace repository onto another branch. Returns the git output.")
    public String gitRebase(@P("Repository directory name inside the workspace, or its https url")
                            String repositoryName,
                            @P("Branch to rebase onto, for example main") String ontoBranch) {
        log.info("Tool called: gitRebase for repository {}", repositoryName);
        final String name = toRepositoryName(repositoryName);
        final Path repository = validRepository(name);
        if (repository == null) {
            return repositoryProblem(repositoryName, name);
        }
        if (!REF_NAME.matcher(nullToEmpty(ontoBranch)).matches()) {
            return "Rejected: invalid branch name '" + ontoBranch + "'.";
        }
        return execute(repository, List.of("git", "rebase", "--", ontoBranch));
    }

    @Tool("Show the working tree status of a workspace repository.")
    public String gitStatus(@P("Repository directory name inside the workspace, or its https url")
                            String repositoryName) {
        log.info("Tool called: gitStatus for repository {}", repositoryName);
        final String name = toRepositoryName(repositoryName);
        final Path repository = validRepository(name);
        if (repository == null) {
            return repositoryProblem(repositoryName, name);
        }
        return execute(repository, List.of("git", "status", "--short", "--branch"));
    }

    @Tool("List the repositories currently available in the git workspace.")
    public String listRepositories() {
        log.info("Tool called: list repositories");
        if (!gitConfig.isEnabled()) {
            return "Git tools are disabled.";
        }
        if (!Files.isDirectory(workspace)) {
            return "The git workspace is empty.";
        }
        try (var entries = Files.list(workspace)) {
            final List<String> repositories = entries
                    .filter(path -> Files.isDirectory(path.resolve(".git")))
                    .map(path -> path.getFileName().toString())
                    .sorted()
                    .toList();
            return repositories.isEmpty()
                    ? "The git workspace is empty."
                    : String.join(", ", repositories);
        } catch (IOException e) {
            log.error("Unable to list the git workspace {}", workspace, e);
            return "Unable to list the git workspace: " + e.getMessage();
        }
    }

    private String execute(final Path workingDir, final List<String> command) {
        final CommandResult result = CommandExecutor.run(workingDir,
                Duration.ofSeconds(gitConfig.getTimeoutSeconds()),
                gitConfig.getMaxOutputChars(),
                command);

        if (result.isTimedOut()) {
            return "The git command timed out after " + gitConfig.getTimeoutSeconds() + " seconds.";
        }
        final String output = result.getOutput().isBlank() ? "(no output)" : result.getOutput();
        return result.isSuccess()
                ? output
                : "git exited with code " + result.getExitCode() + ":\n" + output;
    }

    /** @return the repository path, or {@code null} when the name is invalid or not a repository */
    private Path validRepository(final String repositoryName) {
        if (!gitConfig.isEnabled() || !REPO_NAME.matcher(nullToEmpty(repositoryName)).matches()) {
            log.warn("Invalid repository name '{}'", repositoryName);
            return null;
        }
        final Path repository = resolveInWorkspace(repositoryName);
        if (repository == null || !Files.isDirectory(repository.resolve(".git"))) {
            log.warn("Repository '{}' is not present in the workspace {}", repositoryName, workspace);
            return null;
        }
        return repository;
    }

    private String repositoryProblem(final String requested, final String resolvedName) {
        if (!gitConfig.isEnabled()) {
            return "Git tools are disabled.";
        }
        if (resolvedName == null || !REPO_NAME.matcher(resolvedName).matches()) {
            if (requested == null || requested.isBlank()) {
                return "No repository was supplied. Call this tool again and put the repository "
                        + "directory name or its https url directly in the repositoryName argument. "
                        + "Use listRepositories to see the available repositories.";
            }
            return "Rejected: invalid repository name '" + requested + "'.";
        }
        return "Repository '" + resolvedName + "' is not present in the workspace. "
                + "Clone it first with gitClone, or call listRepositories to see what is available.";
    }

    /**
     * Accepts either a plain directory name or the repository's https url, since a model asked to
     * "pull &lt;url&gt;" naturally passes the url. Returns {@code null} when neither form is safe.
     */
    private String toRepositoryName(final String repositoryNameOrUrl) {
        final String value = nullToEmpty(repositoryNameOrUrl).strip();
        if (value.isEmpty()) {
            return null;
        }
        if (value.contains("://")) {
            return isValidRepositoryUrl(value) ? directoryNameFrom(value) : null;
        }
        return REPO_NAME.matcher(value).matches() ? value : null;
    }

    /** Resolves a name under the workspace, returning {@code null} if it would escape it. */
    private Path resolveInWorkspace(final String name) {
        final Path resolved = workspace.resolve(name).normalize();
        return resolved.startsWith(workspace) ? resolved : null;
    }

    private boolean isValidRepositoryUrl(final String repositoryUrl) {
        if (repositoryUrl == null || repositoryUrl.isBlank() || repositoryUrl.startsWith("-")) {
            return false;
        }
        try {
            final URI uri = new URI(repositoryUrl);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                return false;
            }
            final String path = uri.getPath();
            if (path == null || path.contains("..")) {
                return false;
            }
            final String host = uri.getHost().toLowerCase(Locale.ROOT);
            return gitConfig.getAllowedHosts().stream()
                    .anyMatch(allowed -> host.equalsIgnoreCase(allowed)
                            || host.endsWith("." + allowed.toLowerCase(Locale.ROOT)));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Derives the clone target folder from the url's last path segment, so the model never has to
     * supply a directory name. Returns {@code null} when the result would not be a safe name.
     */
    private String directoryNameFrom(final String repositoryUrl) {
        String path = URI.create(repositoryUrl).getPath();
        if (path == null || path.isBlank()) {
            return null;
        }
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.endsWith(".git")) {
            name = name.substring(0, name.length() - 4);
        }
        return REPO_NAME.matcher(name).matches() ? name : null;
    }

    private boolean ensureWorkspaceExists() {
        try {
            Files.createDirectories(workspace);
            return true;
        } catch (IOException e) {
            log.error("Unable to create the git workspace {}", workspace, e);
            return false;
        }
    }

    private static String nullToEmpty(final String value) {
        return value == null ? "" : value;
    }
}
