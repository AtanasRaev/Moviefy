-- Small deterministic catalogue used by the integration tests.
-- Applied by Flyway only in the "test" profile (see application-test.yaml).

INSERT INTO movies_genres (id, name, api_id) VALUES
    (1, 'Action', 28), (2, 'Drama', 18), (3, 'Comedy', 35);
INSERT INTO series_genres (id, name, api_id) VALUES
    (1, 'Drama', 18), (2, 'Comedy', 35), (3, 'Action & Adventure', 10759);

INSERT INTO movies (id, api_id, title, original_title, overview, poster_path, backdrop_path,
                    popularity, vote_average, vote_count, release_date, runtime, adult, ranking_year, favourite_count)
VALUES
    (1, 27205,  'Inception',    'Inception',    'Dream heist.',        '/inception.jpg', '/b1.jpg', 80.0,  8.4, 30000, '2010-07-15', 148, false, 2010, 0),
    (2, 157336, 'Interstellar', 'Interstellar', 'Space exploration.',  '/inter.jpg',     '/b2.jpg', 120.0, 8.6, 35000, '2014-11-05', 169, false, 2014, 0),
    (3, 18785,  'The Hangover', 'The Hangover', 'Bachelor party.',     '/hang.jpg',      '/b3.jpg', 40.0,  7.3, 15000, '2009-06-02', 100, false, 2009, 0),
    (4, 550,    'Fight Club',   'Fight Club',   'Insomniac office worker.', '/fc.jpg',   '/b4.jpg', 60.0,  8.4, 30500, '1999-10-15', 139, false, 1999, 0),
    (5, 999001, 'Future Film',  'Future Film',  'Not released yet.',   '/future.jpg',    '/b5.jpg', 300.0, 0.0, 10, CURRENT_DATE + 30, 120, false, 2030, 0);

INSERT INTO movie_genre (movie_id, genre_id) VALUES
    (1, 1), (2, 2), (3, 3), (4, 2), (5, 1);

INSERT INTO tv_series (id, api_id, name, original_name, overview, poster_path, backdrop_path,
                       popularity, vote_average, vote_count, first_air_date, number_of_seasons,
                       number_of_episodes, status, type, adult, ranking_year, favourite_count)
VALUES
    (1, 70523, 'Dark',    'Dark',    'Time travel in Winden.', '/dark.jpg',    '/d.jpg', 50.0, 8.4, 7000,  '2017-12-01', 3,  26,  'Ended', 'Scripted', false, 2017, 0),
    (2, 1668,  'Friends', 'Friends', 'Six friends in NYC.',    '/friends.jpg', '/f.jpg', 90.0, 8.5, 9000,  '1994-09-22', 10, 236, 'Ended', 'Scripted', false, 1994, 0);

INSERT INTO series_genre (series_id, genre_id) VALUES (1, 1), (2, 2);

SELECT setval(pg_get_serial_sequence('movies', 'id'), 100);
SELECT setval(pg_get_serial_sequence('tv_series', 'id'), 100);
SELECT setval(pg_get_serial_sequence('movies_genres', 'id'), 100);
SELECT setval(pg_get_serial_sequence('series_genres', 'id'), 100);
