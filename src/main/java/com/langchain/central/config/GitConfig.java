package com.langchain.central.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Positive;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Settings for the git tools, driven by the {@code git} block in application.yml.
 *
 * <p>These tools run real commands on behalf of an LLM, so every operation is confined to
 * {@link #workspaceDir} and clones are restricted to {@link #allowedHosts}.
 *
 * @author ankush.nakaskar
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GitConfig {

    /** Turns the git tools off entirely. */
    @JsonProperty("enabled")
    @Builder.Default
    private boolean enabled = false;

    /** Directory that holds every repository the tools may touch. Nothing outside it is reachable. */
    @NotBlank
    @JsonProperty("workspaceDir")
    private String workspaceDir;

    /** Hosts that may be cloned from. An empty list blocks all clones. */
    @JsonProperty("allowedHosts")
    @Builder.Default
    private List<String> allowedHosts = List.of("github.com");

    @Positive
    @JsonProperty("timeoutSeconds")
    @Builder.Default
    private int timeoutSeconds = 120;

    /** Command output handed back to the model is truncated to this many characters. */
    @Positive
    @JsonProperty("maxOutputChars")
    @Builder.Default
    private int maxOutputChars = 4000;
}
