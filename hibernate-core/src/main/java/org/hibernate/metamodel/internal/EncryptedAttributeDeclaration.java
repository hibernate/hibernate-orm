package org.hibernate.metamodel.internal;

import java.io.Serializable;
import jakarta.annotation.Nullable;

/// Immutable encryption facts for one concrete basic-value application.
///
/// @author Steve Ebersole
public record EncryptedAttributeDeclaration(
		String entityName,
		boolean binary,
		String context,
		@Nullable String indexColumnName) implements Serializable {
}
