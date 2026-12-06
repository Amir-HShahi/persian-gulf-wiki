package com.persiangulfwiki.core;

import com.persiangulfwiki.core.media.entity.ArticleMedia;
import com.persiangulfwiki.core.media.entity.MediaKind;
import com.persiangulfwiki.core.media.entity.MediaMetadataVersion;
import com.persiangulfwiki.core.media.entity.MediaVariant;
import com.persiangulfwiki.core.media.entity.MetadataVersionStatus;
import com.persiangulfwiki.core.media.entity.ProcessingStatus;
import com.persiangulfwiki.core.media.entity.PublicationStatus;
import com.persiangulfwiki.core.media.repository.ArticleMediaRepository;
import com.persiangulfwiki.core.media.repository.MediaMetadataVersionRepository;
import com.persiangulfwiki.core.media.service.MediaVariantService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

// Seeds a gallery item as rows: publishing one for real takes the media pipeline. A PUBLISHED item
// gets the approved metadata version ck_article_media_published_has_metadata requires.
public final class MediaTestSupport {

    private MediaTestSupport() {
    }

    public static UUID seedMedia(ArticleMediaRepository articleMediaRepository,
            MediaMetadataVersionRepository mediaMetadataVersionRepository, UUID articleId, UUID uploaderId,
            MediaKind type, ProcessingStatus processing, PublicationStatus publication) {
        ArticleMedia media = articleMediaRepository.save(ArticleMedia.builder()
                .articleId(articleId)
                .type(type)
                .uploadedBy(uploaderId)
                .declaredContentType("image/jpeg")
                .declaredBytes(1024)
                .declaredSha256(sha256(UUID.randomUUID().toString()))
                .processingStatus(processing)
                .publicationStatus(PublicationStatus.PENDING)
                .variants(new ArrayList<>())
                .build());
        if (publication == PublicationStatus.PUBLISHED) {
            MediaMetadataVersion version = mediaMetadataVersionRepository.save(MediaMetadataVersion.builder()
                    .mediaId(media.getId())
                    .versionNumber(1)
                    .submittedBy(uploaderId)
                    .status(MetadataVersionStatus.APPROVED)
                    .build());
            media.setCurrentMetadataVersionId(version.getId());
            media.setPublishedAt(Instant.now());
            String prefix = MediaVariantService.publicVariantPrefix(media.getId());
            media.setVariants(new ArrayList<>(List.of(
                    new MediaVariant("2048", "webp", prefix + "2048.webp", 48211, 2048, 1024))));
        }
        media.setPublicationStatus(publication);
        return articleMediaRepository.save(media).getId();
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
