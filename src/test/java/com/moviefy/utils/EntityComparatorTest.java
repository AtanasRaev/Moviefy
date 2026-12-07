package com.moviefy.utils;

import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieApiByIdResponseDTO;
import com.moviefy.database.model.entity.media.Movie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("EntityComparator – избор на по-добър кандидат при пълен лимит")
class EntityComparatorTest {

    private static MovieApiByIdResponseDTO candidate(long apiId, Integer votes, Double popularity) {
        MovieApiByIdResponseDTO dto = new MovieApiByIdResponseDTO();
        dto.setId(apiId);
        dto.setVoteCount(votes);
        dto.setPopularity(popularity);
        return dto;
    }

    private static Movie existing(long apiId, Integer votes, Double popularity) {
        Movie movie = new Movie();
        movie.setApiId(apiId);
        movie.setVoteCount(votes);
        movie.setPopularity(popularity);
        return movie;
    }

    @Test
    void moreVotesWins() {
        assertThat(EntityComparator.isBetter(candidate(1, 100, 1.0), existing(2, 99, 500.0))).isTrue();
        assertThat(EntityComparator.isBetter(candidate(1, 99, 500.0), existing(2, 100, 1.0))).isFalse();
    }

    @Test
    void equalVotesFallBackToPopularity() {
        assertThat(EntityComparator.isBetter(candidate(1, 10, 5.1), existing(2, 10, 5.0))).isTrue();
        assertThat(EntityComparator.isBetter(candidate(1, 10, 4.9), existing(2, 10, 5.0))).isFalse();
    }

    @Test
    void fullTieIsBrokenByLowerApiId() {
        assertThat(EntityComparator.isBetter(candidate(1, 10, 5.0), existing(2, 10, 5.0))).isTrue();
        assertThat(EntityComparator.isBetter(candidate(3, 10, 5.0), existing(2, 10, 5.0))).isFalse();
    }

    @Test
    void nullValuesAreTreatedAsZero() {
        assertThat(EntityComparator.isBetter(candidate(1, null, null), existing(2, 0, 0.0))).isTrue();
        assertThat(EntityComparator.isBetter(candidate(5, 1, null), existing(2, null, null))).isTrue();
    }
}
