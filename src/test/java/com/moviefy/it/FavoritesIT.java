package com.moviefy.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.*;

@DisplayName("Интеграция: любими филми и сериали")
class FavoritesIT extends AbstractIntegrationTest {

    private int movieFavouriteCount(long id) {
        return jdbc.queryForObject("SELECT favourite_count FROM movies WHERE id = ?", Integer.class, id);
    }

    private int seriesFavouriteCount(long id) {
        return jdbc.queryForObject("SELECT favourite_count FROM tv_series WHERE id = ?", Integer.class, id);
    }

    @Test
    @DisplayName("добавяне/премахване поддържа брояча в базата консистентен")
    void addAndRemoveMovieKeepsCounterConsistent() throws Exception {
        MockHttpSession alice = newVerifiedUser("alice@test.local");
        MockHttpSession bob = newVerifiedUser("bob@test.local");
        int before = movieFavouriteCount(3);

        mvc.perform(post("/users/favorites/movies/3").with(xsrf(alice))).andExpect(status().isOk());
        mvc.perform(post("/users/favorites/movies/3").with(xsrf(alice))).andExpect(status().isOk()); // idempotent
        mvc.perform(post("/users/favorites/movies/3").with(xsrf(bob))).andExpect(status().isOk());
        assertThat(movieFavouriteCount(3)).isEqualTo(before + 2);

        mvc.perform(get("/users/favorites/movies/ids").session(alice))
                .andExpect(jsonPath("$.data", contains(3)));

        mvc.perform(delete("/users/favorites/movies/3").with(xsrf(alice))).andExpect(status().isOk());
        mvc.perform(delete("/users/favorites/movies/3").with(xsrf(alice))).andExpect(status().isOk()); // idempotent
        assertThat(movieFavouriteCount(3)).isEqualTo(before + 1);

        mvc.perform(get("/users/favorites/movies/ids").session(alice)).andExpect(jsonPath("$.data", empty()));
    }

    @Test
    void favoriteSeriesAppearInProfile() throws Exception {
        MockHttpSession carol = newVerifiedUser("carol@test.local");
        int before = seriesFavouriteCount(1);

        mvc.perform(post("/users/favorites/series/1").with(xsrf(carol))).andExpect(status().isOk());

        assertThat(seriesFavouriteCount(1)).isEqualTo(before + 1);
        mvc.perform(get("/users/me").session(carol))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value("carol@test.local"))
                .andExpect(jsonPath("$.data.favorite_tv_series[*].name", contains("Dark")));
    }

    @Test
    void addingNonExistingMovieIsNotFound() throws Exception {
        MockHttpSession dave = newVerifiedUser("dave@test.local");

        mvc.perform(post("/users/favorites/movies/987654").with(xsrf(dave)))
                .andExpect(status().isNotFound());
    }

    @Test
    void anonymousCannotAddFavorites() throws Exception {
        mvc.perform(post("/users/favorites/movies/1").with(xsrf())).andExpect(status().isUnauthorized());
    }
}
