package com.langchain.central.service;

import com.google.inject.Singleton;
import com.langchain.central.db.MovieDataStorage;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * @author ankush.nakaskar
 */
@Slf4j
@Singleton
@RequiredArgsConstructor
public class LangChainService {

    private final MovieDataStorage movieDataStorage;

    public void process() {
        log.info("Service log in langchain service...!!!");
    }

    @Tool("Get the genre of a specific movie")
    public String getMovieGenre(@P("The title of the movie") String movieTitle) {
        System.out.println("--- Tool called: getMovieGenre for movie: " + movieTitle + " ---");
        return movieDataStorage.getMovieAttribute(movieTitle, "genre");
    }

    @Tool("Get the director of a specific movie")
    public String getMovieDirector(@P("The title of the movie") String movieTitle) {
        System.out.println("--- Tool called: getMovieDirector for movie: " + movieTitle + " ---");
        return movieDataStorage.getMovieAttribute(movieTitle, "director");
    }

    @Tool("Get the release year of a specific movie")
    public String getMovieReleaseYear(@P("The title of the movie") String movieTitle) {
        System.out.println("--- Tool called: getMovieReleaseYear for movie: " + movieTitle + " ---");
        return movieDataStorage.getMovieAttribute(movieTitle, "release_year");
    }

    @Tool("List all movie titles available in the database")
    public String listAllMovies() {
        System.out.println("--- Tool called: listAllMovies ---");
        return String.join(", ", movieDataStorage.getAllMovies());
    }

}
