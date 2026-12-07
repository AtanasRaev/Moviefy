package com.moviefy.service.scheduling;

import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieApiByIdResponseDTO;
import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieApiDTO;
import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieResponseApiDTO;
import com.moviefy.database.model.entity.media.Movie;

import java.time.LocalDate;
import java.util.List;

/** Builders for TMDB DTOs and entities used by the pipeline unit tests. */
public final class TmdbFixtures {
    private TmdbFixtures() {
    }

    /** A list-item that passes {@code MediaValidationUtil} (released yesterday, popular enough). */
    public static MovieApiDTO listItem(long id, int votes, double popularity) {
        MovieApiDTO dto = new MovieApiDTO();
        dto.setId(id);
        dto.setTitle("Movie " + id);
        dto.setOverview("Overview " + id);
        dto.setPosterPath("/p" + id + ".jpg");
        dto.setBackdropPath("/b" + id + ".jpg");
        dto.setVoteCount(votes);
        dto.setPopularity(popularity);
        dto.setReleaseDate(LocalDate.now().minusDays(1));
        return dto;
    }

    public static MovieResponseApiDTO page(MovieApiDTO... items) {
        MovieResponseApiDTO page = new MovieResponseApiDTO();
        page.setResults(List.of(items));
        return page;
    }

    public static MovieApiByIdResponseDTO details(long id, int runtime, LocalDate releaseDate) {
        MovieApiByIdResponseDTO dto = new MovieApiByIdResponseDTO();
        dto.setId(id);
        dto.setTitle("Movie " + id);
        dto.setRuntime(runtime);
        dto.setReleaseDate(releaseDate);
        dto.setVoteCount(100);
        dto.setPopularity(10.0);
        dto.setVoteAverage(7.0);
        return dto;
    }

    public static Movie movie(long id, long apiId) {
        Movie movie = new Movie();
        movie.setId(id);
        movie.setApiId(apiId);
        movie.setTitle("Local " + apiId);
        return movie;
    }
}
