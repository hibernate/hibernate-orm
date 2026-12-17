package org.hibernate.orm.test.query.hql;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.engine.jdbc.connections.internal.UserSuppliedConnectionProviderImpl;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.cfg.JdbcSettings.ALLOW_METADATA_ON_BOOT;
import static org.hibernate.cfg.JdbcSettings.DIALECT;
import static org.hibernate.type.SqlTypes.LONG32NVARCHAR;
import static org.hibernate.type.SqlTypes.LONG32VARCHAR;

@JiraKey("HHH-19778")
@ServiceRegistry(
		settings = {
				@Setting(name = DIALECT, value = "org.hibernate.dialect.PostgreSQLDialect"),
				@Setting(name = ALLOW_METADATA_ON_BOOT, value = "false")
		},
		services = @ServiceRegistry.Service(
				role = ConnectionProvider.class,
				impl = UserSuppliedConnectionProviderImpl.class
		)
)
@DomainModel(annotatedClasses = Long32StringQueryTest.TextEntity.class)
@SessionFactory(exportSchema = false)
class Long32StringQueryTest {
	// These queries failed during type checking, before any database access.
	@ParameterizedTest
	@ValueSource(strings = { "text", "nationalizedText" })
	void testLength(String attribute, SessionFactoryScope scope) {
		scope.inSession( session -> session.createQuery(
				"select length(e." + attribute + ") from TextEntity e", Integer.class
		) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "text", "nationalizedText" })
	void testLike(String attribute, SessionFactoryScope scope) {
		scope.inSession( session -> session.createQuery(
				"from TextEntity e where e." + attribute + " like :pattern", TextEntity.class
		).setParameter( "pattern", "abc%" ) );
	}

	@Entity(name = "TextEntity")
	static class TextEntity {
		@Id
		Integer id;

		@JdbcTypeCode(LONG32VARCHAR)
		String text;

		@JdbcTypeCode(LONG32NVARCHAR)
		String nationalizedText;
	}
}
