package com.moviefy.it;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.maciejwalkowiak.wiremock.spring.InjectWireMock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Интеграция: каталог (филми/сериали) и търсене чрез TMDB")
class MediaApiIT extends AbstractIntegrationTest {

    @InjectWireMock("tmdb")
    WireMockServer tmdb;

    @Nested
    @DisplayName("списъци")
    class Listings {

        @Test
        void trendingMoviesAreOrderedByPopularity() throws Exception {
            mvc.perform(get("/movies/trending").param("size", "4"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items_on_page").value(4))
                    .andExpect(jsonPath("$.movies[*].title",
                            contains("Future Film", "Interstellar", "Inception", "Fight Club")));
        }

        @Test
        void popularMoviesAreOrderedByVoteCount() throws Exception {
            mvc.perform(get("/movies/popular").param("size", "4"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.movies[0].title").value("Interstellar"))
                    .andExpect(jsonPath("$.movies[1].title").value("Fight Club"));
        }

        @Test
        void latestMoviesExcludeUnreleasedTitles() throws Exception {
            mvc.perform(get("/movies/latest").param("size", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.movies[*].title", not(hasItem("Future Film"))))
                    .andExpect(jsonPath("$.movies[0].title").value("Interstellar")); // newest released first
        }

        @Test
        void genreFilterIsCaseInsensitive() throws Exception {
            mvc.perform(get("/movies/trending").param("genres", "DRAMA"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.movies[*].title", containsInAnyOrder("Interstellar", "Fight Club")));
        }

        @Test
        void trendingSeries() throws Exception {
            mvc.perform(get("/series/trending"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.series[*].name", contains("Friends", "Dark")));
        }

        @Test
        void movieDetailsByTmdbId() throws Exception {
            mvc.perform(get("/movies/550"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.movies.title").value("Fight Club"))
                    .andExpect(jsonPath("$.movies.api_id").value(550));
        }

        @Test
        void unknownMovieIsNotFound() throws Exception {
            mvc.perform(get("/movies/123456789")).andExpect(status().isNotFound());
        }
    }

    @Nested
    @DisplayName("валидация на входа – 400 вместо 500")
    class Validation {

        @Test
        void unknownCataloguePathIsNotPublic() throws Exception {
            // only /movies, /series, /all, /cast, /crew, /prod are public GET routes
            mvc.perform(get("/books/trending")).andExpect(status().isUnauthorized());
        }

        @ParameterizedTest
        @ValueSource(strings = {"2", "101", "abc"})
        void pageSizeOutOfRangeIsBadRequest(String size) throws Exception {
            mvc.perform(get("/movies/trending").param("size", size))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400));
        }

        @Test
        void pageZeroIsBadRequest() throws Exception {
            mvc.perform(get("/movies/latest").param("page", "0")).andExpect(status().isBadRequest());
        }

        @Test
        void unknownUrlIsNotFound() throws Exception {
            mvc.perform(get("/movies/latest/whatever/else")).andExpect(status().isNotFound());
        }
    }

    @Nested
    @DisplayName("търсене (TMDB е заменен с WireMock)")
    class Search {

        private static final String MULTI_RESULTS = """
                {"page":1,"results":[
                  {"id":550,"media_type":"movie","title":"Fight Club"},
                  {"id":70523,"media_type":"tv","name":"Dark"},
                  {"id":424242,"media_type":"movie","title":"Not in local catalogue"},
                  {"id":287,"media_type":"person","name":"Brad Pitt"}
                ]}""";

        @Test
        void multiSearchReturnsOnlyTitlesPresentInLocalCatalogue() throws Exception {
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/search/multi"))
                    .withQueryParam("query", equalTo("fight"))
                    .willReturn(okJson(MULTI_RESULTS)));

            mvc.perform(get("/all/search").param("query", "fight"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items_on_page").value(2))
                    .andExpect(jsonPath("$.results[*].media_type", contains("movie", "series")))
                    .andExpect(jsonPath("$.results[1].title").value("Dark"));
        }

        @Test
        void searchQueryWithSpecialCharactersIsEncoded() throws Exception {
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/search/multi"))
                    .withQueryParam("query", equalTo("Tom & Jerry"))
                    .willReturn(okJson(MULTI_RESULTS)));

            mvc.perform(get("/all/search").param("query", "Tom & Jerry"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items_on_page").value(2));

            tmdb.verify(getRequestedFor(urlPathEqualTo("/search/multi"))
                    .withQueryParam("query", equalTo("Tom & Jerry"))
                    .withQueryParam("api_key", equalTo("test-key")));
        }

        @Test
        void tmdbOutageDegradesToEmptyResult() throws Exception {
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/search/multi")).willReturn(serverError()));

            mvc.perform(get("/all/search").param("query", "anything"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items_on_page").value(0));
        }
    }
}
