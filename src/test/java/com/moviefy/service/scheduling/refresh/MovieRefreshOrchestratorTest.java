package com.moviefy.service.scheduling.refresh;

import com.moviefy.config.cache.RefreshConfig;
import com.moviefy.database.model.entity.media.Movie;
import com.moviefy.database.repository.media.MovieRepository;
import com.moviefy.service.api.movie.TmdbMoviesEndpointService;
import com.moviefy.service.scheduling.refresh.movie.MovieRefreshOrchestrator;
import com.moviefy.service.scheduling.refresh.movie.MovieRefreshWorker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import java.util.List;
import java.util.stream.LongStream;

import static com.moviefy.service.scheduling.TmdbFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("MovieRefreshOrchestrator – обновяване на рейтинги и изтриване на премахнати филми")
class MovieRefreshOrchestratorTest {

    @Mock
    private MovieRepository movieRepository;
    @Mock
    private TmdbMoviesEndpointService tmdb;
    @Mock
    private MovieRefreshWorker worker;
    @InjectMocks
    private MovieRefreshOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        when(movieRepository.findAllByPopularityDesc(anyInt())).thenReturn(List.of());
        when(movieRepository.findMoviesDueForRefresh(any(), any(), anyInt(), anyInt(), any(), anyInt(), anyInt()))
                .thenReturn(List.of());
        when(tmdb.getTrendingMovies(1)).thenReturn(page());
        when(tmdb.getMovieResponseById(anyLong())).thenAnswer(inv -> details(inv.getArgument(0), 120, null));
        when(worker.refreshOneMovie(anyLong(), any(), any())).thenReturn(true);
    }

    private List<Long> run() {
        return orchestrator.refreshMovies().join();
    }

    @Test
    void queueCombinesTmdbTrendingLocalPopularAndRecentWithoutDuplicates() {
        when(tmdb.getTrendingMovies(1)).thenReturn(page(listItem(1, 1, 1), listItem(2, 1, 1)));
        when(movieRepository.findAllByApiIdIn(any())).thenReturn(List.of(movie(11, 1)));     // only apiId 1 is local
        when(movieRepository.findAllByPopularityDesc(RefreshConfig.TRENDING_CAP)).thenReturn(List.of(movie(13, 3)));
        when(movieRepository.findMoviesDueForRefresh(any(), any(), anyInt(), anyInt(), any(), anyInt(), anyInt()))
                .thenReturn(List.of(movie(13, 3), movie(14, 4)));

        assertThat(run()).containsExactly(1L, 3L, 4L);
    }

    @Test
    void queueIsCappedAtRefreshCap() {
        List<Movie> many = LongStream.range(0, RefreshConfig.REFRESH_CAP + 50).mapToObj(i -> movie(i, i)).toList();
        when(movieRepository.findAllByPopularityDesc(anyInt())).thenReturn(many);

        assertThat(run()).hasSize(RefreshConfig.REFRESH_CAP);
    }

    @Test
    void unchangedMoviesAreNotReported() {
        when(movieRepository.findAllByPopularityDesc(anyInt())).thenReturn(List.of(movie(1, 1), movie(2, 2)));
        when(worker.refreshOneMovie(eq(2L), any(), any())).thenReturn(false);

        assertThat(run()).containsExactly(1L);
    }

    @Test
    void transientTmdbErrorSkipsMovieWithoutDeletingIt() {
        when(movieRepository.findAllByPopularityDesc(anyInt())).thenReturn(List.of(movie(1, 1)));
        when(tmdb.getMovieResponseById(1L)).thenReturn(null);

        assertThat(run()).isEmpty();
        verify(worker, never()).deleteMissingMovieByApiId(anyLong());
    }

    @Test
    void movieRemovedFromTmdbIsDeletedLocally() {
        when(movieRepository.findAllByPopularityDesc(anyInt())).thenReturn(List.of(movie(1, 1), movie(2, 2)));
        when(tmdb.getMovieResponseById(1L)).thenThrow(
                HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));
        when(worker.deleteMissingMovieByApiId(1L)).thenReturn(true);

        // the deleted id is reported too, so that its cached details/listings are evicted
        assertThat(run()).containsExactly(1L, 2L);
        verify(worker).deleteMissingMovieByApiId(1L);
    }

    @Test
    void trendingFeedFailureFallsBackToLocalCandidates() {
        when(tmdb.getTrendingMovies(1)).thenThrow(new IllegalStateException("TMDB down"));
        when(movieRepository.findAllByPopularityDesc(anyInt())).thenReturn(List.of(movie(1, 1)));

        assertThat(run()).containsExactly(1L);
    }
}
