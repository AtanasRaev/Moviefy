package com.moviefy.service.scheduling;

import com.moviefy.service.scheduling.ingest.MediaIngestService;
import com.moviefy.service.scheduling.ingest.MovieIngestOrchestrator;
import com.moviefy.service.scheduling.ingest.TvSeriesIngestOrchestrator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("MediaIngestService – координация и инвалидиране на кеша")
class MediaIngestServiceTest {

    @Mock
    private MovieIngestOrchestrator movies;
    @Mock
    private TvSeriesIngestOrchestrator series;
    @Mock
    private MediaEventPublisher events;
    @InjectMocks
    private MediaIngestService service;

    @Test
    void cachesAreEvictedOnlyForMediaTypesThatChanged() {
        when(movies.addNewMovies()).thenReturn(CompletableFuture.completedFuture(List.of(1L)));
        when(series.addNewSeries()).thenReturn(CompletableFuture.completedFuture(List.of()));

        service.addNewMedia();

        verify(events).publishLatestMoviesChangedEvent();
        verify(events, never()).publishLatestSeriesChangedEvent();
        verify(events).publishLatestMediaChangedEvent();
    }

    @Test
    void nothingInsertedMeansNoCacheEviction() {
        when(movies.addNewMovies()).thenReturn(CompletableFuture.completedFuture(List.of()));
        when(series.addNewSeries()).thenReturn(CompletableFuture.completedFuture(List.of()));

        service.addNewMedia();

        verifyNoInteractions(events);
    }

    @Test
    void failingMovieJobDoesNotPreventSeriesFromBeingPublished() {
        when(movies.addNewMovies()).thenReturn(CompletableFuture.failedFuture(new RuntimeException("boom")));
        when(series.addNewSeries()).thenReturn(CompletableFuture.completedFuture(List.of(5L)));

        service.addNewMedia();

        verify(events).publishLatestSeriesChangedEvent();
        verify(events).publishLatestMediaChangedEvent();
        verify(events, never()).publishLatestMoviesChangedEvent();
    }
}
