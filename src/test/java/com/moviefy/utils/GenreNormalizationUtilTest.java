package com.moviefy.utils;

import com.moviefy.service.genre.movieGenre.MovieGenreService;
import com.moviefy.service.genre.seriesGenre.SeriesGenreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("GenreNormalizationUtil – съпоставяне на жанрове филми/сериали")
class GenreNormalizationUtilTest {

    @Mock
    private MovieGenreService movieGenreService;
    @Mock
    private SeriesGenreService seriesGenreService;

    private GenreNormalizationUtil util;

    @BeforeEach
    void setUp() {
        util = new GenreNormalizationUtil(movieGenreService, seriesGenreService);
    }

    @Test
    void movieGenresAreLowerCased() {
        assertThat(util.processMovieGenres(List.of("Action", "DRAMA"))).containsExactly("action", "drama");
        verifyNoInteractions(movieGenreService);
    }

    @Test
    void emptyMovieGenresMeanAllGenres() {
        when(movieGenreService.getAllGenresNames()).thenReturn(List.of("Comedy", "Horror"));

        assertThat(util.processMovieGenres(null)).containsExactly("comedy", "horror");
        assertThat(util.processMovieGenres(List.of())).containsExactly("comedy", "horror");
    }

    @Test
    void movieGenresAreMappedToCombinedTmdbSeriesGenres() {
        List<String> result = util.processSeriesGenres(
                List.of("Action", "Adventure", "Science Fiction", "War", "Drama"));

        assertThat(result).containsExactlyInAnyOrder(
                "action & adventure", "sci-fi & fantasy", "war & politics", "drama");
    }

    @Test
    void combinedSeriesGenreIsAddedOnlyOnce() {
        assertThat(util.getSeriesLowerCaseGenres(List.of("Fantasy")))
                .containsExactly("sci-fi & fantasy");
    }

    @Test
    void emptySeriesGenresMeanAllSeriesGenres() {
        when(seriesGenreService.getAllGenresNames()).thenReturn(List.of("Kids"));

        assertThat(util.processSeriesGenres(null)).containsExactly("kids");
    }
}
