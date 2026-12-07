package com.moviefy.service.scheduling.refresh.movie;

import com.moviefy.config.cache.RefreshConfig;
import com.moviefy.database.model.dto.apiDto.mediaDto.MediaApiDTO;
import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieApiByIdResponseDTO;
import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieResponseApiDTO;
import com.moviefy.database.model.entity.media.Movie;
import com.moviefy.database.repository.media.MovieRepository;
import com.moviefy.service.api.movie.TmdbMoviesEndpointService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import static com.moviefy.utils.Ansi.CYAN;
import static com.moviefy.utils.Ansi.GREEN;
import static com.moviefy.utils.Ansi.RED;
import static com.moviefy.utils.Ansi.RESET;
import static com.moviefy.utils.Ansi.YELLOW;

@Service
public class MovieRefreshOrchestrator {
    private final MovieRepository movieRepository;
    private final TmdbMoviesEndpointService tmdbMoviesEndpointService;
    private final MovieRefreshWorker movieRefreshWorker;

    private static final Logger logger = LoggerFactory.getLogger(MovieRefreshOrchestrator.class);

    public MovieRefreshOrchestrator(MovieRepository movieRepository,
                                    TmdbMoviesEndpointService tmdbMoviesEndpointService,
                                    MovieRefreshWorker movieRefreshWorker) {
        this.movieRepository = movieRepository;
        this.tmdbMoviesEndpointService = tmdbMoviesEndpointService;
        this.movieRefreshWorker = movieRefreshWorker;
    }

    @Async
    public CompletableFuture<List<Long>> refreshMovies() {
        final String threadName = Thread.currentThread().getName();
        final LocalDateTime start = LocalDateTime.now();
        logger.info(CYAN + "Starting MOVIE REFRESH (thread={})" + RESET, threadName);

        final List<Long> refreshedToday = new ArrayList<>();
        final LocalDateTime now = LocalDateTime.now();

        List<Movie> allByPopularityDesc = this.movieRepository.findAllByPopularityDesc(RefreshConfig.TRENDING_CAP);
        logger.debug(CYAN + "Selected {} trending candidates (limit={})" + RESET,
                allByPopularityDesc.size(), RefreshConfig.TRENDING_CAP);

        LocalDateTime startDate = now.minusDays(RefreshConfig.DAYS_CAP);
        LocalDateTime endDate = now.minusDays(RefreshConfig.DAYS_GUARD);
        List<Movie> allNewMoviesByDate = this.movieRepository.findMoviesDueForRefresh(
                startDate, endDate, now.getYear(), now.getYear() - 1, now,
                RefreshConfig.COOL_DOWN_DAYS,
                Math.max(0, RefreshConfig.REFRESH_CAP - allByPopularityDesc.size())
        );
        logger.debug(CYAN + "Selected {} recent candidates between [{} .. {}), cap={} (remaining from {})" + RESET,
                allNewMoviesByDate.size(), startDate, endDate, RefreshConfig.REFRESH_CAP,
                Math.max(0, RefreshConfig.REFRESH_CAP - allByPopularityDesc.size()));

        Set<Movie> movies = new LinkedHashSet<>();
        try {
            MovieResponseApiDTO tmdbTrending = this.tmdbMoviesEndpointService.getTrendingMovies(1);
            if (tmdbTrending != null && tmdbTrending.getResults() != null) {
                Set<Long> dtoIds = tmdbTrending.getResults().stream()
                        .map(MediaApiDTO::getId)
                        .collect(Collectors.toSet());

                dtoIds.removeAll(allByPopularityDesc.stream().map(Movie::getApiId).collect(Collectors.toSet()));

                if (!dtoIds.isEmpty()) {
                    List<Movie> allByApiIdIn = this.movieRepository.findAllByApiIdIn(dtoIds);
                    movies.addAll(allByApiIdIn);
                }
            }
        } catch (Exception ex) {
            logger.warn(YELLOW + "TMDB trending fetch failed, proceeding with local candidates only" + RESET, ex);
        }

        movies.addAll(allByPopularityDesc);
        movies.addAll(allNewMoviesByDate);

        List<Long> apiIdsToRefresh = movies.stream()
                .limit(RefreshConfig.REFRESH_CAP)
                .map(Movie::getApiId)
                .toList();

        logger.info(CYAN + "Refresh queue prepared: {} items (cap={})" + RESET,
                apiIdsToRefresh.size(), RefreshConfig.REFRESH_CAP);

        int attempted = 0;
        int skippedNullDto = 0;
        int updatedCount = 0;
        int deletedNotFound = 0;
        int failed = 0;

        for (Long apiId : apiIdsToRefresh) {
            attempted++;
            try {
                logger.debug(CYAN + "Fetching details for apiId={} ({}/{})" + RESET,
                        apiId, attempted, apiIdsToRefresh.size());

                MovieApiByIdResponseDTO dto = this.tmdbMoviesEndpointService.getMovieResponseById(apiId);

                if (dto == null) {
                    skippedNullDto++;
                    logger.debug(YELLOW + "Skip apiId={} - details response is null" + RESET, apiId);
                    continue;
                }

                boolean updated = this.movieRefreshWorker.refreshOneMovie(apiId, dto, now);
                if (updated) {
                    updatedCount++;
                    refreshedToday.add(apiId);
                    logger.info(GREEN + "Refreshed movie apiId={} ({})" + RESET, apiId, dto.getTitle());
                } else {
                    logger.debug(YELLOW + "No changes for apiId={} - up to date" + RESET, apiId);
                }
            } catch (HttpClientErrorException.NotFound ex) {
                boolean deleted = this.movieRefreshWorker.deleteMissingMovieByApiId(apiId);
                if (deleted) {
                    deletedNotFound++;
                    // reported as "changed" so that MediaRefreshService evicts the cached details,
                    // trending and by-genre lists that may still contain the deleted title
                    refreshedToday.add(apiId);
                    logger.warn(YELLOW + "Deleted movie apiId={} because TMDB returned 404" + RESET, apiId);
                } else {
                    failed++;
                    logger.error(RED + "TMDB returned 404 for apiId={}, but delete failed" + RESET, apiId, ex);
                }
            } catch (Exception ex) {
                failed++;
                logger.error(RED + "Failed to refresh apiId={}" + RESET, apiId, ex);
            }
        }

        Duration elapsed = Duration.between(start, LocalDateTime.now());
        logger.info(CYAN + "Movie refresh finished: attempted={} updated={} deleted404={} nullDTO={} failed={} took={}ms" + RESET,
                attempted, updatedCount, deletedNotFound, skippedNullDto, failed, elapsed.toMillis());

        return CompletableFuture.completedFuture(refreshedToday);
    }
}
