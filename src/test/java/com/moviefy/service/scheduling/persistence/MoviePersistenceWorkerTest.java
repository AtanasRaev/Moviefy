package com.moviefy.service.scheduling.persistence;

import com.moviefy.config.FetchMediaConfig;
import com.moviefy.database.model.dto.apiDto.creditDto.CastApiDTO;
import com.moviefy.database.model.dto.apiDto.creditDto.CrewApiDTO;
import com.moviefy.database.model.dto.apiDto.mediaDto.MediaResponseCreditsDTO;
import com.moviefy.database.model.dto.apiDto.mediaDto.movieDto.MovieApiByIdResponseDTO;
import com.moviefy.database.model.entity.media.Movie;
import com.moviefy.database.repository.credit.cast.CastMovieRepository;
import com.moviefy.database.repository.credit.crew.CrewMovieRepository;
import com.moviefy.database.repository.media.MovieRepository;
import com.moviefy.service.api.TmdbCommonEndpointService;
import com.moviefy.service.api.movie.TmdbMoviesEndpointService;
import com.moviefy.service.collection.CollectionService;
import com.moviefy.service.credit.cast.CastService;
import com.moviefy.service.credit.crew.CrewService;
import com.moviefy.service.productionCompanies.ProductionCompanyService;
import com.moviefy.service.scheduling.IngestEnum;
import com.moviefy.service.scheduling.MediaEventPublisher;
import com.moviefy.utils.mappers.MovieMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.moviefy.service.scheduling.TmdbFixtures.details;
import static com.moviefy.service.scheduling.TmdbFixtures.movie;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("MoviePersistenceWorker – решение дали и как да се запише филм")
class MoviePersistenceWorkerTest {

    private static final LocalDate RELEASE = LocalDate.of(2025, 3, 1);

    @Mock MovieRepository movieRepository;
    @Mock CastMovieRepository castMovieRepository;
    @Mock CrewMovieRepository crewMovieRepository;
    @Mock TmdbMoviesEndpointService tmdbMovies;
    @Mock TmdbCommonEndpointService tmdbCommon;
    @Mock CollectionService collectionService;
    @Mock ProductionCompanyService productionCompanyService;
    @Mock CastService castService;
    @Mock CrewService crewService;
    @Mock MovieMapper movieMapper;
    @Mock MediaEventPublisher events;
    @InjectMocks MoviePersistenceWorker worker;

    private Movie mapped;

    @BeforeEach
    void setUp() {
        mapped = movie(500, 42);
        when(movieMapper.mapToMovie(any(), any())).thenReturn(mapped);
        when(productionCompanyService.getProductionCompaniesFromResponse(any(), any()))
                .thenReturn(Map.of("all", new HashSet<>(), "toSave", new HashSet<>()));
        when(movieRepository.findByApiId(anyLong())).thenReturn(Optional.empty());
        when(movieRepository.findCountByRankingYear(anyInt())).thenReturn(0L);
    }

    @Nested
    @DisplayName("отхвърляне")
    class Rejection {

        @Test
        void missingDetailsAreInvalid() {
            when(tmdbMovies.getMovieResponseById(42L)).thenReturn(null);
            assertThat(worker.persistMovieIfEligible(42L)).isEqualTo(IngestEnum.INVALID);
            verify(movieRepository, never()).save(any());
        }

        @Test
        void movieDeletedOnTmdbIsInvalid() {
            when(tmdbMovies.getMovieResponseById(42L)).thenThrow(
                    HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));
            assertThat(worker.persistMovieIfEligible(42L)).isEqualTo(IngestEnum.INVALID);
        }

        @Test
        void shortFilmsAreInvalid() {
            when(tmdbMovies.getMovieResponseById(42L))
                    .thenReturn(details(42, FetchMediaConfig.MIN_MOVIE_RUNTIME - 1, RELEASE));
            assertThat(worker.persistMovieIfEligible(42L)).isEqualTo(IngestEnum.INVALID);
        }

        @Test
        void missingReleaseDateIsInvalid() {
            when(tmdbMovies.getMovieResponseById(42L)).thenReturn(details(42, 120, null));
            assertThat(worker.persistMovieIfEligible(42L)).isEqualTo(IngestEnum.INVALID);
        }

        @Test
        void alreadyStoredMovieIsInvalid() {
            when(tmdbMovies.getMovieResponseById(42L)).thenReturn(details(42, 120, RELEASE));
            when(movieRepository.findByApiId(42L)).thenReturn(Optional.of(movie(1, 42)));
            assertThat(worker.persistMovieIfEligible(42L)).isEqualTo(IngestEnum.INVALID);
            verify(movieRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("лимит от " + FetchMediaConfig.MAX_MEDIA_PER_YEAR + " филма на година")
    class YearlyCap {

        @BeforeEach
        void yearIsFull() {
            when(movieRepository.findCountByRankingYear(2025)).thenReturn((long) FetchMediaConfig.MAX_MEDIA_PER_YEAR);
        }

        @Test
        void weakerCandidateStopsEvaluation() {
            MovieApiByIdResponseDTO candidate = details(42, 120, RELEASE);
            candidate.setVoteCount(10);
            Movie worst = movie(7, 7);
            worst.setVoteCount(50);
            when(tmdbMovies.getMovieResponseById(42L)).thenReturn(candidate);
            when(movieRepository.findLowestRatedMovieByRankingYear(2025)).thenReturn(Optional.of(worst));

            assertThat(worker.persistMovieIfEligible(42L)).isEqualTo(IngestEnum.STOP_EVALUATION);
            verify(movieRepository, never()).delete(any());
            verify(movieRepository, never()).save(any());
        }

        @Test
        void strongerCandidateReplacesTheWeakestMovie() {
            MovieApiByIdResponseDTO candidate = details(42, 120, RELEASE);
            candidate.setVoteCount(1000);
            Movie worst = movie(7, 7);
            worst.setVoteCount(50);
            when(tmdbMovies.getMovieResponseById(42L)).thenReturn(candidate);
            when(movieRepository.findLowestRatedMovieByRankingYear(2025)).thenReturn(Optional.of(worst));
            when(castMovieRepository.findCastIdsByMovieId(7L)).thenReturn(Set.of(1L));

            assertThat(worker.persistMovieIfEligible(42L)).isEqualTo(IngestEnum.INSERTED);

            verify(castMovieRepository).deleteByMovieId(7L);
            verify(crewMovieRepository).deleteByMovieId(7L);
            verify(movieRepository).delete(worst);
            verify(movieRepository).save(mapped);
            verify(events).publishCastByMovieChangedEvent(Set.of(1L));
        }

        @Test
        void fullYearWithOnlyProtectedMoviesStopsEvaluation() {
            // every movie of the year is somebody's favourite or younger than 14 days
            when(tmdbMovies.getMovieResponseById(42L)).thenReturn(details(42, 120, RELEASE));
            when(movieRepository.findLowestRatedMovieByRankingYear(2025)).thenReturn(Optional.empty());

            assertThat(worker.persistMovieIfEligible(42L)).isEqualTo(IngestEnum.STOP_EVALUATION);
        }
    }

    @Test
    @DisplayName("успешен запис: трейлър, кредити и инвалидиране на кеша")
    void eligibleMovieIsSavedWithCreditsAndCacheEvents() {
        MovieApiByIdResponseDTO dto = details(42, 120, RELEASE);
        MediaResponseCreditsDTO credits = new MediaResponseCreditsDTO();
        credits.setCast(Set.of(new CastApiDTO()));
        credits.setCrew(Set.of(new CrewApiDTO()));
        dto.setCredits(credits);
        when(tmdbMovies.getMovieResponseById(42L)).thenReturn(dto);
        when(castMovieRepository.findCastIdsByMovieId(500L)).thenReturn(Set.of(9L));
        when(crewMovieRepository.findCrewIdsByMovieId(500L)).thenReturn(Set.of(8L));

        assertThat(worker.persistMovieIfEligible(42L)).isEqualTo(IngestEnum.INSERTED);

        verify(tmdbCommon).getTrailerResponseById(42L, "movie");
        verify(movieRepository).save(mapped);
        verify(castService).processMovieCast(credits.getCast(), mapped);
        verify(crewService).processMovieCrew(credits.getCrew(), mapped);
        verify(events).publishCastByMovieChangedEvent(Set.of(9L));
        verify(events).publishCrewByMovieChangedEvent(Set.of(8L));
        verify(collectionService, never()).getCollectionFromResponse(any(), any());
    }
}
