# The bucket outside Hetzner that `offsite.sh` copies the backups and the state into (#6298). It
# exists for the day the Hetzner account is locked, so nothing here may depend on that account.
# BACKUPS.md § The off-provider copy has the design.

# A project of its own: a Scaleway IAM rule is project-wide, so this keeps the node's key away from
# the mail project (ADR-054).
resource "scaleway_account_project" "offsite" {
  name        = "event-junkie-offsite"
  description = "Encrypted off-provider copy of the database backups and the OpenTofu state (#6298)."
}

resource "scaleway_object_bucket" "offsite" {
  name       = var.offsite_bucket
  region     = var.offsite_region
  project_id = scaleway_account_project.offsite.id

  # Forces a new bucket if changed, and cannot be turned on later without Scaleway support.
  object_lock_enabled = true

  # Object Lock needs versioning; it is what keeps a locked version when a key overwrites it.
  versioning {
    enabled = true
  }

  force_destroy = false

  lifecycle_rule {
    id                                     = "abort-incomplete-uploads"
    enabled                                = true
    abort_incomplete_multipart_upload_days = 7
  }

  # A copy expires one day before the ceiling, and its version is gone a day later: 35 in all, the
  # same ceiling as the Hetzner bucket, so the privacy notice keeps one figure.
  lifecycle_rule {
    id      = "backups-retention-ceiling"
    prefix  = "backups/"
    enabled = true

    expiration {
      days = var.offsite_retention_days - 1
    }

    noncurrent_version_expiration {
      noncurrent_days = 1
    }
  }

  # The current state is kept for as long as the copy exists; only replaced versions expire.
  lifecycle_rule {
    id      = "tfstate-history"
    prefix  = "tfstate/"
    enabled = true

    noncurrent_version_expiration {
      noncurrent_days = var.offsite_retention_days
    }
  }

  lifecycle_rule {
    id      = "expired-delete-markers"
    enabled = true

    expiration {
      expired_object_delete_marker = true
    }
  }
}

# COMPLIANCE, not GOVERNANCE: no key, the operator's included, can shorten it. That is the point
# against a stolen key, and the reason the lock is shorter than the retention.
resource "scaleway_object_bucket_lock_configuration" "offsite" {
  bucket     = scaleway_object_bucket.offsite.name
  region     = var.offsite_region
  project_id = scaleway_account_project.offsite.id

  rule {
    default_retention {
      mode = "COMPLIANCE"
      days = var.offsite_lock_days
    }
  }
}

# The node's identity. Its API key is made by hand (CLUSTER_BOOTSTRAP.md §8c): a key declared here
# would put its secret into state.
resource "scaleway_iam_application" "offsite" {
  name        = "event-junkie-offsite-copy"
  description = "Writes the nightly encrypted copy from the production PostgreSQL node."
}

# List, read and write. No delete permission set: a node that is taken over cannot remove the copy,
# and the lock covers an overwrite.
resource "scaleway_iam_policy" "offsite" {
  name           = "event-junkie-offsite-copy"
  description    = "Read and write objects in the off-provider bucket; no delete."
  application_id = scaleway_iam_application.offsite.id

  rule {
    project_ids          = [scaleway_account_project.offsite.id]
    permission_set_names = ["ObjectStorageBucketsRead", "ObjectStorageObjectsRead", "ObjectStorageObjectsWrite"]
  }
}
