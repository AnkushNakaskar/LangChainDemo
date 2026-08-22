package com.langchain.central.service.tool;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolExecutor;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Builds the tool map handed to {@code AiServices}, wrapping each executor so that arguments are
 * repaired by {@link ToolArgumentSanitizer} before they are bound to method parameters.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolExecutors {

    /**
     * @param toolServices objects carrying {@code @Tool} annotated methods
     * @return specification to executor map, ready for {@code AiServices.tools(Map)}
     */
    public static Map<ToolSpecification, ToolExecutor> from(final Collection<?> toolServices) {
        final Map<ToolSpecification, ToolExecutor> tools = new LinkedHashMap<>();
        log.info("from {} to {}", toolServices.size(), toolServices);
        for (final Object toolService : toolServices) {
            for (final ToolSpecification specification :
                    ToolSpecifications.toolSpecificationsFrom(toolService)) {

                final Method method = findToolMethod(toolService, specification.name());
                if (method == null) {
                    log.warn("No method found for tool {} on {}",
                            specification.name(), toolService.getClass().getSimpleName());
                    continue;
                }
                tools.put(specification,
                        sanitizing(new DefaultToolExecutor(toolService, method),
                                parameterNamesOf(specification)));
            }
        }
        return tools;
    }

    /** @return the tool's declared parameter names, in declaration order */
    private static List<String> parameterNamesOf(final ToolSpecification specification) {
        final JsonObjectSchema parameters = specification.parameters();
        if (parameters == null || parameters.properties() == null) {
            return List.of();
        }
        return List.copyOf(parameters.properties().keySet());
    }

    /** Delegates to the real executor after rewriting the arguments. */
    private static ToolExecutor sanitizing(final ToolExecutor delegate,
                                           final List<String> parameterNames) {
        return (request, memoryId) -> delegate.execute(rewrite(request, parameterNames), memoryId);
    }

    private static ToolExecutionRequest rewrite(final ToolExecutionRequest request,
                                                final List<String> parameterNames) {
        final String sanitized = ToolArgumentSanitizer.sanitize(request.arguments(), parameterNames);
        if (sanitized == null || sanitized.equals(request.arguments())) {
            return request;
        }
        log.info("Repaired arguments for tool {}: {} -> {}",
                request.name(), request.arguments(), sanitized);
        return ToolExecutionRequest.builder()
                .id(request.id())
                .name(request.name())
                .arguments(sanitized)
                .build();
    }

    private static Method findToolMethod(final Object toolService, final String toolName) {
        for (final Method method : toolService.getClass().getDeclaredMethods()) {
            final Tool annotation = method.getAnnotation(Tool.class);
            if (annotation != null && toolNameOf(method, annotation).equals(toolName)) {
                return method;
            }
        }
        return null;
    }

    /** langchain4j names a tool by {@code @Tool(name)} when set, otherwise by the method name. */
    private static String toolNameOf(final Method method, final Tool annotation) {
        return annotation.name().isEmpty() ? method.getName() : annotation.name();
    }
}
