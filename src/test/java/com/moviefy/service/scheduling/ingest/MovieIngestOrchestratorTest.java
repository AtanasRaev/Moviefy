package com.moviefy.service.scheduling.ingest;

import com.moviefy.config.cache.IngestConfig;
import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieApiDTO;
import com.moviefy.database.repository.media.MovieRepository;
import com.moviefy.service.api.movie.TmdbMoviesEndpointService;
import com.moviefy.service.scheduling.IngestEnum;
import com.moviefy.service.scheduling.persistence.MoviePersistenceWorker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import static com.moviefy.service.scheduling.TmdbFixtures.listItem;
import static com.moviefy.service.scheduling.TmdbFixtures.page;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("MovieIngestOrchestrator – ежедневно добавяне на нови филми")
class MovieIngestOrchestratorTest {

    @Mock
    private MovieRepository movieRepository;
    @Mock
    private TmdbMoviesEndpointService tmdb;
    @Mock
    private MoviePersistenceWorker worker;
    @InjectMocks
    private MovieIngestOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        when(tmdb.getNewMoviesUTCTime(anyInt())).thenReturn(page());
        when(tmdb.getTrendingMovies(anyInt())).thenReturn(page());
        when(movieRepository.findIdsAllByApiIdIn(any())).thenReturn(Set.of());
        when(worker.persistMovieIfEligible(anyLong())).thenReturn(IngestEnum.INSERTED);
    }

    private List<Long> run() {
        return orchestrator.addNewMovies().join();
    }

    @Test
    void trendingAndDiscoverAreMergedWithoutDuplicates() {
        when(tmdb.getTrendingMovies(1)).thenReturn(page(listItem(1, 50, 30), listItem(2, 40, 30)));
        when(tmdb.getNewMoviesUTCTime(1)).thenReturn(page(listItem(2, 40, 30), listItem(3, 30, 30)));

        assertThat(run()).containsExactlyInAnyOrder(1L, 2L, 3L);
        verify(worker, times(1)).persistMovieIfEligible(2L);
    }

    @Test
    void candidatesAreProcessedByVoteCountThenPopularity() {
        when(tmdb.getNewMoviesUTCTime(1)).thenReturn(page(
                listItem(10, 5, 50), listItem(11, 500, 6), listItem(12, 5, 90)));

        run();

        InOrder order = inOrder(worker);
        order.verify(worker).persistMovieIfEligible(11L); // most votes
        order.verify(worker).persistMovieIfEligible(12L); // same votes, more popular
        order.verify(worker).persistMovieIfEligible(10L);
    }

    @Test
    void invalidAndAlreadyStoredCandidatesAreSkippedBeforeCallingTmdbDetails() {
        MovieApiDTO noPoster = listItem(20, 100, 50);
        noPoster.setPosterPath(null);
        MovieApiDTO unpopular = listItem(21, 0, 1.0);   // released yesterday but popularity < 5
        when(tmdb.getNewMoviesUTCTime(1)).thenReturn(page(noPoster, unpopular, listItem(22, 10, 10), listItem(23, 10, 10)));
        when(movieRepository.findIdsAllByApiIdIn(any())).thenReturn(Set.of(23L));

        assertThat(run()).containsExactly(22L);
        verify(worker, never()).persistMovieIfEligible(20L);
        verify(worker, never()).persistMovieIfEligible(21L);
        verify(worker, never()).persistMovieIfEligible(23L);
    }

    @Test
    void stopsAtDailyInsertLimit() {
        MovieApiDTO[] many = LongStream.rangeClosed(1, 25).mapToObj(i -> listItem(i, 100, 10)).toArray(MovieApiDTO[]::new);
        when(tmdb.getNewMoviesUTCTime(1)).thenReturn(page(many));

        assertThat(run()).hasSize(IngestConfig.DAILY_INSERT_LIMIT);
        verify(worker, times(IngestConfig.DAILY_INSERT_LIMIT)).persistMovieIfEligible(anyLong());
    }

    @Test
    void readsAtMostThreePages() {
        when(tmdb.getNewMoviesUTCTime(anyInt())).thenAnswer(inv -> {
            int p = inv.getArgument(0);
            return page(listItem(p * 100L, 10, 10));
        });

        assertThat(run()).containsExactly(100L, 200L, 300L);
        verify(tmdb, never()).getNewMoviesUTCTime(4);
    }

    @Test
    void emptyPageEndsTheJob() {
        when(tmdb.getNewMoviesUTCTime(1)).thenReturn(page(listItem(1, 10, 10)));
        // page 2 is empty for both feeds (default stubs)

        assertThat(run()).containsExactly(1L);
        verify(tmdb, never()).getNewMoviesUTCTime(3);
    }

    @Test
    void tmdbOutageProducesEmptyResultInsteadOfError() {
        when(tmdb.getNewMoviesUTCTime(anyInt())).thenReturn(null);
        when(tmdb.getTrendingMovies(anyInt())).thenReturn(null);

        assertThat(run()).isEmpty();
        verifyNoInteractions(worker);
    }

    @Test
    void failureOfOneMovieDoesNotStopTheOthers() {
        when(tmdb.getNewMoviesUTCTime(1)).thenReturn(page(listItem(1, 30, 10), listItem(2, 20, 10), listItem(3, 10, 10)));
        when(worker.persistMovieIfEligible(2L)).thenThrow(new RuntimeException("DB hiccup"));
        when(worker.persistMovieIfEligible(3L)).thenReturn(IngestEnum.INVALID);

        assertThat(run()).containsExactly(1L);
        verify(worker).persistMovieIfEligible(3L);
    }
}
