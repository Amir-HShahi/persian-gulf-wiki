package com.persiangulfwiki.core.article.service;

import com.persiangulfwiki.core.article.dto.CreateFeaturedArticleRequest;
import com.persiangulfwiki.core.article.dto.CurrentFeaturedArticleResponse;
import com.persiangulfwiki.core.article.dto.FeaturedArticleResponse;
import com.persiangulfwiki.core.article.entity.Article;
import com.persiangulfwiki.core.article.entity.ArticleRevision;
import com.persiangulfwiki.core.article.entity.ArticleTranslation;
import com.persiangulfwiki.core.article.entity.FeaturedArticle;
import com.persiangulfwiki.core.article.exception.ArticleNotFoundException;
import com.persiangulfwiki.core.article.exception.FeaturedArticleNotFoundException;
import com.persiangulfwiki.core.article.exception.InvalidFeaturedArticleWindowException;
import com.persiangulfwiki.core.article.exception.RevisionNotFoundException;
import com.persiangulfwiki.core.article.repository.ArticleRepository;
import com.persiangulfwiki.core.article.repository.ArticleRevisionRepository;
import com.persiangulfwiki.core.article.repository.ArticleTranslationRepository;
import com.persiangulfwiki.core.article.repository.FeaturedArticleRepository;
import com.persiangulfwiki.core.article.repository.FeaturedArticleRepository.LiveFeature;
import com.persiangulfwiki.core.common.dto.PageResponse;
import com.persiangulfwiki.core.media.service.ArticleTourService;
import com.persiangulfwiki.core.media.service.ArticleTourService.Tour;
import com.persiangulfwiki.core.subject.entity.Subject;
import com.persiangulfwiki.core.subject.repository.SubjectRepository;
import com.persiangulfwiki.core.subject.service.SubjectMainImageService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

// The home page's featured article. Admins schedule windows; the reader gets the article of the
// latest-started live window that is published in their language, else the newest published
// article in it, so the card is never empty while anything is published. Who may schedule is
// decided by the admin-only routes in FeaturedArticleController.
@Slf4j
@Service
@RequiredArgsConstructor
public class FeaturedArticleService {

    private static final Pageable FIRST = PageRequest.of(0, 1);

    private final FeaturedArticleRepository featuredArticleRepository;
    private final ArticleRepository articleRepository;
    private final ArticleTranslationRepository articleTranslationRepository;
    private final ArticleRevisionRepository articleRevisionRepository;
    private final SubjectRepository subjectRepository;
    private final SubjectMainImageService subjectMainImageService;
    private final ArticleTourService articleTourService;

    /** Throws FeaturedArticleNotFoundException when nothing at all is published in {@code language}. */
    @Transactional(readOnly = true)
    public CurrentFeaturedArticleResponse getCurrent(String language) {
        List<LiveFeature> live = featuredArticleRepository.findLive(language, Instant.now(), FIRST);
        UUID featuredArticleId = live.isEmpty() ? null : live.getFirst().getFeaturedArticleId();
        ArticleTranslation translation = live.isEmpty()
                ? articleTranslationRepository.findPublishedByLanguage(language, false,
                        ArticleTranslationRepository.NO_SUBJECT_FILTER, null, null, FIRST).stream()
                        .findFirst()
                        .orElseThrow(FeaturedArticleNotFoundException::new)
                : articleTranslationRepository.findById(live.getFirst().getTranslationId())
                        .orElseThrow(FeaturedArticleNotFoundException::new);

        Article article = articleRepository.findById(translation.getArticleId())
                .orElseThrow(ArticleNotFoundException::new);
        ArticleRevision revision = articleRevisionRepository.findById(translation.getCurrentRevisionId())
                .orElseThrow(RevisionNotFoundException::new);
        UUID subjectId = article.getSubjectId();
        Tour tour = articleTourService.tourOf(article.getId(), translation.getLanguage());
        return new CurrentFeaturedArticleResponse(article.getId(), subjectId,
                subjectId == null ? null : subjectRepository.findById(subjectId).map(Subject::getKind).orElse(null),
                translation.getLanguage(), translation.getSlug(), revision.getTitle(), revision.getSummary(),
                revision.getId(),
                subjectId == null ? null : subjectMainImageService.mainImages(Set.of(subjectId)).get(subjectId),
                featuredArticleId, tour.hasPanorama360(), tour.tourUrl());
    }

    @Transactional(readOnly = true)
    public PageResponse<FeaturedArticleResponse> list(Pageable pageable) {
        Page<FeaturedArticle> page = featuredArticleRepository.findAllByOrderByStartsAtDescIdAsc(pageable);
        List<UUID> articleIds = page.getContent().stream().map(FeaturedArticle::getArticleId).distinct().toList();
        Map<UUID, String> languages = articleRepository.findAllById(articleIds).stream()
                .collect(Collectors.toMap(Article::getId, Article::getCanonicalLanguage));
        Set<UUID> withTour = articleTourService.articlesWithTour(articleIds);
        return new PageResponse<>(page.getContent().stream()
                .map(window -> toResponse(window, articleTourService.tourOf(window.getArticleId(),
                        languages.get(window.getArticleId()), withTour)))
                .toList(), page.getTotalElements());
    }

    // An article with nothing approved yet may be scheduled -- the window simply shows nothing
    // until it is published, so scheduling ahead of approval works.
    @Transactional
    public FeaturedArticleResponse create(UUID adminUserId, CreateFeaturedArticleRequest request) {
        Instant startsAt = Objects.requireNonNullElseGet(request.startsAt(), Instant::now);
        if (request.endsAt() != null && !request.endsAt().isAfter(startsAt)) {
            throw new InvalidFeaturedArticleWindowException();
        }
        Article article = articleRepository.findById(request.articleId()).orElseThrow(ArticleNotFoundException::new);
        FeaturedArticle window = featuredArticleRepository.save(FeaturedArticle.builder()
                .articleId(request.articleId())
                .startsAt(startsAt)
                .endsAt(request.endsAt())
                .featuredByUserId(adminUserId)
                .build());
        log.info("admin {} featured article {} from {} (window {})", adminUserId, request.articleId(), startsAt,
                window.getId());
        return toResponse(window, articleTourService.tourOf(article.getId(), article.getCanonicalLanguage()));
    }

    @Transactional
    public void delete(UUID adminUserId, UUID featuredArticleId) {
        FeaturedArticle window = featuredArticleRepository.findById(featuredArticleId)
                .orElseThrow(FeaturedArticleNotFoundException::new);
        featuredArticleRepository.delete(window);
        log.info("admin {} removed featured-article window {}", adminUserId, featuredArticleId);
    }

    private static FeaturedArticleResponse toResponse(FeaturedArticle window, Tour tour) {
        return new FeaturedArticleResponse(window.getId(), window.getArticleId(), window.getStartsAt(),
                window.getEndsAt(), window.getFeaturedByUserId(), window.getCreatedAt(), tour.hasPanorama360(),
                tour.tourUrl());
    }
}
