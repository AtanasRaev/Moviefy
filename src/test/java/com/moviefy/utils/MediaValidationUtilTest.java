package com.moviefy.utils;

import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieApiDTO;
import com.moviefy.database.model.dto.apiDto.mediaDto.tvSeriesDto.TvSeriesApiDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("MediaValidationUtil – правила за приемане на медия от TMDB")
class MediaValidationUtilTest {

    private static final LocalDate NOW = LocalDate.of(2026, 6, 1);

    private static MovieApiDTO validMovie() {
        MovieApiDTO dto = new MovieApiDTO();
        dto.setId(1L);
        dto.setTitle("Inception");
        dto.setOverview("A thief who steals corporate secrets...");
        dto.setPosterPath("/poster.jpg");
        dto.setBackdropPath("/backdrop.jpg");
        dto.setPopularity(0.0);
        dto.setVoteCount(0);
        dto.setReleaseDate(NOW.minusYears(1));
        return dto;
    }

    private static TvSeriesApiDTO validSeries() {
        TvSeriesApiDTO dto = new TvSeriesApiDTO();
        dto.setId(2L);
        dto.setName("Dark");
        dto.setOverview("A family saga with a supernatural twist.");
        dto.setPosterPath("/poster.jpg");
        dto.setBackdropPath("/backdrop.jpg");
        dto.setPopularity(0.0);
        dto.setVoteCount(0);
        dto.setFirstAirDate(NOW.minusYears(1));
        return dto;
    }

    @Nested
    @DisplayName("isInvalid")
    class IsInvalid {

        @Test
        void completeMovieIsValid() {
            assertThat(MediaValidationUtil.isInvalid(validMovie())).isFalse();
        }

        @Test
        void completeSeriesIsValid() {
            assertThat(MediaValidationUtil.isInvalid(validSeries())).isFalse();
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        void movieWithoutTitleIsInvalid(String title) {
            MovieApiDTO dto = validMovie();
            dto.setTitle(title);
            assertThat(MediaValidationUtil.isInvalid(dto)).isTrue();
        }

        @ParameterizedTest
        @NullAndEmptySource
        void seriesWithoutNameIsInvalid(String name) {
            TvSeriesApiDTO dto = validSeries();
            dto.setName(name);
            assertThat(MediaValidationUtil.isInvalid(dto)).isTrue();
        }

        @ParameterizedTest
        @NullAndEmptySource
        void missingPosterIsInvalid(String poster) {
            MovieApiDTO dto = validMovie();
            dto.setPosterPath(poster);
            assertThat(MediaValidationUtil.isInvalid(dto)).isTrue();
        }

        @ParameterizedTest
        @NullAndEmptySource
        void missingBackdropIsInvalid(String backdrop) {
            MovieApiDTO dto = validMovie();
            dto.setBackdropPath(backdrop);
            assertThat(MediaValidationUtil.isInvalid(dto)).isTrue();
        }

        @ParameterizedTest
        @NullAndEmptySource
        void missingOverviewIsInvalid(String overview) {
            MovieApiDTO dto = validMovie();
            dto.setOverview(overview);
            assertThat(MediaValidationUtil.isInvalid(dto)).isTrue();
        }
    }

    @Nested
    @DisplayName("isValidForUpdate – прагове според възрастта на заглавието")
    class IsValidForUpdate {

        @ParameterizedTest(name = "{0} дни, popularity={1}, votes={2} -> {3}")
        @CsvSource({
                // до 7 дни: popularity >= 5
                "3,   5.0,   0, true",
                "3,   4.9,   0, false",
                "7,   5.0,   0, true",
                // 8..30 дни: votes >= 5 ИЛИ popularity >= 10
                "8,   0.0,   5, true",
                "8,   10.0,  0, true",
                "30,  9.9,   4, false",
                // над 30 дни: votes >= 20 ИЛИ popularity >= 20
                "31,  0.0,  20, true",
                "31,  20.0,  0, true",
                "400, 19.9, 19, false"
        })
        void thresholdsDependOnAge(int daysOld, double popularity, int votes, boolean expected) {
            MovieApiDTO dto = validMovie();
            dto.setReleaseDate(NOW.minusDays(daysOld));
            dto.setPopularity(popularity);
            dto.setVoteCount(votes);

            assertThat(MediaValidationUtil.isValidForUpdate(dto, NOW, Set.of())).isEqualTo(expected);
        }

        @Test
        void freshTitleInTrendingIsAcceptedEvenWithLowPopularity() {
            MovieApiDTO dto = validMovie();
            dto.setReleaseDate(NOW.minusDays(2));
            dto.setPopularity(0.1);

            assertThat(MediaValidationUtil.isValidForUpdate(dto, NOW, Set.of(dto.getId()))).isTrue();
        }

        @Test
        void seriesUsesFirstAirDate() {
            TvSeriesApiDTO dto = validSeries();
            dto.setFirstAirDate(NOW.minusDays(1));
            dto.setPopularity(6.0);

            assertThat(MediaValidationUtil.isValidForUpdate(dto, NOW, Set.of())).isTrue();
        }

        @Test
        void missingReleaseDateIsRejected() {
            MovieApiDTO dto = validMovie();
            dto.setReleaseDate(null);
            dto.setPopularity(1000.0);

            assertThat(MediaValidationUtil.isValidForUpdate(dto, NOW, Set.of())).isFalse();
        }

        @Test
        void invalidMediaIsRejectedRegardlessOfPopularity() {
            MovieApiDTO dto = validMovie();
            dto.setPosterPath(null);
            dto.setPopularity(1000.0);
            dto.setVoteCount(1000);

            assertThat(MediaValidationUtil.isValidForUpdate(dto, NOW, Set.of())).isFalse();
        }
    }
}
