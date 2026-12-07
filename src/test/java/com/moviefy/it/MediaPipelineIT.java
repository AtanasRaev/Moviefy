package com.moviefy.it;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.maciejwalkowiak.wiremock.spring.InjectWireMock;
import com.moviefy.service.scheduling.ingest.MediaIngestService;
import com.moviefy.service.scheduling.refresh.MediaRefreshService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;

import java.time.LocalDate;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end tests of the background data pipeline. TMDB is simulated with WireMock, the jobs are
 * invoked directly (instead of waiting for the cron) and the effects are checked in PostgreSQL and
 * through the public REST API (including event-driven cache eviction).
 */
@DisplayName("Интеграция: фонов pipeline (ingest / refresh) срещу симулиран TMDB")
class MediaPipelineIT extends AbstractIntegrationTest {

    private static final long NEW_MOVIE = 777001L;

    @InjectWireMock("tmdb")
    WireMockServer tmdb;
    @Autowired
    MediaIngestService ingestService;
    @Autowired
    MediaRefreshService refreshService;

    @BeforeEach
    @AfterEach
    void cleanState() throws Exception {
        resetDatabase();
        tmdb.resetAll();
    }

    /** Anything not stubbed explicitly: an empty TMDB list page. */
    private void emptyFeedsByDefault() {
        tmdb.stubFor(WireMock.any(anyUrl()).atPriority(10).willReturn(okJson("{\"page\":1,\"results\":[]}")));
    }

    private static String listItemJson(long id, String title, LocalDate released, double popularity, int votes) {
        return """
                {"id":%d,"title":"%s","original_title":"%s","overview":"Plot of %s","poster_path":"/p.jpg",
                 "backdrop_path":"/b.jpg","popularity":%s,"vote_count":%d,"release_date":"%s"}
                """.formatted(id, title, title, title, popularity, votes, released);
    }

    private static String detailsJson(long id, String title, LocalDate released, int votes, double popularity) {
        return """
                {"id":%d,"title":"%s","original_title":"%s","overview":"Plot of %s","poster_path":"/p.jpg",
                 "backdrop_path":"/b.jpg","popularity":%s,"vote_average":7.84,"vote_count":%d,"adult":false,
                 "release_date":"%s","runtime":118,"imdb_id":"tt%d",
                 "genres":[{"id":28,"name":"Action"}],
                 "production_companies":[{"id":5001,"name":"Test Pictures","logo_path":"/logo.png"}],
                 "belongs_to_collection":null,
                 "credits":{
                   "cast":[{"id":9001,"name":"Jane Actor","character":"Hero","profile_path":"/jane.jpg","order":0}],
                   "crew":[{"id":9002,"name":"John Director","job":"Director","profile_path":null,"popularity":3.0}]
                 }}
                """.formatted(id, title, title, title, popularity, votes, released, id);
    }

    private void stubNewMovie(LocalDate released) {
        tmdb.stubFor(WireMock.get(urlPathEqualTo("/trending/movie/day")).withQueryParam("page", equalTo("1"))
                .willReturn(okJson("{\"page\":1,\"results\":[" + listItemJson(NEW_MOVIE, "Brand New Film", released, 50.0, 3) + "]}")));
        tmdb.stubFor(WireMock.get(urlPathEqualTo("/movie/" + NEW_MOVIE))
                .willReturn(okJson(detailsJson(NEW_MOVIE, "Brand New Film", released, 3, 50.0))));
    }

    @Nested
    @DisplayName("ingest – добавяне на нови заглавия")
    class Ingest {

        @Test
        @DisplayName("нов филм се записва с жанр, студио, актьори, екип и трейлър; кешът 'latest' се обновява")
        void newMovieIsPersistedWithRelationsAndLatestCacheIsEvicted() throws Exception {
            LocalDate released = LocalDate.now().minusDays(10);
            emptyFeedsByDefault();
            stubNewMovie(released);
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/movie/" + NEW_MOVIE + "/videos")).willReturn(okJson("""
                    {"results":[
                      {"name":"Teaser","key":"teaser1","type":"Teaser","published_at":"2026-01-01T00:00:00.000Z"},
                      {"name":"Official Trailer","key":"yt-official","type":"Trailer","published_at":"2026-02-01T00:00:00.000Z"}
                    ]}""")));

            // warm the cache with the old state
            mvc.perform(get("/movies/latest")).andExpect(jsonPath("$.movies[0].title").value("Interstellar"));

            ingestService.addNewMedia();

            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT title, runtime, trailer, imdb_id, vote_average, ranking_year FROM movies WHERE api_id = ?", NEW_MOVIE);
            assertThat(row).containsEntry("title", "Brand New Film")
                    .containsEntry("runtime", 118)
                    .containsEntry("trailer", "yt-official")
                    .containsEntry("vote_average", 7.8)
                    .containsEntry("ranking_year", released.getYear());
            assertThat(jdbc.queryForList("""
                    SELECT g.name FROM movie_genre mg JOIN movies_genres g ON g.id = mg.genre_id
                    JOIN movies m ON m.id = mg.movie_id WHERE m.api_id = ?""", String.class, NEW_MOVIE))
                    .containsExactly("Action");
            assertThat(jdbc.queryForObject("""
                    SELECT c.name FROM cast_movies cm JOIN "cast" c ON c.id = cm.cast_id
                    JOIN movies m ON m.id = cm.movie_id WHERE m.api_id = ?""", String.class, NEW_MOVIE))
                    .isEqualTo("Jane Actor");
            assertThat(jdbc.queryForObject("""
                    SELECT j.job FROM crew_movies cm JOIN job_crew j ON j.id = cm.job_id
                    JOIN movies m ON m.id = cm.movie_id WHERE m.api_id = ?""", String.class, NEW_MOVIE))
                    .isEqualTo("Director");
            assertThat(jdbc.queryForObject("SELECT name FROM production_companies WHERE api_id = 5001", String.class))
                    .isEqualTo("Test Pictures");

            // the cached "latest" list was evicted by the ingest event, so the API shows the new film
            mvc.perform(get("/movies/latest")).andExpect(jsonPath("$.movies[0].title").value("Brand New Film"));
            mvc.perform(get("/movies/" + NEW_MOVIE))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.movies.title").value("Brand New Film"));
        }

        @Test
        void runningIngestTwiceDoesNotDuplicateMovies() {
            emptyFeedsByDefault();
            stubNewMovie(LocalDate.now().minusDays(10));

            ingestService.addNewMedia();
            ingestService.addNewMedia();

            assertThat(jdbc.queryForObject("SELECT count(*) FROM movies WHERE api_id = ?", Integer.class, NEW_MOVIE))
                    .isEqualTo(1);
        }

        @Test
        @DisplayName("недостъпен endpoint за трейлъри не пречи филмът да се запише")
        void trailerOutageDoesNotBlockIngest() {
            emptyFeedsByDefault();
            stubNewMovie(LocalDate.now().minusDays(10));
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/movie/" + NEW_MOVIE + "/videos")).willReturn(serverError()));

            ingestService.addNewMedia();

            assertThat(jdbc.queryForList("SELECT trailer FROM movies WHERE api_id = ?", String.class, NEW_MOVIE))
                    .as("movie stored without a trailer").containsExactly((String) null);
        }

        @Test
        void tmdbOutageLeavesCatalogueUntouched() {
            tmdb.stubFor(WireMock.any(anyUrl()).willReturn(serverError()));
            int before = jdbc.queryForObject("SELECT count(*) FROM movies", Integer.class);

            ingestService.addNewMedia();

            assertThat(jdbc.queryForObject("SELECT count(*) FROM movies", Integer.class)).isEqualTo(before);
        }
    }

    @Nested
    @DisplayName("refresh – обновяване и почистване")
    class Refresh {

        @BeforeEach
        void transientErrorsByDefault() {
            // every movie/series not stubbed below behaves like a temporary TMDB failure
            tmdb.stubFor(WireMock.any(anyUrl()).atPriority(10).willReturn(serverError()));
            tmdb.stubFor(WireMock.get(urlPathMatching("/trending/.*")).atPriority(5)
                    .willReturn(okJson("{\"page\":1,\"results\":[]}")));
        }

        @Test
        @DisplayName("променени рейтинги се записват; кешът с детайли се обновява")
        void changedRatingsAreStoredAndDetailsCacheIsEvicted() throws Exception {
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/movie/27205"))
                    .willReturn(okJson(detailsJson(27205, "Inception", LocalDate.of(2010, 7, 15), 31000, 95.0))));
            mvc.perform(get("/movies/27205")).andExpect(jsonPath("$.movies.vote_average").value(8.4)); // warm cache

            refreshService.refreshMedia();

            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT vote_count, popularity, refreshed_at FROM movies WHERE api_id = 27205");
            assertThat(row).containsEntry("vote_count", 31000).containsEntry("popularity", 95.0);
            assertThat(row.get("refreshed_at")).isNotNull();
            // TMDB now reports 7.84 -> stored as 7.8; the cached 8.4 must not be served any more
            mvc.perform(get("/movies/27205")).andExpect(jsonPath("$.movies.vote_average").value(7.8));
        }

        @Test
        @DisplayName("временна грешка на TMDB (5xx) не изтрива нищо")
        void transientErrorsNeverDeleteMovies() {
            int before = jdbc.queryForObject("SELECT count(*) FROM movies", Integer.class);

            refreshService.refreshMedia();

            assertThat(jdbc.queryForObject("SELECT count(*) FROM movies", Integer.class)).isEqualTo(before);
        }

        @Test
        @DisplayName("филм, изтрит от TMDB (404), се премахва заедно с връзките и любимите")
        void movieRemovedFromTmdbIsDeletedWithItsRelations() throws Exception {
            MockHttpSession fan = newVerifiedUser("fan@test.local");
            mvc.perform(post("/users/favorites/movies/4").with(xsrf(fan))).andExpect(status().isOk()); // Fight Club
            mvc.perform(get("/movies/550")).andExpect(status().isOk()); // warm details cache
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/movie/550")).willReturn(notFound()
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"success\":false,\"status_code\":34,\"status_message\":\"The resource you requested could not be found.\"}")));

            refreshService.refreshMedia();

            assertThat(jdbc.queryForObject("SELECT count(*) FROM movies WHERE api_id = 550", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie_genre WHERE movie_id = 4", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM user_favorite_movies WHERE movie_id = 4", Integer.class)).isZero();
            mvc.perform(get("/movies/550")).andExpect(status().isNotFound());
            mvc.perform(get("/users/favorites/movies/ids").session(fan)).andExpect(jsonPath("$.data", empty()));
        }
    }

    @Nested
    @DisplayName("ръчен refresh от администратор")
    class AdminRefresh {

        private MockHttpSession admin;

        @BeforeEach
        void login() throws Exception {
            admin = newVerifiedUser("admin@test.local");
        }

        @Test
        void adminCanRefreshSingleMovie() throws Exception {
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/movie/27205"))
                    .willReturn(okJson(detailsJson(27205, "Inception", LocalDate.of(2010, 7, 15), 32000, 80.0))));

            mvc.perform(post("/admin/movies/27205/refresh").with(xsrf(admin)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.movies.vote_average").value(7.8));
            assertThat(jdbc.queryForObject("SELECT vote_count FROM movies WHERE api_id = 27205", Integer.class))
                    .isEqualTo(32000);
        }

        @Test
        void movieUnknownLocallyIsNotFound() throws Exception {
            mvc.perform(post("/admin/movies/31337/refresh").with(xsrf(admin))).andExpect(status().isNotFound());
        }

        @Test
        void movieRemovedFromTmdbIsNotFound() throws Exception {
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/movie/27205")).willReturn(notFound()));

            mvc.perform(post("/admin/movies/27205/refresh").with(xsrf(admin))).andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("недостъпен TMDB връща 502 Bad Gateway, а не 404")
        void tmdbOutageIsBadGateway() throws Exception {
            tmdb.stubFor(WireMock.get(urlPathEqualTo("/movie/27205")).willReturn(serverError()));

            mvc.perform(post("/admin/movies/27205/refresh").with(xsrf(admin))).andExpect(status().isBadGateway());
        }
    }
}
