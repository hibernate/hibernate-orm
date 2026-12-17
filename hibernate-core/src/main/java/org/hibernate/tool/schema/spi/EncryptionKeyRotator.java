package org.hibernate.tool.schema.spi;

import org.hibernate.Incubating;
import org.hibernate.boot.Metadata;
import org.hibernate.tool.schema.Action;

/// Service delegate for the three key rotation actions.
///
/// @since 8.1
@Incubating(since = "8.1")
public interface EncryptionKeyRotator {
	/// Perform a key rotation or manage its temporary unique indexes. Only the
	/// database target is supported. A failed batch must be reported to
	/// the caller, even if earlier batches were already committed.
	///
	/// @see org.hibernate.cfg.SchemaToolingSettings#HBM2DDL_KEY_UPGRADE_TENANT
	void doRotation(
			Action action,
			Metadata metadata,
			ExecutionOptions options,
			ContributableMatcher contributableInclusionFilter,
			TargetDescriptor targetDescriptor
	);
}
