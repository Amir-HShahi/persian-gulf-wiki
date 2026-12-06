package com.persiangulfwiki.core.media.service;

import com.persiangulfwiki.core.media.repository.ArticleMediaRepository;

import lombok.RequiredArgsConstructor;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

// An article has a 360° tour when its gallery holds a public (READY and PUBLISHED) panorama. The
// tour itself is a separate viewer app at app.tour.base-url, opened on one article in one language.
@Service
@RequiredArgsConstructor
public class ArticleTourService {

    private final ArticleMediaRepository articleMediaRepository;

    @Value("${app.tour.base-url}")
    private final String tourBaseUrl;

    @Transactional(readOnly = true)
    public Set<UUID> articlesWithTour(Collection<UUID> articleIds) {
        if (articleIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(articleMediaRepository.findArticleIdsWithPublicPanorama(articleIds));
    }

    @Transactional(readOnly = true)
    public Tour tourOf(UUID articleId, String language) {
        return tourOf(articleId, language, articlesWithTour(List.of(articleId)));
    }

    /** {@code withTour} is a result of {@link #articlesWithTour}; this does not query. */
    public Tour tourOf(UUID articleId, String language, Set<UUID> withTour) {
        return withTour.contains(articleId) ? new Tour(true, tourUrl(articleId, language)) : Tour.NONE;
    }

    private String tourUrl(UUID articleId, String language) {
        String base = tourBaseUrl.endsWith("/") ? tourBaseUrl.substring(0, tourBaseUrl.length() - 1) : tourBaseUrl;
        return UriComponentsBuilder.fromUriString(base + "/")
                .queryParam("articleId", articleId)
                .queryParam("language", language)
                .encode()
                .build()
                .toUriString();
    }

    public record Tour(boolean hasPanorama360, @Nullable String tourUrl) {

        static final Tour NONE = new Tour(false, null);
    }
}
