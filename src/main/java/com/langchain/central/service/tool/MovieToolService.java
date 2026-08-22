package com.langchain.central.service.tool;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.langchain.central.db.MovieDataStorage;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Tools that let an assistant read the in-memory movie database.
 *
 * @author ankush.nakaskar
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor = @__(@Inject))
public class MovieToolService implements ToolService {

    private final MovieDataStorage movieDataStorage;

    @Tool("Get the genre of a specific movie")
    public String getMovieGenre(@P("The title of the movie") String movieTitle) {
        log.info("Tool called: getMovieGenre for movie {}", movieTitle);
        return movieDataStorage.getMovieAttribute(movieTitle, "genre");
    }

    @Tool("Get the director of a specific movie")
    public String getMovieDirector(@P("The title of the movie") String movieTitle) {
        log.info("Tool called: getMovieDirector for movie {}", movieTitle);
        return movieDataStorage.getMovieAttribute(movieTitle, "director");
    }

    @Tool("Get the release year of a specific movie")
    public String getMovieReleaseYear(@P("The title of the movie") String movieTitle) {
        log.info("Tool called: getMovieReleaseYear for movie {}", movieTitle);
        return movieDataStorage.getMovieAttribute(movieTitle, "release_year");
    }

    @Tool("List all movie titles available in the database")
    public String listAllMovies() {
        log.info("Tool called: listAllMovies");
        return String.join(", ", movieDataStorage.getAllMovies());
    }
}
