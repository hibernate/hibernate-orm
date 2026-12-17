package org.hibernate.query.results.internal.jpa;

import org.hibernate.engine.spi.SessionFactoryImplementor;

/// State shared by all builders created while converting a single
/// [jakarta.persistence.sql.ResultSetMapping] to its Hibernate form.
///
/// Hands out sequential indexes which builders use to make their
/// [navigable paths][org.hibernate.spi.NavigablePath] unique within
/// the converted mapping, e.g. when the same entity is mapped more than once.
///
/// Instances are not thread-safe and are meant to be used only during conversion.
final class MappingBuildContext {
	private final SessionFactoryImplementor sessionFactory;
	private int nextIndex;

	MappingBuildContext(SessionFactoryImplementor sessionFactory) {
		this.sessionFactory = sessionFactory;
	}

	SessionFactoryImplementor getSessionFactory() {
		return sessionFactory;
	}

	/// Returns the next index, starting from zero.
	int nextIndex() {
		return nextIndex++;
	}
}
