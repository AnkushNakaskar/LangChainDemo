package com.langchain.central.db;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * @author ankush.nakaskar
 */

public class MovieDataStorage {

    // In-memory movie database
    private final Map<String, Map<String, String>> movieDatabase = Map.of(
            "Inception", Map.of(
                    "genre", "Science Fiction",
                    "director", "Christopher Nolan",
                    "release_year", "2010"
            ),
            "Pulp Fiction", Map.of(
                    "genre", "Crime",
                    "director", "Quentin Tarantino",
                    "release_year", "1994"
            ),
            "The Matrix", Map.of(
                    "genre", "Science Fiction",
                    "director", "The Wachowskis",
                    "release_year", "1999"
            ),
            "Forrest Gump", Map.of(
                    "genre", "Drama",
                    "director", "Robert Zemeckis",
                    "release_year", "1994"
            )
    );

    public String getMovieAttribute(String movieTitle, String attributeName) {
        if (movieTitle == null || movieTitle.isBlank()) {
            return "No movie title was provided.";
        }
        return Optional.ofNullable(movieDatabase.get(movieTitle))
                .map(data -> data.get(attributeName))
                .orElse("Movie not found or attribute not available.");
    }


    public Collection<String> getAllMovies() {
        return movieDatabase.keySet();
    }
}
