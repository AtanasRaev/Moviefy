package com.moviefy.utils.mappers;

import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieApiByIdResponseDTO;
import com.moviefy.database.model.entity.media.Movie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("MediaRefreshMapper – откриване на промени при refresh")
class MediaRefreshMapperTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 6, 1, 3, 0);

    private static Movie stored() {
        Movie m = new Movie();
        m.setPopularity(12.3);
        m.setVoteAverage(7.5);
        m.setVoteCount(1000);
        m.setAdult(false);
        return m;
    }

    private static MovieApiByIdResponseDTO fromTmdb(double popularity, double voteAverage, int votes) {
        MovieApiByIdResponseDTO dto = new MovieApiByIdResponseDTO();
        dto.setPopularity(popularity);
        dto.setVoteAverage(voteAverage);
        dto.setVoteCount(votes);
        return dto;
    }

    @Test
    void valuesAreRoundedToOneDecimalBeforeComparison() {
        Movie movie = stored();

        // 12.34 -> 12.3 and 7.46 -> 7.5: no real change, so no write to the database
        assertThat(MediaRefreshMapper.mapCommonFields(movie, fromTmdb(12.34, 7.46, 1000), NOW)).isFalse();
        assertThat(movie.getRefreshedAt()).isNull();
    }

    @Test
    void changedVotesAreAppliedAndTimestamped() {
        Movie movie = stored();

        assertThat(MediaRefreshMapper.mapCommonFields(movie, fromTmdb(15.55, 7.5, 1200), NOW)).isTrue();
        assertThat(movie.getVoteCount()).isEqualTo(1200);
        assertThat(movie.getPopularity()).isEqualTo(15.6);
        assertThat(movie.getRefreshedAt()).isEqualTo(NOW);
    }

    @Test
    void adultFlagChangeIsDetected() {
        Movie movie = stored();
        MovieApiByIdResponseDTO dto = fromTmdb(12.3, 7.5, 1000);
        dto.setAdult(true);

        assertThat(MediaRefreshMapper.mapCommonFields(movie, dto, NOW)).isTrue();
        assertThat(movie.isAdult()).isTrue();
    }
}
