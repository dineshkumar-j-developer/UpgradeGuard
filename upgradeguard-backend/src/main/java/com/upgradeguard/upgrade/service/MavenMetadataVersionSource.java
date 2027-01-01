package com.upgradeguard.upgrade.service;

import java.util.List;

/**
 * Source of available Maven artifact versions derived from repository metadata (e.g. {@code maven-metadata.xml}).
 */
public interface MavenMetadataVersionSource {

    MetadataLookupResult lookupVersions(String groupId, String artifactId);

    record MetadataLookupResult(
            List<String> versions,
            String metadataSource,
            String diagnostic
    ) {
        public MetadataLookupResult {
            versions = versions == null ? List.of() : List.copyOf(versions);
        }

        public static MetadataLookupResult found(List<String> versions, String metadataSource) {
            return new MetadataLookupResult(versions, metadataSource, null);
        }

        public static MetadataLookupResult unavailable(String metadataSource, String diagnostic) {
            return new MetadataLookupResult(List.of(), metadataSource, diagnostic);
        }

        public boolean hasError() {
            return diagnostic != null && !diagnostic.isBlank();
        }
    }
}
