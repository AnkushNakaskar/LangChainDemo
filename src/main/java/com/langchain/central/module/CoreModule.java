package com.langchain.central.module;

import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.google.inject.multibindings.Multibinder;
import com.google.inject.name.Names;
import com.langchain.central.BasicConfiguration;
import com.langchain.central.config.GitConfig;
import com.langchain.central.config.LLMConfig;
import com.langchain.central.service.LangChainService;
import com.langchain.central.service.tool.GitToolService;
import com.langchain.central.service.tool.MovieToolService;
import com.langchain.central.service.tool.ToolService;

/**
 * @author ankush.nakaskar
 */
public class CoreModule extends AbstractModule {

    @Override
    protected void configure() {
        // each named set is offered as callable tools to the matching assistant
        Multibinder.newSetBinder(binder(), ToolService.class,
                        Names.named(LangChainService.MOVIE_TOOLS))
                .addBinding().to(MovieToolService.class);

        Multibinder.newSetBinder(binder(), ToolService.class,
                        Names.named(LangChainService.GIT_TOOLS))
                .addBinding().to(GitToolService.class);
    }

    /** Exposes the {@code llm} block of application.yml to services. */
    @Provides
    @Singleton
    public LLMConfig llmConfig(final BasicConfiguration configuration) {
        return configuration.getLlm();
    }

    /** Exposes the {@code git} block of application.yml to the git tools. */
    @Provides
    @Singleton
    public GitConfig gitConfig(final BasicConfiguration configuration) {
        return configuration.getGit();
    }

}
