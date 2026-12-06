package com.persiangulfwiki.core.article.dto;

import com.persiangulfwiki.core.article.entity.TranslationState;

import io.swagger.v3.oas.annotations.media.Schema;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TranslationResponse(
        UUID id,
        UUID articleId,
        String language,
        String slug,
        UUID currentRevisionId,
        UUID sourceRevisionId,
        TranslationState translationState,
        Instant createdAt,
        Instant updatedAt,
        @Schema(description = "Ids of the topics the article is about (see `GET /api/topics`): those of the approved "
                + "text in the article's original language, the same for every translation. Empty until that text "
                + "has been approved.")
        List<UUID> topicIds,
        @Schema(description = "Whether this is the translation the article's other translations are translated from.")
        boolean isSource,
        @Schema(description = "Whether the article's gallery has a published 360° panorama: show a 360° tour button "
                + "when true.")
        boolean hasPanorama360,
        @Schema(description = "Link to the article's 360° tour viewer, opened in this translation's language. Null when "
                + "`hasPanorama360` is false.", nullable = true)
        @Nullable String tourUrl) {
}
