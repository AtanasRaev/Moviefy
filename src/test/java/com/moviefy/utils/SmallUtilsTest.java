package com.moviefy.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("MediaRetrievalUtil и TvSeriesTypesNormalizationUtil")
class SmallUtilsTest {

    @ParameterizedTest
    @ValueSource(strings = {"movies", "series", "all", "MOVIES", "Series"})
    void supportedMediaTypesAreValid(String type) {
        assertThat(MediaRetrievalUtil.isMediaTypeInvalid(type)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"movie", "tv", "", "books"})
    void unsupportedMediaTypesAreInvalid(String type) {
        assertThat(MediaRetrievalUtil.isMediaTypeInvalid(type)).isTrue();
    }

    @Test
    void seriesTypesDefaultToAllKnownTypes() {
        TvSeriesTypesNormalizationUtil util = new TvSeriesTypesNormalizationUtil();
        assertThat(util.processTypes(null)).containsExactly("scripted", "miniseries", "reality", "documentary");
        assertThat(util.processTypes(List.of())).hasSize(4);
    }

    @Test
    void seriesTypesAreLowerCased() {
        assertThat(new TvSeriesTypesNormalizationUtil().processTypes(List.of("Reality", "SCRIPTED")))
                .containsExactly("reality", "scripted");
    }
}
