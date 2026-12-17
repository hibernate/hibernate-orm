package org.hibernate.query.results.internal.jpa;

/// State shared by all builders created while converting a single
/// [jakarta.persistence.sql.ResultSetMapping] to its Hibernate form.
///
/// Hands out sequential indexes which builders use to make their
/// [navigable paths][org.hibernate.spi.NavigablePath] unique within
/// the converted mapping, e.g. when the same entity is mapped more than once.
///
/// Instances are not thread-safe and are meant to be used only during conversion.
final class MappingBuildContext {
	private int nextIndex;

	/// Returns the next index, starting from zero.
	int nextIndex() {
		return nextIndex++;
	}
}
