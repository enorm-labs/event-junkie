package de.norm.events.image

import org.testcontainers.utility.DockerImageName

/**
 * The S3 server the image tests run against: our unmodified GHCR copy of Chainguard's MinIO, pinned by
 * digest, because MinIO no longer serves its own images and Chainguard keeps only `latest` (#1855).
 * `mirror-test-images.yml` makes the copy; the same pin is in the other Boot module and `compose.yaml`.
 */
val MINIO_TEST_IMAGE: DockerImageName =
    DockerImageName
        .parse("ghcr.io/enorm-labs/minio@sha256:d7c4c064e54c260ce823c563f6520e6e0bce6cbfe7c21087182cf028cca8fe83")
        .asCompatibleSubstituteFor("minio/minio")
