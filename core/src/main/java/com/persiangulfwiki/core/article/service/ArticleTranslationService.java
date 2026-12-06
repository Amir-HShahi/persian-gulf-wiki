package com.persiangulfwiki.core.article.service;

import com.persiangulfwiki.core.article.dto.CreateTranslationRequest;
import com.persiangulfwiki.core.article.dto.TranslationResponse;
import com.persiangulfwiki.core.article.entity.Article;
import com.persiangulfwiki.core.article.entity.ArticleTranslation;
import com.persiangulfwiki.core.article.entity.TranslationState;
import com.persiangulfwiki.core.article.exception.ArticleNotFoundException;
import com.persiangulfwiki.core.article.exception.DuplicateSlugException;
import com.persiangulfwiki.core.article.exception.DuplicateTranslationLanguageException;
import com.persiangulfwiki.core.article.exception.TranslationNotFoundException;
import com.persiangulfwiki.core.article.repository.ArticleRepository;
import com.persiangulfwiki.core.article.repository.ArticleTranslationRepository;
import com.persiangulfwiki.core.media.service.ArticleTourService.Tour;
import com.persiangulfwiki.core.media.service.ArticleTourService;

import lombok.RequiredArgsConstructor;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ArticleTranslationService {

    private final ArticleRepository articleRepository;
    private final ArticleTranslationRepository articleTranslationRepository;
    private final ArticleRevisionService articleRevisionService;
    private final ArticleVisibilityService articleVisibilityService;
    private final ArticleTourService articleTourService;

    // Adds a language to an existing article, writing that language's first DRAFT revision in
    // the same transaction -- same "detail row must exist together with its parent" reasoning
    // as ArticleService.create.
    //
    // An article the caller may not read is 404 here too, checked before the duplicate checks
    // below: otherwise a 409 would confirm that a hidden article exists, and anyone holding its
    // id could attach a language to someone else's unapproved draft.
    @Transactional
    public TranslationResponse addTranslation(UUID authorUserId, boolean isAuthorModerator, UUID articleId,
            CreateTranslationRequest request) {
        Article article = articleRepository.findById(articleId).orElseThrow(ArticleNotFoundException::new);
        if (!articleVisibilityService.isArticleReadableBy(article, authorUserId, isAuthorModerator)) {
            throw new ArticleNotFoundException();
        }

        if (articleTranslationRepository.findByArticleIdAndLanguage(articleId, request.language()).isPresent()) {
            throw new DuplicateTranslationLanguageException();
        }
        if (articleTranslationRepository.existsBySlug(request.slug())) {
            throw new DuplicateSlugException();
        }

        // Starts UP_TO_DATE, pointed at whatever the canonical translation's current
        // revision is right now (null if the canonical translation somehow has none yet).
        // Phase 4's sync tooling is what would ever move this to OUTDATED once the canonical
        // translation advances past sourceRevisionId.
        UUID sourceRevisionId = articleTranslationRepository
                .findByArticleIdAndLanguage(articleId, article.getCanonicalLanguage())
                .map(ArticleTranslation::getCurrentRevisionId)
                .orElse(null);

        ArticleTranslation translation = articleTranslationRepository.save(ArticleTranslation.builder()
                .articleId(articleId)
                .language(request.language())
                .slug(request.slug())
                .sourceRevisionId(sourceRevisionId)
                .translationState(TranslationState.UP_TO_DATE)
                .build());

        // Left null on purpose -- see the same decision in ArticleService.create. A new
        // language starts unpublished like any other draft, and stays that way until a
        // moderator approves its first revision. Never canonical (that translation already exists),
        // so it carries no topics of its own; it inherits the article's.
        articleRevisionService.createInitialRevision(
                translation.getId(), request.title(), request.body(), request.summary(), authorUserId, Set.of());

        return toResponse(translation, article);
    }

    // Exact match, the same check create and addTranslation make, so they never disagree. Counts
    // unapproved translations too: their slug is just as taken.
    @Transactional(readOnly = true)
    public boolean isSlugAvailable(String slug) {
        return !articleTranslationRepository.existsBySlug(slug);
    }

    // A translation with no approved revision yet is 404 to anyone but its authors and
    // moderators -- see ArticleVisibilityService.
    @Transactional(readOnly = true)
    public TranslationResponse get(UUID articleId, String language, @Nullable UUID callerUserId,
            boolean isCallerModerator) {
        ArticleTranslation translation = articleTranslationRepository.findByArticleIdAndLanguage(articleId, language)
                .orElseThrow(TranslationNotFoundException::new);
        if (!articleVisibilityService.isTranslationReadableBy(translation, callerUserId, isCallerModerator)) {
            throw new TranslationNotFoundException();
        }
        return toResponse(translation,
                articleRepository.findById(articleId).orElseThrow(ArticleNotFoundException::new));
    }

    private TranslationResponse toResponse(ArticleTranslation translation, Article article) {
        Tour tour = articleTourService.tourOf(article.getId(), translation.getLanguage());
        return new TranslationResponse(translation.getId(), translation.getArticleId(), translation.getLanguage(),
                translation.getSlug(), translation.getCurrentRevisionId(), translation.getSourceRevisionId(),
                translation.getTranslationState(), translation.getCreatedAt(), translation.getUpdatedAt(),
                articleRevisionService.liveTopicIds(translation.getArticleId()),
                translation.getId().equals(article.getSourceTranslationId()), tour.hasPanorama360(), tour.tourUrl());
    }
}
