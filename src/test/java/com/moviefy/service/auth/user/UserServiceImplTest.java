package com.moviefy.service.auth.user;

import com.moviefy.database.repository.media.MovieRepository;
import com.moviefy.database.repository.media.tvSeries.TvSeriesRepository;
import com.moviefy.database.repository.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.modelmapper.ModelMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserServiceImpl – любими филми/сериали и брояч")
class UserServiceImplTest {

    private static final String EMAIL = "john@example.com";

    @Mock
    private UserRepository userRepository;
    @Mock
    private MovieRepository movieRepository;
    @Mock
    private TvSeriesRepository tvSeriesRepository;

    private UserServiceImpl userService;

    @BeforeEach
    void setUp() {
        userService = new UserServiceImpl(userRepository, movieRepository, tvSeriesRepository, new ModelMapper());
    }

    @Test
    void addingNewFavoriteMovieIncrementsCounter() {
        when(userRepository.findIdByEmail(EMAIL)).thenReturn(7L);
        when(movieRepository.existsById(100L)).thenReturn(true);
        when(userRepository.addMovie(7L, 100L)).thenReturn(1);
        when(movieRepository.incrementFavouriteCount(100L)).thenReturn(1);

        userService.addMovie(EMAIL, 100L);

        verify(movieRepository).incrementFavouriteCount(100L);
    }

    @Test
    void addingSameMovieTwiceDoesNotIncrementCounterAgain() {
        when(userRepository.findIdByEmail(EMAIL)).thenReturn(7L);
        when(movieRepository.existsById(100L)).thenReturn(true);
        when(userRepository.addMovie(7L, 100L)).thenReturn(0); // ON CONFLICT DO NOTHING

        userService.addMovie(EMAIL, 100L);

        verify(movieRepository, never()).incrementFavouriteCount(anyLong());
    }

    @Test
    void removingFavoriteSeriesDecrementsCounter() {
        when(userRepository.findIdByEmail(EMAIL)).thenReturn(7L);
        when(userRepository.removeSeries(7L, 5L)).thenReturn(1);
        when(tvSeriesRepository.decrementFavouriteCount(5L)).thenReturn(1);

        userService.removeSeries(EMAIL, 5L);

        verify(tvSeriesRepository).decrementFavouriteCount(5L);
    }

    @Test
    void removingNonFavoriteDoesNotTouchCounter() {
        when(userRepository.findIdByEmail(EMAIL)).thenReturn(7L);
        when(userRepository.removeMovie(7L, 100L)).thenReturn(0);

        userService.removeMovie(EMAIL, 100L);

        verifyNoInteractions(movieRepository);
    }

    @Test
    void counterUpdateFailureAbortsTransaction() {
        when(userRepository.findIdByEmail(EMAIL)).thenReturn(7L);
        when(tvSeriesRepository.existsById(5L)).thenReturn(true);
        when(userRepository.addSeries(7L, 5L)).thenReturn(1);
        when(tvSeriesRepository.incrementFavouriteCount(5L)).thenReturn(0);

        assertThatThrownBy(() -> userService.addSeries(EMAIL, 5L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tv series id=5");
    }

    @Test
    void addingNonExistingMovieIsNotFoundAndNothingIsInserted() {
        when(userRepository.findIdByEmail(EMAIL)).thenReturn(7L);
        when(movieRepository.existsById(404L)).thenReturn(false);

        assertThatThrownBy(() -> userService.addMovie(EMAIL, 404L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(userRepository, never()).addMovie(anyLong(), anyLong());
    }

    @Test
    void unknownUserGetsUnauthorized() {
        when(userRepository.findIdByEmail(EMAIL)).thenReturn(null);

        assertThatThrownBy(() -> userService.getFavoriteMovieIds(EMAIL))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void favoriteIdsAreReturnedFromRepository() {
        when(userRepository.findIdByEmail(EMAIL)).thenReturn(7L);
        when(userRepository.findFavoriteSeriesIds(7L)).thenReturn(Set.of(1L, 2L));

        assertThat(userService.getFavoriteSeriesIds(EMAIL)).containsExactlyInAnyOrder(1L, 2L);
    }
}
